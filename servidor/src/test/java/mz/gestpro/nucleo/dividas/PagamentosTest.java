package mz.gestpro.nucleo.dividas;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.ContasBancarias;
import mz.gestpro.nucleo.Gaveta;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.Talao;
import mz.gestpro.nucleo.dividas.MeiosDePagamento.Meio;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.transaction.support.TransactionTemplate;

class PagamentosTest extends CenarioDeDividas {
    @Autowired Pagamentos pagamentos;
    @Autowired ContasNaBase contas;
    @Autowired SaldosDasContas saldos;
    @Autowired ContasBancarias contasBancarias;
    @Autowired Lancamentos lancamentos;
    @Autowired Series series;
    @Autowired Gaveta gaveta;
    @Autowired TransactionTemplate transaccao;
    String caixa, banco, carteira;

    @BeforeEach
    void deOndeSaiODinheiro() {
        caixa = abrirCaixa("1000.00");
        banco = contaBancaria("BANCO", "121");
        carteira = contaBancaria("CARTEIRA_MOVEL", "122");
    }

    private String esperado(String sessao) {
        return pedir("GET", "/caixa/sessoes/" + sessao, admin, null).texto("esperado");
    }

    /** Com as permissões dadas, no Posto dos caixas daqui. */
    private UtilizadorAutenticado quem(String... permissoes) {
        return new UtilizadorAutenticado(UUID.randomUUID(), "x", "X", Set.of(), Set.of(permissoes), UUID.fromString(postoDe(admin)), UtilizadorAutenticado.Origem.PALAVRA_PASSE, Optional.empty());
    }

    private Pagamentos.NovoPagamento novo(String valor, Meio meio) {
        return new Pagamentos.NovoPagamento(UUID.randomUUID(), d(valor), INICIO, meio, meio == Meio.DINHEIRO ? null : UUID.fromString(meio == Meio.MPESA || meio == Meio.EMOLA ? carteira : banco),
            meio == Meio.DINHEIRO ? UUID.fromString(caixa) : null, null, null);
    }

    @Test
    void pagaSePelosCincoMeiosAteNaoFaltarNada() {
        var conta = registada(conta("valor", "500.01"));
        var id = conta.texto("id");
        var r = pago(id, com(emDinheiro("100.5", caixa), "referencia", " Recibo 7 ", "observacoes", "Entregue em mão"));
        var p = r.corpo().get("pagamento");
        var numero = p.get("numero").asString();
        assertThat(numero).matches("PAG/2027/\\d{6}");
        assertThat(campos(new R(201, p), "valor", "meio", "sessaoCaixa", "contaBancaria", "referencia", "observacoes", "pagoEm")).containsExactly("100.50", "DINHEIRO", caixa, null, "Recibo 7", "Entregue em mão", INICIO.toString());
        assertThat(lancamento(p.get("lancamento").asString())).containsExactly("CX PAGAMENTO PagamentoFornecedor 2027-01-15 Pagamento " + numero + " — Táxi", "421 DEBITO 100.50", "111 CREDITO 100.50");
        assertThat(ler("SELECT concat_ws(' ', tipo, valor, descricao, documento_tipo) FROM movimento_caixa WHERE documento_id = ?::uuid", p.get("id").asString())).containsExactly("PAGAMENTO 100.50 Pagamento " + numero + " — Táxi PagamentoFornecedor");
        assertThat(esperado(caixa)).isEqualTo("899.50");
        assertThat(Base64.getDecoder().decode(r.texto("abrirGaveta"))).isEqualTo(Talao.soGaveta());
        assertThat(r.corpo().get("conta")).isEqualTo(consultar(id).corpo());
        assertThat(r.corpo().get("conta").get("pagamentos")).containsExactly(p);
        assertThat(p.get("porNome").asString()).isEqualTo("Ana");
        assertThat(campos(consultar(id), "pago", "emFalta", "situacao")).containsExactly("100.50", "399.51", "PARCIALMENTE_PAGA");

        for (var meio : List.of("TRANSFERENCIA 121", "CHEQUE 121", "MPESA 122", "EMOLA 122")) {
            var partes = meio.split(" ");
            var feito = pago(id, porBanco("50", partes[0], partes[1].equals("121") ? banco : carteira)).corpo();
            assertThat(feito.has("abrirGaveta")).isFalse();
            assertThat(lancamento(feito.get("pagamento").get("lancamento").asString())).element(0).asString().startsWith("BN PAGAMENTO PagamentoFornecedor");
            assertThat(lancamento(feito.get("pagamento").get("lancamento").asString()).subList(1, 3)).containsExactly("421 DEBITO 50.00", partes[1] + " CREDITO 50.00");
        }
        recusa(PAGAMENTO_EXCEDE_SALDO, () -> pagar(id, porBanco("199.52", "TRANSFERENCIA", banco)));
        pago(id, porBanco("199.50", "TRANSFERENCIA", banco));
        recusa(PAGAMENTO_EXCEDE_SALDO, () -> pagar(id, emDinheiro("0.02", caixa)));
        var fim = pago(id, emDinheiro("0.01", caixa)).corpo().get("conta");
        assertThat(campos(new R(200, fim), "valor", "pago", "emFalta", "situacao")).containsExactly("500.01", "500.01", "0.00", "PAGA");
        assertThat(fim.get("pagamentos").valueStream().map(x -> x.get("valor").asString()).toList()).containsExactlyInAnyOrder("100.50", "50.00", "50.00", "50.00", "50.00", "199.50", "0.01");
        recusa(CONTA_A_PAGAR_TERMINADA, () -> pagar(id, emDinheiro("0.01", caixa)));
        recusa(CONTA_COM_PAGAMENTOS, () -> cancelar(id, "Engano"));
        // O que a 421 deve a este fornecedor por esta conta é o que a conta diz que falta.
        assertThat(ler("SELECT sum(CASE p.lado WHEN 'CREDITO' THEN p.valor ELSE -p.valor END) FROM partida p WHERE conta = '421' AND lancamento IN (SELECT lancamento FROM conta_pagar WHERE id = ?::uuid UNION SELECT lancamento FROM pagamento_fornecedor WHERE conta = ?::uuid)", id, id))
            .containsExactly("0.00");
    }

