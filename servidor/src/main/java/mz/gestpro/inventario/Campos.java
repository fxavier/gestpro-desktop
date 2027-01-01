package mz.gestpro.inventario;

import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;

/** Os limites do contrato para os pedidos deste módulo. */
final class Campos {
    static final int POR_PAGINA = 50;
    static final String FALTA = "É obrigatório.";
    /** Conta caracteres e não unidades UTF-16, e recusa o carácter nulo e os substitutos soltos, que a base não aceita. */
    static final String CARACTER = "[^\\x00\\p{Cs}]";
    static final String MOTIVO = CARACTER + "{1,500}";
    static final String MOTIVO_INVALIDO = "No máximo 500 caracteres, sem o carácter nulo.";
    static final String QUANTIDADE_OU_ZERO = "[0-9]{1,10}(\\.[0-9]{1,4})?";
    static final String QUANTIDADE = "(?=.*[1-9])" + QUANTIDADE_OU_ZERO;
    static final String QUANTIDADE_INVALIDA = "Indique uma quantidade maior do que zero, com até 4 casas decimais.";

    /** Os parâmetros das listas. A página vem em texto para um valor errado ter a mensagem daqui. */
    record Filtro(
        @Pattern(regexp = CARACTER + "{0,100}", message = "No máximo 100 caracteres, sem o carácter nulo.") String pesquisa,
        @Pattern(regexp = "100000|[0-9]{1,5}", message = "Tem de ser um número de 0 a 100000.") String pagina) {

        Filtro {
            pesquisa = aparar(pesquisa);
        }

        long saltar() {
            return pagina == null ? 0 : Long.parseLong(pagina) * POR_PAGINA;
        }
    }

    private Campos() {}

    /** Vazio vale como ausente. */
    static String aparar(String texto) {
        if (texto == null) return null;
        var aparado = texto.strip();
        return aparado.isEmpty() ? null : aparado;
    }

    /** Sempre com 4 casas. Uma quinta é um erro de quem chama: arredondá-la separava o saldo dos movimentos. */
    static BigDecimal quantidade(BigDecimal valor) {
        return valor.setScale(4);
    }

    static String texto(BigDecimal quantidade) {
        return quantidade(quantidade).toPlainString();
    }
}
