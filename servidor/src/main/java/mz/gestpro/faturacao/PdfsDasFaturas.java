package mz.gestpro.faturacao;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Gera cada PDF uma só vez, no primeiro pedido. Se falhar, o documento fica como está e o pedido seguinte tenta de novo. */
@Service
class PdfsDasFaturas {
    private static final Logger LOG = LoggerFactory.getLogger(PdfsDasFaturas.class);
    private static final Field<byte[]> SHA256 = field(name("sha256"), byte[].class);
    private static final Field<Instant> GERADO_EM = field(name("gerado_em"), Instant.class);

    private final DSLContext bd;
    private final Clock clock;
    private final Documentos documentos;
    private final Ficheiros ficheiros;
    private final Impressoes impressoes;
    private final TransactionTemplate transaccao;
    private final boolean deTeste;
    private final Semaphore vez = new Semaphore(2);

    PdfsDasFaturas(DSLContext bd, Clock clock, Documentos documentos, Ficheiros ficheiros, Impressoes impressoes, PlatformTransactionManager gestor, BuildProperties build) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.ficheiros = ficheiros;
        this.impressoes = impressoes;
        this.transaccao = new TransactionTemplate(gestor);
        this.deTeste = "true".equals(build.get("teste"));
    }

    /** O ficheiro guardado, na primeira vez. Nas seguintes, e sempre num pacote de teste, uma cópia marcada: o que está guardado não muda. */
    byte[] entregar(Especie especie, UUID id, UtilizadorAutenticado autor) {
        var pdf = obter(especie, id);
        var marcas = new ArrayList<String>();
        if (deTeste) marcas.add(TalaoFiscal.DE_TESTE);
        if (impressoes.entregarPdf(especie, id, autor)) marcas.add(TalaoFiscal.SEGUNDA_VIA);
        return marcas.isEmpty() ? pdf : naSuaVez(id, () -> Papel.marcar(pdf, String.join(" · ", marcas)));
    }

    private byte[] obter(Especie especie, UUID id) {
        documentos.exigirNoRegisto(especie.tabela, id);
        var sha256 = transaccao.execute(t -> guardado(especie, id));
        if (sha256 == null) {
            var pdf = desenhar(especie, id);
            sha256 = transaccao.execute(t -> guardar(especie, id, pdf));
        }
        var esperado = sha256;
        return ficheiros.ler(caminho(especie, id)).filter(pdf -> MessageDigest.isEqual(sha256(pdf), esperado)).orElseThrow(() -> new Recusa(CodigoErro.PDF_ALTERADO));
    }

    /** Sem ligação à base: são dez para todos os Postos. E dois de cada vez, para os outros pedidos terem processador. */
    private byte[] desenhar(Especie especie, UUID id) {
        var documento = documentos.obterIntacto(especie.tabela, id);
        return naSuaVez(id, () -> PdfDaFatura.gerar(documento));
    }

    private interface Desenho {
        byte[] fazer() throws IOException;
    }

    private byte[] naSuaVez(UUID id, Desenho desenho) {
        vez.acquireUninterruptibly();
        try {
            return desenho.fazer();
        } catch (IOException | RuntimeException e) {
            throw porGerar(id, e);
        } finally {
            vez.release();
        }
    }

    /** Num pedido simultâneo, espera pelo outro. Só quem insere a linha grava o ficheiro; os outros ficam com o que lá está. */
    private byte[] guardar(Especie especie, UUID id, byte[] pdf) {
        var sha256 = sha256(pdf);
        if (bd.insertInto(especie.pdfs).set(especie.dono(), id).set(SHA256, sha256).set(GERADO_EM, clock.instant()).onConflictDoNothing().execute() == 0) return guardado(especie, id);
        try {
            ficheiros.gravar(caminho(especie, id), pdf);
        } catch (RuntimeException e) {
            throw porGerar(id, e);
        }
        return sha256;
    }

    private byte[] guardado(Especie especie, UUID id) {
        return bd.select(SHA256).from(especie.pdfs).where(especie.dono().eq(id)).fetchOne(SHA256);
    }

    /** Só o tipo do erro: a mensagem podia trazer texto do documento. */
    private static Recusa porGerar(UUID id, Exception e) {
        LOG.error("O PDF do documento {} não foi gerado: {}", id, e.getClass().getName());
        return new Recusa(CodigoErro.PDF_POR_GERAR);
    }

    static String caminho(Especie especie, UUID id) {
        return especie.pasta + "/" + id + ".pdf";
    }

    private static byte[] sha256(byte[] conteudo) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(conteudo);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
