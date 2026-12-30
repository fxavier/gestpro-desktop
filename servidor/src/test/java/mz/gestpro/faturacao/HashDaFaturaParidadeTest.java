package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** As contas, a serialização e a cadeia dão o que o gespro gravou, sem base de dados pelo meio. */
class HashDaFaturaParidadeTest {
    @Test
    void contasSerializacaoEHashIguaisAosDoGespro() {
        var anteriores = new HashMap<String, String>();
        int comparadas = 0;
        for (var p : JsonMapper.shared().readTree(getClass().getResourceAsStream("/paridade/fatura-4362766.json")).get("passos")) {
            if (p.has("recusa")) continue;
            var nome = p.get("nome").asString();
            var linhas = new ArrayList<LinhaDeFatura>();
            for (var l : p.get("linhas")) {
                var linha = LinhaDeFatura.calcular(null, l.get("descricao").asString(), decimal(l, "quantidade"), decimal(l, "precoUnitario"), decimal(l, "desconto"),
                    decimal(l, "taxaIva"), l.get("motivoIsencao").isNull() ? null : l.get("motivoIsencao").asString());
                assertThat(List.of(linha.subtotal(), linha.iva(), linha.total())).as("%s: %s", nome, linha.descricao())
                    .containsExactly(decimal(l, "subtotal"), decimal(l, "ivaItem"), decimal(l, "total"));
                linhas.add(linha);
            }
            var subtotal = Documento.somar(linhas, LinhaDeFatura::subtotal);
            var iva = Documento.somar(linhas, LinhaDeFatura::iva);
            assertThat(List.of(subtotal, iva)).as(nome).containsExactly(decimal(p, "subtotal"), decimal(p, "ivaTotal"));

            var numero = p.get("numero").asString();
            var serializacao = HashDaFatura.serializar("FATURA", numero, Instant.parse(p.get("dataEmissao").asString()), p.get("nuitEmitente").asString(), p.get("nuitCliente").asString(),
                subtotal, iva, subtotal.add(iva), linhas);
            assertThat(serializacao).as(nome).isEqualTo(p.get("serializacao").asString());
            var serie = numero.substring(0, 8);
            var hash = HashDaFatura.calcular(serializacao, anteriores.getOrDefault(serie, ""));
            assertThat(hash).as(nome).isEqualTo(p.get("hash").asString());
            anteriores.put(serie, hash);
            comparadas++;
        }
        assertThat(comparadas).isEqualTo(13);
    }

    private static BigDecimal decimal(JsonNode n, String campo) {
        return new BigDecimal(n.get(campo).asString());
    }
}
