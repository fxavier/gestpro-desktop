package mz.gestpro.compras;

import static mz.gestprobd.Tables.RECEPCAO_COMPRA;
import static mz.gestprobd.Tables.RECEPCAO_COMPRA_LINHA;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mz.gestpro.compras.Pedidos.Estado;
import mz.gestpro.compras.Pedidos.Pedido;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.inventario.Armazens;
import mz.gestpro.inventario.Stock;
import mz.gestpro.nucleo.ContasAPagar;
import mz.gestpro.nucleo.ContasAPagar.Divida;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Produtos.Produto;
import mz.gestprobd.tables.records.RecepcaoCompraRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A mercadoria que chega: stock, dívida, número, lançamento e estado do pedido, ou tudo ou nada. A ordem das trancas está em docs/contratos/compras.md. */
@Service
@Transactional
class Recepcoes {
    record Linha(int pedidoLinha, BigDecimal recebida, BigDecimal aceite, BigDecimal rejeitada, String motivoRejeicao, String observacoes) {}

    record Nova(UUID id, Instant data, UUID armazem, String guia, String observacoes, List<Linha> linhas) {}

    private final DSLContext bd;
    private final Clock clock;
    private final DocumentosDeCompra documentos;
    private final Pedidos pedidos;
    private final Armazens armazens;
    private final Produtos produtos;
    private final Stock stock;
    private final Lancamentos lancamentos;
    private final ContasAPagar contas;

    Recepcoes(DSLContext bd, Clock clock, DocumentosDeCompra documentos, Pedidos pedidos, Armazens armazens, Produtos produtos, Stock stock, Lancamentos lancamentos, ContasAPagar contas) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.pedidos = pedidos;
        this.armazens = armazens;
        this.produtos = produtos;
        this.stock = stock;
        this.lancamentos = lancamentos;
        this.contas = contas;
    }

    Pedido receber(UUID pedido, Nova n, UtilizadorAutenticado autor) {
        documentos.trancar("recepcao", n.id());
        var gravada = bd.fetchOne(RECEPCAO_COMPRA, RECEPCAO_COMPRA.ID.eq(n.id()));
        if (gravada != null) {
            if (!gravada.getPedido().equals(pedido) || !gravada.getResponsavel().equals(autor.id()) || !nova(gravada).equals(n)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
            return pedidos.consultar(pedido);
        }
        var p = pedidos.trancarEm(pedido, EnumSet.of(Estado.EM_TRANSITO, Estado.RECEBIDO_PARCIAL));
        documentos.exigirQueNaoSejaFutura(n.data());
        if (Maputo.dia(n.data()).isBefore(Maputo.dia(p.getData()))) throw new Recusa(CodigoErro.RECEPCAO_ANTERIOR_AO_PEDIDO);
        var encomendado = pedidos.linhas(pedido);
        var antes = pedidos.aceite(pedido, encomendado.size());
        var depois = antes.clone();
        var chegado = antes.clone();
        for (var l : n.linhas()) {
            int i = l.pedidoLinha() - 1;
            if (i >= encomendado.size()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
            depois[i] = depois[i].add(l.aceite());
            chegado[i] = chegado[i].add(l.recebida());
            if (chegado[i].compareTo(encomendado.get(i).quantidade()) > 0) throw new Recusa(CodigoErro.QUANTIDADE_EXCEDIDA);
        }
        if (n.armazem() != null) armazens.exigirActivo(n.armazem());

        // Também sem dívida: o stock de um mês fechado já não muda.
        lancamentos.exigirPeriodoAberto(n.data(), false);
        var entradas = n.linhas().stream().filter(l -> l.aceite().signum() > 0).map(l -> {
            var e = encomendado.get(l.pedidoLinha() - 1);
            return new Stock.Recebida(e.produto(), l.aceite(), e.custoUnitario());
        }).filter(e -> e.produto() != null).toList();
        if (n.armazem() == null && produtos.trancar(entradas.stream().map(Stock.Recebida::produto).collect(Collectors.toSet())).values().stream().anyMatch(Produto::controlaStock)) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        if (n.armazem() != null) stock.entrarDaRecepcao(n.id(), n.armazem(), entradas, autor.id());

        gravar(pedido, n, autor);
        p.setEstado(seguinte(Estado.valueOf(p.getEstado()), encomendado, depois).name());
        p.update();

        // Por fim: a dívida tranca a série e o diário.
        var divida = ContasDoPedido.divida(encomendado, antes, depois);
        if (!divida.isEmpty())
            contas.reconhecer(new Divida(ContasAPagar.Origem.RECEBIMENTO_COMPRA, n.id(), p.getFornecedor(), n.data(), divida, "Recepção de mercadoria do pedido " + p.getNumero()), autor.id());
        return pedidos.consultar(pedido);
    }

    private static Estado seguinte(Estado estado, List<Pedidos.Linha> encomendado, BigDecimal[] aceite) {
        if (IntStream.range(0, aceite.length).allMatch(i -> aceite[i].compareTo(encomendado.get(i).quantidade()) == 0)) return Estado.RECEBIDO_TOTAL;
        return IntStream.range(0, aceite.length).anyMatch(i -> aceite[i].signum() > 0) ? Estado.RECEBIDO_PARCIAL : estado;
    }

    private void gravar(UUID pedido, Nova n, UtilizadorAutenticado autor) {
        var r = bd.newRecord(RECEPCAO_COMPRA);
        r.setId(n.id());
        r.setPedido(pedido);
        r.setData(n.data());
        r.setArmazem(n.armazem());
        r.setGuia(n.guia());
        r.setObservacoes(n.observacoes());
        r.setResponsavel(autor.id());
        r.setResponsavelNome(autor.nome());
        r.setRegistadaEm(clock.instant());
        r.insert();
        bd.batchInsert(IntStream.range(0, n.linhas().size()).mapToObj(i -> {
            var l = n.linhas().get(i);
            var g = bd.newRecord(RECEPCAO_COMPRA_LINHA);
            g.setRecepcao(n.id());
            g.setOrdem(i + 1);
            g.setPedido(pedido);
            g.setPedidoOrdem(l.pedidoLinha());
            g.setRecebida(l.recebida());
            g.setAceite(l.aceite());
            g.setRejeitada(l.rejeitada());
            g.setMotivoRejeicao(l.motivoRejeicao());
            g.setObservacoes(l.observacoes());
            return g;
        }).toList()).execute();
    }

    private Nova nova(RecepcaoCompraRecord r) {
        return new Nova(r.getId(), r.getData(), r.getArmazem(), r.getGuia(), r.getObservacoes(), bd.selectFrom(RECEPCAO_COMPRA_LINHA).where(RECEPCAO_COMPRA_LINHA.RECEPCAO.eq(r.getId())).orderBy(RECEPCAO_COMPRA_LINHA.ORDEM)
            .fetch(l -> new Linha(l.getPedidoOrdem(), l.getRecebida(), l.getAceite(), l.getRejeitada(), l.getMotivoRejeicao(), l.getObservacoes())));
    }
}
