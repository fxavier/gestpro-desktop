package mz.gestpro.api;

import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Apanha o que mais ninguém atende, para que um caminho desconhecido também passe pela sessão antes do 404. */
@RestController
class OperacaoDesconhecida {
    @RequestMapping("/**")
    @Operacao(classe = Operacao.Classe.CONSULTA, modulo = Modulo.NUCLEO)
    void nenhuma() {
        throw new Recusa(CodigoErro.NAO_ENCONTRADO);
    }
}
