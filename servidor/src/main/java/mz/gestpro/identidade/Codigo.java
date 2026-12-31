package mz.gestpro.identidade;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Códigos para copiar à mão: grupos de quatro caracteres sem 0, 1, I nem O. Cada carácter vale 5 bits. */
public final class Codigo {
    private static final String ALFABETO = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom ACASO = new SecureRandom();

    private Codigo() {}

    static String gerar(int grupos) {
        return IntStream.range(0, grupos)
            .mapToObj(g -> ACASO.ints(4, 0, ALFABETO.length()).mapToObj(i -> ALFABETO.substring(i, i + 1)).collect(Collectors.joining()))
            .collect(Collectors.joining("-"));
    }

    /** 256 bits, em texto que cabe num cabeçalho HTTP. */
    static String segredo() {
        var bytes = new byte[32];
        ACASO.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** O que se compara: quem escreve pode trocar maiúsculas, espaços e hífenes. */
    public static String normalizar(String codigo) {
        return codigo == null ? "" : codigo.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }
}
