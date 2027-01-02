package mz.gestpro.nucleo.contabilidade;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestprobd.Tables.CONTA_PGC;
import static mz.gestprobd.Tables.LANCAMENTO;
import static mz.gestprobd.Tables.PARTIDA;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Maputo;
import org.jooq.DSLContext;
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
    private final Balancetes balancetes;

    OperacoesDeContabilidade(DSLContext bd, Balancetes balancetes) {
        this.bd = bd;
        this.balancetes = balancetes;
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
        var linhas = balancetes.entre(inicio(de, ate), fim(ate));
        var contas = linhas.stream().map(c -> new ContaDoBalancete(c.codigo(), c.nome(), texto(c.saldoAnterior()), texto(c.debitos()), texto(c.creditos()), texto(c.saldo()))).toList();
        return new Balancete(contas, texto(Balancetes.total(linhas, Balancetes.Conta::debitos)), texto(Balancetes.total(linhas, Balancetes.Conta::creditos)));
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

    private static String texto(BigDecimal valor) {
        return valor.setScale(2).toPlainString();
    }
}
