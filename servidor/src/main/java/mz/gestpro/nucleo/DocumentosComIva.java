package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mz.gestpro.nucleo.TaxasDeIva.Vigencia;

/**
 * Quem emite documentos com IVA implementa-a. Um documento está afectado se tiver uma linha com uma taxa que {@code tabela} não tem em
 * vigor na data dele. Não contam as notas de crédito: levam a taxa da factura que corrigem, mesmo que já não vigore.
 */
public interface DocumentosComIva {
    int contarAfectados(List<Vigencia> tabela);

    /** Por ordem de emissão, 50 por página. */
    List<Afectado> listarAfectados(List<Vigencia> tabela, int pagina);

    /** @param taxas só as que não vigoravam nesse dia, da maior para a menor */
    record Afectado(UUID id, String tipo, String numero, Instant dataEmissao, List<BigDecimal> taxas) {}
}
