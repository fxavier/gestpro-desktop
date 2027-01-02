package mz.gestpro.compras;

import static mz.gestpro.compras.Campos.*;
import static mz.gestpro.contratos.Modulo.COMPRAS;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.EMISSAO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import mz.gestpro.compras.Requisicoes.Cabecalho;
import mz.gestpro.compras.Requisicoes.Estado;
import mz.gestpro.compras.Requisicoes.Linha;
import mz.gestpro.compras.Requisicoes.Prioridade;
import mz.gestpro.compras.Requisicoes.Requisicao;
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
@RequestMapping("/api/v1/compras/requisicoes")
class OperacoesDeRequisicoes {
    record NovaLinha(UUID produto, @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_500, message = DE_1_A_500_INVALIDO) String descricao,
        @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_30, message = DE_1_A_30_INVALIDO) String unidadeMedida, @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE, message = QUANTIDADE_INVALIDA) String quantidade,
        @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = PRECO_INVALIDO) String precoEstimado, @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes) {

        NovaLinha {
            descricao = aparar(descricao);
            unidadeMedida = aparar(unidadeMedida);
            observacoes = aparar(observacoes);
        }

        Linha lida() {
            return new Linha(produto, descricao, unidadeMedida, Campos.quantidade(quantidade), dinheiro(precoEstimado), observacoes);
        }
    }

    record NovaRequisicao(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) Instant data, @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_100, message = DE_1_A_100_INVALIDO) String departamento,
        Prioridade prioridade, @NotNull(message = FALTA) @Pattern(regexp = DE_10_A_2000, message = DE_10_A_2000_INVALIDO) String justificacao, LocalDate entregaDesejada,
        @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes,
        @NotEmpty(message = SEM_LINHAS) @Size(max = 200, message = LINHAS_A_MAIS) List<@NotNull(message = FALTA) @Valid NovaLinha> linhas) {

        NovaRequisicao {
            departamento = aparar(departamento);
            justificacao = aparar(justificacao);
            observacoes = aparar(observacoes);
        }
    }

    record DadosDaRequisicao(@NotNull(message = FALTA) Instant data, @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_100, message = DE_1_A_100_INVALIDO) String departamento, Prioridade prioridade,
        @NotNull(message = FALTA) @Pattern(regexp = DE_10_A_2000, message = DE_10_A_2000_INVALIDO) String justificacao, LocalDate entregaDesejada,
        @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes) {

        DadosDaRequisicao {
            departamento = aparar(departamento);
            justificacao = aparar(justificacao);
            observacoes = aparar(observacoes);
        }
    }

    private final Requisicoes requisicoes;

    OperacoesDeRequisicoes(Requisicoes requisicoes) {
        this.requisicoes = requisicoes;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = COMPRAS, permissao = "compras:ver")
    Requisicoes.Pagina listarRequisicoes(@Valid @ModelAttribute Filtro filtro, @RequestParam(required = false) Estado estado, @RequestParam(required = false) Prioridade prioridade) {
        return requisicoes.listar(filtro, estado, prioridade);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = COMPRAS, permissao = "compras:requisicao:criar")
    Requisicao criarRequisicao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovaRequisicao p) {
        return requisicoes.criar(p.id(), cabecalho(p.data(), p.departamento(), p.prioridade(), p.justificacao(), p.entregaDesejada(), p.observacoes()), p.linhas().stream().map(NovaLinha::lida).toList(), autor);
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = COMPRAS, permissao = "compras:ver")
    Requisicao consultarRequisicao(@PathVariable UUID id) {
        return requisicoes.consultar(id);
    }

    @PutMapping("/{id}")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:requisicao:editar")
    Requisicao alterarRequisicao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody DadosDaRequisicao p) {
        return requisicoes.alterar(id, cabecalho(p.data(), p.departamento(), p.prioridade(), p.justificacao(), p.entregaDesejada(), p.observacoes()), autor.id());
    }

    @PostMapping("/{id}/submissao")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:requisicao:submeter")
    Requisicao submeterRequisicao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return requisicoes.submeter(id, autor.id());
    }

    @PostMapping("/{id}/decisao")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:aprovacao:decidir")
    Requisicao decidirRequisicao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Decisao p) {
        return requisicoes.decidir(id, p.lida(), autor.id());
    }

    @PostMapping("/{id}/cancelamento")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:requisicao:cancelar")
    Requisicao cancelarRequisicao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Motivo p) {
        return requisicoes.cancelar(id, p.motivo(), autor.id());
    }

    private static Cabecalho cabecalho(Instant data, String departamento, Prioridade prioridade, String justificacao, LocalDate entregaDesejada, String observacoes) {
        return new Cabecalho(instante(data), departamento, Objects.requireNonNullElse(prioridade, Prioridade.MEDIA), justificacao, dia(entregaDesejada), observacoes);
    }
}
