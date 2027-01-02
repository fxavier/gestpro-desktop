package mz.gestpro.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.inventario.Stock.Recebida;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;

/** O que Compras vai chamar ao receber. Ainda não há recepções: aqui o documento é um id qualquer. */
@TestPropertySource(properties = "teste.contexto=stock-recepcao")
class StockDaRecepcaoTest extends CenarioDeInventario {
    private static Recebida de(String produto, String quantidade, String custo) {
        return new Recebida(id(produto), new BigDecimal(quantidade), new BigDecimal(custo));
    }

    @Test
    void cadaLinhaEUmaEntradaComOSeuCustoEOsServicosNaoContam() {
        String arroz = comStock("5"), feijao = criarProduto(), servico = criarProduto("controlaStock", false);
        var recepcao = UUID.randomUUID();
        emTransaccao(() -> stock.entrarDaRecepcao(recepcao, id(armazem), List.of(de(feijao, "2", "3.5"), de(arroz, "1.5", "12.345678"), de(servico, "1", "9"), de(arroz, "4", "11")), AUTOR));
        assertThat(saldo(arroz)).isEqualTo("10.5000");
        assertThat(saldo(feijao)).isEqualTo("2.0000");
        assertThat(movimentos(arroz)).containsExactlyInAnyOrder("ENTRADA 5.0000 Manual", "ENTRADA 1.5000 RecebimentoCompra", "ENTRADA 4.0000 RecebimentoCompra");
        assertThat(movimentos(servico)).isEmpty();
        assertThat(bd.fetch("SELECT produto::text || ' ' || custo_unitario::numeric(18,6) FROM movimento_stock WHERE documento_id = ? AND documento_tipo = 'RecebimentoCompra'", recepcao).getValues(0, String.class))
            .containsExactlyInAnyOrder(feijao + " 3.500000", arroz + " 12.345678", arroz + " 11.000000");
    }

    @Test
    void recusaUmArmazemParadoOuQueNaoExisteEExigeATransaccaoDeQuemChama() {
        var arroz = criarProduto();
        var parado = criarArmazem();
        bd.execute("UPDATE armazem SET activo = false WHERE id = ?", id(parado));
        for (var caso : Map.of(parado, CodigoErro.ARMAZEM_INACTIVO, UUID.randomUUID().toString(), CodigoErro.NAO_ENCONTRADO).entrySet())
            assertThatThrownBy(() -> emTransaccao(() -> stock.entrarDaRecepcao(UUID.randomUUID(), id(caso.getKey()), List.of(de(arroz, "1", "1")), AUTOR)))
                .isInstanceOfSatisfying(Recusa.class, r -> assertThat(r.codigo()).isEqualTo(caso.getValue()));
        assertThatThrownBy(() -> stock.entrarDaRecepcao(UUID.randomUUID(), id(armazem), List.of(de(arroz, "1", "1")), AUTOR)).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(movimentos(arroz)).isEmpty();
    }
}
