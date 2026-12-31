package mz.gestpro.nucleo.series;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.MANUTENCAO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/series")
class OperacoesDeSeries {
    record Pedido(@NotNull(message = "Falta preencher.") DecisaoDasSeries.Decisao decisao) {}

    private final DecisaoDasSeries series;

    OperacoesDeSeries(DecisaoDasSeries series) {
        this.series = series;
    }

    @GetMapping("/registo")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "core_tenancy:ver", transaccaoPropria = true)
    DecisaoDasSeries.Estado consultarRegistoDeSeries() {
        return series.consultar();
    }

    @PostMapping("/decisao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "core_tenancy:configurar", transaccaoPropria = true)
    void decidirSeries(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody Pedido pedido) {
        series.decidir(pedido.decisao(), autor.id());
    }
}
