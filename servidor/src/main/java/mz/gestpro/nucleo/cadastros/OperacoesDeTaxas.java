package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.MANUTENCAO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.util.List;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class OperacoesDeTaxas {
    record Ficheiro(@NotNull(message = Campos.FALTA) @Size(max = 20_000, message = "É demasiado grande.") String ficheiro) {}

    private final TaxasDeIvaNaBase taxas;
    private final Clock clock;

    OperacoesDeTaxas(TaxasDeIvaNaBase taxas, Clock clock) {
        this.taxas = taxas;
        this.clock = clock;
    }

    @GetMapping("/taxas-iva")
    @Operacao(classe = CONSULTA, modulo = NUCLEO)
    List<String> listarTaxasDeIva() {
        return taxas.vigentes(clock.instant()).stream().map(TaxasDeIvaNaBase::texto).toList();
    }

    @GetMapping("/taxas")
    @Operacao(classe = CONSULTA, modulo = NUCLEO)
    TaxasDeIvaNaBase.Taxas consultarTaxas() {
        return taxas.consultar();
    }

    /** Do Núcleo, e não com uma permissão da Faturação: essas desaparecem com o módulo desligado, e os documentos ficam. */
    @GetMapping("/taxas/documentos-afectados")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "core_tenancy:ver")
    TaxasDeIvaNaBase.Afectados listarDocumentosAfectados(@Valid @ModelAttribute Filtro filtro) {
        return taxas.afectados(filtro.numero());
    }

    @PutMapping("/taxas")
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "core_tenancy:configurar")
    TaxasDeIvaNaBase.Importadas importarTaxas(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody Ficheiro pedido) {
        return taxas.importar(pedido.ficheiro(), autor.id());
    }
}
