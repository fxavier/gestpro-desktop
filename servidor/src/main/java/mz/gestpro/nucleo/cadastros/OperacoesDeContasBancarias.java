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
import mz.gestpro.nucleo.ContasBancarias.Tipo;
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
@RequestMapping("/api/v1/contas-bancarias")
class OperacoesDeContasBancarias {
    record DadosDaContaBancaria(
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_1_A_100, message = "No máximo 100 caracteres, sem o carácter nulo.") String nome,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = "BANCO|CARTEIRA_MOVEL", message = "Escolha BANCO ou CARTEIRA_MOVEL.") String tipo,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = "12[0-9]{0,8}", message = "Indique o código de uma conta de depósitos (12), só com algarismos.") String conta) {

        DadosDaContaBancaria {
            nome = Campos.aparar(nome);
            tipo = Campos.aparar(tipo);
            conta = Campos.aparar(conta);
        }
    }

    private final ContasBancariasNaBase contas;

    OperacoesDeContasBancarias(ContasBancariasNaBase contas) {
        this.contas = contas;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "financas:banca:contas:leitura")
    ContasBancariasNaBase.Lista listarContasBancarias() {
        return contas.listar();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:banca:contas:escrita")
    ContasBancariasNaBase.ContaBancaria criarContaBancaria(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody DadosDaContaBancaria d) {
        return contas.consultar(contas.criar(d.nome(), Tipo.valueOf(d.tipo()), d.conta(), autor.id()));
    }

    @PutMapping("/{id}")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:banca:contas:escrita")
    ContasBancariasNaBase.ContaBancaria alterarContaBancaria(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id,
            @Valid @RequestBody DadosDaContaBancaria d) {
        return contas.alterar(id, d.nome(), Tipo.valueOf(d.tipo()), d.conta(), autor.id());
    }

    @PutMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:banca:contas:escrita")
    void activarContaBancaria(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        contas.activar(id, true, autor.id());
    }

    @DeleteMapping("/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:banca:contas:escrita")
    void desactivarContaBancaria(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        contas.activar(id, false, autor.id());
    }
}
