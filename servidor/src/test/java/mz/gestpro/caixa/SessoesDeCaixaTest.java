package mz.gestpro.caixa;

import static mz.gestpro.contratos.CodigoErro.*;
import static mz.gestpro.nucleo.Gaveta.Movimento.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.Recusa;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.IllegalTransactionStateException;

class SessoesDeCaixaTest extends CenarioDeCaixa {
    @Test
    void abreComNumeroDaSerieEOFundoContaUmaVez() {
        var operador = entrarComo("OPERADOR");
        var pedido = abertura(terminal(), "1000");
        var c = feito(201, abrir(operador, pedido));
        assertThat(c.texto("numero")).matches("CXS/2027/[0-9]{6}");
        assertThat(c.texto("estado")).isEqualTo("ABERTA");
        assertThat(c.texto("responsavel")).isEqualTo(idDe(operador));
        assertThat(c.texto("fundoInicial")).isEqualTo("1000.00");
        assertThat(contas(c)).containsExactly("0.00", "0.00", "1000.00", null, null);
        assertThat(consultar(c.texto("id")).corpo()).isEqualTo(c.corpo());

        var m = feito(200, pedir("GET", "/caixa/sessoes/" + c.texto("id") + "/movimentos", operador, null)).corpo();
        assertThat(m.get("total").asInt()).isEqualTo(1);
        assertThat(m.get("itens").get(0).get("tipo").asString()).isEqualTo("ABERTURA");
        assertThat(m.get("itens").get(0).get("descricao").asString()).isEqualTo("Abertura de caixa — fundo inicial 1000.00 MZN");
        assertThat(caixas.abertaNoTerminal(UUID.fromString((String) pedido.get("terminal")))).hasValueSatisfying(a -> assertThat(a.sessao()).hasToString(c.texto("id")));
        assertThat(feito(200, pedir("GET", "/terminais-pos", admin, null)).corpo().get("itens").valueStream().filter(t -> t.has("caixaAberto"))
            .map(t -> t.get("caixaAberto").asString())).contains(c.texto("id"));
    }

