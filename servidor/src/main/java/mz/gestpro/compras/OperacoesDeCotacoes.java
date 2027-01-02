package mz.gestpro.compras;

import static mz.gestpro.compras.Campos.*;
import static mz.gestpro.contratos.Modulo.COMPRAS;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.EMISSAO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.compras.Cotacoes.Cotacao;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/compras/cotacoes")
class OperacoesDeCotacoes {
    record NovaLinha(UUID produto, @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_500, message = DE_1_A_500_INVALIDO) String descricao,
        @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_30, message = DE_1_A_30_INVALIDO) String unidadeMedida, @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE, message = QUANTIDADE_INVALIDA) String quantidade,
        @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String especificacoes) {

        NovaLinha {
            descricao = aparar(descricao);
            unidadeMedida = aparar(unidadeMedida);
            especificacoes = aparar(especificacoes);
        }

        Cotacoes.Linha lida() {
            return new Cotacoes.Linha(produto, descricao, unidadeMedida, Campos.quantidade(quantidade), especificacoes);
        }
    }

    record NovaCotacao(@NotNull(message = FALTA) UUID id, UUID requisicao, @NotNull(message = FALTA) LocalDate validaAte, @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes,
        @NotNull(message = FALTA) List<@NotNull(message = FALTA) UUID> fornecedores,
        @NotEmpty(message = SEM_LINHAS) @Size(max = 200, message = LINHAS_A_MAIS) List<@NotNull(message = FALTA) @Valid NovaLinha> linhas) {

        NovaCotacao {
            observacoes = aparar(observacoes);
        }

        Cotacoes.Nova lida() {
            semRepetir(fornecedores);
            return new Cotacoes.Nova(requisicao, dia(validaAte), observacoes, Set.copyOf(fornecedores), linhas.stream().map(NovaLinha::lida).toList());
        }
    }

    record NovoPreco(@NotNull(message = FALTA) @Min(value = 1, message = "Tem de ser 1 ou mais.") Integer ordem, @NotNull(message = FALTA) @Pattern(regexp = PRECO_POSITIVO, message = PRECO_POSITIVO_INVALIDO) String precoUnitario,
        @Min(value = 1, message = PRAZO_INVALIDO) @Max(value = 365, message = PRAZO_INVALIDO) Integer prazoEntregaDias, @Pattern(regexp = DE_1_A_100, message = DE_1_A_100_INVALIDO) String marca,
        @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes) {

        NovoPreco {
            marca = aparar(marca);
            observacoes = aparar(observacoes);
        }
    }

    record NovaResposta(@NotNull(message = FALTA) @Min(value = 1, message = PRAZO_INVALIDO) @Max(value = 365, message = PRAZO_INVALIDO) Integer prazoEntregaDias,
        @Pattern(regexp = DE_1_A_200, message = DE_1_A_200_INVALIDO) String condicoesPagamento, @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes,
        @NotEmpty(message = SEM_LINHAS) @Size(max = 200, message = LINHAS_A_MAIS) List<@NotNull(message = FALTA) @Valid NovoPreco> linhas) {

        NovaResposta {
            condicoesPagamento = aparar(condicoesPagamento);
            observacoes = aparar(observacoes);
        }

        Cotacoes.Resposta lida() {
            semRepetir(linhas.stream().map(NovoPreco::ordem).toList());
            return new Cotacoes.Resposta(prazoEntregaDias, condicoesPagamento, observacoes,
                linhas.stream().map(l -> new Cotacoes.Preco(l.ordem(), dinheiro(l.precoUnitario()), l.prazoEntregaDias(), l.marca(), l.observacoes())).toList());
        }
    }

    record Adjudicacao(@NotNull(message = FALTA) UUID fornecedor) {}

    private final Cotacoes cotacoes;

    OperacoesDeCotacoes(Cotacoes cotacoes) {
        this.cotacoes = cotacoes;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = COMPRAS, permissao = "compras:ver")
    Cotacoes.Pagina listarCotacoes(@Valid @ModelAttribute Filtro filtro, @RequestParam(required = false) Cotacoes.Filtrado estado, @RequestParam(required = false) UUID requisicao) {
        return cotacoes.listar(filtro, estado, requisicao);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = COMPRAS, permissao = "compras:cotacao:criar")
    Cotacao criarCotacao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovaCotacao p) {
        return cotacoes.criar(p.id(), p.lida(), autor.id());
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = COMPRAS, permissao = "compras:ver")
    Cotacao consultarCotacao(@PathVariable UUID id) {
        return cotacoes.consultar(id);
    }

    @PostMapping("/{id}/envio")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:cotacao:enviar")
    Cotacao enviarCotacao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return cotacoes.enviar(id, autor.id());
    }

    @PutMapping("/{id}/respostas/{fornecedor}")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:cotacao:resposta")
    Cotacao registarRespostaDaCotacao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @PathVariable UUID fornecedor, @Valid @RequestBody NovaResposta p) {
        return cotacoes.responder(id, fornecedor, p.lida(), autor.id());
    }

    @PostMapping("/{id}/adjudicacao")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:cotacao:adjudicar")
    Cotacao adjudicarCotacao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Adjudicacao p) {
        return cotacoes.adjudicar(id, p.fornecedor(), autor.id());
    }

    @PostMapping("/{id}/cancelamento")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:cotacao:cancelar")
    Cotacao cancelarCotacao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Motivo p) {
        return cotacoes.cancelar(id, p.motivo(), autor.id());
    }
}
