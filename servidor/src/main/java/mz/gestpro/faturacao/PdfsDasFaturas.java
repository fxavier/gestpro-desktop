package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA_PDF;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.Recusa;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Gera cada PDF uma só vez, no primeiro pedido. Se falhar, a fatura fica como está e o pedido seguinte tenta de novo. */
@Service
class PdfsDasFaturas {
    private static final Logger LOG = LoggerFactory.getLogger(PdfsDasFaturas.class);

    private final DSLContext bd;
    private final Clock clock;
    private final Faturas faturas;
    private final Ficheiros ficheiros;

    PdfsDasFaturas(DSLContext bd, Clock clock, Faturas faturas, Ficheiros ficheiros) {
        this.bd = bd;
        this.clock = clock;
        this.faturas = faturas;
        this.ficheiros = ficheiros;
    }

    @Transactional
    byte[] obter(UUID id) {
        if (!bd.fetchExists(FATURA_PDF, FATURA_PDF.FATURA.eq(id))) {
            var pdf = gerar(id);
            // Num pedido simultâneo, espera pelo outro. Só quem insere a linha grava o ficheiro; os outros lêem-no.
            if (bd.insertInto(FATURA_PDF).set(FATURA_PDF.FATURA, id).set(FATURA_PDF.SHA256, sha256(pdf)).set(FATURA_PDF.GERADO_EM, clock.instant()).onConflictDoNothing().execute() == 1) {
                try {
                    ficheiros.gravar(caminho(id), pdf);
                } catch (RuntimeException e) {
                    throw porGerar(id, e);
                }
                return pdf;
            }
        }
        var sha256 = bd.select(FATURA_PDF.SHA256).from(FATURA_PDF).where(FATURA_PDF.FATURA.eq(id)).fetchSingle(FATURA_PDF.SHA256);
        return ficheiros.ler(caminho(id)).filter(pdf -> MessageDigest.isEqual(sha256(pdf), sha256)).orElseThrow(() -> new Recusa(CodigoErro.PDF_ALTERADO));
    }

    private byte[] gerar(UUID id) {
        var fatura = faturas.obter(id);
        try {
            return PdfDaFatura.gerar(fatura);
        } catch (IOException | RuntimeException e) {
            throw porGerar(id, e);
        }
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
