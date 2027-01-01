package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/categorias")
class OperacoesDeCategorias {
    record DadosDaCategoria(
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_1_A_100, message = "No máximo 100 caracteres, sem o carácter nulo.") String nome,
        @Pattern(regexp = Campos.ATE_500, message = "No máximo 500 caracteres, sem o carácter nulo.") String descricao) {

        DadosDaCategoria {
            nome = Campos.aparar(nome);
            descricao = Campos.aparar(descricao);
        }
    }

    record ContaDeVendas(@Pattern(regexp = "[0-9]{1,10}", message = "Indique o código da conta, só com algarismos.") String conta) {
        ContaDeVendas {
            conta = Campos.aparar(conta);
        }
    }

    private final CategoriasNaBase categorias;

    OperacoesDeCategorias(CategoriasNaBase categorias) {
        this.categorias = categorias;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "produtos:ver")
    CategoriasNaBase.Lista listarCategorias() {
        return categorias.listar();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "produtos:criar")
    CategoriasNaBase.Categoria criarCategoria(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody DadosDaCategoria dados) {
        return categorias.criar(dados, autor.id());
    }

    @PutMapping("/{id}")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "produtos:editar")
    CategoriasNaBase.Categoria alterarCategoria(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody DadosDaCategoria dados) {
        return categorias.alterar(id, dados, autor.id());
    }

    @PutMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "produtos:editar")
    void activarCategoria(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        categorias.activar(id, true, autor.id());
    }

    @DeleteMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "produtos:editar")
    void desactivarCategoria(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        categorias.activar(id, false, autor.id());
    }

    @PutMapping("/{id}/conta-vendas")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:configurar")
    CategoriasNaBase.Categoria definirContaDeVendas(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody ContaDeVendas dados) {
        return categorias.definirConta(id, dados.conta(), autor.id());
    }
}