    @Test
    void doisAoMesmoTempoNuncaPassamDoQueFalta() throws Exception {
        var id = registada(conta()).texto("id");
        var respostas = aoMesmoTempo(8, i -> pagar(id, i % 2 == 0 ? emDinheiro("100.01", caixa) : porBanco("100.01", "TRANSFERENCIA", banco)));
        assertThat(respostas.stream().filter(r -> r.estado() == 201)).hasSize(2);
        assertThat(respostas.stream().filter(r -> r.estado() != 201)).allSatisfy(r -> assertThat(r.codigo()).isEqualTo(PAGAMENTO_EXCEDE_SALDO));
        assertThat(consultar(id).texto("emFalta")).isEqualTo("99.98");
        assertThat(ler("SELECT max(sequencia) = count(*) AND min(sequencia) = 1 FROM pagamento_fornecedor WHERE numero LIKE 'PAG/2027/%'")).as("sem falhas na numeração").containsExactly("true");
    }

    @Test
    void pagarECancelarAoMesmoTempoSoUmVale() throws Exception {
        for (int vez = 0; vez < 8; vez++) {
            var id = registada(conta()).texto("id");
            var r = aoMesmoTempo(2, i -> i == 0 ? pagar(id, porBanco("300", "TRANSFERENCIA", banco)) : cancelar(id, "Engano"));
            if (r.get(0).estado() == 201) assertThat(r.get(1).codigo()).isEqualTo(CONTA_COM_PAGAMENTOS);
            else {
                assertThat(r.get(0).codigo()).isEqualTo(CONTA_A_PAGAR_TERMINADA);
                assertThat(r.get(1).estado()).isEqualTo(200);
            }
            assertThat(consultar(id).texto("situacao")).isEqualTo(r.get(0).estado() == 201 ? "PAGA" : "CANCELADA");
        }
    }

    @Test
    void repetirDevolveOMesmoEComOutrosDadosRecusa() throws Exception {
        var id = registada(conta()).texto("id");
        var pedido = com(emDinheiro("10", caixa), "referencia", "R1");
        var primeiro = pago(id, pedido).corpo();
        assertThat(pago(id, com(pedido, "valor", "10.00")).corpo()).as("com a gaveta, que o caixa ainda está aberto").isEqualTo(primeiro);
        for (var outro : List.<Map<String, Object>>of(com(pedido, "valor", "11"), com(pedido, "referencia", null), com(pedido, "observacoes", "x"), com(pedido, "pagoEm", INICIO.plusMillis(1)), com(porBanco("10", "CHEQUE", banco), "id", pedido.get("id"), "referencia", "R1")))
            recusa(OPERACAO_JA_REGISTADA, () -> pagar(id, outro));
        var outra = registada(conta()).texto("id");
        recusa(OPERACAO_JA_REGISTADA, () -> pagar(outra, pedido));
        var simultaneo = porBanco("20", "MPESA", carteira);
        assertThat(aoMesmoTempo(8, i -> pago(id, simultaneo).corpo().get("pagamento").get("numero").asString()).stream().distinct()).hasSize(1);
        assertThat(consultar(id).texto("pago")).isEqualTo("30.00");
        // O mesmo id em duas contas ao mesmo tempo: a tranca da conta não chega.
        var repartido = porBanco("1", "TRANSFERENCIA", banco);
        assertThat(aoMesmoTempo(6, i -> pagar(i % 2 == 0 ? id : outra, repartido)).stream().map(R::codigo).filter(c -> c != null)).hasSize(3).containsOnly(OPERACAO_JA_REGISTADA);
        // Depois de paga, repetir continua a devolver o pagamento, e já sem abrir a gaveta se o caixa fechou.
        pago(id, porBanco(consultar(id).texto("emFalta"), "TRANSFERENCIA", banco)); // o de 1 calhou a uma das duas
        feito(200, pedir("POST", "/caixa/sessoes/" + caixa + "/fecho", admin, Map.of("contado", "0")));
        var repetido = pago(id, pedido).corpo();
        assertThat(repetido.get("pagamento")).isEqualTo(primeiro.get("pagamento"));
        assertThat(repetido.has("abrirGaveta")).isFalse();
        assertThat(repetido.get("conta").get("situacao").asString()).as("a conta vem como está agora").isEqualTo("PAGA");
    }

