package mz.gestpro.caixa;

import static mz.gestpro.contratos.CodigoErro.NAO_ENCONTRADO;
import static mz.gestpro.contratos.CodigoErro.PEDIDO_INVALIDO;
import static mz.gestpro.contratos.CodigoErro.TERMINAL_COM_CAIXA_ABERTO;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.nucleo.Gaveta;
import mz.gestpro.nucleo.TalaoLido;
import org.junit.jupiter.api.Test;

/** O resumo do fecho em papel, e a gaveta que abre numa sangria ou num reforço. */
class ResumoDeCaixaTest extends CenarioDeCaixa {
    private R resumo(String caixa, int colunas) {
        return pedir("POST", "/caixa/sessoes/" + caixa + "/resumo", admin, Map.of("colunas", colunas, "paginaDeCodigo", Map.of("nome", "IBM860", "numero", 3)));
    }

    private TalaoLido papel(String caixa, int colunas) {
        return TalaoLido.de(feito(200, resumo(caixa, colunas)).texto("conteudo"), "IBM860");
    }

    private static String par(String nome, String valor, int colunas) {
        return nome + " ".repeat(colunas - nome.length() - valor.length()) + valor;
    }

    @Test
    void trazAsContasDoFechoEAsSangriasUmaAUma() {
        var c = aberto(admin, "1000");
        naGaveta(c, Gaveta.Movimento.VENDA, "350.50");
        naGaveta(c, Gaveta.Movimento.VENDA, "49.50");
        naGaveta(c, Gaveta.Movimento.DEVOLUCAO, "20");
        feito(201, sangrar(c, Map.of("id", UUID.randomUUID(), "valor", "300", "motivo", "Depósito no banco")));
        feito(201, reforcar(c, movimento("15000")));
        relogio.agora = relogio.agora.plusSeconds(1);
        feito(200, pedir("POST", "/caixa/sessoes/" + c + "/fecho", admin, Map.of("contado", "16075", "observacoes", "Faltaram cinco meticais.")));

        for (int n : List.of(32, 42, 48)) {
            var papel = papel(c, n);
            assertThat(papel.linhas()).contains(par("Fundo inicial", "1000,00", n), par("Vendas (2)", "400,00", n), par("Devoluções (1)", "-20,00", n), par("Sangrias (1)", "-300,00", n),
                par("Reforços (1)", "15 000,00", n), par("Esperado", "16 080,00", n), par("Contado", "16 075,00", n), par("DIFERENÇA", "-5,00", n));
            assertThat(papel.corrido()).contains("Resumo de caixa", "Sessão " + consultar(c).texto("numero"), "Terminal T", "Balcão", "Estado: Fechada", "Aberta em 15/01/2027", "Fechada em 15/01/2027",
                "Sangria: Depósito no banco", "Reforço: Trocos", "Observações: Faltaram cinco meticais.", "Impresso por", "Assinatura").doesNotContain("Recebimentos");
            assertThat(papel.maiorLinha()).isEqualTo(n);
            assertThat(papel.gaveta()).isZero();
            assertThat(papel.cortes()).isEqualTo(1);
        }
    }

    /** A contagem é cega: quem conta não pode ler antes o esperado. */
    @Test
    void comOCaixaAbertoNaoHaResumo() {
        var c = aberto(admin, "100");
        var antes = gravado();
        assertThat(resumo(c, 42).codigo()).isEqualTo(TERMINAL_COM_CAIXA_ABERTO);
        assertThat(gravado()).isEqualTo(antes);
        feito(200, cancelar(admin, c));
        assertThat(papel(c, 42).corrido()).contains("Estado: Cancelada", "Cancelada em", "Motivo: Terminal errado").doesNotContain("Contado");
    }

    @Test
    void pedirOResumoNaoGravaNada() {
        var c = aberto(admin, "100");
        feito(200, fechar(admin, c, "100"));
        var antes = gravado();
        papel(c, 32);
        assertThat(gravado()).isEqualTo(antes);
        assertThat(resumo(UUID.randomUUID().toString(), 32).codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(resumo(c, 33).codigo()).isEqualTo(PEDIDO_INVALIDO);
    }

    /** Só o que entrou por uma venda: o documento de uma devolução ou de um recebimento não abre a gaveta com o talão. */
    @Test
    void soUmaVendaTrouxeDinheiroComODocumento() {
        var c = UUID.fromString(aberto(admin, "100"));
        for (var tipo : Gaveta.Movimento.values()) {
            var documento = UUID.randomUUID();
            emTransaccao(() -> {
                caixas.exigirAbertaComSaldo(c, postoDoCaixa(c), java.math.BigDecimal.ONE);
                caixas.registar(c, tipo, java.math.BigDecimal.ONE, "Documento de teste", "Fatura", documento, UUID.randomUUID());
            });
            assertThat(caixas.recebeuNaVenda(documento, postoDoCaixa(c))).as("%s", tipo).isEqualTo(tipo == Gaveta.Movimento.VENDA);
            assertThat(caixas.recebeuNaVenda(documento, UUID.randomUUID())).as("%s noutro Posto", tipo).isFalse();
        }
    }

    @Test
    void sangriaEReforcoTrazemOImpulsoDaGavetaTambemAoRepetir() {
        var c = aberto(admin, "100");
        var soAGaveta = Base64.getEncoder().encodeToString(new byte[] {0x1b, '@', 0x1b, 'p', 0, 25, (byte) 250});
        var pedidos = Map.of("/sangrias", movimento("10"), "/reforcos", movimento("10"));
        for (var rota : pedidos.keySet()) {
            var pedido = pedidos.get(rota);
            for (int vez = 0; vez < 2; vez++) assertThat(feito(201, mover(admin, c, rota, pedido)).texto("abrirGaveta")).as(rota).isEqualTo(soAGaveta);
        }
        var noutroPosto = entrar("admin", emparelhar());
        pedidos.forEach((rota, pedido) -> {
            assertThat(feito(201, pedir("POST", "/caixa/sessoes/" + c + rota, noutroPosto, pedido)).corpo().has("abrirGaveta")).as("repetida de outro Posto: a gaveta não é a dele").isFalse();
            assertThat(feito(201, pedir("POST", "/caixa/sessoes/" + c + rota, admin, pedido)).texto("abrirGaveta")).isEqualTo(soAGaveta);
        });
        assertThat(sangrar(c, movimento("5000")).corpo().has("abrirGaveta")).as("recusada, não abre").isFalse();
        assertThat(consultar(c).corpo().has("abrirGaveta")).isFalse();
        assertThat(feito(200, fechar(admin, c, "100")).corpo().has("abrirGaveta")).isFalse();
        pedidos.forEach((rota, pedido) -> assertThat(feito(201, mover(admin, c, rota, pedido)).corpo().has("abrirGaveta")).as("repetida depois do fecho").isFalse());
    }
}
