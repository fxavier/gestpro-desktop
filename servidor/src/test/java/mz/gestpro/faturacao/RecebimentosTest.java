package mz.gestpro.faturacao;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import mz.gestpro.faturacao.Meios.Escolha;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestpro.nucleo.ContasBancarias;
import mz.gestpro.nucleo.DividaDeClientes;
import mz.gestpro.nucleo.Gaveta;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

class RecebimentosTest extends CenarioComDinheiro {
    @Autowired DividaDeClientes divida;
    @Autowired Recebimentos recebimentos;
    @Autowired ContasBancarias contasBancarias;

    R anular(String recebimento, Object... corpo) {
        return pedir("POST", "/recebimentos/" + recebimento + "/anulacao", admin, com(Map.of("motivo", "Engano no valor"), corpo));
    }

    @Test
    void parteADinheiroEORestoPeloBanco() {
        var fatura = faturaDe116();
        var numero = pedir("GET", "/faturas/" + fatura, admin, null).texto("numero");
        assertThat(divida.temPorPagar(UUID.fromString(cliente))).isTrue();
        var primeiro = recebido(fatura, recebimento("16.5", "observacoes", "Sinal")).corpo();
        assertThat(campos(primeiro, "valor", "meio", "sessaoCaixa", "contaBancaria", "observacoes", "anulado", "recebidoEm", "autor")).containsExactly("16.50", "DINHEIRO", caixa.toString(), null, "Sinal", "false", INICIO.toString(), autor.toString());
        assertThat(emAberto(fatura)).isEqualTo("99.50");
        assertThat(lancamento(primeiro.get("lancamento").asString())).containsExactly("CX PAGAMENTO Recebimento Recebimento da factura " + numero, "111 DEBITO 16.50", "411 CREDITO 16.50");
        assertThat(movimentosDeCaixa(caixa)).containsExactly("RECEBIMENTO 16.50 Recebimento da factura " + numero + " Recebimento");

        recusa(PAGAMENTO_EXCEDE_SALDO, () -> receber(fatura, porBanco("99.51", "TRANSFERENCIA", banco)));
        var segundo = recebido(fatura, porBanco("50", "CHEQUE", banco)).corpo();
        assertThat(lancamento(segundo.get("lancamento").asString())).containsExactly("BN PAGAMENTO Recebimento Recebimento da factura " + numero, "121 DEBITO 50.00", "411 CREDITO 50.00");
        var terceiro = recebido(fatura, porBanco("49.50", "MPESA", carteira)).corpo();
        assertThat(lancamento(terceiro.get("lancamento").asString()).subList(1, 3)).containsExactly("122 DEBITO 49.50", "411 CREDITO 49.50");
        assertThat(emAberto(fatura)).isEqualTo("0.00");
        assertThat(divida.temPorPagar(UUID.fromString(cliente))).isFalse();
        recusa(PAGAMENTO_EXCEDE_SALDO, () -> receber(fatura, recebimento("0.01")));
        assertThat(pedir("GET", "/faturas/" + fatura + "/recebimentos", admin, null).corpo().get("itens").valueStream().map(r -> r.get("valor").asString()).toList()).containsExactlyInAnyOrder("16.50", "50.00", "49.50");
    }

    @Test
    void doisAoMesmoTempoNuncaPassamDoEmAberto() throws Exception {
        var fatura = faturaDe116();
        var respostas = aoMesmoTempo(8, i -> receber(fatura, i % 2 == 0 ? recebimento("50") : porBanco("50", "TRANSFERENCIA", banco)));
        assertThat(respostas.stream().filter(r -> r.estado() == 201)).hasSize(2);
        assertThat(respostas.stream().filter(r -> r.estado() != 201)).allSatisfy(r -> assertThat(r.codigo()).isEqualTo(PAGAMENTO_EXCEDE_SALDO));
        assertThat(emAberto(fatura)).isEqualTo("16.00");
    }