    @Test
    void cadaRecusaTemOSeuCodigoENaoDeixaRasto() {
        var id = registada(conta()).texto("id");
        pago(id, porBanco("1", "TRANSFERENCIA", banco)); // a série já existe: vê-se se uma recusa lhe gasta um número
        recusa(NAO_ENCONTRADO, () -> pagar(UUID.randomUUID(), emDinheiro("1", caixa)));
        recusa(PAGAMENTO_ANTERIOR_A_EMISSAO, () -> pagar(id, com(emDinheiro("1", caixa), "pagoEm", "2027-01-14T21:59:59Z")));
        recusa(PEDIDO_INVALIDO, () -> pagar(id, com(emDinheiro("1", caixa), "pagoEm", "2027-01-15T22:00:00Z"))); // já é amanhã em Maputo
        recusa(SESSAO_CAIXA_FECHADA, () -> pagar(id, com(emDinheiro("1", caixa), "sessaoCaixa", null)));
        recusa(CONTA_BANCARIA_INVALIDA, () -> pagar(id, porBanco("1", "MPESA", banco)));
        recusa(CONTA_BANCARIA_INVALIDA, () -> pagar(id, porBanco("1", "EMOLA", banco)));
        recusa(CONTA_BANCARIA_INVALIDA, () -> pagar(id, porBanco("1", "CHEQUE", carteira)));
        recusa(CONTA_BANCARIA_INVALIDA, () -> pagar(id, porBanco("1", "TRANSFERENCIA", UUID.randomUUID().toString())));
        recusa(CONTA_BANCARIA_INVALIDA, () -> pagar(id, com(porBanco("1", "TRANSFERENCIA", banco), "contaBancaria", null)));
        for (var errado : List.<Map<String, Object>>of(com(emDinheiro("1", caixa), "contaBancaria", banco), com(porBanco("1", "MPESA", carteira), "sessaoCaixa", caixa), com(emDinheiro("1", caixa), "meio", "CARTAO"), com(emDinheiro("1", caixa), "pagoEm", "1999-01-01T00:00:00Z")))
            recusa(PEDIDO_INVALIDO, () -> pagar(id, errado));
        var caminho = "/contas-a-pagar/" + id + "/pagamentos";
        for (var campo : List.of("id", "valor", "pagoEm", "meio")) recusaOCampo("POST", caminho, com(emDinheiro("1", caixa), campo, null), campo);
        for (var errado : List.of("0", "-1", "1.001")) recusaOCampo("POST", caminho, emDinheiro(errado, caixa), "valor");
        recusaOCampo("POST", caminho, com(emDinheiro("1", caixa), "referencia", "x".repeat(201)), "referencia");
        recusaOCampo("POST", caminho, com(emDinheiro("1", caixa), "observacoes", "x".repeat(2001)), "observacoes");

        var pobre = abrirCaixa("0.99");
        recusa(SALDO_DE_CAIXA_INSUFICIENTE, () -> pagar(id, emDinheiro("1", pobre)));
        pago(id, emDinheiro("0.99", pobre));
        var outroPosto = entrarComo("ADMIN");
        recusa(TERMINAL_DE_OUTRO_POSTO, () -> pedir("POST", caminho, outroPosto, emDinheiro("1", caixa)));
        feito(200, pedir("POST", "/caixa/sessoes/" + pobre + "/fecho", admin, Map.of("contado", "0")));
        recusa(SESSAO_CAIXA_FECHADA, () -> pagar(id, emDinheiro("1", pobre)));
        feito(204, pedir("DELETE", "/contas-bancarias/" + banco + "/activacao", admin, null));
        recusa(CONTA_BANCARIA_INVALIDA, () -> pagar(id, porBanco("1", "TRANSFERENCIA", banco)));

        var cancelada = registada(conta()).texto("id");
        feito(200, cancelar(cancelada, "Engano"));
        recusa(CONTA_A_PAGAR_TERMINADA, () -> pagar(cancelada, emDinheiro("1", caixa)));
    }

