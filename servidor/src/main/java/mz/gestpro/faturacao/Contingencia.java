package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.FATURA;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.max;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.Documentos.Anterior;
import mz.gestpro.faturacao.Documentos.Numerado;
import mz.gestpro.faturacao.Faturas.Conteudo;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.Series;
import mz.gestpro.nucleo.TaxasDeIva;
import mz.gestprobd.tables.records.FaturaRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Facturas passadas em papel numa paragem, com o número e a data do papel. PROVISÓRIO até à resposta à questão C7: as regras estão
 * todas aqui e em docs/contratos/servidor.md. São facturas sem série: não gastam números nossos nem entram no Registo externo.
 */
@Service
class Contingencia {
    /** Com espaços e minúsculas à vontade, mas nunca com a forma dos nossos: tomava o lugar a uma factura que ainda não saiu. A base repete-o. */
    static final String NUMERO = "(?i) *(?!(ENS-)?(FAT|FR)(-[0-9A-Z]{4})?/[0-9]{4}/[0-9]+ *$)(?=[^0-9]*[0-9])[0-9A-Z][0-9A-Z ./-]*";
    static final Condition DE_CONTINGENCIA = FATURA.SERIE.isNull();
    /** Por linha: os papéis arredondam-se à mão. */
    private static final BigDecimal TOLERANCIA = new BigDecimal("0.01");

    private final DSLContext bd;
    private final Clock clock;
    private final Documentos documentos;
    private final Faturas faturas;
    private final Clientes clientes;
    private final TaxasDeIva taxas;
    private final Meios meios;
    private final Recebimentos recebimentos;
    private final Lancamentos lancamentos;
    private final Auditoria auditoria;
    private final NaturezaDaBase natureza;

