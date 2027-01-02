package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.PEDIDO_INVALIDO;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=documentos-do-mes") // conta os documentos todos
class DocumentosDoMesTest extends CenarioComDinheiro {
    @Test
    void trazTodosOsDocumentosDoMesDeMaputoComAsBasesPorTaxa() {
        var fatura = emitida(fatura("dataEmissao", em("2026-12-31T22:00:00Z"))); // já é 2027 em Maputo
        var credito = creditada(nota(fatura.texto("id")));
        assertThat(pedir("POST", "/notas-credito/" + credito.texto("id") + "/cancelamento", admin, Map.of("motivo", "Emitida por engano")).estado()).isEqualTo(200);
        var cancelada = INICIO.toString();
        var debito = debitada(debito());
        relogio.agora = em("2027-01-31T22:00:00Z");
        admin = entrar("admin");
        emitida(fatura("dataEmissao", em("2027-01-31T22:00:00Z"), "dataVencimento", em("2027-03-31T22:00:00Z"))); // já é Fevereiro

        var mes = pedir("GET", "/faturacao/documentos-do-mes?mes=2027-01", admin, null).corpo();
        assertThat(mes.get("total").asInt()).isEqualTo(3);
        assertThat(mes.get("itens").valueStream().map(d -> d.has("canceladoEm") ? d.get("canceladoEm").asString() : "").filter(q -> !q.isEmpty()).toList()).containsExactly(cancelada);
        assertThat(mes.get("itens").valueStream().map(d -> String.join(" ", campos(d, "tipo", "numero", "subtotal", "ivaTotal", "total", "cancelado"))).toList()).containsExactlyInAnyOrder(
            "FATURA " + fatura.texto("numero") + " 5605.00 776.80 6381.80 false", "NOTA_CREDITO " + credito.texto("numero") + " 485.50 77.68 563.18 true", "NOTA_DEBITO " + debito.texto("numero") + " 100.00 16.00 116.00 false");
        var primeiro = mes.get("itens").get(0);
        assertThat(campos(primeiro, "id", "clienteNome", "hash", "refere", "dataEmissao")).containsExactly(fatura.texto("id"), "Mercearia Central", fatura.texto("hash"), null, "2026-12-31T22:00:00Z");
        assertThat(primeiro.get("bases").valueStream().map(b -> String.join(" ", campos(b, "taxaIva", "base", "iva"))).toList()).containsExactly("0.16 4855.00 776.80", "0 750.00 0.00");
        assertThat(mes.get("itens").valueStream().filter(d -> d.get("tipo").asString().equals("NOTA_CREDITO")).findFirst().orElseThrow().get("refere").asString()).isEqualTo(fatura.texto("numero"));
        assertThat(pedir("GET", "/faturacao/documentos-do-mes?mes=2027-02", admin, null).corpo().get("total").asInt()).isEqualTo(1);
        assertThat(pedir("GET", "/faturacao/documentos-do-mes?mes=2026-12", admin, null).corpo().get("itens")).isEmpty();
        assertThat(pedir("GET", "/faturacao/documentos-do-mes?mes=2027-01&pagina=1", admin, null).corpo().get("itens")).isEmpty();

        var csv = pedirBytes("/faturacao/documentos-do-mes/csv?mes=2027-01", admin);
        assertThat(csv.estado()).isEqualTo(200);
        assertThat(csv.tipo()).startsWith("text/csv");
        var linhas = new String(csv.corpo(), StandardCharsets.UTF_8).split("\r\n");
        assertThat(linhas).hasSize(4);
        assertThat(linhas[0]).isEqualTo("\uFEFFdata_emissao;tipo;numero;refere;contingencia;cliente_nome;cliente_nuit;base_16;iva_16;base_0;iva_0;subtotal;iva_total;total;efeito;cancelado;cancelado_em;hash;marca");
        assertThat(linhas[1]).startsWith("2027-01-01;\"FATURA\";\"" + fatura.texto("numero") + "\";;não;\"Mercearia Central\";")
            .endsWith(";4855,00;776,80;750,00;0,00;5605,00;776,80;6381,80;1;não;;\"" + fatura.texto("hash") + "\";"); // a marca vai vazia numa base normal
        assertThat(linhas).anySatisfy(l -> assertThat(l).contains("\"" + credito.texto("numero") + "\";\"" + fatura.texto("numero") + "\";não;").contains(";485,50;77,68;0,00;0,00;485,50;77,68;563,18;0;sim;2027-01-15;"));
        assertThat(linhas).anySatisfy(l -> assertThat(l).contains("\"" + debito.texto("numero") + "\"").contains(";116,00;1;não;;"));
        creditada(nota(emitida(fatura("dataEmissao", em("2027-01-31T22:00:00Z"), "dataVencimento", em("2027-03-31T22:00:00Z"))).texto("id"), "dataEmissao", em("2027-01-31T22:00:00Z")));
        assertThat(new String(pedirBytes("/faturacao/documentos-do-mes/csv?mes=2027-02", admin).corpo(), StandardCharsets.UTF_8)).contains(";563,18;-1;não;;");
        assertThat(new String(pedirBytes("/faturacao/documentos-do-mes/csv?mes=2026-12", admin).corpo(), StandardCharsets.UTF_8)).isEqualTo("\uFEFFdata_emissao;tipo;numero;refere;contingencia;cliente_nome;cliente_nuit;subtotal;iva_total;total;efeito;cancelado;cancelado_em;hash;marca\r\n");
        for (var mau : List.of("?mes=2027-13", "?mes=", "")) assertThat(pedirBytes("/faturacao/documentos-do-mes/csv" + mau, admin).codigo()).as(mau).isEqualTo(PEDIDO_INVALIDO);

        for (var mau : List.of("?mes=2027-13", "?mes=2027-1", "?mes=", "", "?mes=2027-01&pagina=-1")) assertThat(pedir("GET", "/faturacao/documentos-do-mes" + mau, admin, null).codigo()).as(mau).isEqualTo(PEDIDO_INVALIDO);
    }
}
