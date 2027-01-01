package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReferenceArray;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.EmissorDeTaxas;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * Tudo o que mexe em stock, dinheiro e documentos, ao mesmo tempo e pela ordem que calhar. As contas confere-as
 * {@link #asContasBatem}; aqui prova-se que ninguém se bloqueia, porque um impasse seria {@code ERRO_INTERNO}.
 */
@TestPropertySource(properties = "teste.contexto=pos-concorrencia") // importa taxas
class PosConcorrenciaTest extends CenarioDoPos {
    private static final int BALCOES = 4, FIOS = 19, VOLTAS = 14;
    /** O que é natural acontecer quando o caixa fecha ou outra pessoa chegou primeiro. */
    private static final Set<CodigoErro> NORMAIS = Set.of(SESSAO_POS_FECHADA, SESSAO_CAIXA_FECHADA, VENDA_JA_ANULADA, NC_EXCEDE_FATURA, PAGAMENTOS_NAO_BATEM_TOTAL, PAGAMENTO_EXCEDE_SALDO,
        TERMINAL_SEM_CAIXA);

    @Autowired EmissorDeTaxas emissorDeTaxas;
    private final Map<String, Integer> feitos = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<String> estranhos = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<String> vendas = new ConcurrentLinkedQueue<>(), aCredito = new ConcurrentLinkedQueue<>();

    private R contar(String oque, R r) {
        if (r.estado() < 300) feitos.merge(oque, 1, Integer::sum);
        else if (!NORMAIS.contains(r.codigo())) estranhos.add(oque + ": " + r.corpo());
        return r;
    }

    @Test
    void variosPostosAoMesmoTempoSemImpassesESemPerderNada() throws Exception {
        var a = comStock("10000");
        var b = comStock("10000");
        var c = comStock("10000");
        var destino = criarArmazem();
        var cliente = cliente();
        var banco = feito(201, pedir("POST", "/contas-bancarias", admin, Map.of("nome", "Banco " + unico(), "tipo", "BANCO", "conta", "121"))).texto("id");
        var balcoes = new AtomicReferenceArray<Balcao>(BALCOES);
        for (int i = 0; i < BALCOES; i++) balcoes.set(i, balcao("GESTOR", "100000"));

        aoMesmoTempo(FIOS, fio -> {
            for (int volta = 0; volta < VOLTAS; volta++) {
                var balcao = balcoes.get(fio % BALCOES);
                switch (fio) {
                    case 8 -> anular(balcao, volta);
                    case 9 -> contar("transferência", pedir("POST", "/stock/transferencias", admin,
                        Map.of("id", UUID.randomUUID(), "produto", volta % 2 == 0 ? c : a, "origem", armazem, "destino", destino, "quantidade", "1", "motivo", "Repor a outra loja")));
                    case 10 -> contagem(volta % 2 == 0 ? List.of(c, b, a) : List.of(b, a, c));
                    case 11 -> receber(balcoes.get(0)); // disputa o caixa das anulações
                    case 12 -> contar("reforço", pedir("POST", "/caixa/sessoes/" + balcao.caixa() + "/reforcos", balcao.quem(), Map.of("id", UUID.randomUUID(), "valor", "5", "motivo", "Trocos")));
                    case 13 -> reabrir(balcoes, volta % BALCOES);
                    case 14 -> facturar(balcao, List.of(b, c, a), cliente, volta % 3);
                    // No balcão onde se anula: o papel e a anulação querem os dois o mesmo caixa e o diário VD.
                    case 15, 16 -> contingencia(balcoes.get(0), List.of(c, a, b), volta % 2 == 0 ? cliente : Clientes.CONSUMIDOR_FINAL.toString(), banco);
                    case 18 -> debitarEAnular(balcoes.get(0), cliente, banco, volta);
                    case 17 -> contar("taxas", pedir("PUT", "/taxas", admin, Map.of("ficheiro", emissorDeTaxas.pacote(volta + 1, EmissorDeTaxas.tabela(null)))));
                    default -> vender(balcao, fio % 2 == 0 ? List.of(a, b, c) : List.of(c, b, a), volta % 3 == 0 ? cliente : null);
                }
            }
            return null;
        });

        assertThat(estranhos).isEmpty();
        assertThat(feitos.keySet()).containsExactlyInAnyOrder("venda", "anulação", "devolução", "transferência", "contagem", "reconciliação", "recebimento", "reforço", "fecho", "abertura",
            "factura", "nota", "liquidação", "contingência", "taxas", "nota de débito", "cancelamento", "recebimento anulado");
        assertThat(feitos.get("venda")).as("%s", feitos).isGreaterThan(40);
        assertThat(bd.fetch("SELECT numero FROM sessao_pos p JOIN sessao_caixa c ON c.id = p.sessao_caixa WHERE p.fechada_em IS NULL AND c.estado <> 'ABERTA'")).isEmpty();
        semBuracos("fatura"); // e as de contingência, que não têm série
        semBuracos("nota_credito");
        semBuracos("nota_debito");
    }

    private void vender(Balcao b, List<String> produtos, String cliente) {
        var linhas = produtos.stream().map(p -> linha(p, "1")).toList();
        var pedido = cliente == null ? venda(b, linhas, por("DINHEIRO", "348")) : com(venda(b, linhas, por("DINHEIRO", "100"), por("CREDITO", "248")), "cliente", cliente);
        if (contar("venda", vender(b, pedido)).estado() == 201) (cliente == null ? vendas : aCredito).add(pedido.get("id").toString());
    }

    private void anular(Balcao b, int volta) {
        var v = proxima(vendas);
        if (v == null) return;
        if (volta % 2 == 0) contar("devolução", devolver(b.quem(), v, parte(volta % 3, "0.5", por("DINHEIRO", "58"))));
        contar("anulação", devolver(b.quem(), v, devolucao(por("DINHEIRO", volta % 2 == 0 ? "290" : "348"))));
    }

    private void receber(Balcao b) {
        var f = proxima(aCredito);
        if (f != null) contar("recebimento", pedir("POST", "/faturas/" + f + "/recebimentos", b.quem(), recebimento("48", "DINHEIRO", "sessaoCaixa", b.caixa())));
    }

    /** Uma factura a crédito fora do POS, paga em dinheiro e depois corrigida, com o dinheiro de volta. */
    private void facturar(Balcao b, List<String> produtos, String cliente, int ordem) {
        var id = UUID.randomUUID();
        var linhas = daFatura(produtos);
        if (contar("factura", pedir("POST", "/faturas", b.quem(), Map.of("id", id, "cliente", cliente, "dataEmissao", INICIO, "dataVencimento", INICIO, "linhas", linhas))).estado() != 201) return;
        contar("recebimento", pedir("POST", "/faturas/" + id + "/recebimentos", b.quem(), recebimento("348", "DINHEIRO", "sessaoCaixa", b.caixa())));
        var nota = contar("nota", pedir("POST", "/notas-credito", b.quem(),
            Map.of("id", UUID.randomUUID(), "fatura", id, "motivo", MOTIVO, "dataEmissao", INICIO, "linhas", List.of(Map.of("ordem", ordem, "quantidade", "1")))));
        if (nota.estado() == 201) contar("liquidação", pedir("POST", "/notas-credito/" + nota.texto("id") + "/liquidacao", b.quem(), Map.of("meio", "DINHEIRO", "sessaoCaixa", b.caixa())));
    }

    /** Uma nota de débito paga em dinheiro ou por um cheque que volta; anula-se o recebimento e cancela-se a nota. */
    private void debitarEAnular(Balcao b, String cliente, String banco, int volta) {
        var nota = contar("nota de débito", pedir("POST", "/notas-debito", b.quem(),
            Map.of("id", UUID.randomUUID(), "cliente", cliente, "natureza", "JUROS_MORA", "motivo", MOTIVO, "dataEmissao", INICIO,
                "linhas", List.of(Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0.16")))));
        if (nota.estado() != 201) return;
        var caminho = "/notas-debito/" + nota.texto("id");
        var emDinheiro = volta % 2 == 0;
        var r = contar("recebimento", pedir("POST", caminho + "/recebimentos", b.quem(), emDinheiro ? recebimento("116", "DINHEIRO", "sessaoCaixa", b.caixa()) : recebimento("116", "CHEQUE", "contaBancaria", banco)));
        if (r.estado() != 201) return;
        var anulado = contar("recebimento anulado", pedir("POST", "/recebimentos/" + r.texto("id") + "/anulacao", b.quem(),
            emDinheiro ? Map.of("motivo", MOTIVO, "sessaoCaixa", b.caixa()) : Map.of("motivo", MOTIVO, "naoCobrado", true)));
        if (anulado.estado() == 200) contar("cancelamento", pedir("POST", caminho + "/cancelamento", b.quem(), Map.of("motivo", MOTIVO)));
    }

    /** Duas vezes o mesmo papel, pago em dinheiro e por transferência. Com cliente fica uma parte por pagar. */
    private void contingencia(Balcao b, List<String> produtos, String cliente, String banco) {
        var doCliente = !cliente.equals(Clientes.CONSUMIDOR_FINAL.toString());
        var papel = Map.of("id", UUID.randomUUID(), "numero", "P/" + unico(), "cliente", cliente, "dataEmissao", "2027-01-10", "dataVencimento", "2027-01-10", "total", "348", "linhas", daFatura(produtos),
            "recebimentos", List.of(recebimento("48", "TRANSFERENCIA", "contaBancaria", banco), recebimento(doCliente ? "100" : "300", "DINHEIRO", "sessaoCaixa", b.caixa())));
        for (int i = 0; i < 2; i++) contar("contingência", pedir("POST", "/faturas/contingencia", b.quem(), papel));
    }

    private static Map<String, Object> recebimento(String valor, String meio, String onde, String qual) {
        return Map.of("id", UUID.randomUUID(), "valor", valor, "meio", meio, onde, qual, "recebidoEm", INICIO);
    }

    private static List<Map<String, String>> daFatura(List<String> produtos) {
        return produtos.stream().map(p -> Map.of("produto", p, "descricao", "Arroz 5 kg", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16")).toList();
    }

    private void contagem(List<String> produtos) {
        var aberta = contar("contagem", pedir("POST", "/contagens", admin, Map.of("armazem", armazem, "cega", false)));
        if (aberta.estado() != 201) return;
        var caminho = "/contagens/" + aberta.texto("id");
        for (var p : produtos) contar("contagem", pedir("PUT", caminho + "/itens/" + p, admin, Map.of("id", UUID.randomUUID(), "quantidade", "9990")));
        contar("reconciliação", pedir("POST", caminho + "/reconciliacao", admin, null));
        contar("reconciliação", pedir("POST", caminho + "/conclusao", admin, null));
    }

    /** Fecha o caixa com as vendas a decorrer nele e abre outro no mesmo Terminal. */
    private void reabrir(AtomicReferenceArray<Balcao> balcoes, int qual) {
        var b = balcoes.get(qual);
        contar("fecho", fecharCaixa(b, "1"));
        var caixa = contar("abertura", pedir("POST", "/caixa/sessoes", b.quem(), Map.of("id", UUID.randomUUID(), "terminal", b.terminal(), "fundoInicial", "100000"))).texto("id");
        balcoes.set(qual, new Balcao(b.quem(), b.terminal(), caixa, contar("abertura", abrirSessao(b.quem(), b.terminal())).texto("id")));
    }

    /** Dá um pouco de tempo às primeiras vendas. */
    private static String proxima(ConcurrentLinkedQueue<String> fila) {
        for (int i = 0; i < 100; i++) {
            var v = fila.poll();
            if (v != null) return v;
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        return null;
    }

    private void semBuracos(String tabela) {
        assertThat(bd.fetch("SELECT serie FROM " + tabela + " GROUP BY serie HAVING max(sequencia) <> count(*)")).as(tabela).isEmpty();
        assertThat(bd.fetch("SELECT s.id FROM serie_documento s JOIN " + tabela + " d ON d.serie = s.id GROUP BY s.id, s.proximo_numero HAVING s.proximo_numero - 1 <> count(*)")).as(tabela).isEmpty();
    }

    /** Dois anulam a mesma venda, um terceiro devolve parte: o dinheiro e o stock só voltam uma vez. */
    @Test
    void deVariasAnulacoesDaMesmaVendaPassaUma() throws Exception {
        var b = balcao("GESTOR", "1000");
        var p = comStock("5");
        for (int volta = 0; volta < 4; volta++) {
            var v = vendida(b, venda(b, p)).texto("id");
            var r = aoMesmoTempo(6, i -> devolver(b.quem(), v, devolucao(por("DINHEIRO", "116"))));
            assertThat(r.stream().map(R::codigo).filter(Objects::nonNull)).hasSize(5).containsOnly(VENDA_JA_ANULADA);
            assertThat(saldo(p)).isEqualTo("5.0000");
            assertThat(esperado(b.caixa())).isEqualTo("1000.00");
        }
    }

    /** Várias vendas do último: só se vende o que há. */
    @Test
    void variosPostosNaoVendemMaisDoQueHa() throws Exception {
        var balcoes = List.of(balcao(), balcao(), balcao());
        var p = comStock("5");
        var r = aoMesmoTempo(9, i -> vender(balcoes.get(i % 3), venda(balcoes.get(i % 3), p)));
        assertThat(r.stream().map(R::codigo).filter(Objects::nonNull)).hasSize(4).containsOnly(STOCK_INSUFICIENTE);
        assertThat(saldo(p)).isEqualTo("0.0000");
    }
}
