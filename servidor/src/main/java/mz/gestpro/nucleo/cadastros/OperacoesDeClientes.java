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
@RequestMapping("/api/v1/clientes")
class OperacoesDeClientes {
    record DadosDoCliente(
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_2_A_200, message = "Use 2 a 200 caracteres, sem o carácter nulo.") String nome,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = "FISICA|JURIDICA|REVENDEDOR", message = "Escolha FISICA, JURIDICA ou REVENDEDOR.") String tipo,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.NUIT, message = Campos.NUIT_INVALIDO) String nuit,
        @Pattern(regexp = Campos.EMAIL, message = Campos.EMAIL_INVALIDO) String email,
        @Pattern(regexp = Campos.ATE_20, message = "No máximo 20 caracteres, sem o carácter nulo.") String telefone,
        @Pattern(regexp = Campos.ATE_200, message = "No máximo 200 caracteres, sem o carácter nulo.") String endereco,
        @Pattern(regexp = Campos.ATE_100, message = "No máximo 100 caracteres, sem o carácter nulo.") String cidade,
        @NotNull(message = Campos.FALTA) @DecimalMin(value = "0", message = Campos.DIAS) @DecimalMax(value = "365", message = Campos.DIAS)
        @Digits(integer = 3, fraction = 0, message = Campos.DIAS) BigDecimal diasPagamento,
        @Pattern(regexp = "[0-9]{1,12}(\\.[0-9]{1,2})?", message = "Indique um valor com até 2 casas decimais.") String limiteCredito) {

        DadosDoCliente {
            nome = Campos.aparar(nome);
            tipo = Campos.aparar(tipo);
            nuit = Campos.aparar(nuit);
            email = Campos.aparar(email);
            telefone = Campos.aparar(telefone);
            endereco = Campos.aparar(endereco);
            cidade = Campos.aparar(cidade);
        }
    }

    private final ClientesNaBase clientes;

    OperacoesDeClientes(ClientesNaBase clientes) {
        this.clientes = clientes;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "clientes:ver")
    ClientesNaBase.Pagina listarClientes(@Valid @ModelAttribute Filtro filtro) {
        return clientes.listar(filtro.pesquisa(), filtro.numero());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "clientes:criar")
    ClientesNaBase.Cliente criarCliente(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody DadosDoCliente dados) {
        return clientes.criar(dados, autor.id());
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "clientes:ver")
    ClientesNaBase.Cliente consultarCliente(@PathVariable UUID id) {
        return clientes.consultar(id);
    }

    @PutMapping("/{id}")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "clientes:editar")
    ClientesNaBase.Cliente alterarCliente(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody DadosDoCliente dados) {
        return clientes.alterar(id, dados, autor.id());
    }

    @PutMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "clientes:desativar")
    void activarCliente(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        clientes.activar(id, true, null, autor.id());
    }

    @DeleteMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "clientes:desativar")
    void desactivarCliente(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id,
            @Valid @RequestBody(required = false) Desactivacao pedido) {
        clientes.activar(id, false, pedido == null ? null : pedido.motivo(), autor.id());
    }
}
