package mz.gestpro.nucleo.auditoria;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import mz.gestpro.contratos.Operacao;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OperacoesDeAuditoria {
    record Filtro(
        @Pattern(regexp = "[^\\x00\\p{Cs}]{0,50}", message = "No máximo 50 caracteres, sem o carácter nulo.") String entidade,
        @Pattern(regexp = "[^\\x00\\p{Cs}]{0,50}", message = "No máximo 50 caracteres, sem o carácter nulo.") String entidadeId,
        @Pattern(regexp = "100000|[0-9]{1,5}", message = "Tem de ser um número de 0 a 100000.") String pagina) {}

    private final AuditoriaNaBase auditoria;

    OperacoesDeAuditoria(AuditoriaNaBase auditoria) {
        this.auditoria = auditoria;
    }

    @GetMapping("/api/v1/auditoria")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "admin:ver_auditoria")
    AuditoriaNaBase.Pagina listarAuditoria(@Valid @ModelAttribute Filtro f) {
        return auditoria.listar(f.entidade(), f.entidadeId(), f.pagina() == null ? 0 : Integer.parseInt(f.pagina()));
    }
}
