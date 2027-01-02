package mz.gestpro.compras;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Receber não é fiscal para o apuramento: com o IVA do mês apurado e o mês por fechar, a mercadoria continua a entrar nele.
 * Os apuramentos inserem-se por SQL só porque ainda não há quem apure: troca-se pela operação quando ela existir.
 */
@TestPropertySource(properties = "teste.contexto=compras-iva-apurado") // um apuramento não se apaga
class RecepcoesComIvaApuradoTest extends CenarioDeRecepcoes {
    private void apurar(String mes) {
        bd.execute("INSERT INTO apuramento_iva VALUES (gen_random_uuid(), ?, 1, NULL, 0, 0, 0, 0, 0, true, gen_random_uuid(), now())", mes);
    }

    @Test
    void numMesApuradoEPorFecharRecebeSe() {
        var produto = criarProduto();
        var p = aCaminho(List.of(doProduto(produto, "5", "10")), "data", "2026-12-20T10:00:00Z");
        apurar("2026-12");
        var dezembro = com(recepcao(chegou(1, "2")), "data", "2026-12-22T10:00:00Z");
        recebido(p, dezembro);
        apurar("2027-01");
        var hoje = recepcao(chegou(1, "1"));
        recebido(p, hoje);
        for (var r : List.of(dezembro, hoje))
            assertThat(colunas("SELECT l.periodo FROM lancamento l JOIN conta_pagar c ON c.lancamento = l.id WHERE c.origem_id = ?::uuid", id(r))).containsExactly(r == hoje ? "2027-01" : "2026-12");
        assertThat(partidas(dezembro)).containsExactly("211 DEBITO 20.00", "44311 DEBITO 3.20", "421 CREDITO 23.20");
        assertThat(saldo(produto)).isEqualTo("3.0000");
    }
}
