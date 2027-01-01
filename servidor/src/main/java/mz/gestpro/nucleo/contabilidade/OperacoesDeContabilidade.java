package mz.gestpro.nucleo.contabilidade;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestprobd.Tables.CONTA_PGC;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.PARTIDA;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.sum;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Maputo;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/contabilidade")
class OperacoesDeContabilidade {
    record Partida(String conta, String nomeDaConta, String lado, String valor, String historico) {}

    record Lancamento(UUID id, String diario, String periodo, String numero, Instant data, String historico, String valorTotal, List<Partida> partidas) {}

    record ContaDoBalancete(String codigo, String nome, String saldoAnterior, String debitos, String creditos, String saldoActual) {}

    record Balancete(List<ContaDoBalancete> contas, String totalDebitos, String totalCreditos) {}

    record LancamentoDaConta(UUID lancamento, Instant data, String diario, String periodo, String numero, String historico, String lado, String valor) {}

    record PaginaLancamentosDaConta(List<LancamentoDaConta> itens, int total) {}

    private static final int POR_PAGINA = 50;

    private final DSLContext bd;

    OperacoesDeContabilidade(DSLContext bd) {
        this.bd = bd;
    }

    @GetMapping("/lancamentos/{id}")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "financas:ver")
    Lancamento consultarLancamento(@PathVariable UUID id) {
        var l = bd.fetchOptional(LANCAMENTO, LANCAMENTO.ID.eq(id)).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        var partidas = bd.select(PARTIDA.CONTA, CONTA_PGC.NOME, PARTIDA.LADO, PARTIDA.VALOR, PARTIDA.HISTORICO)
            .from(PARTIDA).join(CONTA_PGC).on(CONTA_PGC.CODIGO.eq(PARTIDA.CONTA))
            .where(PARTIDA.LANCAMENTO.eq(id)).orderBy(PARTIDA.ORDEM)
            .fetch(p -> new Partida(p.value1(), p.value2(), p.value3(), texto(p.value4()), p.value5()));
        return new Lancamento(id, l.getDiario(), l.getPeriodo(), "%06d".formatted(l.getNumero()), l.getData(), l.getHistorico(), texto(l.getValorTotal()), partidas);
    }

    @GetMapping("/balancete")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "financas:relatorios:leitura")
    Balancete consultarBalancete(@RequestParam @DateTimeFormat(pattern = "uuuu-MM-dd") LocalDate de, @RequestParam @DateTimeFormat(pattern = "uuuu-MM-dd") LocalDate ate) {
        var inicio = inicio(de, ate);
        var fim = fim(ate);

        var antes = LANCAMENTO.DATA.lt(inicio);
        var durante = LANCAMENTO.DATA.ge(inicio);
        var debitos = soma(Lado.DEBITO, durante);
        var creditos = soma(Lado.CREDITO, durante);
        var anteriores = soma(Lado.DEBITO, antes).minus(soma(Lado.CREDITO, antes));
        var linhas = bd.select(CONTA_PGC.CODIGO, CONTA_PGC.NOME, CONTA_PGC.NATUREZA, anteriores, debitos, creditos)
            .from(PARTIDA).join(LANCAMENTO).on(LANCAMENTO.ID.eq(PARTIDA.LANCAMENTO)).join(CONTA_PGC).on(CONTA_PGC.CODIGO.eq(PARTIDA.CONTA))
            .where(LANCAMENTO.DATA.lt(fim))
            .groupBy(CONTA_PGC.CODIGO)
            .having(debitos.ne(BigDecimal.ZERO).or(creditos.ne(BigDecimal.ZERO)).or(anteriores.ne(BigDecimal.ZERO)))
            .orderBy(CONTA_PGC.CODIGO.collate("C"))
            .fetch();

        var contas = linhas.map(c -> {
            var devedora = c.value3().equals("DEVEDORA");
            var anterior = devedora ? c.value4() : c.value4().negate();
            var movimento = devedora ? c.value5().subtract(c.value6()) : c.value6().subtract(c.value5());
            return new ContaDoBalancete(c.value1(), c.value2(), texto(anterior), texto(c.value5()), texto(c.value6()), texto(anterior.add(movimento)));
        });
        return new Balancete(contas, texto(total(linhas.getValues(debitos))), texto(total(linhas.getValues(creditos))));
    }

    /** O número só é único no seu diário e mês, e um lançamento pode ter duas partidas da conta: a ordem usa tudo, para nenhuma linha mudar de página. */
    @GetMapping("/contas/{codigo}/lancamentos")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "financas:ver")
    PaginaLancamentosDaConta listarLancamentosDaConta(@PathVariable String codigo, @RequestParam @DateTimeFormat(pattern = "uuuu-MM-dd") LocalDate de,
            @RequestParam @DateTimeFormat(pattern = "uuuu-MM-dd") LocalDate ate, @RequestParam(defaultValue = "0") int pagina) {
        if (pagina < 0 || pagina > 100_000) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var filtro = PARTIDA.CONTA.eq(codigo).and(LANCAMENTO.DATA.ge(inicio(de, ate))).and(LANCAMENTO.DATA.lt(fim(ate)));
        if (!bd.fetchExists(CONTA_PGC, CONTA_PGC.CODIGO.eq(codigo))) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        var partidas = PARTIDA.join(LANCAMENTO).on(LANCAMENTO.ID.eq(PARTIDA.LANCAMENTO));
        var itens = bd.select(LANCAMENTO.ID, LANCAMENTO.DATA, LANCAMENTO.DIARIO, LANCAMENTO.PERIODO, LANCAMENTO.NUMERO, PARTIDA.HISTORICO, PARTIDA.LADO, PARTIDA.VALOR)
            .from(partidas).where(filtro).orderBy(LANCAMENTO.DATA, LANCAMENTO.NUMERO, LANCAMENTO.ID, PARTIDA.ORDEM)
            .limit(POR_PAGINA).offset((long) pagina * POR_PAGINA)
            .fetch(l -> new LancamentoDaConta(l.value1(), l.value2(), l.value3(), l.value4(), "%06d".formatted(l.value5()), l.value6(), l.value7(), texto(l.value8())));
        return new PaginaLancamentosDaConta(itens, bd.fetchCount(bd.selectOne().from(partidas).where(filtro)));
    }

    private static Instant inicio(LocalDate de, LocalDate ate) {
        // Os anos do contrato têm quatro algarismos; os que o Java aceita a mais não cabem na base.
        if (de.isAfter(ate) || de.getYear() < 1 || ate.getYear() > 9999) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return de.atStartOfDay(Maputo.FUSO).toInstant();
    }

    private static Instant fim(LocalDate ate) {
        return ate.plusDays(1).atStartOfDay(Maputo.FUSO).toInstant();
    }

    private static Field<BigDecimal> soma(Lado lado, Condition quando) {
        return coalesce(sum(PARTIDA.VALOR).filterWhere(PARTIDA.LADO.eq(lado.name()), quando), BigDecimal.ZERO);
    }

    private static BigDecimal total(List<BigDecimal> valores) {
        return valores.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String texto(BigDecimal valor) {
        return valor.setScale(2).toPlainString();
    }
}
