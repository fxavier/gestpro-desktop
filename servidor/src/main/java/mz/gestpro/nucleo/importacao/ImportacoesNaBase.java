package mz.gestpro.nucleo.importacao;

import static mz.gestprobd.Tables.IMPORTACAO;

import jakarta.validation.Validator;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.xml.stream.XMLStreamException;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Importacoes;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ImportacoesNaBase implements Importacoes {
    private static final int MAXIMO_DE_BYTES = 5 * 1024 * 1024;
    private static final int MAXIMO_DE_ERROS = 1000;

    private final DSLContext bd;
    private final Clock clock;
    private final Validator validador;

    ImportacoesNaBase(DSLContext bd, Clock clock, Validator validador) {
        this.bd = bd;
        this.clock = clock;
        this.validador = validador;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Resultado importar(Tipo tipo, Pedido pedido, UUID autor, List<Coluna> colunas, Function<List<Linha>, Consumer<UUID>> preparar) {
        var grelha = ler(pedido, colunas);
        // Quem vem atrás espera aqui, e já encontra o ficheiro ou as chaves do primeiro.
        if (!pedido.simular()) bd.execute("SELECT pg_advisory_xact_lock(hashtext({0}))", "importacao:" + tipo);
        var sha256 = sha256(pedido.conteudo());
        // Também ao simular: dizer que está tudo bem com um ficheiro que depois se recusa enganava quem o vai gravar.
        if (bd.fetchExists(IMPORTACAO, IMPORTACAO.TIPO.eq(tipo.name()), IMPORTACAO.SHA256.eq(sha256))) throw new Recusa(CodigoErro.IMPORTACAO_REPETIDA);

        var gravar = preparar.apply(grelha.linhas());
        var erros = grelha.erros();
        if (!erros.isEmpty() || pedido.simular()) return new Resultado(grelha.total(), 0, erros.stream().limit(MAXIMO_DE_ERROS).toList());

        var i = bd.newRecord(IMPORTACAO);
        i.setId(UUID.randomUUID());
        i.setTipo(tipo.name());
        i.setSha256(sha256);
        i.setNomeFicheiro(pedido.nomeFicheiro());
        i.setLinhas(grelha.total());
        i.setAutor(autor);
        i.setImportadaEm(clock.instant());
        i.insert();
        gravar.accept(i.getId());
        return new Resultado(grelha.total(), grelha.total(), List.of());
    }

    /** A causa não se regista nem se devolve: pode trazer dados do ficheiro. */
    private Grelha ler(Pedido pedido, List<Coluna> colunas) {
        var grelha = new Grelha(colunas, validador);
        var nome = pedido.nomeFicheiro().strip().toLowerCase(Locale.ROOT);
        try {
            if (pedido.conteudo().length > MAXIMO_DE_BYTES) throw new Recusa(CodigoErro.FICHEIRO_ILEGIVEL);
            if (nome.endsWith(".csv")) LeitorDeCsv.ler(pedido.conteudo(), grelha);
            else if (nome.endsWith(".xlsx")) LeitorDeXlsx.ler(pedido.conteudo(), grelha);
        } catch (IOException | XMLStreamException | IllegalArgumentException | IndexOutOfBoundsException e) {
            throw new Recusa(CodigoErro.FICHEIRO_ILEGIVEL);
        }
        if (grelha.semCabecalho()) throw new Recusa(CodigoErro.FICHEIRO_ILEGIVEL);
        return grelha;
    }

    private static byte[] sha256(byte[] conteudo) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(conteudo);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
