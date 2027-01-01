package mz.gestpro.caixa;

import static mz.gestpro.contratos.Modulo.CAIXA;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ENCERRAMENTO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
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
@RequestMapping("/api/v1/terminais-pos")
class OperacoesDeTerminais {
    record DadosDoTerminal(
        @NotNull(message = Texto.FALTA) @Pattern(regexp = Texto.CARACTER + "{1,20}", message = "No máximo 20 caracteres, sem o carácter nulo.") String codigo,
        @NotNull(message = Texto.FALTA) @Pattern(regexp = Texto.CARACTER + "{1,100}", message = "No máximo 100 caracteres, sem o carácter nulo.") String nome) {

        DadosDoTerminal {
            codigo = Texto.aparar(codigo);
            nome = Texto.aparar(nome);
        }
    }

    /** Sem {@code posto}, o Terminal fica sem nenhum. */
    record PostoDoTerminal(UUID posto) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Terminal(UUID id, String codigo, String nome, boolean activo, UUID caixaAberto, UUID posto, boolean destePosto) {}

    record Lista(List<Terminal> itens) {}

    private final TerminaisPos terminais;

    OperacoesDeTerminais(TerminaisPos terminais) {
        this.terminais = terminais;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = CAIXA, permissao = "caixa:leitura", porPin = true)
    Lista listarTerminais(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor) {
        return new Lista(terminais.listar().stream().map(t -> paraFora(t, autor)).toList());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = CAIXA, permissao = "caixa:configurar")
    Terminal criarTerminal(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody DadosDoTerminal d) {
        return paraFora(terminais.criar(d.codigo(), d.nome(), autor.id()), autor);
    }

    @PutMapping("/{id}")
    @Operacao(classe = ESCRITA, modulo = CAIXA, permissao = "caixa:configurar")
    Terminal alterarTerminal(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id,
        @Valid @RequestBody DadosDoTerminal d) {
        return paraFora(terminais.alterar(id, d.codigo(), d.nome(), autor.id()), autor);
    }

    @PutMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = CAIXA, permissao = "caixa:configurar")
    void activarTerminal(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        terminais.activar(id, true, autor.id());
    }

    @DeleteMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = CAIXA, permissao = "caixa:configurar")
    void desactivarTerminal(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        terminais.activar(id, false, autor.id());
    }

    @PutMapping("/{id}/posto")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ENCERRAMENTO, modulo = CAIXA, permissao = "caixa:configurar")
    void ligarTerminalAoPosto(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @RequestBody PostoDoTerminal p) {
        terminais.ligar(id, p.posto(), autor.id());
    }

    private static Terminal paraFora(TerminaisPos.Terminal t, UtilizadorAutenticado autor) {
        return new Terminal(t.id(), t.codigo(), t.nome(), t.activo(), t.caixaAberto(), t.posto(), autor.posto().equals(t.posto()));
    }
}