    /** O que conta é o dia de Maputo, e não a hora: pagar de manhã a factura emitida à tarde não é pagar antes. */
    @Test
    void noDiaDaEmissaoPagaSeAQualquerHora() {
        var id = registada(conta()).texto("id"); // às 11 horas de dia 15
        pago(id, com(porBanco("1", "CHEQUE", banco), "pagoEm", "2027-01-14T22:00:00Z")); // à meia-noite em que o dia 15 começa
        recusa(PAGAMENTO_ANTERIOR_A_EMISSAO, () -> pagar(id, com(porBanco("1", "CHEQUE", banco), "pagoEm", "2027-01-14T21:59:59.999Z")));
    }

    /** O ano do número é o da data do pagamento, que pode vir depois de outros mais recentes. */
    @Test
    void umPagamentoDoAnoPassadoLevaUmNumeroDesseAno() {
        var id = registada(conta("emitidaEm", "2026-12-01T10:00:00Z")).texto("id");
        pago(id, porBanco("1", "CHEQUE", banco));
        assertThat(pago(id, com(porBanco("1", "CHEQUE", banco), "pagoEm", "2026-12-31T21:59:59Z")).corpo().get("pagamento").get("numero").asString()).startsWith("PAG/2026/");
        assertThat(pago(id, com(porBanco("1", "CHEQUE", banco), "pagoEm", "2026-12-31T22:00:00Z")).corpo().get("pagamento").get("numero").asString()).startsWith("PAG/2027/");
    }

    /** Os três papéis que pagam têm todos os meios: por isso se pergunta ao serviço. */
    @Test
    void semAPermissaoDoMeioNaoSePaga() {
        var id = UUID.fromString(registada(conta()).texto("id"));
        for (var meio : Meio.values()) {
            var certa = meio == Meio.DINHEIRO ? "caixa:operar" : "financas:banca:escrita";
            var outra = meio == Meio.DINHEIRO ? "financas:banca:escrita" : "caixa:operar";
            assertThatThrownBy(() -> pagamentos.pagar(id, novo("1.00", meio), quem(outra, "compras:pagamento:registar"))).hasMessage(MEIO_PAGAMENTO_SEM_PERMISSAO.name());
            pagamentos.pagar(id, novo("1.00", meio), quem(certa));
        }
        assertThat(consultar(id).texto("pago")).isEqualTo("5.00");
    }

    private Pagamentos com(DefaultListableBeanFactory pecas) {
        return new Pagamentos(bd, java.time.Clock.fixed(INICIO, java.time.ZoneOffset.UTC), contas, saldos, new MeiosDePagamento(pecas.getBeanProvider(Gaveta.class), contasBancarias), series, lancamentos);
    }

    /** O Caixa vende-se à parte: sem ele o dinheiro recusa-se, nunca se salta, e o resto funciona. */
    @Test
    void semCaixaInstaladoODinheiroRecusaSe() {
        var id = UUID.fromString(registada(conta()).texto("id"));
        var semCaixa = com(new DefaultListableBeanFactory());
        var quem = quem("caixa:operar", "financas:banca:escrita");
        assertThatThrownBy(() -> transaccao.executeWithoutResult(t -> semCaixa.pagar(id, novo("1.00", Meio.DINHEIRO), quem))).hasMessage(SESSAO_CAIXA_FECHADA.name());
        transaccao.executeWithoutResult(t -> semCaixa.pagar(id, novo("2.00", Meio.CHEQUE), quem));
        assertThat(consultar(id).texto("pago")).isEqualTo("2.00");
    }

    @Test
    void seAGavetaFalharODinheiroNaoSaiENadaFicaPago() {
        var id = UUID.fromString(registada(conta()).texto("id"));
        pago(id, emDinheiro("1", caixa));
        var avariada = (Gaveta) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Gaveta.class}, (p, metodo, valores) -> {
            try {
                var r = metodo.invoke(gaveta, valores);
                if (metodo.getName().equals("registar")) throw new IllegalStateException("A gaveta avariou");
                return r;
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
        var pecas = new DefaultListableBeanFactory();
        pecas.registerSingleton("gaveta", avariada);
        var antes = retrato();
        assertThatThrownBy(() -> transaccao.executeWithoutResult(t -> com(pecas).pagar(id, novo("2.00", Meio.DINHEIRO), quem("caixa:operar")))).hasMessage("A gaveta avariou");
        assertThat(retrato()).isEqualTo(antes);
        assertThat(esperado(caixa)).isEqualTo("999.00");
    }
}
