package mz.gestpro.arranque;

import com.fasterxml.jackson.annotation.JsonInclude;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.Pacote;
import org.jooq.exception.DataAccessException;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SaudeController {
    enum Situacao { OK, INDISPONIVEL }

    /** @param ensaio nulo sem base de dados: a janela mantém o que mostrava */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Saude(Situacao servidor, Situacao baseDados, String versao, Boolean ensaio) {}

    private final NaturezaDaBase natureza;
    private final String versao;

    SaudeController(NaturezaDaBase natureza, BuildProperties build, Pacote pacote) {
        this.natureza = natureza;
        this.versao = versao(build, pacote);
    }

    /** A que se mostra. A janela conhece um pacote de teste por aqui. */
    static String versao(BuildProperties build, Pacote pacote) {
        return build.getVersion() + (pacote.deTeste() ? "-teste" : "");
    }

    @GetMapping("/api/v1/saude")
    @Operacao(classe = Operacao.Classe.CONSULTA, modulo = Modulo.NUCLEO, publica = true, semPosto = true, transaccaoPropria = true)
    ResponseEntity<Saude> saude() {
        try {
            return ResponseEntity.ok(new Saude(Situacao.OK, Situacao.OK, versao, natureza.deEnsaio()));
        } catch (DataAccessException | org.springframework.dao.DataAccessException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new Saude(Situacao.OK, Situacao.INDISPONIVEL, versao, null));
        }
    }
}