    @Test
    void asRecusasDaAberturaNaoGastamNumero() {
        var ocupado = terminal();
        var primeiro = feito(201, abrir(admin, abertura(ocupado, "0"))).texto("numero");
        var inactivo = terminal();
        feito(204, pedir("DELETE", "/terminais-pos/" + inactivo + "/activacao", admin, null));
        var antes = gravado();
        assertThat(abrir(entrarComo("GESTOR"), abertura(ocupado, "1")).codigo()).isEqualTo(TERMINAL_COM_CAIXA_ABERTO);
        assertThat(abrir(admin, abertura(inactivo, "1")).codigo()).isEqualTo(TERMINAL_INACTIVO);
        assertThat(abrir(admin, abertura(UUID.randomUUID().toString(), "1")).codigo()).isEqualTo(NAO_ENCONTRADO);
        for (var fundo : new String[] {"-1", "1.005", "", "1e3", "1234567890123"}) recusaOCampo("POST", "/caixa/sessoes", abertura(ocupado, fundo), "fundoInicial");
        assertThat(abrir(admin, com(abertura(ocupado, "1"), "observacoes", "x")).codigo()).isEqualTo(PEDIDO_INVALIDO);
        assertThat(abrir(entrarComo("LEITURA"), abertura(terminal(), "1")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(gravado().sessoes()).isEqualTo(antes.sessoes());
        assertThat(gravado().ultimos()).isEqualTo(antes.ultimos());

        feito(204, pedir("PUT", "/terminais-pos/" + inactivo + "/activacao", admin, null));
        assertThat(seguinte(primeiro)).isEqualTo(feito(201, abrir(admin, abertura(inactivo, "1"))).texto("numero"));
    }

    @Test
    void oMesmoResponsavelPodeTerCaixasEmTerminaisDiferentes() {
        var operador = entrarComo("OPERADOR");
        assertThat(aberto(operador, "10")).isNotEqualTo(aberto(operador, "10"));
    }

    @Test
    void umTerminalComCaixaAbertoNaoSeDesactiva() {
        var t = terminal();
        var c = feito(201, abrir(admin, abertura(t, "5"))).texto("id");
        assertThat(pedir("DELETE", "/terminais-pos/" + t + "/activacao", admin, null).codigo()).isEqualTo(TERMINAL_COM_CAIXA_ABERTO);
        feito(200, fechar(admin, c, "5"));
        feito(204, pedir("DELETE", "/terminais-pos/" + t + "/activacao", admin, null));
    }

    @Test
    void cadaTipoDeMovimentoContaParaOSeuLado() {
        var c = aberto(admin, "100");
        naGaveta(c, VENDA, "10");
        naGaveta(c, RECEBIMENTO, "20.50");
        feito(201, reforcar(c, movimento("30")));
        naGaveta(c, DEVOLUCAO, "5");
        naGaveta(c, PAGAMENTO, "6");
        relogio.agora = relogio.agora.plusSeconds(1);
        assertThat(contas(feito(201, sangrar(c, movimento("7.25"))))).containsExactly("60.50", "18.25", "142.25", null, null);
        assertThat(movimentos(c)).containsExactlyInAnyOrder("ABERTURA 100.00", "VENDA 10.00", "RECEBIMENTO 20.50", "REFORCO 30.00", "DEVOLUCAO 5.00", "PAGAMENTO 6.00", "SANGRIA 7.25");
        var m = pedir("GET", "/caixa/sessoes/" + c + "/movimentos", admin, null).corpo().get("itens");
        assertThat(m.valueStream().map(x -> x.get("descricao").asString())).contains("Reforço: Trocos", "Sangria: Trocos", "Documento de teste");
        assertThat(m.valueStream().filter(x -> x.has("documento")).map(x -> x.get("documentoTipo").asString())).hasSize(4).containsOnly("Venda");
    }

    @Test
    void naoSeTiraMaisDoQueOSaldoEsperado() {
        var c = aberto(admin, "100");
        naGaveta(c, VENDA, "0.50");
        var antes = gravado();
        assertThat(sangrar(c, movimento("100.51")).codigo()).isEqualTo(SALDO_DE_CAIXA_INSUFICIENTE);
        assertThatThrownBy(() -> naGaveta(c, DEVOLUCAO, "100.51")).isInstanceOf(Recusa.class).hasMessage("SALDO_DE_CAIXA_INSUFICIENTE");
        assertThat(gravado()).isEqualTo(antes);
        assertThat(contas(feito(201, sangrar(c, movimento("100.50"))))).containsExactly("0.50", "100.50", "0.00", null, null);
    }

    @Test
    void osMovimentosTemOsLimitesDoContrato() {
        var c = aberto(admin, "100");
        for (var rota : List.of("/sangrias", "/reforcos")) {
            for (var valor : new String[] {"0", "0.00", "-1", "1.005", ""}) recusaOCampo("POST", "/caixa/sessoes/" + c + rota, movimento(valor), "valor");
            for (var motivo : new String[] {"", " ", "x".repeat(256)}) recusaOCampo("POST", "/caixa/sessoes/" + c + rota, com(movimento("1"), "motivo", motivo), "motivo");
            assertThat(pedir("POST", "/caixa/sessoes/" + UUID.randomUUID() + rota, admin, movimento("1")).codigo()).isEqualTo(NAO_ENCONTRADO);
        }
        for (var contado : new String[] {"-1", "1.005"}) recusaOCampo("POST", "/caixa/sessoes/" + c + "/fecho", Map.of("contado", contado), "contado");
        for (var motivo : new String[] {"", "abcd", "  abcd  "}) recusaOCampo("POST", "/caixa/sessoes/" + c + "/cancelamento", Map.of("motivo", motivo), "motivo");
        assertThat(movimentos(c)).containsExactly("ABERTURA 100.00");
    }

    /** Valores do cenário corrido no gespro (pos-4362766.json): caixas 1, 2 e 4. */
    @Test
    void fechaComFaltaCertoEComSobraEFicaAFotografia() {
        var falta = aberto(admin, "1000");
        for (var v : List.of("17.42", "154.39", "160.00", "300.00", "34.96")) naGaveta(falta, VENDA, v);
        feito(201, sangrar(falta, movimento("500")));
        feito(201, reforcar(falta, movimento("50")));
        naGaveta(falta, DEVOLUCAO, "300");
        var f = feito(200, fechar(admin, falta, "916.70"));
        assertThat(contas(f)).containsExactly("716.77", "800.00", "916.77", "916.70", "-0.07");
        assertThat(f.texto("estado")).isEqualTo("FECHADA");
        assertThat(f.texto("terminadaPor")).isEqualTo(idDe(admin));
        assertThat(f.texto("terminadaEm")).isNotNull();
        assertThat(consultar(falta).corpo()).isEqualTo(f.corpo());
        assertThat(movimentos(falta)).hasSize(10).endsWith("FECHAMENTO 916.70");

        var certo = aberto(admin, "200");
        naGaveta(certo, DEVOLUCAO, "160");
        assertThat(contas(feito(200, fechar(admin, certo, "40")))).containsExactly("0.00", "160.00", "40.00", "40.00", "0.00");

        var sobra = aberto(admin, "100");
        naGaveta(sobra, VENDA, "486");
        naGaveta(sobra, DEVOLUCAO, "154.39");
        assertThat(contas(feito(200, fechar(admin, sobra, "432.61")))).containsExactly("486.00", "154.39", "431.61", "432.61", "1.00");
    }

    /** Como no gespro (ADR-0041): o relatório mostra a diferença e o contabilista lança-a à mão. */
    @Test
    void nadaDoCaixaVaiParaAContabilidade() {
        int antes = contar("lancamento");
        var c = aberto(admin, "100");
        feito(201, reforcar(c, movimento("10")));
        feito(201, sangrar(c, movimento("20")));
        feito(200, fechar(admin, c, "85"));
        feito(200, cancelar(admin, aberto(admin, "1")));
        assertThat(contar("lancamento")).isEqualTo(antes);
    }

    @Test
    void umCaixaFechadoNaoFechaDeNovoNemAceitaMovimentosEOTerminalFicaLivre() {
        var t = terminal();
        var c = feito(201, abrir(admin, abertura(t, "10"))).texto("id");
        var pedido = Map.of("contado", "10", "observacoes", " Tudo certo ");
        assertThat(feito(200, pedir("POST", "/caixa/sessoes/" + c + "/fecho", admin, pedido)).texto("observacoes")).isEqualTo("Tudo certo");
        var antes = gravado();
        assertThat(fechar(admin, c, "11").codigo()).isEqualTo(SESSAO_CAIXA_FECHADA);
        assertThat(cancelar(admin, c).codigo()).isEqualTo(SESSAO_CAIXA_FECHADA);
        assertThat(sangrar(c, movimento("1")).codigo()).isEqualTo(SESSAO_CAIXA_FECHADA);
        assertThat(reforcar(c, movimento("1")).codigo()).isEqualTo(SESSAO_CAIXA_FECHADA);
        for (var tipo : List.of(VENDA, DEVOLUCAO)) assertThatThrownBy(() -> naGaveta(c, tipo, "1")).isInstanceOf(Recusa.class).hasMessage("SESSAO_CAIXA_FECHADA");
        // Quem se esqueça de exigir o caixa aberto também não consegue.
        assertThatThrownBy(() -> emTransaccao(() -> caixas.registar(UUID.fromString(c), VENDA, BigDecimal.ONE, "x", "Venda", UUID.randomUUID(), UUID.randomUUID())))
            .isInstanceOf(Recusa.class).hasMessage("SESSAO_CAIXA_FECHADA");
        assertThat(gravado()).isEqualTo(antes);
        assertThat(caixas.abertaNoTerminal(UUID.fromString(t))).isEmpty();
        feito(201, abrir(admin, abertura(t, "20")));
    }

    @Test
    void soQuemTemPermissaoFechaOCaixaDeOutroEFicaGravadoQuemFoi() {
        var operador = entrarComo("OPERADOR");
        var financeiro = entrarComo("FINANCEIRO");
        var gestor = entrarComo("GESTOR");
        var c = aberto(operador, "10");
        for (var quem : List.of(financeiro, entrarComo("OPERADOR"))) assertThat(fechar(quem, c, "10").codigo()).isEqualTo(APROVACAO_NECESSARIA);
        assertThat(cancelar(financeiro, c).codigo()).isEqualTo(APROVACAO_NECESSARIA);
        assertThat(consultar(c).texto("estado")).isEqualTo("ABERTA");
        assertThat(gancho.chamadas).isEmpty();

        var f = feito(200, fechar(gestor, c, "10"));
        assertThat(f.texto("responsavel")).isEqualTo(idDe(operador));
        assertThat(f.texto("terminadaPor")).isEqualTo(idDe(gestor));

        var proprio = aberto(financeiro, "10");
        assertThat(feito(200, fechar(financeiro, proprio, "10")).texto("terminadaPor")).isEqualTo(idDe(financeiro));
        assertThat(feito(200, cancelar(gestor, aberto(operador, "1"))).texto("terminadaPor")).isEqualTo(idDe(gestor));
    }

    @Test
    void soOResponsavelOuQuemTemPermissaoMexeNoDinheiroAMao() {
        var operador = entrarComo("OPERADOR");
        var c = aberto(operador, "100");
        for (var rota : List.of("/sangrias", "/reforcos")) {
            for (var quem : List.of(entrarComo("OPERADOR"), entrarComo("FINANCEIRO"))) assertThat(mover(quem, c, rota, movimento("1")).codigo()).as(rota).isEqualTo(SESSAO_CAIXA_DE_OUTRO);
            assertThat(movimentos(c)).hasSize(rota.equals("/sangrias") ? 1 : 3);
            feito(201, mover(operador, c, rota, movimento("1")));
            feito(201, mover(entrarComo("GESTOR"), c, rota, movimento("1")));
        }
        // Uma venda não: cada operador vende no caixa do terminal com a sua sessão POS.
        naGaveta(c, VENDA, "1");
    }

    @Test
    void repetirOMovimentoDeOutraPessoaRecusa() {
        var gestor = entrarComo("GESTOR");
        var c = aberto(admin, "100");
        for (var rota : List.of("/sangrias", "/reforcos")) {
            var pedido = movimento("5");
            feito(201, mover(admin, c, rota, pedido));
            assertThat(mover(gestor, c, rota, pedido).codigo()).as(rota).isEqualTo(OPERACAO_JA_REGISTADA);
        }
        assertThat(movimentos(c)).hasSize(3);
    }

    @Test
    void aBaseNaoDeixaAcrescentarMovimentosAUmCaixaTerminado() {
        var fechado = aberto(admin, "10");
        var cancelado = aberto(admin, "10");
        feito(200, fechar(admin, fechado, "10"));
        feito(200, cancelar(admin, cancelado));
        for (var c : List.of(fechado, cancelado)) {
            var antes = movimentos(c);
            assertThatThrownBy(() -> bd.execute(MOVIMENTO_DIRECTO.formatted(c))).hasMessageContaining("não aceita movimentos");
            assertThat(movimentos(c)).isEqualTo(antes);
        }
    }

    @Test
    void cancelaSeSoSemMovimentosEComMotivo() {
        var operador = entrarComo("OPERADOR");
        assertThat(cancelar(operador, aberto(operador, "1")).codigo()).isEqualTo(SEM_PERMISSAO);

        var t = terminal();
        var c = feito(201, abrir(admin, abertura(t, "50"))).texto("id");
        var r = feito(200, cancelar(admin, c));
        assertThat(r.texto("estado")).isEqualTo("CANCELADA");
        assertThat(r.texto("motivoCancelamento")).isEqualTo("Terminal errado");
        assertThat(contas(r)).containsExactly("0.00", "0.00", "50.00", null, null);
        assertThat(movimentos(c)).containsExactly("ABERTURA 50.00");
        assertThat(bd.fetchSingle("SELECT operacao || ' ' || (depois ->> 'motivo') FROM registo_auditoria WHERE entidade = 'sessao_caixa' AND entidade_id = ?", c).get(0))
            .isEqualTo("CANCELAR Terminal errado");

        var usado = feito(201, abrir(admin, abertura(t, "50"))).texto("id");
        feito(201, reforcar(usado, movimento("1")));
        var antes = gravado();
        assertThat(cancelar(admin, usado).codigo()).isEqualTo(CAIXA_COM_MOVIMENTOS);
        assertThat(gravado()).isEqualTo(antes);
        assertThat(consultar(usado).texto("estado")).isEqualTo("ABERTA");
    }

    @Test
    void oGanchoCorreNaTransaccaoDoFechoEDoCancelamento() {
        var c = aberto(admin, "10");
        var sessao = UUID.fromString(c);
        gancho.fazer = () -> {
            caixas.exigirAberta(sessao, postoDoCaixa(sessao));
            caixas.registar(sessao, VENDA, BigDecimal.TWO, "Do gancho", "Venda", UUID.randomUUID(), UUID.randomUUID());
        };
        assertThat(contas(feito(200, fechar(admin, c, "12")))).containsExactly("2.00", "0.00", "12.00", "12.00", "0.00");
        gancho.fazer = () -> {};
        var cancelado = aberto(admin, "10");
        feito(200, cancelar(admin, cancelado));
        assertThat(gancho.chamadas).containsExactly(sessao, UUID.fromString(cancelado));
    }

    @Test
    void umGanchoQueFalhaDesfazOFechoEOCancelamento() {
        var c = aberto(admin, "10");
        var sessao = UUID.fromString(c);
        for (var falha : List.of(new Recusa(SESSAO_POS_FECHADA), new IllegalStateException("avaria"))) {
            gancho.fazer = () -> {
                caixas.exigirAberta(sessao, postoDoCaixa(sessao));
                caixas.registar(sessao, VENDA, BigDecimal.TWO, "Do gancho", "Venda", UUID.randomUUID(), UUID.randomUUID());
                throw falha;
            };
            var codigo = falha instanceof Recusa ? SESSAO_POS_FECHADA : ERRO_INTERNO;
            assertThat(fechar(admin, c, "10").codigo()).isEqualTo(codigo);
            assertThat(cancelar(admin, c).codigo()).isEqualTo(codigo);
            assertThat(movimentos(c)).containsExactly("ABERTURA 10.00");
            assertThat(consultar(c).texto("estado")).isEqualTo("ABERTA");
        }
    }

    @Test
    void repetirOPedidoNaoOFazDuasVezesEComOutrosDadosRecusa() {
        var pedido = abertura(terminal(), "100");
        var c = feito(201, abrir(admin, pedido));
        var id = c.texto("id");
        assertThat(feito(201, abrir(admin, com(pedido, "fundoInicial", "100.00"))).corpo()).isEqualTo(c.corpo());
        for (var outro : List.of(com(pedido, "fundoInicial", "101"), com(pedido, "terminal", terminal()))) assertThat(abrir(admin, outro).codigo()).isEqualTo(OPERACAO_JA_REGISTADA);
        assertThat(abrir(entrarComo("OPERADOR"), pedido).codigo()).isEqualTo(OPERACAO_JA_REGISTADA);

        var reforco = movimento("5");
        var sangria = movimento("40");
        for (int i = 0; i < 2; i++) {
            feito(201, reforcar(id, reforco));
            feito(201, sangrar(id, sangria));
        }
        assertThat(movimentos(id)).containsExactlyInAnyOrder("ABERTURA 100.00", "REFORCO 5.00", "SANGRIA 40.00");
        for (var outro : List.of(com(sangria, "valor", "41"), com(sangria, "motivo", "Outro"))) assertThat(sangrar(id, outro).codigo()).isEqualTo(MOVIMENTO_JA_REGISTADO);
        assertThat(reforcar(id, sangria).codigo()).isEqualTo(MOVIMENTO_JA_REGISTADO);
        assertThat(sangrar(aberto(admin, "100"), sangria).codigo()).isEqualTo(MOVIMENTO_JA_REGISTADO);

        // A resposta perdeu-se e o Posto só repete depois do fecho.
        var fechado = feito(200, fechar(admin, id, "65"));
        var repetida = (tools.jackson.databind.node.ObjectNode) feito(201, sangrar(id, sangria)).corpo();
        assertThat(repetida.remove("abrirGaveta")).as("só a mais, o impulso da gaveta").isNotNull();
        assertThat(repetida).isEqualTo(fechado.corpo());
        assertThat(feito(201, abrir(admin, pedido)).corpo()).isEqualTo(fechado.corpo());
        assertThat(movimentos(id)).hasSize(4);
    }

    @Test
    void listaDaMaisRecenteParaAMaisAntigaComOsTotaisDeCadaUma() {
        var t = terminal();
        var fechada = feito(201, abrir(admin, abertura(t, "10"))).texto("id");
        naGaveta(fechada, VENDA, "5");
        feito(200, fechar(admin, fechada, "15"));
        var aberta = feito(201, abrir(admin, abertura(t, "20"))).texto("id");
        feito(201, reforcar(aberta, movimento("3")));

        var todas = lista("terminal=" + t);
        assertThat(todas.corpo().get("total").asInt()).isEqualTo(2);
        assertThat(todas.corpo().get("itens").valueStream().toList()).containsExactly(consultar(aberta).corpo(), consultar(fechada).corpo());
        assertThat(lista("estado=ABERTA&terminal=" + t).corpo().get("itens").valueStream().toList()).containsExactly(consultar(aberta).corpo());
        assertThat(lista("estado=CANCELADA&terminal=" + t).corpo().get("itens")).isEmpty();
        assertThat(lista("pagina=1&terminal=" + t).corpo().get("itens")).isEmpty();
        for (var mau : List.of("estado=X", "terminal=x", "pagina=-1", "pagina=100001")) assertThat(pedir("GET", "/caixa/sessoes?" + mau, admin, null).codigo()).as(mau).isEqualTo(PEDIDO_INVALIDO);
        assertThat(pedir("GET", "/caixa/sessoes/" + UUID.randomUUID(), admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(pedir("GET", "/caixa/sessoes/" + UUID.randomUUID() + "/movimentos", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void osMovimentosVemPorOrdemEAosCinquenta() {
        var c = aberto(admin, "0");
        for (int i = 1; i <= 51; i++) naGaveta(c, VENDA, i + ".00");
        var segunda = feito(200, pedir("GET", "/caixa/sessoes/" + c + "/movimentos?pagina=1", admin, null)).corpo();
        assertThat(segunda.get("total").asInt()).isEqualTo(52);
        assertThat(segunda.get("itens").valueStream().map(m -> m.get("valor").asString())).containsExactly("50.00", "51.00");
        assertThat(consultar(c).texto("esperado")).isEqualTo("1326.00");
    }

    @Test
    void aGavetaExigeATransaccaoDeQuemChamaENaoArredonda() {
        var c = UUID.fromString(aberto(admin, "10"));
        assertThatThrownBy(() -> caixas.exigirAberta(c, c)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> caixas.exigirAbertaComSaldo(c, c, BigDecimal.ONE)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> caixas.registar(c, VENDA, BigDecimal.ONE, "x", "Venda", c, c)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> naGaveta(c.toString(), VENDA, "0.005")).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> naGaveta(UUID.randomUUID().toString(), VENDA, "1")).isInstanceOf(Recusa.class).hasMessage("NAO_ENCONTRADO");
        assertThat(movimentos(c.toString())).containsExactly("ABERTURA 10.00");
    }

    @Test
    void aBaseNaoDeixaAlterarMovimentosNemCaixasTerminados() {
        var c = aberto(admin, "10");
        for (var sql : List.of("UPDATE movimento_caixa SET valor = valor WHERE sessao = '%s'", "DELETE FROM movimento_caixa WHERE sessao = '%s'"))
            assertThatThrownBy(() -> bd.execute(sql.formatted(c))).as(sql).hasMessageContaining("só aceita acréscimos");
        assertThatThrownBy(() -> bd.execute("TRUNCATE movimento_caixa")).hasMessageContaining("só aceita acréscimos");
        assertThatThrownBy(() -> bd.execute("UPDATE sessao_caixa SET fundo_inicial = 11 WHERE id = '%s'".formatted(c))).hasMessageContaining("não muda");
        assertThatThrownBy(() -> bd.execute("DELETE FROM sessao_caixa WHERE id = '%s'".formatted(c))).hasMessageContaining("não se apaga");
        feito(200, fechar(admin, c, "9"));
        var antes = consultar(c).corpo();
        for (var mudanca : List.of("observacoes = 'x'", "contado = 10, diferenca = 0", "terminada_por = id", "estado = 'ABERTA'"))
            assertThatThrownBy(() -> bd.execute("UPDATE sessao_caixa SET %s WHERE id = '%s'".formatted(mudanca, c))).as(mudanca).hasMessageContaining("não muda");
        assertThatThrownBy(() -> bd.execute("DELETE FROM sessao_caixa WHERE id = '%s'".formatted(c))).hasMessageContaining("não se apaga");
        assertThat(consultar(c).corpo()).isEqualTo(antes);
    }

    private R lista(String filtro) {
        return feito(200, pedir("GET", "/caixa/sessoes?" + filtro, admin, null));
    }

    static String seguinte(String numero) {
        return "%s%06d".formatted(numero.substring(0, 9), Integer.parseInt(numero.substring(9)) + 1);
    }
}
