package mz.gestpro.nucleo.cadastros;

import jakarta.validation.constraints.Pattern;

/** O corpo, opcional, de quem desactiva um cliente ou um fornecedor. */
record Desactivacao(@Pattern(regexp = Campos.ATE_500, message = "No máximo 500 caracteres, sem o carácter nulo.") String motivo) {
    Desactivacao {
        motivo = Campos.aparar(motivo);
    }
}
