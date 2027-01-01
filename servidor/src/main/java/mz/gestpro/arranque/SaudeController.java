package mz.gestpro.arranque;

import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.nucleo.Pacote;
import org.jooq.DSLContext;
import org.jooq.exception.DataAccessException;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SaudeController {
    enum Situacao { OK, INDISPONIVEL }

    record Saude(Situacao servidor, Situacao baseDados, String versao) {}

    private final DSLContext bd;
    private final String versao;

    SaudeController(DSLContext bd, BuildProperties build, Pacote pacote) {
        this.bd = bd;
        this.versao = versao(build, pacote);
    }

    /** A que se mostra. A janela conhece um pacote de teste por aqui. */
    static String versao(BuildProperties build, Pacote pacote) {
        return build.getVersion() + (pacote.deTeste() ? "-teste" : "");
    }

    @GetMapping("/api/v1/saude")
    @Operacao(classe = Operacao.Classe.CONSULTA, modulo = Modulo.NUCLEO, publica = true, semPosto = true, transaccaoPropria = true)
    ResponseEntity<Saude> saude() {
        var baseDados = baseDados();
        return ResponseEntity.status(baseDados == Situacao.OK ? 200 : 503).body(new Saude(Situacao.OK, baseDados, versao));
    }

    private Situacao baseDados() {
        try {
            bd.selectOne().fetch();
            return Situacao.OK;
        } catch (DataAccessException | org.springframework.dao.DataAccessException e) {
            return Situacao.INDISPONIVEL;
        }
    }
}
