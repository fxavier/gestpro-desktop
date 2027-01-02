package mz.gestpro.compras;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Receber não é fiscal para o apuramento: com o IVA do mês apurado e o mês por fechar, a mercadoria continua a entrar nele.
 */
@TestPropertySource(properties = "teste.contexto=compras-iva-apurado") // um apuramento não se apaga
class RecepcoesComIvaApuradoTest extends CenarioDeRecepcoes {
    @Test
    void numMesApuradoEPorFecharRecebeSe() {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "5", "10")), "data", "2026-12-20T10:00:00Z");
        apurarOMes("2026-12");
        var dezembro = com(recepcao(chegou(1, "2")), "data", "2026-12-22T10:00:00Z");
        recebido(p, dezembro);
        // Apurou-se Janeiro à meia-noite e acertou-se o relógio três minutos: hoje volta a ser Janeiro, já apurado.
        irPara("2027-01-31T22:01:00Z");
        apurarOMes("2027-01");
        irPara("2027-01-31T21:58:00Z");
        var hoje = com(recepcao(chegou(1, "1")), "data", "2027-01-31T21:58:00Z");
        recebido(p, hoje);
        for (var r : List.of(dezembro, hoje))
            assertThat(colunas("SELECT l.periodo FROM lancamento l JOIN conta_pagar c ON c.lancamento = l.id WHERE c.origem_id = ?::uuid", id(r))).containsExactly(r == hoje ? "2027-01" : "2026-12");
        assertThat(partidas(dezembro)).containsExactly("211 DEBITO 20.00", "44311 DEBITO 3.20", "421 CREDITO 23.20");
        assertThat(saldo(produto)).isEqualTo("3.0000");
    }
}
