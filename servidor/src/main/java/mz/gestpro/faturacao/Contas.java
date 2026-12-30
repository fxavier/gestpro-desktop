package mz.gestpro.faturacao;

import static java.util.stream.Collectors.groupingBy;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;

/** As contas e as partidas que os documentos partilham. */
final class Contas {
    static final String CAIXA = "111", BANCOS = "121", CLIENTES = "411", VENDAS = "711", IVA_LIQUIDADO = "44331";

    private Contas() {}

    /** Nas vendas do POS, que não dizem em que conta bancária entrou: tudo o que não é dinheiro vai para a 121. */
    static String de(Vendas.Meio meio) {
        return switch (meio) {
            case DINHEIRO -> CAIXA;
            case CREDITO -> CLIENTES;
            case CARTAO, TRANSFERENCIA, CHEQUE, MPESA, EMOLA -> BANCOS;
        };
    }

    /** Uma partida por conta de vendas, pela ordem das linhas. As que somam zero não entram, salvo se forem todas. */
    static List<Partida> receita(Documento<?> d, Lado lado, String historico) {
        var porConta = d.registos().stream().collect(groupingBy(l -> l.get("conta_vendas", String.class), LinkedHashMap::new, Collectors.toList()));
        var partidas = porConta.entrySet().stream().map(c -> new Partida(c.getKey(), lado, Documento.somar(c.getValue(), l -> l.get("subtotal", BigDecimal.class)), historico))
            .filter(p -> p.valor().signum() > 0).toList();
        return partidas.isEmpty() ? List.of(new Partida(VENDAS, lado, d.valor("subtotal"), historico)) : partidas;
    }

    static List<Partida> iva(Documento<?> d, Lado lado, String historico) {
        return d.valor("iva_total").signum() == 0 ? List.of() : List.of(new Partida(IVA_LIQUIDADO, lado, d.valor("iva_total"), historico));
    }

    /** O da emissão de um documento. */
    static Lancamento lancamento(Documento<?> d, String historico, List<Partida> partidas) {
        return new Lancamento("VD", d.instante("data_emissao"), "VENDA", d.especie().documento, d.uuid("id"), historico, d.cabecalho().get("emitida_por", UUID.class), partidas);
    }
}
