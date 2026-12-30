package mz.gestpro.inventario;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Limite de armazéns, módulo desligado, sem direito e Leitura. Um só teste gasta a Instalação toda, por ordem. */
@TestPropertySource(properties = "teste.contexto=inventario-e-licenca")
class InventarioELicencaTest extends CenarioDeInventario {
    private static final Duration UM_ANO = Duration.ofDays(200);
    /** Mesmo a simular. */
    private static final Map<String, Object> FICHEIRO = Map.of("nomeFicheiro", "a.csv", "conteudo", "bm9tZQ==", "simular", true);

    @Override
    protected boolean comLicenca() {
        return false; // cada passo importa a sua
    }

    private void licenciar(int revisao, List<String> modulos, Integer armazens) {
        var ficheiro = emissor.licenca(instalacao, revisao, INICIO, INICIO.plus(UM_ANO), c -> {
            c.put("modulos", modulos);
            c.put("limites", com(Map.of("utilizadores", 5, "postos", 3), "armazens", armazens));
        });
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
    }

    private String estadoDoInventario() {
        return pedir("GET", "/modulos", admin, null).corpo().valueStream().filter(m -> m.get("codigo").asString().equals("INVENTARIO")).findFirst().orElseThrow().get("estado").asString();
    }

    private boolean excedida() {
        return pedir("GET", "/licenca", admin, null).corpo().get("excedida").asBoolean();
    }

    private CodigoErro activar(String id) {
        return pedir("PUT", "/armazens/" + id + "/activacao", admin, null).codigo();
    }

    @Test
    void daLicencaDependeQuantosArmazensHaEOQueSePodeFazer() throws Exception {
        assertThat(estadoDoInventario()).as("nunca usado").isEqualTo("INDISPONIVEL");
        assertThat(pedir("GET", "/armazens", admin, null).codigo()).isEqualTo(MODULO_INDISPONIVEL);

        // O limite, também com pedidos simultâneos.
        licenciar(1, List.of("INVENTARIO"), 3);
        armazem = criarArmazem();
        var outro = criarArmazem();
        assertThat(pedir("DELETE", "/armazens/" + outro + "/activacao", admin, null).estado()).isEqualTo(204);
        var pedidos = aoMesmoTempo(8, i -> pedir("POST", "/armazens", admin, Map.of("codigo", "S" + i, "nome", "x")));
        assertThat(pedidos).filteredOn(r -> r.estado() == 201).as("só cabiam dois").hasSize(2);
        assertThat(pedidos).filteredOn(r -> r.estado() != 201).extracting(R::codigo).containsOnly(LIMITE_DE_ARMAZENS);
        assertThat(activar(outro)).isEqualTo(LIMITE_DE_ARMAZENS);
        assertThat(excedida()).isFalse();

        // Excedida: não se tira nada a ninguém, mas também não se acrescenta.
        licenciar(2, List.of("INVENTARIO"), 2);
        assertThat(excedida()).isTrue();
        assertThat(activar(armazem)).as("já estava activo").isNull();
        assertThat(pedir("POST", "/armazens", admin, Map.of("codigo", "T1", "nome", "x")).codigo()).isEqualTo(LIMITE_DE_ARMAZENS);
        assertThat(pedir("DELETE", "/armazens/" + pedidos.stream().filter(r -> r.estado() == 201).findFirst().orElseThrow().texto("id") + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(excedida()).isFalse();
        assertThat(activar(outro)).isEqualTo(LIMITE_DE_ARMAZENS);
        licenciar(3, List.of("INVENTARIO"), null);
        assertThat(activar(outro)).as("sem limite").isNull();

        // Uma contagem aberta e outra por concluir.
        var produto = comStock("5");
        var aberta = abrirEContar(armazem, produto);
        var reconciliada = abrirEContar(outro, produto);
        assertThat(pedir("POST", "/contagens/" + reconciliada + "/reconciliacao", admin, null).estado()).isEqualTo(200);

        assertThat(pedir("DELETE", "/modulos/INVENTARIO/ligacao", admin, null).estado()).isEqualTo(204);
        for (var caminho : List.of("/armazens", "/stock/saldos", "/contagens")) assertThat(pedir("GET", caminho, admin, null).codigo()).as(caminho).isEqualTo(MODULO_DESLIGADO);
        assertThat(pedir("POST", "/stock/entradas", admin, entrada(produto, "1")).codigo()).isEqualTo(MODULO_DESLIGADO);
        assertThat(pedir("POST", "/stock/importacao", admin, FICHEIRO).codigo()).isEqualTo(MODULO_DESLIGADO);
        assertThat(pedir("PUT", "/modulos/INVENTARIO/ligacao", admin, null).estado()).isEqualTo(204);

        // Perdeu o direito, mas já foi usado: lê-se e termina-se, não se move.
        licenciar(4, List.of("FATURACAO"), null);
        assertThat(estadoDoInventario()).isEqualTo("LEITURA");
        soSeLeETermina(produto, aberta, MODULO_EM_LEITURA);
        licenciar(5, List.of("INVENTARIO"), 1);
        relogio.agora = INICIO.plus(Duration.ofDays(300));
        admin = entrar("admin");
        soSeLeETermina(produto, aberta, INSTALACAO_EM_LEITURA);
        assertThat(excedida()).as("em Leitura o limite não se aplica").isFalse();
        assertThat(pedir("POST", "/contagens/" + reconciliada + "/conclusao", admin, null).texto("estado")).isEqualTo("CONCLUIDA");
        assertThat(pedir("POST", "/contagens/" + aberta + "/cancelamento", admin, Map.of("motivo", "Acabou a Licença")).texto("estado")).isEqualTo("CANCELADA");
    }

    private String abrirEContar(String armazem, String produto) {
        var id = criado("/contagens", Map.of("armazem", armazem, "cega", false)).texto("id");
        assertThat(pedir("PUT", "/contagens/" + id + "/itens/" + produto, admin, Map.of("id", UUID.randomUUID(), "quantidade", "5")).estado()).isEqualTo(200);
        return id;
    }

    private void soSeLeETermina(String produto, String aberta, CodigoErro recusa) {
        for (var caminho : List.of("/armazens", "/stock/saldos", "/stock/alertas", "/stock/movimentos", "/contagens", "/contagens/" + aberta))
            assertThat(pedir("GET", caminho, admin, null).estado()).as(caminho).isEqualTo(200);
        assertThat(Stream.of(
            pedir("POST", "/armazens", admin, Map.of("codigo", "x", "nome", "x")),
            pedir("DELETE", "/armazens/" + armazem + "/activacao", admin, null),
            pedir("POST", "/stock/entradas", admin, entrada(produto, "1")),
            pedir("POST", "/stock/importacao", admin, FICHEIRO),
            pedir("POST", "/stock/saidas", admin, saida(produto, "1")),
            pedir("POST", "/stock/transferencias", admin, transferencia(produto, armazem, "1")),
            pedir("POST", "/contagens", admin, Map.of("armazem", armazem, "cega", false)),
            pedir("PUT", "/contagens/" + aberta + "/itens/" + produto, admin, Map.of("id", UUID.randomUUID(), "quantidade", "1")),
            pedir("POST", "/contagens/" + aberta + "/reconciliacao", admin, null)).map(R::codigo)).containsOnly(recusa);
    }
}
