package mz.gestpro.vendaspos;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.Test;

/**
 * Uma avaria depois de cada escrita, da primeira à última: a base fica como estava, com as séries e os diários. Não se escolhem os
 * passos à mão, por isso um passo novo fica logo coberto.
 */
class AtomicidadeTest extends CenarioDoPos {
    /** Avaria depois da 1.ª escrita, da 2.ª, … até o pedido passar. Devolve as tabelas, pela ordem em que se gravaram. */
    private List<String> avariarEmCadaPasso(Supplier<R> pedido) {
        var passos = new ArrayList<String>();
        while (true) {
            var antes = retrato();
            var falta = new AtomicInteger(passos.size());
            gravacoes.depoisDeCada(tabela -> {
                if (tabela.equals("relogio") || tabela.equals("sessao") || falta.getAndDecrement() != 0) return;
                passos.add(tabela);
                throw new IllegalStateException("Avaria depois de gravar em " + tabela);
            });
            var quantos = passos.size();
            var r = pedido.get();
            gravacoes.parar();
            if (passos.size() == quantos) {
                feito(201, r);
                return passos;
            }
            assertThat(r.codigo()).as("%s", passos).isEqualTo(CodigoErro.ERRO_INTERNO);
            assertThat(retrato()).as("depois de %s", passos).isEqualTo(antes);
        }
    }

    @Test
    void umaAvariaEmQualquerPassoDaVendaNaoDeixaNada() {
        var b = balcao();
        var p = comStock("10");
        var outro = comStock("10");
        vendida(b, venda(b, p)); // as séries e os diários já existem: o que se perde é o avanço
        var pedido = com(venda(b, List.of(linha(p, "2"), linha(outro, "1")), por("DINHEIRO", "148"), por("CREDITO", "200")), "cliente", cliente());
        assertThat(avariarEmCadaPasso(() -> vender(b, pedido))).containsSubsequence("saldo_stock", "movimento_stock", "serie_documento", "serie_documento", "lancamento", "partida", "fatura",
            "fatura_linha", "movimento_caixa", "venda", "venda_linha", "venda_pagamento");
        assertThat(saldo(p)).isEqualTo("7.0000");
    }

    @Test
    void umaAvariaEmQualquerPassoDaAnulacaoOuDaDevolucaoNaoDeixaNada() {
        var b = balcao("GESTOR", "0");
        var p = comStock("10");
        var v = vendida(b, com(venda(b, List.of(linha(p, "4")), por("DINHEIRO", "364"), por("CREDITO", "100")), "cliente", cliente())).texto("id");
        var parcial = parte(0, "1", por("DINHEIRO", "16"));
        var total = devolucao(por("DINHEIRO", "300"), por("CARTAO", "48"));
        for (var pedido : List.<Map<String, Object>>of(parcial, total)) {
            var passos = avariarEmCadaPasso(() -> devolver(b.quem(), v, pedido));
            assertThat(passos).containsSubsequence("saldo_stock", "serie_documento", "lancamento", "partida", "nota_credito", "nota_credito_linha", "nota_credito_liquidacao", "movimento_caixa",
                "movimento_stock", "venda_devolucao");
            assertThat(passos.contains("registo_auditoria")).isEqualTo(pedido == total);
        }
        assertThat(saldo(p)).isEqualTo("10.0000");
        assertThat(esperado(b.caixa())).isEqualTo("48.00");
    }
}
