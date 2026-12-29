package mz.gestpro.identidade;

import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Argon2id com 19 MiB, 2 passagens e 1 via: o mínimo recomendado pela OWASP. O servidor é um PC de PME que
 * também corre o PostgreSQL, e a memória pesa mais ao atacante do que as passagens. Os parâmetros vão em
 * cada resumo, por isso subi-los não invalida os que já existem.
 */
@Component
class PalavrasPasse {
    private final Argon2PasswordEncoder argon2 = new Argon2PasswordEncoder(16, 32, 1, 19 * 1024, 2);
    /** Quem não tem sessão pode provocar resumos: 4 de cada vez são 76 MiB no máximo, e não a memória toda. */
    private final Semaphore lugares = new Semaphore(4);
    private final String deNinguem = argon2.encode(UUID.randomUUID().toString());

    static void exigirValida(String palavraPasse) {
        var tamanho = palavraPasse == null ? 0 : palavraPasse.codePointCount(0, palavraPasse.length());
        if (tamanho < 10 || tamanho > 128) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }

    String cifrar(String palavraPasse) {
        exigirValida(palavraPasse);
        return comLugar(() -> argon2.encode(palavraPasse));
    }

    /** Sem resumo com que comparar demora o mesmo e devolve falso. */
    boolean confere(String palavraPasse, String resumo) {
        var igual = comLugar(() -> argon2.matches(palavraPasse, resumo == null ? deNinguem : resumo));
        return igual && resumo != null;
    }

    private <T> T comLugar(Supplier<T> conta) {
        lugares.acquireUninterruptibly();
        try {
            return conta.get();
        } finally {
            lugares.release();
        }
    }
}
