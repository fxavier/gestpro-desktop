package mz.gestpro.nucleo.cadastros;

import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;

/** Importa um pacote na transacção de quem chama, para um teste a poder ter aberta. */
@TestComponent
public class TaxasDeTeste {
    private final TaxasDeIvaNaBase taxas;

    TaxasDeTeste(TaxasDeIvaNaBase taxas) {
        this.taxas = taxas;
    }

    public void importar(String ficheiro) {
        taxas.importar(ficheiro, UUID.randomUUID());
    }
}
