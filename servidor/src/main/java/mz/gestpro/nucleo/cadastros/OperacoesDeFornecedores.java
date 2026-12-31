package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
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
@RequestMapping("/api/v1/fornecedores")
class OperacoesDeFornecedores {
    record DadosDoFornecedor(
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_1_A_20, message = "No máximo 20 caracteres, sem o carácter nulo.") String codigo,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_2_A_200, message = "Use 2 a 200 caracteres, sem o carácter nulo.") String nome,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = "FISICA|JURIDICA", message = "Escolha FISICA ou JURIDICA.") String tipo,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.NUIT, message = Campos.NUIT_INVALIDO) String nuit,
        @Pattern(regexp = Campos.EMAIL, message = Campos.EMAIL_INVALIDO) String email,
        @Pattern(regexp = Campos.ATE_20, message = "No máximo 20 caracteres, sem o carácter nulo.") String telefone,
        @Pattern(regexp = Campos.ATE_200, message = "No máximo 200 caracteres, sem o carácter nulo.") String endereco,
        @Pattern(regexp = Campos.ATE_100, message = "No máximo 100 caracteres, sem o carácter nulo.") String cidade,
        @NotNull(message = Campos.FALTA) @DecimalMin(value = "0", message = Campos.DIAS) @DecimalMax(value = "365", message = Campos.DIAS)
        @Digits(integer = 3, fraction = 0, message = Campos.DIAS) BigDecimal diasPagamento) {

        DadosDoFornecedor {
            codigo = Campos.aparar(codigo);
            nome = Campos.aparar(nome);
            tipo = Campos.aparar(tipo);
            nuit = Campos.aparar(nuit);
            email = Campos.aparar(email);
            telefone = Campos.aparar(telefone);
            endereco = Campos.aparar(endereco);
            cidade = Campos.aparar(cidade);
        }
    }

    private final FornecedoresNaBase fornecedores;

    OperacoesDeFornecedores(FornecedoresNaBase fornecedores) {
        this.fornecedores = fornecedores;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "fornecedores:ver")
    FornecedoresNaBase.Pagina listarFornecedores(@Valid @ModelAttribute Filtro filtro) {
        return fornecedores.listar(filtro.pesquisa(), filtro.numero());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "fornecedores:criar")
    FornecedoresNaBase.Fornecedor criarFornecedor(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody DadosDoFornecedor dados) {
        return fornecedores.criar(dados, autor.id());
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "fornecedores:ver")
    FornecedoresNaBase.Fornecedor consultarFornecedor(@PathVariable UUID id) {
        return fornecedores.consultar(id);
    }

    @PutMapping("/{id}")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "fornecedores:editar")
    FornecedoresNaBase.Fornecedor alterarFornecedor(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody DadosDoFornecedor dados) {
        return fornecedores.alterar(id, dados, autor.id());
    }

    @PutMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "fornecedores:arquivar")
    void activarFornecedor(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        fornecedores.activar(id, true, null, autor.id());
    }

    @DeleteMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "fornecedores:arquivar")
    void desactivarFornecedor(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id,
            @Valid @RequestBody(required = false) Desactivacao pedido) {
        fornecedores.activar(id, false, pedido == null ? null : pedido.motivo(), autor.id());
    }
}
