package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA;
import static mz.gestprobd.Tables.NOTA_DEBITO;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UsoDoModulo;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.TaxasDeIva;
import mz.gestprobd.tables.records.FaturaLinhaRecord;
import mz.gestprobd.tables.records.FaturaRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Emissão e consulta de faturas a crédito. Nada aqui altera uma fatura gravada. */
@Service
class Faturas implements UsoDoModulo {
    static final int POR_PAGINA = 50;

    /** O que o utilizador escolheu, já com as contas feitas. */
    record Conteudo(UUID cliente, Instant dataEmissao, Instant dataVencimento, String observacoes, List<LinhaDeFatura> linhas) {}

    record Resumo(FaturaRecord fatura, BigDecimal emAberto) {}

    record Pagina(List<Resumo> itens, int total) {}

    private final DSLContext bd;
    private final Documentos documentos;
    private final Clientes clientes;
    private final Produtos produtos;
    private final TaxasDeIva taxas;
    private final Lancamentos lancamentos;

    Faturas(DSLContext bd, Documentos documentos, Clientes clientes, Produtos produtos, TaxasDeIva taxas, Lancamentos lancamentos) {
        this.lancamentos = lancamentos;
        this.bd = bd;
        this.documentos = documentos;
        this.clientes = clientes;
        this.produtos = produtos;
        this.taxas = taxas;
    }

    @Override
    public Modulo modulo() {
        return Modulo.FATURACAO;
    }

    @Override
    public boolean jaUsado() {
        // Uma nota de crédito tem sempre a sua fatura; uma de débito pode não ter.
        return bd.fetchExists(FATURA) || bd.fetchExists(NOTA_DEBITO);
    }

    /** Documento, número, lançamento e hashes na mesma transacção. A ordem das trancas está em docs/contratos/servidor.md. */
    @Transactional
    Documento<FaturaRecord> emitir(UUID id, Conteudo pedido, UUID autor) {
        exigirVencimento(pedido);
        // Dois pedidos com o mesmo id: o segundo espera aqui e encontra a fatura do primeiro.
        documentos.trancar("fatura", id);
        var emitida = documentos.procurar(FATURA, id);
        if (emitida.isPresent()) {
            // Com o mesmo id, uma registada do papel não é esta.
            if (emitida.get().uuid("serie") == null || !conteudo(emitida.get()).equals(pedido)) throw new Recusa(CodigoErro.FATURA_JA_EMITIDA);
            return emitida.get();
        }

        var cliente = clientes.paraCredito(pedido.cliente());
        taxas.exigirVigentes(LinhaDeFatura.taxas(pedido.linhas()), pedido.dataEmissao());
        lancamentos.exigirPeriodoAberto(pedido.dataEmissao(), true);
        return documentos.emitir(Series.Tipo.FATURA, nova(id, pedido), registos(id, pedido.linhas()), pedido.dataEmissao(), cliente, autor, Faturas::lancamento);
    }

    static void exigirVencimento(Conteudo pedido) {
        if (pedido.dataVencimento().isBefore(pedido.dataEmissao())) throw new Recusa(CodigoErro.VENCIMENTO_ANTERIOR_A_EMISSAO);
    }

    /** O que é só de uma factura a crédito. */
    FaturaRecord nova(UUID id, Conteudo pedido) {
        var f = bd.newRecord(FATURA);
        f.setId(id);
        f.setTipo(Series.Tipo.FATURA.name());
        f.setRecebidoNaEmissao(new BigDecimal("0.00"));
        f.setDataVencimento(pedido.dataVencimento());
        f.setObservacoes(pedido.observacoes());
        return f;
    }

    static Conteudo conteudo(Documento<FaturaRecord> d) {
        var f = d.cabecalho();
        return new Conteudo(f.getCliente(), f.getDataEmissao(), f.getDataVencimento(), f.getObservacoes(), d.linhas());
    }

    @Transactional(readOnly = true)
    Documento<FaturaRecord> obter(UUID id) {
        return documentos.obter(FATURA, id);
    }

    @Transactional(readOnly = true)
    Pagina listar(String pesquisa, int pagina) {
        var filtro = Documentos.pesquisa(pesquisa);
        return new Pagina(bd.select(FATURA, Saldos.EM_ABERTO).from(FATURA).where(filtro).orderBy(FATURA.DATA_EMISSAO.desc(), FATURA.SEQUENCIA.desc(), FATURA.ID)
            .limit(POR_PAGINA).offset((long) pagina * POR_PAGINA).fetch(r -> new Resumo(r.value1(), r.value2())), bd.fetchCount(FATURA, filtro));
    }

    private Map<UUID, String> contasDeVendas(List<LinhaDeFatura> linhas) {
        return produtos.obter(linhas.stream().map(LinhaDeFatura::produto).filter(Objects::nonNull).collect(Collectors.toSet())).values().stream()
            .collect(Collectors.toMap(Produtos.Produto::id, Produtos.Produto::contaVendas));
    }

    /** Recusa um produto que não exista. */
    List<FaturaLinhaRecord> registos(UUID fatura, List<LinhaDeFatura> linhas) {
        return registos(fatura, linhas, contasDeVendas(linhas));
    }

    static List<FaturaLinhaRecord> registos(UUID fatura, List<LinhaDeFatura> linhas, Map<UUID, String> contas) {
        return IntStream.range(0, linhas.size()).mapToObj(i -> {
            var r = linhas.get(i).em(new FaturaLinhaRecord(), i);
            r.setFatura(fatura);
            var produto = linhas.get(i).produto();
            r.setContaVendas(produto == null ? Contas.VENDAS : contas.get(produto));
            return r;
        }).toList();
    }

    static Lancamento lancamento(Documento<FaturaRecord> d) {
        var historico = "Fatura " + d.texto("numero");
        var partidas = new ArrayList<Partida>();
        partidas.add(new Partida(Contas.CLIENTES, Lado.DEBITO, d.valor("total"), historico + " — clientes a receber"));
        partidas.addAll(Contas.receita(d, Lado.CREDITO, historico + " — receita de vendas"));
        partidas.addAll(Contas.iva(d, Lado.CREDITO, historico + " — IVA liquidado"));
        return Contas.lancamento(d, historico, partidas);
    }
}
