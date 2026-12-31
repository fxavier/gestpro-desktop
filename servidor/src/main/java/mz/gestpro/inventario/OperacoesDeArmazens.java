package mz.gestpro.inventario;

import mz.gestpro.contratos.UtilizadorAutenticado;
import org.springframework.web.bind.annotation.RequestAttribute;
import static mz.gestpro.contratos.Modulo.INVENTARIO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import mz.gestpro.contratos.Operacao;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/armazens")
class OperacoesDeArmazens {
    record DadosDoArmazem(
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.CARACTER + "{1,20}", message = "No máximo 20 caracteres, sem o carácter nulo.") String codigo,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.CARACTER + "{1,100}", message = "No máximo 100 caracteres, sem o carácter nulo.") String nome,
        @Pattern(regexp = Campos.CARACTER + "{0,200}", message = "No máximo 200 caracteres, sem o carácter nulo.") String endereco) {

        DadosDoArmazem {
            codigo = Campos.aparar(codigo);
            nome = Campos.aparar(nome);
            endereco = Campos.aparar(endereco);
        }
    }

    private final ArmazensNaBase armazens;

    OperacoesDeArmazens(ArmazensNaBase armazens) {
        this.armazens = armazens;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = INVENTARIO, permissao = "inventario:ver")
    ArmazensNaBase.Lista listarArmazens() {
        return armazens.listar();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:configurar")
    ArmazensNaBase.Armazem criarArmazem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody DadosDoArmazem dados) {
        return armazens.criar(dados, autor.id());
    }

    @PutMapping("/{id}")
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:configurar")
    ArmazensNaBase.Armazem alterarArmazem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody DadosDoArmazem dados) {
        return armazens.alterar(id, dados, autor.id());
    }

    @PutMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:configurar")
    void activarArmazem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        armazens.activar(id, autor.id());
    }

    @DeleteMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:configurar")
    void desactivarArmazem(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        armazens.desactivar(id, autor.id());
    }
}
