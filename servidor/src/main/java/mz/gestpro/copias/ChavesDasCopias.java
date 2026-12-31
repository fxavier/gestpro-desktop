package mz.gestpro.copias;

import static mz.gestprobd.Tables.CHAVE_DAS_COPIAS;
import static mz.gestprobd.Tables.COPIA_CONFIG;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.identidade.AoMudarCodigoDeRecuperacao;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Quem abre as cópias: o par do cliente, protegido pelo Código de recuperação; a chave do fornecedor, se ele não a recusou;
 * e a chave local, que só serve para este servidor testar o que copiou.
 */
@Component
class ChavesDasCopias implements AoMudarCodigoDeRecuperacao {
    /** Perdê-la não custa nada: cria-se outra. Nunca vai na cópia. */
    static final String LOCAL = "copias/chave-local.pem";
    private static final Logger LOG = LoggerFactory.getLogger(ChavesDasCopias.class);

    private final DSLContext bd;
    private final Clock clock;
    private final Ficheiros ficheiros;
    private final ChavesDeRecuperacao doFornecedor;

    ChavesDasCopias(DSLContext bd, Clock clock, Ficheiros ficheiros, ChavesDeRecuperacao doFornecedor) {
        this.bd = bd;
        this.clock = clock;
        this.ficheiros = ficheiros;
        this.doFornecedor = doFornecedor;
    }

    /**
     * Com o código anterior, a chave privada é a mesma e só muda a sua protecção. Sem ele, ou se não a abrir, nasce outro par:
     * nunca se recusa, porque trocar o código é a última saída de quem perdeu o acesso.
     */
    @Override
    public void mudou(Optional<String> anterior, String novo) {
        var guardada = bd.selectFrom(CHAVE_DAS_COPIAS).forUpdate().fetchOne();
        PrivateKey privada = null;
        if (guardada != null && anterior.isPresent())
            try {
                privada = Cifra.desproteger(guardada.getPrivadaCifrada(), anterior.get());
            } catch (Cifra.NaoAbre e) {
                LOG.warn("O Código de recuperação anterior não abre a chave das cópias. Cria-se outra; as cópias já feitas abrem com o código da altura.");
            }
        var publica = privada == null ? null : guardada.getPublica();
        if (privada == null) {
            var par = Cifra.novoPar();
            privada = par.getPrivate();
            publica = par.getPublic().getEncoded();
        }
        var linha = guardada == null ? bd.newRecord(CHAVE_DAS_COPIAS) : guardada;
        linha.setPublica(publica);
        linha.setPrivadaCifrada(Cifra.proteger(privada, novo));
        linha.setMudadaEm(clock.instant());
        linha.store();
    }

    /** Numa base reposta: a chave que abriu a cópia, protegida pelo código que a abriu. */
    static void guardar(DSLContext bd, PrivateKey chave, String codigo, Instant agora) {
        var c = CHAVE_DAS_COPIAS;
        bd.insertInto(c).set(c.PUBLICA, publica(chave).getEncoded()).set(c.PRIVADA_CIFRADA, Cifra.proteger(chave, codigo)).set(c.MUDADA_EM, agora)
            .onConflict(c.UNICA).doUpdate().setAllToExcluded().execute();
    }

    /** Vazio nas instalações de antes das cópias, até se gerar um código novo. */
    static Optional<Par> doCliente(DSLContext bd) {
        return bd.selectFrom(CHAVE_DAS_COPIAS).fetchOptional(r -> new Par(publica(r.getPublica()), r.getPrivadaCifrada()));
    }

    record Par(PublicKey publica, byte[] protegida) {}

    /** O que uma cópia feita agora aceita. Vazio se o cliente ainda não respondeu à chave do fornecedor. */
    Collection<PublicKey> destinatarios(Par doCliente) {
        var chaves = new ArrayList<>(List.of(doCliente.publica(), publica(local(ficheiros))));
        if (bd.select(COPIA_CONFIG.CHAVE_DO_FORNECEDOR).from(COPIA_CONFIG).fetchSingle(COPIA_CONFIG.CHAVE_DO_FORNECEDOR)) chaves.addAll(doFornecedor.porKid().values());
        return chaves;
    }

    boolean haDoFornecedor() {
        return !doFornecedor.porKid().isEmpty();
    }

    /** Um erro de leitura passa, e não faz nascer outra. */
    static PrivateKey local(Ficheiros ficheiros) {
        return localQueHaja(ficheiros).orElseGet(() -> {
            var nova = Cifra.novoPar().getPrivate();
            try {
                ficheiros.gravar(LOCAL, Cifra.pem("PRIVATE KEY", nova.getEncoded()));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return nova;
        });
    }

    static Optional<PrivateKey> localQueHaja(Ficheiros ficheiros) {
        return ficheiros.ler(LOCAL).flatMap(pem -> {
            try {
                return Optional.of(Cifra.privada(Cifra.dePem("PRIVATE KEY", pem)));
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                LOG.warn("A chave local de teste das cópias está estragada.");
                return Optional.empty();
            }
        });
    }

    private static PublicKey publica(PrivateKey privada) {
        try {
            return Cifra.publica(privada);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PublicKey publica(byte[] spki) {
        try {
            return Cifra.publica(spki);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("A chave pública das cópias está estragada.", e);
        }
    }
}
