package mz.gestpro.nucleo;

import java.time.LocalDate;
import java.util.List;
import mz.gestpro.nucleo.TaxasDeIva.Vigencia;

/** Quem emite documentos com IVA implementa-a. O Núcleo pergunta antes de um pacote encurtar uma vigência, já com as emissões à espera. */
public interface DocumentosComIva {
    /**
     * Há algum documento, com data depois de {@code dia}, com uma taxa que {@code tabela} não tenha em vigor na data dele.
     * Não contam as notas de crédito: levam a taxa da factura que corrigem, mesmo que já não vigore.
     */
    boolean comTaxaForaDe(List<Vigencia> tabela, LocalDate dia);
}
