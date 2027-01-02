package mz.gestpro.compras;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Series;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Component;

/** O que requisições, cotações e pedidos têm em comum. */
@Component
class DocumentosDeCompra {
    private static final BigDecimal LIMITE = BigDecimal.TEN.pow(13);

    record Referencia(UUID id, String numero) {}

    private final DSLContext bd;
    private final Clock clock;

    DocumentosDeCompra(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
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
