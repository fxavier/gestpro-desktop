package mz.gestpro.faturacao;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Diferença esperada de paridade: o passo «período fechado» do cenário, que o gespro recusa e aqui sai. */
@TestPropertySource(properties = {"teste.contexto=sem-fecho", "teste.inicio=2026-06-01T08:00:00Z"})
class SemFechoDePeriodosTest extends CenarioDeFaturacao {
    @Test
    void umaDataDeUmMesPassadoEAceite() {
        emitida(fatura("dataEmissao", em("2026-04-10T10:00:00Z"), "dataVencimento", em("2026-05-10T10:00:00Z")));
    }
}
