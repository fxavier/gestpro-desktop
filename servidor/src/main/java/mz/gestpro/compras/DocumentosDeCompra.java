package mz.gestpro.compras;

import static mz.gestprobd.Tables.CIRCUITO_APROVACAO;
import static mz.gestprobd.Tables.COTACAO_COMPRA;
import static mz.gestprobd.Tables.PEDIDO_COMPRA;
import static mz.gestprobd.Tables.RECEPCAO_COMPRA;
import static mz.gestprobd.Tables.REQUISICAO_COMPRA;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UsoDoModulo;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.PedidosDasRecepcoes;
import mz.gestpro.nucleo.Series;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Component;

/** O que requisições, cotações e pedidos têm em comum, e se já há algum. */
@Component
class DocumentosDeCompra implements UsoDoModulo, PedidosDasRecepcoes {
    private static final BigDecimal LIMITE = BigDecimal.TEN.pow(13);

    record Referencia(UUID id, String numero) {}

    private final DSLContext bd;
    private final Clock clock;

    DocumentosDeCompra(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
    }

    @Override
    public Modulo modulo() {
        return Modulo.COMPRAS;
    }

    @Override
    public boolean jaUsado() {
        return bd.fetchExists(CIRCUITO_APROVACAO) || bd.fetchExists(REQUISICAO_COMPRA) || bd.fetchExists(COTACAO_COMPRA) || bd.fetchExists(PEDIDO_COMPRA);
    }

    @Override
    public Pedido daRecepcao(UUID recepcao) {
        return bd.select(PEDIDO_COMPRA.ID, PEDIDO_COMPRA.NUMERO).from(RECEPCAO_COMPRA).join(PEDIDO_COMPRA).on(PEDIDO_COMPRA.ID.eq(RECEPCAO_COMPRA.PEDIDO)).where(RECEPCAO_COMPRA.ID.eq(recepcao))
            .fetchOne(r -> new Pedido(r.value1(), r.value2()));
    }

    /** Dois pedidos com o mesmo id: o segundo espera aqui e encontra o que o primeiro gravou. A ordem está em docs/contratos/compras.md. */
    void trancar(String prefixo, UUID id) {
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended({0}, 0))", DSL.val(prefixo + ":" + id));
    }

    LocalDate hoje() {
        return Maputo.dia(clock.instant());
    }

    void exigirQueNaoSejaFutura(Instant data) {
        if (Maputo.dia(data).isAfter(hoje())) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }

    static void exigirValor(BigDecimal total) {
        if (total.compareTo(LIMITE) >= 0) throw new Recusa(CodigoErro.VALOR_DEMASIADO_GRANDE);
    }

    static Recusa noutroEstado(Series.Tipo documento, String numero, String estado) {
        return new Recusa(CodigoErro.DOCUMENTO_NOUTRO_ESTADO, Map.of("documento", documento.name(), "numero", numero, "estado", estado));
    }
}
