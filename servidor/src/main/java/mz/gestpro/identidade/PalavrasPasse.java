package mz.gestpro.identidade;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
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
    private final Semaphore lugares = new Semaphore(4, true);
    private static final Duration ESPERA = Duration.ofSeconds(5);
    private final String deNinguem = argon2.encode(UUID.randomUUID().toString());

    static void exigirValida(String palavraPasse) {
        var tamanho = palavraPasse == null ? 0 : palavraPasse.codePointCount(0, palavraPasse.length());
        if (tamanho < 10 || tamanho > 128) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }

    String cifrar(String palavraPasse) {
        exigirValida(palavraPasse);
        return comLugar(() -> argon2.encode(palavraPasse));
    }

    /** Um PIN já validado por {@link Pins#exigirForte}. O resumo não o protege de quem roube a base: são poucos. */
    String cifrarPin(String pin) {
        return comLugar(() -> argon2.encode(pin));
    }

    /** Sem resumo com que comparar demora o mesmo e devolve falso. */
    boolean confere(String palavraPasse, String resumo) {
        return comLugar(() -> igual(palavraPasse, resumo));
    }

    /** A comparação em si. Só dentro de {@link #comLugar}. */
    boolean igual(String palavraPasse, String resumo) {
        return argon2.matches(palavraPasse, resumo == null ? deNinguem : resumo) && resumo != null;
    }

    /**
     * Espera pouco por um lugar, para uma enxurrada não prender os fios todos do servidor. A recusa é
     * ERRO_INTERNO: é o único código do contrato que não acusa a palavra-passe nem a base de dados.
     */
    <T> T comLugar(Supplier<T> conta) {
        try {
            if (!lugares.tryAcquire(ESPERA.toMillis(), TimeUnit.MILLISECONDS)) throw new Recusa(CodigoErro.ERRO_INTERNO);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Recusa(CodigoErro.ERRO_INTERNO);
        }
        try {
            return conta.get();
        } finally {
            lugares.release();
        }
    }
}