    Contingencia(DSLContext bd, Clock clock, Documentos documentos, Faturas faturas, Clientes clientes, TaxasDeIva taxas, Meios meios, Recebimentos recebimentos, Lancamentos lancamentos, Auditoria auditoria, NaturezaDaBase natureza) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.faturas = faturas;
        this.clientes = clientes;
        this.taxas = taxas;
        this.meios = meios;
        this.recebimentos = recebimentos;
        this.lancamentos = lancamentos;
        this.auditoria = auditoria;
        this.natureza = natureza;
    }

    /**
     * @param total o que está escrito no papel
     * @param pagos o que se recebeu com ele: tudo, se for do Consumidor Final, que nunca fica a dever
     */
    @Transactional
    Documento<FaturaRecord> registar(UUID id, String numeroDoPapel, BigDecimal total, Conteudo papel, List<Recebimentos.Pedido> pagos, UtilizadorAutenticado autor) {
        // Receber por aqui não dispensa a permissão de receber. A do meio exige-a o Meios.
        if (!pagos.isEmpty() && !autor.permissoes().contains("faturacao:fatura:pagar")) throw new Recusa(CodigoErro.SEM_PERMISSAO);
        Faturas.exigirVencimento(papel);
        var numero = numeroDoPapel.strip().replaceAll(" +", " ").toUpperCase(Locale.ROOT);
        var pedido = new Conteudo(papel.cliente(), papel.dataEmissao(), papel.dataVencimento(), papel.observacoes(), acertar(papel.linhas(), total));
        // O segundo com o mesmo id passava por repetição do primeiro, e ficava por receber.
        if (pagos.stream().map(Recebimentos.Pedido::id).distinct().count() != pagos.size()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        documentos.trancar("fatura", id);
        var registada = documentos.procurar(FATURA, id);
        if (registada.isPresent()) {
            // O número chega para saber que é de contingência: nenhuma das nossas o pode ter.
            if (!registada.get().texto("numero").equals(numero) || !Faturas.conteudo(registada.get()).equals(pedido)
                || !recebimentos.registadosEm(id, registada.get().instante("emitida_em")).equals(Set.copyOf(pagos))) throw new Recusa(CodigoErro.FATURA_JA_EMITIDA);
            return registada.get();
        }
        // O dinheiro entra hoje, na gaveta que está aberta hoje, seja de que dia for o papel.
        var agora = clock.instant();
        var hoje = Maputo.dia(agora);
        if (pagos.stream().anyMatch(p -> !Maputo.dia(p.recebidoEm()).equals(hoje))) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var consumidorFinal = pedido.cliente().equals(Clientes.CONSUMIDOR_FINAL);
        if (consumidorFinal && Documento.somar(pagos, Recebimentos.Pedido::valor).compareTo(total) != 0)
            throw new Recusa(CodigoErro.PAGAMENTOS_NAO_BATEM_TOTAL, Map.of("total", total.toPlainString()));

        // As trancas do Recebimentos, pela ordem de docs/contratos/servidor.md: depois do diário da factura já era tarde.
        pagos.stream().map(p -> p.id().toString()).sorted().forEach(p -> documentos.trancar("recebimento", UUID.fromString(p)));
        var cliente = consumidorFinal ? clientes.obter(pedido.cliente()) : clientes.paraCredito(pedido.cliente());
        taxas.exigirVigentes(LinhaDeFatura.taxas(pedido.linhas()), pedido.dataEmissao());
        // O mês do papel e o do dinheiro, do mais antigo para o mais recente. Depois do caixa já era tarde.
        lancamentos.exigirPeriodoAberto(pedido.dataEmissao(), true);
        if (!pagos.isEmpty()) lancamentos.exigirPeriodoAberto(agora, false);
        for (var p : pagos) if (p.por().meio() == Meio.DINHEIRO) meios.exigirAberta(p.por().sessaoCaixa(), autor.posto());
        var d = documentos.gravar(faturas.nova(id, pedido), faturas.registos(id, pedido.linhas()), pedido.dataEmissao(), cliente, autor.id(), Faturas::lancamento, () -> seguinte(numero));
        auditoria.registar("fatura", id.toString(), "REGISTAR_CONTINGENCIA", Map.of(),
            Map.of("numero", numero, "data", Maputo.dia(pedido.dataEmissao()).toString(), "total", d.valor("total").toPlainString()), autor.id());
        // Primeiro o dinheiro: o diário CX vem antes do BN.
        pagos.stream().sorted(Comparator.comparing(p -> p.por().meio() != Meio.DINHEIRO)).forEach(p -> recebimentos.receberFatura(id, p, d.instante("emitida_em"), autor));
        return d;
    }

    /** Uma cadeia só para estas, por ordem de registo. A tranca faz as vezes da série: o número repetido e o último só se lêem com ela. */
    private Numerado seguinte(String numero) {
        bd.fetch("SELECT pg_advisory_xact_lock(hashtextextended('faturacao:contingencia', 0))");
        natureza.fixar();
        bd.select(FATURA.ID).from(FATURA).where(FATURA.NUMERO.eq(numero)).fetchOptional(FATURA.ID).ifPresent(f -> {
            throw new Recusa(CodigoErro.PAPEL_JA_REGISTADO, Map.of("fatura", f.toString()));
        });
        var ultima = bd.selectFrom(FATURA).where(DE_CONTINGENCIA).orderBy(FATURA.SEQUENCIA.desc()).limit(1).fetchOptional();
        return new Numerado(new Series.Numero(null, ultima.map(FaturaRecord::getSequencia).orElse(0) + 1, numero, null, null), ultima.map(Anterior::de).orElse(Anterior.NENHUM));
    }

    /** O total que vale é o do papel, que o cliente tem na mão. A diferença de arredondamento vai para o IVA da linha com mais IVA. */
    private static List<LinhaDeFatura> acertar(List<LinhaDeFatura> linhas, BigDecimal total) {
        var calculado = Documento.somar(linhas, LinhaDeFatura::total);
        var diferenca = total.subtract(calculado);
        if (diferenca.signum() == 0) return linhas;
        var maior = IntStream.range(0, linhas.size()).boxed().filter(i -> linhas.get(i).taxaIva().signum() > 0).max(Comparator.comparing(i -> linhas.get(i).iva()));
        var iva = maior.map(i -> linhas.get(i).iva().add(diferenca)).orElse(TOLERANCIA.negate());
        if (iva.signum() < 0 || diferenca.abs().compareTo(TOLERANCIA.multiply(BigDecimal.valueOf(linhas.size()))) > 0)
            throw new Recusa(CodigoErro.TOTAL_DIFERENTE_DO_PAPEL, Map.of("calculado", calculado.toPlainString()));
        var acertadas = new ArrayList<>(linhas);
        acertadas.set(maior.get(), linhas.get(maior.get()).comIva(iva));
        return acertadas;
    }

    /** A cadeia, para a verificação de integridade: como a de uma série que nunca perdeu números. */
    static Series.Estado cadeia(DSLContext bd) {
        return new Series.Estado(null, "CONTINGENCIA", 0, bd.select(coalesce(max(FATURA.SEQUENCIA), inline(0))).from(FATURA).where(DE_CONTINGENCIA).fetchSingle().value1());
    }
}
