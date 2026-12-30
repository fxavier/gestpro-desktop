package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA_PDF;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.Recusa;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Gera cada PDF uma só vez, no primeiro pedido. Se falhar, a fatura fica como está e o pedido seguinte tenta de novo. */
@Service
class PdfsDasFaturas {
    private static final Logger LOG = LoggerFactory.getLogger(PdfsDasFaturas.class);

    private final DSLContext bd;
    private final Clock clock;
    private final Faturas faturas;
    private final Ficheiros ficheiros;
    private final TransactionTemplate transaccao;
    private final Semaphore vez = new Semaphore(2);

    PdfsDasFaturas(DSLContext bd, Clock clock, Faturas faturas, Ficheiros ficheiros, PlatformTransactionManager gestor) {
        this.bd = bd;
        this.clock = clock;
        this.faturas = faturas;
        this.ficheiros = ficheiros;
        this.transaccao = new TransactionTemplate(gestor);
    }

    byte[] obter(UUID id) {
        var sha256 = transaccao.execute(t -> guardado(id));
        if (sha256 == null) {
            var pdf = desenhar(id);
            sha256 = transaccao.execute(t -> guardar(id, pdf));
        }
        var esperado = sha256;
        return ficheiros.ler(caminho(id)).filter(pdf -> MessageDigest.isEqual(sha256(pdf), esperado)).orElseThrow(() -> new Recusa(CodigoErro.PDF_ALTERADO));
    }

    /** Sem ligação à base: são dez para todos os Postos. E dois de cada vez, para os outros pedidos terem processador. */
    private byte[] desenhar(UUID id) {
        var fatura = faturas.obterIntacta(id);
        vez.acquireUninterruptibly();
        try {
            return PdfDaFatura.gerar(fatura);
        } catch (IOException | RuntimeException e) {
            throw porGerar(id, e);
        } finally {
            vez.release();
        }
    }

    /** Num pedido simultâneo, espera pelo outro. Só quem insere a linha grava o ficheiro; os outros ficam com o que lá está. */
    private byte[] guardar(UUID id, byte[] pdf) {
        var sha256 = sha256(pdf);
        if (bd.insertInto(FATURA_PDF).set(FATURA_PDF.FATURA, id).set(FATURA_PDF.SHA256, sha256).set(FATURA_PDF.GERADO_EM, clock.instant()).onConflictDoNothing().execute() == 0) return guardado(id);
        try {
            ficheiros.gravar(caminho(id), pdf);
        } catch (RuntimeException e) {
            throw porGerar(id, e);
        }
        return sha256;
    }

    private byte[] guardado(UUID id) {
        return bd.select(FATURA_PDF.SHA256).from(FATURA_PDF).where(FATURA_PDF.FATURA.eq(id)).fetchOne(FATURA_PDF.SHA256);
    }

    /** Só o tipo do erro: a mensagem podia trazer texto da fatura. */
    private static Recusa porGerar(UUID id, Exception e) {
        LOG.error("O PDF da fatura {} não foi gerado: {}", id, e.getClass().getName());
        return new Recusa(CodigoErro.PDF_POR_GERAR);
    }

    static String caminho(UUID id) {
        return "faturas/" + id + ".pdf";
    }

    private static byte[] sha256(byte[] conteudo) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(conteudo);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
