package mz.gestpro.faturacao;

import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.MANUTENCAO;
import static mz.gestpro.faturacao.Campos.FALTA;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.Impressoes.Pedida;
import mz.gestpro.faturacao.Impressoes.Resultado;
import mz.gestpro.nucleo.Talao;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Talões dos documentos fiscais e o registo do que se imprimiu. São MANUTENCAO: em Leitura, o cliente imprime os seus documentos. */
@RestController
@RequestMapping("/api/v1")
class OperacoesDeImpressao {
    record PedidoDeImpressao(@NotNull(message = FALTA) UUID id, int colunas, Talao.PaginaDeCodigo paginaDeCodigo) {
        Talao.Impressora impressora() {
            return new Talao.Impressora(colunas, paginaDeCodigo);
        }
    }

    record ResultadoDeImpressao(@NotNull(message = FALTA) Resultado resultado, @Size(min = 1, max = 200, message = "Tem de ter entre 1 e 200 caracteres.") String motivo) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Impressao(UUID id, String formato, boolean segundaVia, UUID pedidaPor, UUID posto, Instant pedidaEm, String resultado, String motivo, UUID registadoPor, Instant registadoEm) {}

    record PaginaImpressoes(List<Impressao> itens, int total) {}

    private final Impressoes impressoes;

    OperacoesDeImpressao(Impressoes impressoes) {
        this.impressoes = impressoes;
    }

    @PostMapping("/faturas/{id}/impressoes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = MANUTENCAO, modulo = Modulo.FATURACAO, permissao = "faturacao:ver", porPin = true)
    Pedida imprimirDocumento(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody PedidoDeImpressao p) {
        return impressoes.imprimir(Especie.FATURA, id, p.id(), p.impressora(), autor);
    }

    @PostMapping("/notas-credito/{id}/impressoes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = MANUTENCAO, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura", porPin = true)
    Pedida imprimirNotaDeCredito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody PedidoDeImpressao p) {
        return impressoes.imprimir(Especie.NOTA_CREDITO, id, p.id(), p.impressora(), autor);
    }

    @PostMapping("/notas-debito/{id}/impressoes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = MANUTENCAO, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura", porPin = true)
    Pedida imprimirNotaDeDebito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody PedidoDeImpressao p) {
        return impressoes.imprimir(Especie.NOTA_DEBITO, id, p.id(), p.impressora(), autor);
    }

    @PutMapping("/impressoes/{id}/resultado")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = Modulo.FATURACAO, permissao = "faturacao:ver", porPin = true)
    void registarResultado(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody ResultadoDeImpressao p) {
        impressoes.concluir(id, p.resultado(), Campos.guardavel(p.motivo()), autor);
    }

    @GetMapping("/faturas/{id}/impressoes")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:ver")
    PaginaImpressoes listarImpressoes(@PathVariable UUID id, @RequestParam(defaultValue = "0") int pagina) {
        return listar(Especie.FATURA, id, pagina);
    }

    @GetMapping("/notas-credito/{id}/impressoes")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    PaginaImpressoes listarImpressoesDaNotaDeCredito(@PathVariable UUID id, @RequestParam(defaultValue = "0") int pagina) {
        return listar(Especie.NOTA_CREDITO, id, pagina);
    }

    @GetMapping("/notas-debito/{id}/impressoes")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    PaginaImpressoes listarImpressoesDaNotaDeDebito(@PathVariable UUID id, @RequestParam(defaultValue = "0") int pagina) {
        return listar(Especie.NOTA_DEBITO, id, pagina);
    }

    private PaginaImpressoes listar(Especie especie, UUID documento, int pagina) {
        Campos.pagina(pagina);
        var p = impressoes.listar(especie, documento, pagina);
        return new PaginaImpressoes(p.itens().stream().map(r -> {
            var i = r.pedido();
            var fim = r.resultado();
            return new Impressao(i.getId(), i.getFormato(), i.getSegundaVia(), i.getPedidaPor(), i.getPosto(), instante(i.getPedidaEm()), fim.getResultado(), fim.getMotivo(), fim.getRegistadoPor(),
                instante(fim.getRegistadoEm()));
        }).toList(), p.total());
    }

    /** O contrato pára nos milissegundos. */
    private static Instant instante(Instant i) {
        return i == null ? null : i.truncatedTo(ChronoUnit.MILLIS);
    }
}
