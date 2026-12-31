package mz.gestpro.nucleo.cadastros;

import mz.gestpro.contratos.UtilizadorAutenticado;
import org.springframework.web.bind.annotation.RequestAttribute;
import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import mz.gestpro.contratos.Operacao;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/empresa")
class OperacoesDaEmpresa {
    record DadosDaEmpresa(
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_1_A_200, message = "No máximo 200 caracteres, sem o carácter nulo.") String endereco,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_1_A_100, message = "No máximo 100 caracteres, sem o carácter nulo.") String cidade,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.DE_1_A_100, message = "No máximo 100 caracteres, sem o carácter nulo.") String provincia,
        @Pattern(regexp = Campos.ATE_20, message = "No máximo 20 caracteres, sem o carácter nulo.") String telefone,
        @Pattern(regexp = Campos.EMAIL, message = Campos.EMAIL_INVALIDO) String email,
        @NotNull(message = Campos.FALTA)
        @Pattern(regexp = "NORMAL|SIMPLIFICADO|ISENTO", message = "Escolha NORMAL, SIMPLIFICADO ou ISENTO.") String regimeIva) {

        DadosDaEmpresa {
            endereco = Campos.aparar(endereco);
            cidade = Campos.aparar(cidade);
            provincia = Campos.aparar(provincia);
            telefone = Campos.aparar(telefone);
            email = Campos.aparar(email);
            regimeIva = Campos.aparar(regimeIva);
        }
    }

    private final EmpresasNaBase empresas;

    OperacoesDaEmpresa(EmpresasNaBase empresas) {
        this.empresas = empresas;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "core_tenancy:ver")
    EmpresasNaBase.Empresa consultarEmpresa() {
        return empresas.consultar();
    }

    @PutMapping
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "core_tenancy:configurar")
    EmpresasNaBase.Empresa preencherEmpresa(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody DadosDaEmpresa dados) {
        return empresas.preencher(dados, autor.id());
    }
}
