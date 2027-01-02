package mz.gestpro.compras;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashSet;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;

/** Os limites do contrato para os pedidos deste módulo. */
final class Campos {
    static final String FALTA = "É obrigatório.";
    /** Conta caracteres e não unidades UTF-16, e recusa o carácter nulo e os substitutos soltos, que a base não aceita. */
    private static final String CARACTER = "[^\\x00\\p{Cs}]";
    static final String DE_1_A_100 = CARACTER + "{1,100}", DE_1_A_100_INVALIDO = "Use 1 a 100 caracteres, sem o carácter nulo.";
    static final String PRECO = "[0-9]{1,12}(\\.[0-9]{1,2})?", PRECO_INVALIDO = "Indique um valor com até 2 casas decimais.";

    private Campos() {}

    /** Vazio vale como ausente. */
    static String aparar(String texto) {
        if (texto == null) return null;
        var aparado = texto.strip();
        return aparado.isEmpty() ? null : aparado;
    }

    /** Sempre com 2 casas, para dois valores iguais serem iguais. */
    static BigDecimal dinheiro(String valor) {
        return new BigDecimal(valor).setScale(2);
    }

    static void semRepetir(Collection<?> valores) {
        if (new HashSet<>(valores).size() != valores.size()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }
}
