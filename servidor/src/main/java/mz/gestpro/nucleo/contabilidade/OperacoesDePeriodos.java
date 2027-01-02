package mz.gestpro.nucleo.contabilidade;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;
import static mz.gestprobd.Tables.APURAMENTO_IVA_LINHA;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Csv;
import mz.gestpro.contratos.Descarga;
import mz.gestpro.contratos.Impedimento;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Pessoas;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.contabilidade.Fechos.LinhaDoBalancete;
import mz.gestpro.nucleo.contabilidade.Meses.Historia;
import mz.gestpro.nucleo.contabilidade.Periodos.Estado;
import mz.gestprobd.tables.records.ApuramentoIvaLinhaRecord;
import mz.gestprobd.tables.records.ApuramentoIvaRecord;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/contabilidade/periodos")
class OperacoesDePeriodos {
    private static final String FALTA = "É obrigatório.", LIMPO = "[^\\x00\\p{Cs}]*", SEM_NULO = "Tem um carácter que não se pode guardar.";

    record PedidoComMotivo(@NotNull(message = FALTA) @Size(min = 10, max = 500, message = "Tem de ter entre 10 e 500 caracteres.") @Pattern(regexp = LIMPO, message = SEM_NULO) String motivo) {}

    record NovoFecho(@NotNull(message = FALTA) UUID id,
        @Size(min = 10, max = 500, message = "Tem de ter entre 10 e 500 caracteres.") @Pattern(regexp = LIMPO, message = SEM_NULO) String integridadeAceite) {}

    record NovaDeclaracao(@NotNull(message = FALTA) UUID apuramento, @NotNull(message = FALTA) LocalDate entregueEm,
        @NotNull(message = FALTA) @Size(min = 1, max = 100, message = "Tem de ter entre 1 e 100 caracteres.") @Pattern(regexp = LIMPO, message = SEM_NULO) String referencia) {}

    record Declaracao(LocalDate entregueEm, String referencia, UUID por, String porNome, Instant em) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Linha(String conta, String taxa, String base, String imposto, String divergencia) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Apuramento(UUID id, int versao, String liquidado, String dedutivel, String regularizacoes, String creditoAnterior, String saldo, boolean semIvaDasCompras, UUID lancamento,
        List<Linha> linhas, UUID por, String porNome, Instant em, Declaracao declaracao) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Fecho(UUID id, int versao, UUID apuramento, List<LinhaDoBalancete> balancete, boolean semCustoDasVendas, String integridadeAceite, UUID por, String porNome, Instant em) {}

    record Reabertura(String motivo, UUID por, String porNome, Instant em) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Periodo(String mes, Estado estado, boolean saltado, Apuramento apuramento, Fecho fecho, Reabertura reabertura) {}

    record PeriodoComImpedimentos(@JsonUnwrapped Periodo periodo, List<Impedimento> impedimentos) {}

    private final DSLContext bd;
    private final Meses meses;
    private final Apuramentos apuramentos;
    private final Fechos fechos;
    private final Pessoas pessoas;
    private final NaturezaDaBase natureza;

    OperacoesDePeriodos(DSLContext bd, Meses meses, Apuramentos apuramentos, Fechos fechos, Pessoas pessoas, NaturezaDaBase natureza) {
        this.bd = bd;
        this.meses = meses;
        this.apuramentos = apuramentos;
        this.fechos = fechos;
        this.pessoas = pessoas;
        this.natureza = natureza;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "financas:iva:mapas")
    List<Periodo> listarPeriodos() {
        var historia = meses.ler();
        var todos = new TreeSet<>(historia.comMovimento());
        todos.addAll(historia.apurados().keySet());
        return mostrar(historia, todos.descendingSet());
    }

