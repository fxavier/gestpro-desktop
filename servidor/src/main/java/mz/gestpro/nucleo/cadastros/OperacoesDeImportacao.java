package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.Importacoes;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OperacoesDeImportacao {
    private final ImportacaoDeCadastros importacao;

    OperacoesDeImportacao(ImportacaoDeCadastros importacao) {
        this.importacao = importacao;
    }

    @PostMapping("/api/v1/produtos/importacao")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "produtos:criar")
    Importacoes.Resultado importarProdutos(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody Importacoes.Pedido pedido) {
        return importacao.produtos(pedido, autor.id());
    }

    @PostMapping("/api/v1/clientes/importacao")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "clientes:criar")
    Importacoes.Resultado importarClientes(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody Importacoes.Pedido pedido) {
        return importacao.clientes(pedido, autor.id());
    }

    @PostMapping("/api/v1/fornecedores/importacao")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "fornecedores:criar")
    Importacoes.Resultado importarFornecedores(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody Importacoes.Pedido pedido) {
        return importacao.fornecedores(pedido, autor.id());
    }
}
