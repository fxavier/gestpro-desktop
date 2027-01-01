package mz.gestpro.inventario;

import static mz.gestpro.contratos.Modulo.INVENTARIO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ENCERRAMENTO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.util.UUID;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/contagens")
class OperacoesDeContagens {
    record NovaContagem(@NotNull(message = Campos.FALTA) UUID armazem, UUID categoria, @NotNull(message = Campos.FALTA) Boolean cega,
        @Pattern(regexp = Campos.CARACTER + "{0,2000}", message = "No máximo 2000 caracteres, sem o carácter nulo.") String observacoes) {

        NovaContagem {
            observacoes = Campos.aparar(observacoes);
        }
    }

    record ItemContado(@NotNull(message = Campos.FALTA) UUID id, @NotNull(message = Campos.FALTA)
        @Pattern(regexp = Campos.QUANTIDADE_OU_ZERO, message = "Indique uma quantidade com até 4 casas decimais.") String quantidade) {}

    record Justificacao(@NotNull(message = Campos.FALTA)
        @Pattern(regexp = Campos.CARACTER + "{5,2000}", message = "Use 5 a 2000 caracteres, sem o carácter nulo.") String justificacao) {

        Justificacao {
            justificacao = Campos.aparar(justificacao);
        }
    }

    record Motivo(@NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.CARACTER + "{5,500}", message = "Use 5 a 500 caracteres, sem o carácter nulo.") String motivo) {
        Motivo {
            motivo = Campos.aparar(motivo);
        }
    }

    private final Contagens contagens;

    OperacoesDeContagens(Contagens contagens) {
        this.contagens = contagens;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = INVENTARIO, permissao = "inventario:contagens:ver")
    Contagens.Pagina listarContagens(@Valid @ModelAttribute Campos.Filtro filtro) {
        return contagens.listar(filtro.saltar());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:contagens:abrir")
    Contagens.Contagem abrirContagem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovaContagem p) {
        return contagens.abrir(p.armazem(), p.categoria(), p.cega(), p.observacoes(), autor.id());
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = INVENTARIO, permissao = "inventario:contagens:ver")
    Contagens.Contagem consultarContagem(@PathVariable UUID id) {
        return contagens.consultar(id);
    }

    @PutMapping("/{id}/itens/{produto}")
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:contagens:registar")
    Contagens.Item contarItem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @PathVariable UUID produto, @Valid @RequestBody ItemContado p) {
        return contagens.contar(id, p.id(), produto, new BigDecimal(p.quantidade()), autor.id());
    }

    @PutMapping("/{id}/itens/{produto}/justificacao")
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:contagens:justificar")
    Contagens.Item justificarItem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @PathVariable UUID produto, @Valid @RequestBody Justificacao p) {
        return contagens.justificar(id, produto, p.justificacao(), autor.id());
    }

    @PostMapping("/{id}/reconciliacao")
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:contagens:reconciliar")
    Contagens.Contagem reconciliarContagem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return contagens.reconciliar(id, autor);
    }

    @PostMapping("/{id}/conclusao")
    @Operacao(classe = ENCERRAMENTO, modulo = INVENTARIO, permissao = "inventario:contagens:concluir")
    Contagens.Contagem concluirContagem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return contagens.concluir(id, autor.id());
    }

    @PostMapping("/{id}/cancelamento")
    @Operacao(classe = ENCERRAMENTO, modulo = INVENTARIO, permissao = "inventario:contagens:cancelar")
    Contagens.Contagem cancelarContagem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Motivo p) {
        return contagens.cancelar(id, p.motivo(), autor.id());
    }
}
