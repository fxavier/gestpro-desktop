package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA;
import static mz.gestprobd.Tables.FATURA_LINHA;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UsoDoModulo;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.Empresas;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import mz.gestpro.nucleo.Produtos;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.TaxasDeIva;
import mz.gestprobd.tables.records.FaturaRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Emissão e consulta de faturas a crédito. Nada aqui altera uma fatura gravada. */
@Service
class Faturas implements UsoDoModulo {
    static final int POR_PAGINA = 50;
    static final String DOCUMENTO = "Fatura";
    private static final BigDecimal LIMITE = BigDecimal.TEN.pow(13);
    private static final String CLIENTES_CC = "411", VENDAS = "711", IVA_LIQUIDADO = "44331";

    /** O que o utilizador escolheu, já com as contas feitas. */
    record Conteudo(UUID cliente, Instant dataEmissao, Instant dataVencimento, String observacoes, List<LinhaDeFatura> linhas) {}

    record Fatura(FaturaRecord cabecalho, List<LinhaDeFatura> linhas) {
        Conteudo conteudo() {
            return new Conteudo(cabecalho.getCliente(), cabecalho.getDataEmissao(), cabecalho.getDataVencimento(), cabecalho.getObservacoes(), linhas);
        }

        String serializacao() {
            return HashDaFatura.serializar(cabecalho.getNumero(), cabecalho.getDataEmissao(), cabecalho.getEmitenteNuit(), cabecalho.getClienteNuit(),
                cabecalho.getSubtotal(), cabecalho.getIvaTotal(), cabecalho.getTotal(), linhas);
        }
    }

    record Pagina(List<FaturaRecord> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Empresas empresas;
    private final Clientes clientes;
    private final Produtos produtos;
    private final TaxasDeIva taxas;
    private final Series series;
    private final Lancamentos lancamentos;

    Faturas(DSLContext bd, Clock clock, Empresas empresas, Clientes clientes, Produtos produtos, TaxasDeIva taxas, Series series, Lancamentos lancamentos) {
        this.bd = bd;
        this.clock = clock;
        this.empresas = empresas;
        this.clientes = clientes;
        this.produtos = produtos;
        this.taxas = taxas;
        this.series = series;
        this.lancamentos = lancamentos;
    }

    @Override
    public Modulo modulo() {
        return Modulo.FATURACAO;
    }

    @Override
    public boolean jaUsado() {
        return bd.fetchExists(FATURA);
    }

    /** Documento, número, lançamento e hash na mesma transacção. A ordem das trancas está em docs/contratos/servidor.md. */
    @Transactional
    Fatura emitir(UUID id, Conteudo pedido, UUID autor) {
        if (pedido.dataVencimento().isBefore(pedido.dataEmissao())) throw new Recusa(CodigoErro.VENCIMENTO_ANTERIOR_A_EMISSAO);
        // Dois pedidos com o mesmo id: o segundo espera aqui e encontra a fatura do primeiro.
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended({0}, 0))", DSL.val("fatura:" + id));
        var emitida = procurar(id);
        if (emitida.isPresent()) {
            if (!emitida.get().conteudo().equals(pedido)) throw new Recusa(CodigoErro.FATURA_JA_EMITIDA);
            return emitida.get();
        }

        var linhas = pedido.linhas();
        var cliente = clientes.paraCredito(pedido.cliente());
        taxas.exigirVigentes(linhas.stream().map(LinhaDeFatura::taxaIva).collect(Collectors.toSet()), pedido.dataEmissao());
        produtos.exigir(linhas.stream().map(LinhaDeFatura::produto).filter(Objects::nonNull).collect(Collectors.toSet()));
        var emitente = empresas.emitente();
        var subtotal = somar(linhas, LinhaDeFatura::subtotal);
        var iva = somar(linhas, LinhaDeFatura::iva);
        var total = subtotal.add(iva);
        if (total.compareTo(LIMITE) >= 0) throw new Recusa(CodigoErro.VALOR_DEMASIADO_GRANDE);

        var numero = series.numerar(Series.Tipo.FATURA, pedido.dataEmissao());
        // A série recuou: o número já saiu.
        if (bd.fetchExists(FATURA, FATURA.SERIE.eq(numero.serie()), FATURA.SEQUENCIA.ge(numero.sequencia()))) throw new Recusa(CodigoErro.SERIE_INCOMPLETA);
        var hash = HashDaFatura.calcular(HashDaFatura.serializar(numero.texto(), pedido.dataEmissao(), emitente.nuit(), cliente.nuit(), subtotal, iva, total, linhas),
            hashAnterior(numero.serie(), numero.sequencia()));
        var lancamento = lancamentos.registar(lancamento(id, numero.texto(), pedido.dataEmissao(), subtotal, iva, total, autor));

        var f = bd.newRecord(FATURA);
        f.setId(id);
        f.setSerie(numero.serie());
        f.setSequencia(numero.sequencia());
        f.setNumero(numero.texto());
        f.setCliente(cliente.id());
        f.setDataEmissao(pedido.dataEmissao());
        f.setDataVencimento(pedido.dataVencimento());
        f.setSubtotal(subtotal);
        f.setIvaTotal(iva);
        f.setTotal(total);
        f.setNumeroDeLinhas(linhas.size());
        f.setObservacoes(pedido.observacoes());
        f.setEmitenteNome(emitente.nome());
        f.setEmitenteNuit(emitente.nuit());
        f.setEmitenteMorada(emitente.morada());
        f.setEmitenteContacto(emitente.contacto());
        f.setEmitenteRegimeIva(emitente.regimeIva());
        f.setClienteNome(cliente.nome());
        f.setClienteNuit(cliente.nuit());
        f.setClienteMorada(cliente.morada());
        f.setHash(hash);
        f.setLancamento(lancamento);
        f.setEmitidaPor(autor);
        f.setEmitidaEm(clock.instant());
        f.insert();
        gravarLinhas(id, linhas);
        return new Fatura(f, linhas);
    }

