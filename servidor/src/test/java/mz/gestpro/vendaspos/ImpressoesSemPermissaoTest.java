package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.SEM_PERMISSAO;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.Autenticacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/** Todos os papéis de hoje vêem facturas. A sessão é verdadeira; o que se lhe tira, à saída da autenticação, são as permissões. */
@Import(ImpressoesSemPermissaoTest.SemVerFacturas.class)
class ImpressoesSemPermissaoTest extends CenarioDoPos {
    @TestConfiguration
    static class SemVerFacturas {
        static final Set<String> TIRADAS = Set.of("faturacao:ver", "faturacao:leitura", "caixa:leitura");
        static volatile String quem;

        @Bean
        @Primary
        Autenticacao comMenos(@Qualifier("sessoes") Autenticacao verdadeira) {
            return (testemunho, posto) -> verdadeira.porTestemunho(testemunho, posto).map(u -> !testemunho.equals(quem) ? u
                : new UtilizadorAutenticado(u.id(), u.nomeUtilizador(), u.nome(), u.papeis(), u.permissoes().stream().filter(p -> !TIRADAS.contains(p)).collect(Collectors.toSet()), u.posto(), u.origem(), u.aprovador()));
        }
    }

    @Test
    void semPermissaoNaoSeImprimeNemSeDizOResultado() {
        var b = balcao();
        var fatura = "/faturas/" + vendida(b, venda(b, comStock("5"))).texto("fatura");
        var pedido = ImpressoesTest.pedido();
        feito(201, pedir("POST", fatura + "/impressoes", b.quem(), pedido));
        SemVerFacturas.quem = b.quem();
        for (var caminho : java.util.List.of(fatura, "/notas-credito/" + UUID.randomUUID(), "/notas-debito/" + UUID.randomUUID())) {
            recusa(SEM_PERMISSAO, () -> pedir("POST", caminho + "/impressoes", b.quem(), ImpressoesTest.pedido()));
            assertThat(pedir("GET", caminho + "/impressoes", b.quem(), null).codigo()).isEqualTo(SEM_PERMISSAO);
            assertThat(pedirBytes(caminho + "/pdf", b.quem()).codigo()).isEqualTo(SEM_PERMISSAO);
        }
        recusa(SEM_PERMISSAO, () -> pedir("PUT", "/impressoes/" + pedido.get("id") + "/resultado", b.quem(), Map.of("resultado", "FALHOU")));
        recusa(SEM_PERMISSAO, () -> pedir("POST", "/caixa/sessoes/" + b.caixa() + "/resumo", b.quem(), pedido));
    }
}
