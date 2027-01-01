package mz.gestpro.inventario;

import static mz.gestpro.contratos.Modulo.INVENTARIO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.inventario.StockNaBase.Movimento;
import mz.gestpro.inventario.StockNaBase.Razao;
import mz.gestpro.inventario.StockNaBase.Tipo;
import mz.gestpro.nucleo.Importacoes;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/stock")
class OperacoesDeStock {
    record EntradaDeStock(@NotNull(message = Campos.FALTA) UUID id, @NotNull(message = Campos.FALTA) UUID produto, @NotNull(message = Campos.FALTA) UUID armazem,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.QUANTIDADE, message = Campos.QUANTIDADE_INVALIDA) String quantidade,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = "Manual|StockInicial", message = "Escolha Manual ou StockInicial.") String razao,
        @Pattern(regexp = Campos.MOTIVO, message = Campos.MOTIVO_INVALIDO) String motivo,
        @Pattern(regexp = "[0-9]{1,12}(\\.[0-9]{1,6})?", message = "Indique um valor com até 6 casas decimais.") String custoUnitario) {

        EntradaDeStock {
            motivo = Campos.aparar(motivo);
        }
    }

    record SaidaDeStock(@NotNull(message = Campos.FALTA) UUID id, @NotNull(message = Campos.FALTA) UUID produto, @NotNull(message = Campos.FALTA) UUID armazem,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.QUANTIDADE, message = Campos.QUANTIDADE_INVALIDA) String quantidade,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = "Manual|Perda", message = "Escolha Manual ou Perda.") String razao,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.MOTIVO, message = Campos.MOTIVO_INVALIDO) String motivo) {

        SaidaDeStock {
            motivo = Campos.aparar(motivo);
        }
    }

    record TransferenciaDeStock(@NotNull(message = Campos.FALTA) UUID id, @NotNull(message = Campos.FALTA) UUID produto, @NotNull(message = Campos.FALTA) UUID origem,
        @NotNull(message = Campos.FALTA) UUID destino,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.QUANTIDADE, message = Campos.QUANTIDADE_INVALIDA) String quantidade,
        @NotNull(message = Campos.FALTA) @Pattern(regexp = Campos.MOTIVO, message = Campos.MOTIVO_INVALIDO) String motivo) {

        TransferenciaDeStock {
            motivo = Campos.aparar(motivo);
        }
    }

    private final StockNaBase stock;
    private final ConsultasDeStock consultas;
    private final ImportacaoDeStock importacao;

    OperacoesDeStock(StockNaBase stock, ConsultasDeStock consultas, ImportacaoDeStock importacao) {
        this.stock = stock;
        this.consultas = consultas;
        this.importacao = importacao;
    }

    @GetMapping("/saldos")
    @Operacao(classe = CONSULTA, modulo = INVENTARIO, permissao = "inventario:ver")
    ConsultasDeStock.PaginaSaldos listarSaldos(@Valid @ModelAttribute Campos.Filtro filtro, @RequestParam(required = false) UUID armazem) {
        return consultas.saldos(filtro.pesquisa(), armazem, filtro.saltar());
    }

    @GetMapping("/alertas")
    @Operacao(classe = CONSULTA, modulo = INVENTARIO, permissao = "inventario:ver")
    ConsultasDeStock.Alertas listarAlertasDeStock() {
        return consultas.alertas();
    }

    @GetMapping("/movimentos")
    @Operacao(classe = CONSULTA, modulo = INVENTARIO, permissao = "inventario:ver")
    ConsultasDeStock.PaginaMovimentos listarMovimentosDeStock(@Valid @ModelAttribute Campos.Filtro filtro, @RequestParam(required = false) UUID produto,
            @RequestParam(required = false) UUID armazem) {
        return consultas.movimentos(produto, armazem, filtro.saltar());
    }

    @PostMapping("/entradas")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:movimentar")
    ConsultasDeStock.Saldo registarEntradaDeStock(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody EntradaDeStock p) {
        var razao = Razao.valueOf(p.razao());
        if (p.custoUnitario() != null && razao != Razao.StockInicial) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        stock.registar(p.id(), autor.id(), new Movimento(Tipo.ENTRADA, p.produto(), p.armazem(), new BigDecimal(p.quantidade()), razao, p.motivo(),
            p.custoUnitario() == null ? null : new BigDecimal(p.custoUnitario())));
        return consultas.saldo(p.produto(), p.armazem());
    }

    @PostMapping("/saidas")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:movimentar")
    ConsultasDeStock.Saldo registarSaidaDeStock(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody SaidaDeStock p) {
        stock.registar(p.id(), autor.id(), new Movimento(Tipo.SAIDA, p.produto(), p.armazem(), new BigDecimal(p.quantidade()), Razao.valueOf(p.razao()), p.motivo()));
        return consultas.saldo(p.produto(), p.armazem());
    }

    @PostMapping("/transferencias")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:movimentar")
    void transferirStock(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody TransferenciaDeStock p) {
        if (p.origem().equals(p.destino())) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var quantidade = new BigDecimal(p.quantidade());
        stock.registar(p.id(), autor.id(), new Movimento(Tipo.TRANSFERENCIA_SAIDA, p.produto(), p.origem(), quantidade, Razao.Manual, p.motivo()),
            new Movimento(Tipo.TRANSFERENCIA_ENTRADA, p.produto(), p.destino(), quantidade, Razao.Manual, p.motivo()));
    }

    @PostMapping("/importacao")
    @Operacao(classe = ESCRITA, modulo = INVENTARIO, permissao = "inventario:movimentar")
    Importacoes.Resultado importarStockInicial(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody Importacoes.Pedido pedido) {
        return importacao.importar(pedido, autor.id());
    }
}