    @GetMapping("/{mes}")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "financas:iva:mapas")
    PeriodoComImpedimentos consultarPeriodo(@PathVariable String mes) {
        return consultar(mes(mes));
    }

    @PostMapping("/{mes}/iva")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:iva:apurar")
    Apuramento apurarIva(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable String mes) {
        apuramentos.apurar(mes(mes), autor.id());
        return consultar(mes(mes)).periodo().apuramento();
    }

    @PostMapping("/{mes}/iva/estorno")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:iva:apurar")
    PeriodoComImpedimentos estornarApuramentoDoIva(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable String mes, @Valid @RequestBody PedidoComMotivo p) {
        apuramentos.estornar(mes(mes), comTexto(p.motivo()), autor.id());
        return consultar(mes(mes));
    }

    @PostMapping("/{mes}/iva/declaracao")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:iva:declarar")
    PeriodoComImpedimentos declararIva(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable String mes, @Valid @RequestBody NovaDeclaracao p) {
        apuramentos.declarar(mes(mes), p.apuramento(), p.entregueEm(), comTexto(p.referencia()), autor.id());
        return consultar(mes(mes));
    }

    /** Só o que está gravado. A 4437 e a 4438 não vêm por conta: são o saldo e o crédito, que já lá estão por extenso. */
    @GetMapping("/{mes}/iva/mapa")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "financas:iva:mapas")
    void exportarMapaDoIva(@PathVariable String mes, HttpServletResponse resposta) throws IOException {
        var m = mes(mes);
        var a = meses.ler().apurados().get(m);
        if (a == null) throw new Recusa(CodigoErro.PERIODO_NAO_APURADO);
        var linhas = linhas(List.of(a)).getOrDefault(a.getId(), List.of());
        // Em todas as linhas, como nos documentos do mês.
        var marca = natureza.deEnsaio() ? NaturezaDaBase.MARCA : null;
        Descarga.enviar(resposta, "text/csv;charset=UTF-8", "gestpro-iva-" + m + ".csv", saida -> {
            var csv = new Csv(saida, List.of("mes", "versao", "descricao", "conta", "taxa", "base", "imposto", "divergencia", "marca"));
            for (var l : linhas) {
                var descricao = switch (l.getConta().substring(0, 4)) {
                    case "4432" -> "IVA dedutível";
                    case "4433" -> "IVA liquidado nas vendas";
                    case "4434" -> "Regularizações";
                    default -> null;
                };
                if (descricao != null) csv.linha(Arrays.asList(m, a.getVersao(), descricao, l.getConta(), l.getTaxa() == null ? null : curta(l.getTaxa()), l.getBase(), l.getImposto(), l.getDivergencia(), marca));
            }
            total(csv, m, a, marca, "Total do IVA liquidado nas vendas", a.getLiquidado());
            total(csv, m, a, marca, "Total do IVA dedutível", a.getDedutivel());
            total(csv, m, a, marca, "Total das regularizações", a.getRegularizacoes());
            total(csv, m, a, marca, "Crédito do mês anterior", a.getCreditoAnterior());
            total(csv, m, a, marca, "Saldo do apuramento: positivo a favor do Estado, negativo a favor da empresa", a.getSaldo());
            if (a.getSemIvaDasCompras()) total(csv, m, a, marca, "Não entra o IVA das compras: o contabilista desconta-o fora do sistema", null);
            total(csv, m, a, marca, "Não há custo das vendas: este mapa é do IVA, não é um apuramento de resultado", null);
            csv.acabar();
        });
    }

    @PostMapping("/{mes}/fecho")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:fechar_periodo")
    PeriodoComImpedimentos fecharPeriodo(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable String mes, @Valid @RequestBody NovoFecho p) {
        fechos.fechar(mes(mes), p.id(), p.integridadeAceite() == null ? null : comTexto(p.integridadeAceite()), autor);
        return consultar(mes(mes));
    }

    @PostMapping("/{mes}/reabertura")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "financas:periodo:reabrir")
    PeriodoComImpedimentos reabrirPeriodo(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable String mes, @Valid @RequestBody PedidoComMotivo p) {
        fechos.reabrir(mes(mes), comTexto(p.motivo()), autor.id());
        return consultar(mes(mes));
    }

    private static void total(Csv csv, YearMonth mes, ApuramentoIvaRecord a, String marca, String descricao, BigDecimal valor) throws IOException {
        csv.linha(Arrays.asList(mes, a.getVersao(), descricao, null, null, null, valor, null, marca));
    }

    private PeriodoComImpedimentos consultar(YearMonth mes) {
        var historia = meses.ler();
        return new PeriodoComImpedimentos(mostrar(historia, List.of(mes)).getFirst(), fechos.impedimentos(historia, mes));
    }

    private List<Periodo> mostrar(Historia h, Collection<YearMonth> quais) {
        var ids = new HashSet<UUID>();
        h.apurados().values().forEach(a -> ids.add(a.getPor()));
        h.declaracoes().values().forEach(d -> ids.add(d.getPor()));
        h.fechados().values().forEach(f -> ids.add(f.getPor()));
        h.reabertos().values().forEach(r -> ids.add(r.getPor()));
        var nomes = pessoas.nomes(ids);
        var linhas = linhas(quais.stream().map(h.apurados()::get).filter(a -> a != null).toList());
        return quais.stream().map(mes -> {
            var estado = h.estado(mes);
            var a = h.apurados().get(mes);
            var f = h.fechados().get(mes);
            var r = estado == Estado.FECHADO ? null : h.reabertos().get(mes);
            return new Periodo(mes.toString(), estado, h.saltado(mes), a == null ? null : apuramento(h, a, linhas.getOrDefault(a.getId(), List.of()), nomes),
                f == null ? null : new Fecho(f.getId(), f.getVersao(), f.getApuramento(), Fechos.lido(f.getBalancete()), f.getSemCustoDasVendas(), f.getIntegridadeAceite(), f.getPor(), nome(nomes, f.getPor()), f.getEm()),
                r == null ? null : new Reabertura(r.getMotivo(), r.getPor(), nome(nomes, r.getPor()), r.getEm()));
        }).toList();
    }

    private static Apuramento apuramento(Historia h, ApuramentoIvaRecord a, List<ApuramentoIvaLinhaRecord> linhas, Map<UUID, String> nomes) {
        var d = h.declaracoes().get(a.getId());
        return new Apuramento(a.getId(), a.getVersao(), texto(a.getLiquidado()), texto(a.getDedutivel()), texto(a.getRegularizacoes()), texto(a.getCreditoAnterior()), texto(a.getSaldo()),
            a.getSemIvaDasCompras(), a.getLancamento(), linhas.stream().map(l -> new Linha(l.getConta(), l.getTaxa() == null ? null : curta(l.getTaxa()).toPlainString(), texto(l.getBase()),
                texto(l.getImposto()), texto(l.getDivergencia()))).toList(), a.getPor(), nome(nomes, a.getPor()), a.getEm(), d == null ? null : new Declaracao(d.getEntregueEm(), d.getReferencia(), d.getPor(), nome(nomes, d.getPor()), d.getEm()));
    }

    private Map<UUID, List<ApuramentoIvaLinhaRecord>> linhas(List<ApuramentoIvaRecord> apuramentos) {
        return bd.selectFrom(APURAMENTO_IVA_LINHA).where(APURAMENTO_IVA_LINHA.APURAMENTO.in(apuramentos.stream().map(ApuramentoIvaRecord::getId).toList())).orderBy(APURAMENTO_IVA_LINHA.ORDEM)
            .fetch().stream().collect(Collectors.groupingBy(ApuramentoIvaLinhaRecord::getApuramento));
    }

    private static String nome(Map<UUID, String> nomes, UUID id) {
        return nomes.getOrDefault(id, "");
    }

    private static BigDecimal curta(BigDecimal taxa) {
        return taxa.stripTrailingZeros();
    }

    private static String texto(BigDecimal valor) {
        return valor == null ? null : valor.toPlainString();
    }

    private static String comTexto(String texto) {
        if (texto.isBlank()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return texto;
    }

    private static YearMonth mes(String mes) {
        if (!mes.matches("20[0-9]{2}-(0[1-9]|1[0-2])")) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return YearMonth.parse(mes);
    }
}
