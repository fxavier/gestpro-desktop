package mz.gestpro.nucleo.cadastros;

import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import org.springframework.dao.DuplicateKeyException;

/**
 * Os limites do contrato. Os padrões contam caracteres e não unidades UTF-16, e recusam o carácter nulo e os
 * substitutos soltos, que a base não aceita.
 */
final class Campos {
    static final String FALTA = "É obrigatório.";
    private static final String CARACTER = "[^\\x00\\p{Cs}]";
    static final String ATE_20 = CARACTER + "{0,20}";
    static final String ATE_100 = CARACTER + "{0,100}";
    static final String ATE_200 = CARACTER + "{0,200}";
    static final String ATE_500 = CARACTER + "{0,500}";
    static final String DE_1_A_20 = CARACTER + "{1,20}";
    static final String DE_1_A_50 = CARACTER + "{1,50}";
    static final String DE_1_A_100 = CARACTER + "{1,100}";
    static final String DE_1_A_200 = CARACTER + "{1,200}";
    static final String DE_2_A_200 = CARACTER + "{2,200}";
    private static final String PARTE_DO_EMAIL = "[^\\s@\\x00\\p{Cs}]+";
    static final String EMAIL = "(?=.{0,200}$)" + PARTE_DO_EMAIL + "@" + PARTE_DO_EMAIL + "\\." + PARTE_DO_EMAIL;
    static final String EMAIL_INVALIDO = "Indique um e-mail válido, até 200 caracteres.";
    /** 999999999 é do Consumidor Final. */
    static final String NUIT = "(?!([0-9])\\1{8})[0-9]{9}";
    static final String NUIT_INVALIDO = "NUIT inválido: são 9 algarismos, não todos iguais.";
    static final String DIAS = "Indique um número inteiro de dias, de 0 a 365.";

    private Campos() {}

    /** É a restrição da base que decide: com dois pedidos ao mesmo tempo, um SELECT antes deixava passar os dois. */
    static void semRepetir(CodigoErro codigo, Runnable gravar) {
        try {
            gravar.run();
        } catch (DuplicateKeyException e) {
            throw new Recusa(codigo);
        }
    }

    /** Vazio vale como ausente. */
    static String aparar(String texto) {
        if (texto == null) return null;
        var aparado = texto.strip();
        return aparado.isEmpty() ? null : aparado;
    }
}
