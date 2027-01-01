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
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/produtos")
class OperacoesDeProdutos {
    record DadosDoProduto(
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_1_A_50, message = "No máximo 50 caracteres, sem o carácter nulo.") String sku,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_1_A_200, message = "No máximo 200 caracteres, sem o carácter nulo.") String nome,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_1_A_20, message = "No máximo 20 caracteres, sem o carácter nulo.") String unidadeMedida,
        @NotNull(message = Campos.FALTA)
        @Pattern(regexp = "[0-9]{1,12}(\\.[0-9]{1,2})?", message = "Indique um valor com ponto decimal e até 2 casas.") String precoVenda,
        @NotNull(message = Campos.FALTA)
        @Pattern(regexp = "NORMAL|REDUZIDA|ISENTA", message = "Escolha NORMAL, REDUZIDA ou ISENTA.") String categoriaIva,
        UUID categoria,
        @Pattern(regexp = Campos.DE_1_A_50, message = "No máximo 50 caracteres, sem o carácter nulo.") String codigoBarras,
        @Pattern(regexp = "[0-9]{1,10}(\\.[0-9]{1,4})?", message = "Indique uma quantidade com ponto decimal e até 4 casas.") String stockMinimo,
        Boolean controlaStock) {

        DadosDoProduto {
            sku = Campos.aparar(sku);
            nome = Campos.aparar(nome);
            unidadeMedida = Campos.aparar(unidadeMedida);
            precoVenda = Campos.aparar(precoVenda);
            categoriaIva = Campos.aparar(categoriaIva);
            codigoBarras = Campos.aparar(codigoBarras);
            stockMinimo = Campos.aparar(stockMinimo);
        }

        DadosDoProduto na(UUID categoria) {
            return new DadosDoProduto(sku, nome, unidadeMedida, precoVenda, categoriaIva, categoria, codigoBarras, stockMinimo, controlaStock);
        }
    }

    private final ProdutosNaBase produtos;

    OperacoesDeProdutos(ProdutosNaBase produtos) {
        this.produtos = produtos;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "produtos:ver")
    ProdutosNaBase.Pagina listarProdutos(@Valid @ModelAttribute Filtro filtro) {
        return produtos.listar(filtro.pesquisa(), filtro.numero());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "produtos:criar")
    ProdutosNaBase.Ficha criarProduto(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody DadosDoProduto dados) {
        return produtos.criar(dados, autor.id());
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "produtos:ver")
    ProdutosNaBase.Ficha consultarProduto(@PathVariable UUID id) {
        return produtos.consultar(id);
    }

    @PutMapping("/{id}")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "produtos:editar")
    ProdutosNaBase.Ficha alterarProduto(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody DadosDoProduto dados) {
        return produtos.alterar(id, dados, autor.id());
    }

    @PutMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "produtos:editar")
    void activarProduto(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        produtos.activar(id, true, autor.id());
    }

    @DeleteMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "produtos:editar")
    void desactivarProduto(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        produtos.activar(id, false, autor.id());
    }
}