    @Test
    void anularRepoeADividaComOLancamentoContrario() throws Exception {
        var fatura = faturaDe116();
        var r = recebido(fatura, recebimento("116"));
        relogio.agora = INICIO.plusSeconds(240);
        var outra = abrirCaixa("115.99");
        recusa(SALDO_DE_CAIXA_INSUFICIENTE, () -> anular(r.texto("id"), "sessaoCaixa", outra));
        voltarAoCaixa(caixa);
        recusa(SESSAO_CAIXA_FECHADA, () -> anular(r.texto("id")));
        recusa(PEDIDO_INVALIDO, () -> anular(r.texto("id"), "sessaoCaixa", caixa, "motivo", "abc"));
        var anulado = anular(r.texto("id"), "sessaoCaixa", caixa).corpo();
        assertThat(campos(anulado, "id", "anulado", "motivoAnulacao")).containsExactly(r.texto("id"), "true", "Engano no valor");
        assertThat(emAberto(fatura)).isEqualTo("116.00");
        var numero = pedir("GET", "/faturas/" + fatura, admin, null).texto("numero");
        assertThat(lancamento(lancamentosDe(r.texto("lancamento")).getFirst())).containsExactly("CX PAGAMENTO Lancamento ESTORNO: Recebimento da factura " + numero, "111 CREDITO 116.00", "411 DEBITO 116.00");
        assertThat(saldoDeCaixa(caixa)).isEqualByComparingTo("1000");
        assertThat(movimentosDeCaixa(caixa)).last().isEqualTo("DEVOLUCAO 116.00 Anulação do recebimento de " + numero + " Recebimento");
        assertThat(contar("registo_auditoria WHERE operacao = 'ANULAR' AND entidade_id = '" + r.texto("id") + "'")).isOne();
        recusa(RECEBIMENTO_JA_ANULADO, () -> anular(r.texto("id"), "sessaoCaixa", caixa));
        recusa(NAO_ENCONTRADO, () -> anular(UUID.randomUUID().toString(), "sessaoCaixa", caixa));

        var porBanco = recebido(fatura, porBanco("116", "TRANSFERENCIA", banco)).texto("id");
        recusa(PEDIDO_INVALIDO, () -> anular(porBanco, "sessaoCaixa", caixa));
        assertThat(aoMesmoTempo(4, i -> anular(porBanco).estado()).stream().filter(e -> e == 200)).as("quatro ao mesmo tempo, só uma vale").hasSize(1);
        assertThat(emAberto(fatura)).isEqualTo("116.00");
    }

    /** Senão, o mesmo dinheiro saía duas vezes do caixa. */
    @Test
    void umRecebimentoJaDevolvidoPorUmaNotaNaoSeAnula() {
        var fatura = faturaDe116();
        var parte = recebido(fatura, recebimento("16")).texto("id");
        var resto = recebido(fatura, porBanco("100", "TRANSFERENCIA", banco)).texto("id");
        var n = creditada(nota(fatura, "linhas", List.of(aCreditar(0, "0.5")))).texto("id");
        assertThat(liquidar(n, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anular(resto));
        assertThat(anular(parte, "sessaoCaixa", caixa).estado()).as("ainda ficam 100 recebidos para 58 devolvidos").isEqualTo(200);
        assertThat(emAberto(fatura)).isEqualTo("16.00");
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anular(resto));

        // Uma nota de débito não tem notas de crédito: o que se recebeu dela nunca se devolveu.
        var debito = debitada(debito("fatura", fatura)).texto("id");
        var juros = receberDebito(debito, recebimento("116")).texto("id");
        assertThat(anular(juros, "sessaoCaixa", caixa).estado()).isEqualTo(200);
    }

    /** Em aberto na factura, por pagar na conta e saldo da 411 deste cliente: os três têm de dizer o mesmo. */
    private void deve(String fatura, String valor) {
        assertThat(emAberto(fatura)).isEqualTo(valor);
        var conta = pedir("GET", "/clientes/" + cliente + "/conta-corrente", admin, null).corpo();
        assertThat(conta.get("emAberto").asString()).isEqualTo(valor);
        var saldo = conta.get("itens").valueStream().map(m -> d(m.get("debito").asString()).subtract(d(m.get("credito").asString()))).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(saldo).isEqualByComparingTo(valor);
        assertThat(bd.fetchSingle("SELECT coalesce(sum(CASE p.lado WHEN 'DEBITO' THEN p.valor ELSE -p.valor END), 0) FROM partida p WHERE p.conta = '411' AND p.lancamento IN ("
            + "SELECT lancamento FROM fatura WHERE cliente = '" + cliente + "' UNION SELECT lancamento FROM nota_credito WHERE cliente = '" + cliente + "'"
            + " UNION SELECT l.lancamento FROM nota_credito_liquidacao l JOIN nota_credito n ON n.id = l.nota WHERE n.cliente = '" + cliente + "'"
            + " UNION SELECT r.lancamento FROM recebimento r JOIN fatura f ON f.id = r.fatura WHERE f.cliente = '" + cliente + "'"
            + " UNION SELECT a.lancamento FROM recebimento_anulacao a JOIN recebimento r ON r.id = a.recebimento JOIN fatura f ON f.id = r.fatura WHERE f.cliente = '" + cliente + "')")
            .get(0, BigDecimal.class)).as("411").isEqualByComparingTo(valor);
    }

    private String creditadaEmMetade(String fatura) {
        return creditada(nota(fatura, "linhas", List.of(aCreditar(0, "0.5")))).texto("id");
    }

