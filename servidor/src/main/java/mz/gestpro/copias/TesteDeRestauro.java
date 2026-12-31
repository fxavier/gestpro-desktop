package mz.gestpro.copias;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.PrivateKey;
import java.sql.SQLException;
import mz.gestpro.contratos.DocumentosGuardados;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.copias.ErroDeCopia.Falha;
import mz.gestpro.nucleo.Conferencia;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Repõe uma cópia, lida do destino, numa base só para isso, confere-a e volta a esvaziá-la. A base cria-a o instalador, com o
 * dono do servidor: assim ele não precisa do direito de criar bases.
 */
final class TesteDeRestauro {
    static final String SUFIXO = "_prova";
    private static final Logger LOG = LoggerFactory.getLogger(TesteDeRestauro.class);

    private final Ligacao base;
    private final ProgramasDoPostgres programas;
    private final Ficheiros ficheiros;
    private final DocumentosGuardados documentos;

    TesteDeRestauro(Ligacao base, ProgramasDoPostgres programas, Ficheiros ficheiros, DocumentosGuardados documentos) {
        this.base = base;
        this.programas = programas;
        this.ficheiros = ficheiros;
        this.documentos = documentos;
    }

    void testar(Destino destino, String nome) throws Falha {
        destino.exigir();
        var prova = base.comBase(base.base() + SUFIXO);
        try {
            var copia = CopiaGuardada.abrir(destino.pasta(nome));
            copia.conferir();
            var chave = ChavesDasCopias.localQueHaja(ficheiros).orElseThrow(() -> new Falha(ErroDeCopia.TESTE_NAO_ABRE));
            try {
                // Uma vez inteira antes de repor: só no fim se sabe que ninguém a alterou.
                copia.decifrarBase(chave, OutputStream.nullOutputStream());
            } catch (Cifra.NaoAbre e) {
                throw new Falha(ErroDeCopia.TESTE_NAO_ABRE);
            }
            exigirEspaco();
            esvaziar(prova);
            try {
                if (!programas.repor(prova, claro -> copia.decifrarBase(chave, claro))) throw new Falha(ErroDeCopia.TESTE_NAO_REPOE);
                try (var ligacao = programas.abrir(prova)) {
                    conferir(copia, Ligacao.sobre(ligacao), chave);
                }
            } finally {
                esvaziar(prova);
            }
        } catch (Cifra.NaoAbre e) {
            throw new Falha(ErroDeCopia.TESTE_NAO_ABRE);
        } catch (IOException e) {
            LOG.warn("O teste do restauro falhou: {}", e.getClass().getName());
            throw new Falha(ErroDeCopia.DESTINO_INACESSIVEL);
        } catch (SQLException | RuntimeException e) {
            LOG.warn("O teste do restauro falhou: {}", e.getClass().getName());
            throw new Falha(ErroDeCopia.TESTE_NAO_BATE_CERTO);
        }
    }

    private void conferir(CopiaGuardada copia, DSLContext bd, PrivateKey chave) throws IOException, Falha {
        var m = copia.manifesto();
        var series = JsonMapper.shared().readTree(Files.readAllBytes(copia.pasta().resolve("registo-series.json")));
        exigir(Copiador.esquema(bd) == m.esquema(), "a versão do esquema");
        exigir(Copiador.contagens(bd).equals(m.contagens()), "as contagens");
        exigir(Conferencia.equilibrada(bd), "os lançamentos");
        exigir(JsonMapper.shared().<JsonNode>valueToTree(Conferencia.series(bd)).equals(series), "as séries");
        var conjunto = copia.pasta().resolveSibling(Destino.DOCUMENTOS).resolve(m.documentos());
        int emFalta = 0;
        var estragado = false;
        for (var d : documentos.em(bd)) {
            var ficheiro = CopiaGuardada.ficheiroDoDocumento(conjunto, d);
            if (Files.notExists(ficheiro)) {
                emFalta++;
                continue;
            }
            try {
                copia.documento(d, chave);
            } catch (IOException | Cifra.NaoAbre e) {
                // Apaga-se para a cópia seguinte o voltar a escrever: de outro modo, por lá estar, ficava assim para sempre.
                Files.deleteIfExists(ficheiro);
                estragado = true;
            }
        }
        if (estragado || emFalta > m.documentosEmFalta()) throw new Falha(ErroDeCopia.TESTE_DOCUMENTO_ESTRAGADO);
    }

    private static void exigir(boolean certo, String oque) throws Falha {
        if (certo) return;
        LOG.warn("A base reposta não bate certo com a cópia: {}.", oque);
        throw new Falha(ErroDeCopia.TESTE_NAO_BATE_CERTO);
    }

    /** O instalador põe a base e os dados no mesmo disco. */
    private void exigirEspaco() throws SQLException, Falha {
        try (var ligacao = programas.abrir(base)) {
            if (ficheiros.espacoLivre() < Espaco.paraRepor(Espaco.daBase(Ligacao.sobre(ligacao)))) throw new Falha(ErroDeCopia.TESTE_SEM_ESPACO);
        }
    }

    private void esvaziar(Ligacao prova) throws Falha {
        try (var ligacao = programas.abrir(prova)) {
            var bd = Ligacao.sobre(ligacao);
            // A que vai ficar vazia é a de prova, diga a configuração o que disser.
            if (!bd.fetchValue("SELECT current_database()::text").toString().endsWith(SUFIXO)) throw new IllegalStateException("Não é a base de prova.");
            bd.execute("DROP SCHEMA public CASCADE");
            bd.execute("CREATE SCHEMA public");
        } catch (SQLException e) {
            throw new Falha("3D000".equals(e.getSQLState()) ? ErroDeCopia.TESTE_SEM_BASE_DE_PROVA : ErroDeCopia.TESTE_NAO_REPOE);
        }
    }
}