    @Transactional(readOnly = true)
    Fatura obter(UUID id) {
        return procurar(id).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    @Transactional(readOnly = true)
    Pagina listar(String pesquisa, int pagina) {
        Condition filtro = pesquisa.isBlank() ? DSL.noCondition()
            : FATURA.NUMERO.containsIgnoreCase(pesquisa.strip()).or(FATURA.CLIENTE_NOME.containsIgnoreCase(pesquisa.strip()));
        return new Pagina(bd.selectFrom(FATURA).where(filtro).orderBy(FATURA.DATA_EMISSAO.desc(), FATURA.SEQUENCIA.desc(), FATURA.ID)
            .limit(POR_PAGINA).offset((long) pagina * POR_PAGINA).fetch(), bd.fetchCount(FATURA, filtro));
    }

    /** Por ordem de número, no máximo {@code quantas}. */
    List<Fatura> daSerie(UUID serie, int desde, int quantas) {
        return comLinhas(bd.selectFrom(FATURA).where(FATURA.SERIE.eq(serie), FATURA.SEQUENCIA.ge(desde)).orderBy(FATURA.SEQUENCIA).limit(quantas).fetch());
    }

    private Optional<Fatura> procurar(UUID id) {
        return comLinhas(bd.selectFrom(FATURA).where(FATURA.ID.eq(id)).fetch()).stream().findFirst();
    }

    private List<Fatura> comLinhas(List<FaturaRecord> cabecalhos) {
        Map<UUID, List<LinhaDeFatura>> linhas = bd.selectFrom(FATURA_LINHA).where(FATURA_LINHA.FATURA.in(cabecalhos.stream().map(FaturaRecord::getId).toList()))
            .orderBy(FATURA_LINHA.FATURA, FATURA_LINHA.ORDEM).fetch().intoGroups(FATURA_LINHA.FATURA, l -> new LinhaDeFatura(l.getProduto(), l.getDescricao(), l.getQuantidade(),
                l.getPrecoUnitario(), l.getDesconto(), l.getTaxaIva(), l.getMotivoIsencao(), l.getSubtotal(), l.getIva(), l.getTotal()));
        return cabecalhos.stream().map(c -> new Fatura(c, linhas.getOrDefault(c.getId(), List.of()))).toList();
    }

    /** Recusa a fatura que já não bate com o seu hash. */
    @Transactional(readOnly = true)
    Fatura obterIntacta(UUID id) {
        var f = obter(id);
        var c = f.cabecalho();
        if (!HashDaFatura.calcular(f.serializacao(), hashAnterior(c.getSerie(), c.getSequencia())).equals(c.getHash())) throw new Recusa(CodigoErro.FATURA_ALTERADA);
        return f;
    }

    Set<UUID> existentes(List<UUID> ids) {
        return bd.select(FATURA.ID).from(FATURA).where(FATURA.ID.in(ids)).fetchSet(FATURA.ID);
    }

    /** Ao emitir, a série está trancada: o anterior já não muda. */
    private String hashAnterior(UUID serie, int sequencia) {
        if (sequencia == 1) return "";
        return bd.select(FATURA.HASH).from(FATURA).where(FATURA.SERIE.eq(serie), FATURA.SEQUENCIA.eq(sequencia - 1)).fetchOptional(FATURA.HASH)
            .orElseThrow(() -> new Recusa(CodigoErro.SERIE_INCOMPLETA));
    }

    private static Lancamento lancamento(UUID id, String numero, Instant data, BigDecimal subtotal, BigDecimal iva, BigDecimal total, UUID autor) {
        var historico = "Fatura " + numero;
        var partidas = new ArrayList<>(List.of(
            new Partida(CLIENTES_CC, Lado.DEBITO, total, historico + " — clientes a receber"),
            new Partida(VENDAS, Lado.CREDITO, subtotal, historico + " — receita de vendas")));
        if (iva.signum() > 0) partidas.add(new Partida(IVA_LIQUIDADO, Lado.CREDITO, iva, historico + " — IVA liquidado"));
        return new Lancamento("VD", data, "VENDA", DOCUMENTO, id, historico, autor, partidas);
    }

    private void gravarLinhas(UUID fatura, List<LinhaDeFatura> linhas) {
        var registos = new ArrayList<mz.gestprobd.tables.records.FaturaLinhaRecord>();
        for (var l : linhas) {
            var r = bd.newRecord(FATURA_LINHA);
            r.setFatura(fatura);
            r.setOrdem(registos.size());
            r.setProduto(l.produto());
            r.setDescricao(l.descricao());
            r.setQuantidade(l.quantidade());
            r.setPrecoUnitario(l.precoUnitario());
            r.setDesconto(l.desconto());
            r.setTaxaIva(l.taxaIva());
            r.setMotivoIsencao(l.motivoIsencao());
            r.setSubtotal(l.subtotal());
            r.setIva(l.iva());
            r.setTotal(l.total());
            r.setContaVendas(VENDAS);
            registos.add(r);
        }
        bd.batchInsert(registos).execute();
    }

    static BigDecimal somar(List<LinhaDeFatura> linhas, Function<LinhaDeFatura, BigDecimal> valor) {
        return linhas.stream().map(valor).reduce(new BigDecimal("0.00"), BigDecimal::add);
    }
}