    /** 116 pagos por cheque e 58 devolvidos em dinheiro. O cheque volta: deve os 58 que ficaram na factura e os 58 que recebeu sem ter pago. */
    @Test
    void umChequeDevolvidoAnulaSeMesmoDepoisDeUmaNotaDevolvidaEmDinheiro() {
        var fatura = faturaDe116();
        var cheque = recebido(fatura, porBanco("116", "CHEQUE", banco)).texto("id");
        assertThat(liquidar(creditadaEmMetade(fatura), Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        deve(fatura, "0.00");
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anular(cheque));
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anular(cheque, "naoCobrado", false));
        recusa(PEDIDO_INVALIDO, () -> anular(cheque, "naoCobrado", true, "sessaoCaixa", caixa));
        var r = anular(cheque, "naoCobrado", true, "motivo", "Cheque sem cobertura");
        assertThat(campos(r.corpo(), "anulado", "naoCobrado", "motivoAnulacao")).containsExactly("true", "true", "Cheque sem cobertura");
        assertThat(pedir("GET", "/faturas/" + fatura + "/recebimentos", admin, null).corpo().get("itens").get(0)).isEqualTo(r.corpo());
        assertThat(bd.fetchSingle("SELECT depois::text FROM registo_auditoria WHERE operacao = 'ANULAR' AND entidade_id = '" + cheque + "'").get(0, String.class)).contains("\"naoCobrado\": true");
        deve(fatura, "116.00");
        assertThat(saldoDeCaixa(caixa)).as("do caixa só saiu a devolução").isEqualByComparingTo("942");
        recusa(RECEBIMENTO_JA_ANULADO, () -> anular(cheque, "naoCobrado", true));

        // Creditar o resto já não devolve nada: abate os outros 58 e ficam por cobrar os que saíram do caixa.
        assertThat(liquidar(creditada(nota(fatura, "linhas", List.of(aCreditar(0, "0.5")))).texto("id"), Map.of()).estado()).isEqualTo(200);
        deve(fatura, "58.00");
        recusa(PAGAMENTO_EXCEDE_SALDO, () -> receber(fatura, recebimento("58.01")));
        recebido(fatura, recebimento("58"));
        deve(fatura, "0.00");
        assertThat(saldoDeCaixa(caixa)).isEqualByComparingTo("1000");
    }

