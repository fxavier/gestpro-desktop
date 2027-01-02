package mz.gestpro.compras;

import static mz.gestpro.compras.Campos.*;
import static mz.gestpro.contratos.Modulo.COMPRAS;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.EMISSAO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import mz.gestpro.compras.Pedidos.Cabecalho;
import mz.gestpro.compras.Pedidos.Estado;
import mz.gestpro.compras.Pedidos.Linha;
import mz.gestpro.compras.Pedidos.Pedido;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/compras/pedidos")
class OperacoesDePedidos {
    record NovaLinha(UUID produto, @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_500, message = DE_1_A_500_INVALIDO) String descricao,
        @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_30, message = DE_1_A_30_INVALIDO) String unidadeMedida, @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE, message = QUANTIDADE_INVALIDA) String quantidade,
        @NotNull(message = FALTA) @Pattern(regexp = PRECO_POSITIVO, message = PRECO_POSITIVO_INVALIDO) String precoUnitario, @Pattern(regexp = PRECO, message = PRECO_INVALIDO) String desconto,
        @Pattern(regexp = TAXA, message = TAXA_INVALIDA) String taxaIva, @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes) {

        NovaLinha {
            descricao = aparar(descricao);
            unidadeMedida = aparar(unidadeMedida);
            observacoes = aparar(observacoes);
        }

        Linha lida() {
            if ((produto == null) != (taxaIva != null)) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
            return new Linha(produto, descricao, unidadeMedida, Campos.quantidade(quantidade), dinheiro(precoUnitario), dinheiro(desconto == null ? "0" : desconto),
                taxaIva == null ? null : new BigDecimal(taxaIva).setScale(6), observacoes);
        }
    }

    record NovoPedido(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) UUID fornecedor, @NotNull(message = FALTA) Instant data,
        @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_200, message = DE_1_A_200_INVALIDO) String condicoesPagamento,
        @NotNull(message = FALTA) @Min(value = 1, message = PRAZO_INVALIDO) @Max(value = 365, message = PRAZO_INVALIDO) Integer prazoEntregaDias, @NotNull(message = FALTA) LocalDate entregaPrevista,
        @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_500, message = DE_1_A_500_INVALIDO) String enderecoEntrega, @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes,
        @NotEmpty(message = SEM_LINHAS) @Size(max = 200, message = LINHAS_A_MAIS) List<@NotNull(message = FALTA) @Valid NovaLinha> linhas) {

        NovoPedido {
            condicoesPagamento = aparar(condicoesPagamento);
            enderecoEntrega = aparar(enderecoEntrega);
            observacoes = aparar(observacoes);
        }

        Pedidos.Novo lido() {
            return new Pedidos.Novo(fornecedor, instante(data), new Cabecalho(condicoesPagamento, prazoEntregaDias, dia(entregaPrevista), enderecoEntrega, observacoes), linhas.stream().map(NovaLinha::lida).toList());
        }
    }

    record Conversao(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) UUID requisicao, @NotNull(message = FALTA) UUID cotacao) {}

    record DadosDoPedido(@NotNull(message = FALTA) @Pattern(regexp = DE_1_A_200, message = DE_1_A_200_INVALIDO) String condicoesPagamento,
        @NotNull(message = FALTA) @Min(value = 1, message = PRAZO_INVALIDO) @Max(value = 365, message = PRAZO_INVALIDO) Integer prazoEntregaDias, @NotNull(message = FALTA) LocalDate entregaPrevista,
        @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_500, message = DE_1_A_500_INVALIDO) String enderecoEntrega, @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes) {

        DadosDoPedido {
            condicoesPagamento = aparar(condicoesPagamento);
            enderecoEntrega = aparar(enderecoEntrega);
            observacoes = aparar(observacoes);
        }

        Cabecalho lidos() {
            return new Cabecalho(condicoesPagamento, prazoEntregaDias, dia(entregaPrevista), enderecoEntrega, observacoes);
        }
    }

    record NovaLinhaDeRecepcao(@NotNull(message = FALTA) @Min(value = 1, message = "Tem de ser 1 ou mais.") Integer pedidoLinha,
        @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE, message = QUANTIDADE_INVALIDA) String recebida,
        @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE_OU_ZERO, message = QUANTIDADE_OU_ZERO_INVALIDA) String aceite,
        @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE_OU_ZERO, message = QUANTIDADE_OU_ZERO_INVALIDA) String rejeitada,
        @Pattern(regexp = DE_1_A_500, message = DE_1_A_500_INVALIDO) String motivoRejeicao, @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes) {

        NovaLinhaDeRecepcao {
            motivoRejeicao = aparar(motivoRejeicao);
            observacoes = aparar(observacoes);
        }

        Recepcoes.Linha lida() {
            var l = new Recepcoes.Linha(pedidoLinha, Campos.quantidade(recebida), Campos.quantidade(aceite), Campos.quantidade(rejeitada), motivoRejeicao, observacoes);
            if (l.aceite().add(l.rejeitada()).compareTo(l.recebida()) != 0) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
            return l;
        }
    }

    record NovaRecepcao(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) Instant data, UUID armazem, @Pattern(regexp = DE_1_A_100, message = DE_1_A_100_INVALIDO) String guia,
        @Pattern(regexp = ATE_2000, message = ATE_2000_INVALIDO) String observacoes,
        @NotEmpty(message = SEM_LINHAS) @Size(max = 200, message = LINHAS_A_MAIS) List<@NotNull(message = FALTA) @Valid NovaLinhaDeRecepcao> linhas) {

        NovaRecepcao {
            guia = aparar(guia);
            observacoes = aparar(observacoes);
        }

        Recepcoes.Nova lida() {
            return new Recepcoes.Nova(id, instante(data), armazem, guia, observacoes, linhas.stream().map(NovaLinhaDeRecepcao::lida).toList());
        }
    }

    private final Pedidos pedidos;
    private final Recepcoes recepcoes;

    OperacoesDePedidos(Pedidos pedidos, Recepcoes recepcoes) {
        this.pedidos = pedidos;
        this.recepcoes = recepcoes;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = COMPRAS, permissao = "compras:ver")
    Pedidos.Pagina listarPedidosDeCompra(@Valid @ModelAttribute Filtro filtro, @RequestParam(required = false) Estado estado, @RequestParam(required = false) UUID fornecedor) {
        return pedidos.listar(filtro, estado, fornecedor);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = COMPRAS, permissao = "compras:pedido:criar")
    Pedido criarPedidoDeCompra(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovoPedido p) {
        return pedidos.criar(p.id(), p.lido(), autor.id());
    }

    @PostMapping("/conversao")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = COMPRAS, permissao = "compras:pedido:criar")
    Pedido converterEmPedidoDeCompra(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody Conversao p) {
        return pedidos.converter(p.id(), p.requisicao(), p.cotacao(), autor.id());
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = COMPRAS, permissao = "compras:ver")
    Pedido consultarPedidoDeCompra(@PathVariable UUID id) {
        return pedidos.consultar(id);
    }

    @PutMapping("/{id}")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:pedido:editar")
    Pedido alterarPedidoDeCompra(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody DadosDoPedido p) {
        return pedidos.alterar(id, p.lidos(), autor.id());
    }

    @PostMapping("/{id}/envio")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:pedido:enviar")
    Pedido enviarPedidoDeCompra(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return pedidos.enviar(id, autor.id());
    }

    @PostMapping("/{id}/decisao")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:aprovacao:decidir")
    Pedido decidirPedidoDeCompra(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Decisao p) {
        return pedidos.decidir(id, p.lida(), autor.id());
    }

    @PostMapping("/{id}/confirmacao")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:pedido:enviar")
    Pedido confirmarPedidoDeCompra(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return pedidos.confirmar(id, autor.id());
    }

    @PostMapping("/{id}/transito")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:pedido:enviar")
    Pedido porPedidoDeCompraEmTransito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return pedidos.porEmTransito(id, autor.id());
    }

    @PostMapping("/{id}/cancelamento")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:pedido:cancelar")
    Pedido cancelarPedidoDeCompra(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Motivo p) {
        return pedidos.cancelar(id, p.motivo(), autor.id());
    }

    @PostMapping("/{id}/recepcoes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = COMPRAS, permissao = "compras:recebimento:registar")
    Pedido receberPedidoDeCompra(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody NovaRecepcao p) {
        return recepcoes.receber(id, p.lida(), autor);
    }

    @PostMapping("/{id}/fecho-em-falta")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = "compras:pedido:cancelar")
    Pedido fecharPedidoDeCompraEmFalta(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Motivo p) {
        return pedidos.fecharEmFalta(id, p.motivo(), autor.id());
    }
}
