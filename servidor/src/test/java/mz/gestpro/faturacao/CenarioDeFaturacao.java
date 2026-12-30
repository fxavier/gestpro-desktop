package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.CenarioDaApi;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/** Uma empresa preenchida, um cliente e uma fatura por emitir. */
abstract class CenarioDeFaturacao extends CenarioDaApi {
    /** O que muda numa emissão. Uma recusa tem de o deixar igual. */
    record Gravado(int faturas, int linhas, int lancamentos, int partidas, List<Integer> ultimos) {}

    @Autowired DSLContext bd;
    String cliente;

    @BeforeEach
    void empresaECliente() {
        assertThat(pedir("PUT", "/empresa", admin, Map.of("endereco", "Av. 24 de Julho, 100", "cidade", "Maputo", "provincia", "Maputo", "regimeIva", "NORMAL")).estado()).isEqualTo(200);
        cliente = criarCliente();
    }

    String criarCliente() {
        var r = pedir("POST", "/clientes", admin, Map.of("nome", "Mercearia Central", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r.texto("id");
    }

    static Map<String, Object> linha(Object... mudancas) {
        return com(Map.of("descricao", "Cimento 50 kg", "quantidade", "10", "precoUnitario", "485.50", "taxaIva", "0.16"), mudancas);
    }

    static Map<String, Object> isenta() {
        return linha("descricao", "Livro escolar", "quantidade", "3", "precoUnitario", "250", "taxaIva", "0", "motivoIsencao", "Isento nos termos do Código do IVA");
    }

    Map<String, Object> fatura(Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "cliente", cliente, "dataEmissao", INICIO, "dataVencimento", INICIO.plusSeconds(30 * 86_400), "linhas", List.of(linha(), isenta())), mudancas);
    }

    R emitir(Map<String, Object> fatura) {
        return pedir("POST", "/faturas", admin, fatura);
    }

    R emitida(Map<String, Object> fatura) {
        var r = emitir(fatura);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r;
    }

    Gravado gravado() {
        return new Gravado(contar("fatura"), contar("fatura_linha"), contar("lancamento"), contar("partida"),
            bd.fetch("SELECT proximo_numero - 1 FROM serie_documento ORDER BY id").getValues(0, Integer.class));
    }

    int contar(String tabela) {
        return bd.fetchCount(org.jooq.impl.DSL.table(tabela));
    }

    static Instant em(String instante) {
        return Instant.parse(instante);
    }
}