    /** 50 em dinheiro e 66 por transferência que falha, com 58 devolvidos: pagou 50, levou 58 e ficou com metade. */
    @Test
    void umaTransferenciaFalhadaNumaFacturaPagaEmParte() {
        var fatura = faturaDe116();
        var dinheiro = recebido(fatura, recebimento("50")).texto("id");
        var transferencia = recebido(fatura, porBanco("66", "TRANSFERENCIA", banco)).texto("id");
        assertThat(liquidar(creditadaEmMetade(fatura), Map.of("meio", "TRANSFERENCIA", "contaBancaria", banco)).estado()).isEqualTo(200);
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anular(transferencia));
        assertThat(anular(transferencia, "naoCobrado", true).estado()).isEqualTo(200);
        deve(fatura, "66.00");
        // O que entrou mesmo continua a não poder sair duas vezes.
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anular(dinheiro, "sessaoCaixa", caixa));
        recusa(PEDIDO_INVALIDO, () -> anular(dinheiro, "naoCobrado", true));
        recusa(PEDIDO_INVALIDO, () -> anular(dinheiro, "naoCobrado", true, "sessaoCaixa", caixa));
        recebido(fatura, recebimento("66"));
        deve(fatura, "0.00");
    }

    /** O cheque voltou, e alguém lança um recebimento na factura errada: anulá-lo só repõe o que já se tinha aceitado. */
    @Test
    void umEnganoDepoisDoNaoCobradoAnulaSe() {
        var fatura = faturaDe116();
        var cheque = recebido(fatura, porBanco("116", "CHEQUE", banco)).texto("id");
        assertThat(liquidar(creditadaEmMetade(fatura), Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(anular(cheque, "naoCobrado", true).estado()).isEqualTo(200);
        for (var valor : List.of("10", "58", "116")) {
            var engano = recebido(fatura, recebimento(valor)).texto("id");
            assertThat(anular(engano, "sessaoCaixa", caixa).estado()).as(valor).isEqualTo(200);
            deve(fatura, "116.00");
            assertThat(saldoDeCaixa(caixa)).isEqualByComparingTo("942");
        }
        var carteiraMovel = recebido(fatura, porBanco("58", "MPESA", carteira)).texto("id");
        assertThat(anular(carteiraMovel).estado()).isEqualTo(200);
        deve(fatura, "116.00");
    }

    /** Depois do cheque voltar pagou tudo em dinheiro e levou a outra metade: esse dinheiro já não sai outra vez. */
    @Test
    void outraDevolucaoDepoisDoNaoCobradoVoltaAFecharAPorta() {
        var fatura = faturaDe116();
        var cheque = recebido(fatura, porBanco("116", "CHEQUE", banco)).texto("id");
        assertThat(liquidar(creditadaEmMetade(fatura), Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(anular(cheque, "naoCobrado", true).estado()).isEqualTo(200);
        var metade = recebido(fatura, recebimento("58")).texto("id");
        recebido(fatura, recebimento("58"));
        assertThat(liquidar(creditadaEmMetade(fatura), Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anular(metade, "sessaoCaixa", caixa));
        deve(fatura, "0.00");
        assertThat(saldoDeCaixa(caixa)).isEqualByComparingTo("1000");
    }

    /** Uma nota abatida em parte (50 na dívida, 8 devolvidos), e outra ainda por liquidar. */
    @Test
    void umChequeDevolvidoComNotasAbatidasOuPorLiquidar() {
        var fatura = faturaDe116();
        var cheque = recebido(fatura, porBanco("66", "CHEQUE", banco)).texto("id");
        assertThat(liquidar(creditadaEmMetade(fatura), Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(saldoDeCaixa(caixa)).isEqualByComparingTo("992");
        recusa(RECEBIMENTO_JA_DEVOLVIDO, () -> anular(cheque));
        assertThat(anular(cheque, "naoCobrado", true).estado()).isEqualTo(200);
        deve(fatura, "66.00");

        cliente = criarCliente();
        var outra = faturaDe116();
        var segundo = recebido(outra, porBanco("116", "CHEQUE", banco)).texto("id");
        var porLiquidar = creditadaEmMetade(outra);
        assertThat(anular(segundo, "naoCobrado", true).estado()).isEqualTo(200);
        assertThat(emAberto(outra)).as("a nota ainda não se abateu").isEqualTo("116.00");
        recusa(PAGAMENTO_EXCEDE_SALDO, () -> receber(outra, recebimento("58.01")));
        assertThat(liquidar(porLiquidar, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).estado()).isEqualTo(200);
        assertThat(saldoDeCaixa(caixa)).as("já não há nada a devolver").isEqualByComparingTo("992");
        deve(outra, "58.00");
    }

    /** Numa nota de débito nada se devolve; o motivo guarda-se na mesma. As carteiras móveis e o dinheiro não voltam para trás assim. */
    @Test
    void naoCobradoNumaNotaDeDebitoESoNosMeiosQuePodemFalhar() {
        var debito = debitada(debito()).texto("id");
        var r = receberDebito(debito, porBanco("116", "CHEQUE", banco)).texto("id");
        assertThat(anular(r, "naoCobrado", true).texto("naoCobrado")).isEqualTo("true");
        assertThat(anular(receberDebito(debito, porBanco("116", "CHEQUE", banco)).texto("id")).corpo().has("naoCobrado")).isFalse();
        var mpesa = recebido(faturaDe116(), porBanco("1", "MPESA", carteira)).texto("id");
        recusa(PEDIDO_INVALIDO, () -> anular(mpesa, "naoCobrado", true));
    }

    @Test
    void repetirDevolveOMesmoEComOutrosDadosRecusa() throws Exception {
        var fatura = faturaDe116();
        var pedido = recebimento("10", "observacoes", "Sinal");
        var primeiro = recebido(fatura, pedido).corpo();
        assertThat(recebido(fatura, com(pedido, "valor", "10.00")).corpo()).isEqualTo(primeiro);
        for (var outro : List.<Map<String, Object>>of(com(pedido, "valor", "11"), com(pedido, "observacoes", null), com(pedido, "sessaoCaixa", abrirCaixa("0")), com(pedido, "recebidoEm", INICIO.plusMillis(1)),
            com(porBanco("10", "CHEQUE", banco), "id", pedido.get("id"))))
            recusa(OPERACAO_JA_REGISTADA, () -> receber(fatura, outro));
        voltarAoCaixa(caixa);
        var outra = faturaDe116();
        recusa(OPERACAO_JA_REGISTADA, () -> receber(outra, pedido));
        var simultaneo = recebimento("20");
        assertThat(aoMesmoTempo(8, i -> recebido(fatura, simultaneo).texto("lancamento"))).containsOnly(recebido(fatura, simultaneo).texto("lancamento"));
        assertThat(emAberto(fatura)).isEqualTo("86.00");
        // O mesmo id em duas faturas ao mesmo tempo: as trancas das faturas não chegam.
        var repartido = porBanco("1", "TRANSFERENCIA", banco);
        assertThat(aoMesmoTempo(6, i -> receber(i % 2 == 0 ? fatura : outra, repartido)).stream().map(R::codigo).filter(c -> c != null)).hasSize(3).containsOnly(OPERACAO_JA_REGISTADA);
    }

    @Test
    void cadaRecusaTemOSeuCodigoENaoDeixaRasto() {
        var fatura = faturaDe116();
        recusa(NAO_ENCONTRADO, () -> receber(UUID.randomUUID().toString(), recebimento("1")));
        assertThat(pedir("GET", "/faturas/" + UUID.randomUUID() + "/recebimentos", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        recusa(PAGAMENTO_ANTERIOR_A_EMISSAO, () -> receber(fatura, recebimento("1", "recebidoEm", em("2027-01-14T21:59:59Z"))));
        recusa(PEDIDO_INVALIDO, () -> receber(fatura, recebimento("1", "recebidoEm", em("2027-01-15T22:00:00Z")))); // já é amanhã em Maputo
        recusa(SESSAO_CAIXA_FECHADA, () -> receber(fatura, recebimento("1", "sessaoCaixa", null)));
        fecharCaixa(caixa);
        recusa(SESSAO_CAIXA_FECHADA, () -> receber(fatura, recebimento("1")));
        recusa(CONTA_BANCARIA_INVALIDA, () -> receber(fatura, porBanco("1", "MPESA", banco)));
        recusa(CONTA_BANCARIA_INVALIDA, () -> receber(fatura, porBanco("1", "CHEQUE", carteira)));
        recusa(CONTA_BANCARIA_INVALIDA, () -> receber(fatura, porBanco("1", "TRANSFERENCIA", UUID.randomUUID())));
        recusa(CONTA_BANCARIA_INVALIDA, () -> receber(fatura, com(porBanco("1", "TRANSFERENCIA", banco), "contaBancaria", null)));
        contas.activar(banco, false);
        recusa(CONTA_BANCARIA_INVALIDA, () -> receber(fatura, porBanco("1", "TRANSFERENCIA", banco)));
        for (var errado : List.<Map<String, Object>>of(recebimento("0"), recebimento("-1"), recebimento("1.001"), recebimento("1", "contaBancaria", carteira), com(porBanco("1", "MPESA", carteira), "sessaoCaixa", caixa),
            recebimento("1", "meio", "CARTAO"), recebimento("1", "meio", "CREDITO"), recebimento("1", "meio", null), recebimento("1", "id", null), recebimento("1", "recebidoEm", "1999-01-01T00:00:00Z")))
            recusa(PEDIDO_INVALIDO, () -> receber(fatura, errado));
        assertThat(emAberto(fatura)).isEqualTo("116.00");
    }

    /** Nenhum papel de origem tem a operação sem ter o meio: por isso se pergunta ao serviço. */
    @Test
    void semAPermissaoDoMeioNaoSeRecebeNemSeDevolve() {
        var fatura = UUID.fromString(faturaDe116());
        for (var meio : List.of(new Escolha(Meio.DINHEIRO, null, caixa), new Escolha(Meio.MPESA, carteira, null))) {
            var certa = meio.meio() == Meio.DINHEIRO ? "caixa:operar" : "financas:banca:escrita";
            var outra = meio.meio() == Meio.DINHEIRO ? "financas:banca:escrita" : "caixa:operar";
            var pedido = new Recebimentos.Pedido(UUID.randomUUID(), d("1.00"), INICIO, meio, null);
            assertThatThrownBy(() -> recebimentos.receberFatura(fatura, pedido, quem(autor, outra))).hasMessage(MEIO_PAGAMENTO_SEM_PERMISSAO.name());
            assertThat(recebimentos.receberFatura(fatura, pedido, quem(autor, certa)).recebimento().getValor()).isEqualByComparingTo("1");
            assertThatThrownBy(() -> recebimentos.anular(pedido.id(), "Engano no valor", meio.sessaoCaixa(), false, quem(autor, outra))).hasMessage(MEIO_PAGAMENTO_SEM_PERMISSAO.name());
        }
    }

    /** Em produção pode não haver Caixa: o dinheiro recusa-se, nunca se salta. */
    @Test
    void semCaixaInstaladoODinheiroERecusado() {
        var semGaveta = new Meios(new DefaultListableBeanFactory().getBeanProvider(Gaveta.class), contasBancarias);
        assertThatThrownBy(() -> semGaveta.exigirAberta(caixa, autor)).hasMessage(SESSAO_CAIXA_FECHADA.name());
        assertThatThrownBy(() -> semGaveta.exigirAbertaComSaldo(caixa, autor, d("1"))).hasMessage(SESSAO_CAIXA_FECHADA.name());
        assertThatThrownBy(() -> semGaveta.registar(caixa, Gaveta.Movimento.VENDA, d("1"), "x", "x", caixa, autor)).hasMessage(SESSAO_CAIXA_FECHADA.name());
    }

    @Test
    void umaFalhaNaGavetaDesfazORecebimento() {
        var fatura = faturaDe116();
        gaveta.avariar(true);
        recusa(ERRO_INTERNO, () -> receber(fatura, recebimento("1")));
    }

    @Test
    void liquidarAbatePrimeiroADividaEDevolveSoOQueSeRecebeuAMais() {
        var fatura = faturaDe116();
        recebido(fatura, recebimento("66"));
        var n = creditada(nota(fatura)).texto("id");
        recusa(PAGAMENTO_EXCEDE_SALDO, () -> receber(fatura, recebimento("0.01"))); // a nota por liquidar já cobre o que falta
        var semMeio = liquidar(n, Map.of());
        assertThat(semMeio.codigo()).isEqualTo(DEVOLUCAO_SEM_MEIO);
        assertThat(semMeio.corpo().get("detalhes").get("aDevolver").asString()).isEqualTo("66.00");
        recusa(DEVOLUCAO_SEM_MEIO, () -> liquidar(n, Map.of()));
        var pobre = abrirCaixa("65.99");
        recusa(SALDO_DE_CAIXA_INSUFICIENTE, () -> liquidar(n, Map.of("meio", "DINHEIRO", "sessaoCaixa", pobre)));
        voltarAoCaixa(caixa);
        recusa(PEDIDO_INVALIDO, () -> liquidar(n, Map.of("meio", "CARTAO")));
        var liquidada = liquidar(n, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)).corpo();
        assertThat(campos(liquidada, "estado")).containsExactly("LIQUIDADA");
        assertThat(liquidada.get("liquidacoes").valueStream().map(l -> String.join(" ", campos(l, "forma", "valor"))).toList()).containsExactly("COMPENSACAO 50.00", "DEVOLUCAO 66.00");
        assertThat(lancamento(lancamentosDe(n).getLast())).containsExactly("CX PAGAMENTO NotaCredito Devolução da nota de crédito " + liquidada.get("numero").asString(), "411 DEBITO 66.00", "111 CREDITO 66.00");
        assertThat(saldoDeCaixa(caixa)).isEqualByComparingTo("1000");
        assertThat(emAberto(fatura)).isEqualTo("0.00");
        recusa(NOTA_JA_TERMINADA, () -> liquidar(n, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)));
        recusa(NOTA_JA_TERMINADA, () -> pedir("POST", "/notas-credito/" + n + "/cancelamento", admin, Map.of("motivo", "Emitida por engano")));
        recusa(NAO_ENCONTRADO, () -> liquidar(UUID.randomUUID(), Map.of()));
    }

    @Test
    void deUmaFacturaPorPagarNaoSaiDinheiro() throws Exception {
        var fatura = emitida(fatura("linhas", List.of(linha("quantidade", "2", "precoUnitario", "100")))).texto("id");
        var n = creditada(nota(fatura)).texto("id");
        // Mesmo com um meio indicado, e quatro vezes ao mesmo tempo.
        var respostas = aoMesmoTempo(4, i -> liquidar(n, Map.of("meio", "DINHEIRO", "sessaoCaixa", caixa)));
        assertThat(respostas.stream().filter(r -> r.estado() == 200)).hasSize(1);
        assertThat(movimentosDeCaixa(caixa)).isEmpty();
        assertThat(lancamentosDe(n)).hasSize(1);
        assertThat(emAberto(fatura)).isEqualTo("116.00");
        recebido(fatura, recebimento("116"));
        var porBanco = creditada(nota(fatura)).texto("id");
        assertThat(liquidar(porBanco, Map.of("meio", "TRANSFERENCIA", "contaBancaria", banco)).estado()).isEqualTo(200);
        assertThat(lancamento(lancamentosDe(porBanco).getLast()).subList(1, 3)).containsExactly("411 DEBITO 116.00", "121 CREDITO 116.00");
    }

    @Test
    void receberEmNumerarioAbreAGavetaEnquantoOCaixaEstiverAberto() {
        var impulso = java.util.Base64.getEncoder().encodeToString(mz.gestpro.nucleo.Talao.soGaveta());
        var fatura = faturaDe116();
        var nota = debitada(debito()).texto("id");
        var daFatura = recebimento("10");
        var daNota = recebimento("116");
        for (int vez = 0; vez < 2; vez++) {
            assertThat(recebido(fatura, daFatura).texto("abrirGaveta")).isEqualTo(impulso);
            assertThat(receberDebito(nota, daNota).texto("abrirGaveta")).isEqualTo(impulso);
        }
        assertThat(recebido(fatura, porBanco("5", "MPESA", carteira)).corpo().has("abrirGaveta")).isFalse();
        assertThat(pedir("GET", "/faturas/" + fatura + "/recebimentos", admin, null).corpo().toString()).doesNotContain("abrirGaveta");
        var noutroPosto = entrar("admin", emparelhar());
        for (var repetido : List.of(pedir("POST", "/faturas/" + fatura + "/recebimentos", noutroPosto, daFatura), pedir("POST", "/notas-debito/" + nota + "/recebimentos", noutroPosto, daNota))) {
            assertThat(repetido.estado()).as("%s", repetido.corpo()).isEqualTo(201);
            assertThat(repetido.corpo().has("abrirGaveta")).as("repetido de outro Posto: a gaveta não é a dele").isFalse();
        }
        assertThat(recebido(fatura, daFatura).texto("abrirGaveta")).isEqualTo(impulso);
        fecharCaixa(caixa);
        assertThat(recebido(fatura, daFatura).corpo().has("abrirGaveta")).as("repetido depois do fecho").isFalse();
        assertThat(receberDebito(nota, daNota).corpo().has("abrirGaveta")).isFalse();
    }

    /** As duas recusam-se ao repetir, por isso a gaveta abre uma vez só. */
    @Test
    void anularOuLiquidarEmNumerarioAbreAGaveta() {
        var impulso = java.util.Base64.getEncoder().encodeToString(mz.gestpro.nucleo.Talao.soGaveta());
        var fatura = faturaDe116();
        var debito = debitada(debito()).texto("id");
        var recebimentos = List.of(recebido(fatura, recebimento("10")).texto("id"), receberDebito(debito, recebimento("116")).texto("id"));
        // Sai de um caixa aberto agora; aquele onde o dinheiro entrou já fechou.
        fecharCaixa(caixa);
        var outra = abrirCaixa("1000");
        for (var r : recebimentos) {
            var feita = anular(r, "sessaoCaixa", outra);
            assertThat(feita.estado()).as("%s", feita.corpo()).isEqualTo(200);
            assertThat(feita.texto("abrirGaveta")).isEqualTo(impulso);
            assertThat(anular(r, "sessaoCaixa", outra).corpo().has("abrirGaveta")).as("recusada, não abre").isFalse();
        }
        var movel = recebido(fatura, porBanco("5", "MPESA", carteira)).texto("id");
        var peloBanco = anular(movel);
        assertThat(peloBanco.estado()).isEqualTo(200);
        assertThat(peloBanco.corpo().has("abrirGaveta")).as("pelo banco").isFalse();

        var emNumerario = Map.<String, Object>of("meio", "DINHEIRO", "sessaoCaixa", outra);
        var soAbate = liquidar(creditada(nota(faturaDe116())).texto("id"), emNumerario);
        assertThat(soAbate.texto("estado")).isEqualTo("LIQUIDADA");
        assertThat(soAbate.corpo().has("abrirGaveta")).as("só abateu à dívida: não saiu dinheiro").isFalse();

        recebido(fatura, porBanco("116", "MPESA", carteira));
        var devolvida = creditada(nota(fatura, "linhas", List.of(aCreditar(0, "0.5")))).texto("id");
        assertThat(liquidar(devolvida, emNumerario).texto("abrirGaveta")).isEqualTo(impulso);
        assertThat(pedir("GET", "/notas-credito/" + devolvida, admin, null).corpo().has("abrirGaveta")).as("consultar não abre").isFalse();
        assertThat(liquidar(devolvida, emNumerario).corpo().has("abrirGaveta")).as("recusada, não abre").isFalse();
        var devolvidaPeloBanco = creditada(nota(fatura, "linhas", List.of(aCreditar(0, "0.5")))).texto("id");
        var feita = liquidar(devolvidaPeloBanco, Map.of("meio", "TRANSFERENCIA", "contaBancaria", banco));
        assertThat(feita.texto("estado")).isEqualTo("LIQUIDADA");
        assertThat(feita.corpo().has("abrirGaveta")).as("pelo banco").isFalse();
    }

    @Test
    void aNotaDeDebitoRecebeSeInteiraEUmaSoVez() {
        var n = debitada(debito()).corpo();
        var id = n.get("id").asString();
        assertThat(divida.temPorPagar(UUID.fromString(cliente))).isTrue();
        recusa(PAGAMENTO_EXCEDE_SALDO, () -> receberDebito(id, recebimento("116.01")));
        recusa(PEDIDO_INVALIDO, () -> receberDebito(id, recebimento("115.99")));
        recusa(PAGAMENTO_ANTERIOR_A_EMISSAO, () -> receberDebito(id, recebimento("116", "recebidoEm", INICIO.minus(Duration.ofDays(1)))));
        recusa(PEDIDO_INVALIDO, () -> receberDebito(id, recebimento("116", "recebidoEm", em("2027-01-15T22:00:00Z"))));
        recusa(NAO_ENCONTRADO, () -> receberDebito(UUID.randomUUID().toString(), recebimento("116")));
        var pedido = recebimento("116");
        var r = receberDebito(id, pedido);
        assertThat(r.estado()).isEqualTo(201);
        assertThat(receberDebito(id, pedido).corpo()).isEqualTo(r.corpo());
        assertThat(lancamento(r.texto("lancamento"))).containsExactly("CX PAGAMENTO Recebimento Recebimento da nota de débito " + n.get("numero").asString(), "111 DEBITO 116.00", "411 CREDITO 116.00");
        var lida = pedir("GET", "/notas-debito/" + id, admin, null).corpo();
        assertThat(lida.get("estado").asString()).isEqualTo("LIQUIDADA");
        var semGaveta = (tools.jackson.databind.node.ObjectNode) r.corpo().deepCopy();
        assertThat(semGaveta.remove("abrirGaveta")).as("só a resposta ao recebimento abre a gaveta").isNotNull();
        assertThat(lida.get("recebimento")).isEqualTo(semGaveta);
        recusa(NOTA_JA_TERMINADA, () -> receberDebito(id, recebimento("116")));
        recusa(NOTA_JA_TERMINADA, () -> pedir("POST", "/notas-debito/" + id + "/cancelamento", admin, Map.of("motivo", "Emitida por engano")));

        assertThat(anular(r.texto("id"), "sessaoCaixa", caixa).estado()).isEqualTo(200);
        assertThat(pedir("GET", "/notas-debito/" + id, admin, null).texto("estado")).isEqualTo("EMITIDA");
        assertThat(pedir("POST", "/notas-debito/" + id + "/cancelamento", admin, Map.of("motivo", "Emitida por engano")).texto("estado")).isEqualTo("CANCELADA");
        assertThat(lancamento(lancamentosDe(n.get("lancamento").asString()).getFirst())).containsExactly("VD VENDA Lancamento ESTORNO: Nota de débito " + n.get("numero").asString(), "411 CREDITO 116.00", "781 DEBITO 100.00", "44331 DEBITO 16.00");
        recusa(NOTA_JA_TERMINADA, () -> receberDebito(id, recebimento("116")));
        assertThat(divida.temPorPagar(UUID.fromString(cliente))).isFalse();
    }

    /** Só depois de não dever nada: facturas e notas de débito. */
    @Test
    void quemDeveNaoSeDesactiva() {
        var fatura = faturaDe116();
        recusa(CLIENTE_COM_DIVIDA, () -> pedir("DELETE", "/clientes/" + cliente + "/activacao", admin, null));
        recebido(fatura, recebimento("116"));
        var nota = debitada(debito()).texto("id");
        recusa(CLIENTE_COM_DIVIDA, () -> pedir("DELETE", "/clientes/" + cliente + "/activacao", admin, null));
        assertThat(pedir("GET", "/clientes/" + cliente, admin, null).corpo().get("activo").asBoolean()).isTrue();
        assertThat(receberDebito(nota, recebimento("116")).estado()).isEqualTo(201);
        assertThat(pedir("DELETE", "/clientes/" + cliente + "/activacao", admin, null).estado()).isEqualTo(204);
        assertThat(pedir("PUT", "/clientes/" + cliente + "/activacao", admin, null).estado()).isEqualTo(204);
    }

    private R receberDebito(String nota, Map<String, Object> recebimento) {
        return pedir("POST", "/notas-debito/" + nota + "/recebimentos", admin, recebimento);
    }

    /** Passar o limite não impede a fatura; a conta-corrente mostra os dois valores. */
    @Test
    void oLimiteDeCreditoSoAvisa() {
        var comLimite = pedir("POST", "/clientes", admin, Map.of("nome", "Bar Azul", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30, "limiteCredito", "100")).texto("id");
        emitida(fatura("cliente", comLimite, "linhas", List.of(linha("quantidade", "1", "precoUnitario", "100"))));
        var conta = pedir("GET", "/clientes/" + comLimite + "/conta-corrente", admin, null).corpo();
        assertThat(campos(conta, "creditoUtilizado", "limiteCredito")).containsExactly("116.00", "100.00");
    }

    @Test
    void oMeioVemPeloNome() {
        var fatura = faturaDe116();
        var dinheiro = Meio.DINHEIRO.ordinal();
        assertThat(Stream.of(dinheiro, "" + dinheiro, "", " ").map(m -> receber(fatura, recebimento("1", "meio", m)).codigo())).containsOnly(PEDIDO_INVALIDO);
        assertThat(emAberto(fatura)).isEqualTo("116.00");
    }
}
