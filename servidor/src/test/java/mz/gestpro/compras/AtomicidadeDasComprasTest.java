package mz.gestpro.compras;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import mz.gestpro.contratos.CodigoErro;
import org.junit.jupiter.api.Test;

/** Uma avaria depois de cada escrita, da primeira à última: a base fica como estava, com o stock, a dívida, as séries e os diários. */
class AtomicidadeDasComprasTest extends CenarioDeRecepcoes {
    /** Como a do POS: avaria depois da 1.ª escrita, da 2.ª, … até o pedido passar. Devolve as tabelas, pela ordem em que se gravaram. */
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
    void umaAvariaEmQualquerPassoDaRecepcaoNaoDeixaNada() {
        String a = criarProduto(), b = criarProduto();
        var p = aCaminho(List.of(doProduto(a, "10", "10"), doProduto(b, "10", "10"), livre("1", "5", "taxaIva", "0")));
        recebido(p, recepcao(chegou(1, "1"), chegou(2, "1"))); // a série e o diário já existem: o que se perde é o avanço
        var r = recepcao(chegou(1, "2"), chegou(2, "2"), chegou(3, "1"));
        assertThat(avariarEmCadaPasso(() -> receber(p, r))).contains("saldo_stock", "movimento_stock", "recepcao_compra", "recepcao_compra_linha", "pedido_compra", "serie_documento", "lancamento", "partida", "conta_pagar", "conta_pagar_iva");
        assertThat(List.of(saldo(a), saldo(b))).containsOnly("3.0000");
        assertThat(lido(p).get("recepcoes")).hasSize(2);
    }

    @Test
    void umaAvariaEmQualquerPassoDaConversaoNaoDeixaNada() {
        var fornecedor = criarFornecedor();
        var r = requisicao();
        criado("/compras/requisicoes", r);
        mudar(r, "submissao", null);
        var c = enviada(List.of(fornecedor));
        feito(200, responder(c, fornecedor, resposta(preco(1, "10"), preco(2, "20"))));
        feito(200, adjudicar(c, fornecedor));
        encomendado(pedido(List.of(livre("1", "1"))));
        var conversao = Map.of("id", UUID.randomUUID(), "requisicao", id(r), "cotacao", id(c));
        assertThat(avariarEmCadaPasso(() -> pedir("POST", "/compras/pedidos/conversao", admin, conversao))).contains("requisicao_compra", "registo_auditoria", "serie_documento", "pedido_compra", "pedido_compra_linha");
        assertThat(estado(ler(r))).isEqualTo("CONVERTIDA");
    }
}
