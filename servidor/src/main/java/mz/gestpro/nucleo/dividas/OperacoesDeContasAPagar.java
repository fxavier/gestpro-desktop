package mz.gestpro.nucleo.dividas;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.EMISSAO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Pessoas;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.ContasAPagar.PorTaxa;
import mz.gestpro.nucleo.PedidosDasRecepcoes;
import mz.gestpro.nucleo.dividas.MeiosDePagamento.Meio;
import mz.gestprobd.tables.records.PagamentoFornecedorRecord;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** O que se deve aos fornecedores. É do Núcleo: funciona sem o módulo Compras, e também com ele em Leitura. */
@RestController
@RequestMapping("/api/v1/contas-a-pagar")
class OperacoesDeContasAPagar {
    private static final String FALTA = "É obrigatório.", PRECO = "[0-9]{1,12}(\\.[0-9]{1,2})?", DUAS_CASAS = "Indique um valor com até 2 casas decimais.", POSITIVO = "Tem de ser maior do que zero.";
    /** Como nos cadastros: sem o carácter nulo nem substitutos soltos, que a base não aceita. */
    private static final String CARACTER = "[^\\x00\\p{Cs}]", DE_1_A_20 = CARACTER + "{1,20}", DE_1_A_100 = CARACTER + "{1,100}", DE_1_A_500 = CARACTER + "{1,500}", ATE_100 = CARACTER + "{0,100}", ATE_200 = CARACTER + "{0,200}", ATE_2000 = CARACTER + "{0,2000}";
    private static final String TAMANHO = "Tem caracteres a mais, ou algum que não se pode guardar.";

    /** Os anos de um documento no gespro: de 2000 a 2100. */
    private static final Instant DESDE = Instant.parse("2000-01-01T00:00:00Z"), ATE = Instant.parse("2101-01-01T00:00:00Z");

    record DocumentoDoFornecedor(@NotNull(message = FALTA) @Pattern(regexp = DE_1_A_100, message = TAMANHO) String numero, @NotNull(message = FALTA) Instant data) {
        DocumentoDoFornecedor {
            numero = aparar(numero);
        }
    }

    record IvaPorTaxa(@NotNull(message = FALTA) @Pattern(regexp = "0(\\.[0-9]{1,6})?", message = "Indique a taxa como fracção, por exemplo 0.16.") String taxa,
        @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) String base, @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) String iva) {}

    record IvaDaFactura(@NotNull(message = FALTA) @Pattern(regexp = "INVENTARIOS|ATIVOS|OUTROS_BENS_SERVICOS", message = "Escolha INVENTARIOS, ATIVOS ou OUTROS_BENS_SERVICOS.") String tipoAquisicao,
        @NotEmpty(message = FALTA) List<@NotNull(message = FALTA) @Valid IvaPorTaxa> linhas) {}

    record NovaContaAPagar(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) UUID fornecedor, @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_500, message = TAMANHO) String descricao,
            @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) @DecimalMin(value = "0", inclusive = false, message = POSITIVO) String valor,
            @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_20, message = TAMANHO) String contaDebito, @NotNull(message = FALTA) Instant emitidaEm, @NotNull(message = FALTA) Instant venceEm,
            @Pattern(regexp = ATE_2000, message = TAMANHO) String observacoes, @Valid DocumentoDoFornecedor documento, @Valid IvaDaFactura iva) {
        NovaContaAPagar {
            descricao = aparar(descricao);
            contaDebito = aparar(contaDebito);
            observacoes = aparar(observacoes);
        }

        ContasNaBase.NovaConta pedido() {
            if (iva != null && documento == null) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
            return new ContasNaBase.NovaConta(id, fornecedor, descricao, dinheiro(valor), contaDebito, data(emitidaEm), data(venceEm), observacoes,
                documento == null ? null : documento.numero().toUpperCase(Locale.ROOT), documento == null ? null : data(documento.data()), iva == null ? null : iva.tipoAquisicao(),
                iva == null ? List.of() : iva.linhas().stream().map(l -> new PorTaxa(new BigDecimal(l.taxa()).setScale(6), dinheiro(l.base()), dinheiro(l.iva()))).sorted(Comparator.comparing(PorTaxa::taxa)).toList());
        }
    }

    record MotivoDeCompra(@NotNull(message = FALTA) @Pattern(regexp = DE_1_A_500, message = TAMANHO) String motivo) {
        MotivoDeCompra {
            motivo = aparar(motivo);
        }
    }

    record NovoPagamentoAoFornecedor(@NotNull(message = FALTA) UUID id,
            @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) @DecimalMin(value = "0", inclusive = false, message = POSITIVO) String valor,
            @NotNull(message = FALTA) Instant pagoEm, @NotNull(message = FALTA) Meio meio, UUID contaBancaria, UUID sessaoCaixa,
            @Pattern(regexp = ATE_200, message = TAMANHO) String referencia, @Pattern(regexp = ATE_2000, message = TAMANHO) String observacoes) {
        NovoPagamentoAoFornecedor {
            referencia = aparar(referencia);
            observacoes = aparar(observacoes);
        }

        Pagamentos.NovoPagamento pedido() {
            return new Pagamentos.NovoPagamento(id, dinheiro(valor), data(pagoEm), meio, contaBancaria, sessaoCaixa, referencia, observacoes);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PagamentoAoFornecedorFeito(PagamentoAoFornecedor pagamento, ContaAPagar conta, byte[] abrirGaveta) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PagamentoAoFornecedor(UUID id, String numero, String valor, Instant pagoEm, String meio, UUID contaBancaria, UUID sessaoCaixa, String referencia, String observacoes, UUID lancamento, UUID autor, String porNome) {
        static PagamentoAoFornecedor de(PagamentoFornecedorRecord p, Map<UUID, String> nomes) {
            return new PagamentoAoFornecedor(p.getId(), p.getNumero(), p.getValor().toPlainString(), p.getPagoEm(), p.getMeio(), p.getContaBancaria(), p.getSessaoCaixa(), p.getReferencia(), p.getObservacoes(), p.getLancamento(), p.getAutor(), nomes.get(p.getAutor()));
        }
    }

    record Cancelamento(String motivo, UUID por, String porNome, Instant em) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ContaAPagar(UUID id, String numero, UUID fornecedor, String fornecedorNome, String fornecedorNuit, String descricao, String contaDebito, String valor, String base, String iva, Instant emitidaEm, Instant venceEm,
            String observacoes, DocumentoDoFornecedor documento, String tipoAquisicao, List<IvaPorTaxa> ivaPorTaxa, UUID lancamento, Instant lancadaEm, UUID recepcao, PedidosDasRecepcoes.Pedido pedido, String pago, String emFalta, SaldosDasContas.Situacao situacao,
            List<PagamentoAoFornecedor> pagamentos, Cancelamento cancelamento) {
        static ContaAPagar de(SaldosDasContas.Conta tudo, PedidosDasRecepcoes.Pedido pedido, Map<UUID, String> nomes) {
            var c = tudo.conta();
            var s = tudo.saldo();
            var fim = tudo.cancelamento();
            return new ContaAPagar(c.getId(), c.getNumero(), c.getFornecedor(), c.getFornecedorNome(), c.getFornecedorNuit(), c.getDescricao(), c.getContaDebito(), c.getValor().toPlainString(),
                c.getBase() == null ? null : c.getBase().toPlainString(), c.getIva() == null ? null : c.getIva().toPlainString(), c.getDataEmissao(), c.getDataVencimento(), c.getObservacoes(),
                c.getDocumentoNumero() == null ? null : new DocumentoDoFornecedor(c.getDocumentoNumero(), c.getDocumentoData()), c.getTipoAquisicao(),
                tudo.iva().stream().map(l -> new IvaPorTaxa(l.getTaxa().stripTrailingZeros().toPlainString(), l.getBase().toPlainString(), l.getIva().toPlainString())).toList(),
                c.getLancamento(), tudo.lancadaEm(), c.getOrigemId(), pedido, s.pago().toPlainString(), s.emFalta().toPlainString(), s.situacao(),
                tudo.pagamentos().stream().map(p -> PagamentoAoFornecedor.de(p, nomes)).toList(), fim == null ? null : new Cancelamento(fim.getMotivo(), fim.getAutor(), nomes.get(fim.getAutor()), fim.getCanceladaEm()));
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ResumoDaContaAPagar(UUID id, String numero, UUID fornecedor, String fornecedorNome, String descricao, String documento, Instant emitidaEm, Instant venceEm, String valor, String emFalta, String situacao) {
        static ResumoDaContaAPagar de(SaldosDasContas.Resumo c) {
            return new ResumoDaContaAPagar(c.id(), c.numero(), c.fornecedor(), c.fornecedorNome(), c.descricao(), c.documento(), c.emitidaEm(), c.venceEm(), c.valor().toPlainString(), c.emFalta().toPlainString(), c.situacao());
        }
    }

    record Indicadores(int total, String emDivida, int vencidas, int liquidadas) {}

    record PaginaContasAPagar(List<ResumoDaContaAPagar> itens, int total, Indicadores indicadores) {}

    record AntiguidadeDoFornecedor(UUID fornecedor, String nome, String corrente, String de1a30, String de31a60, String de61a90, String mais90, String total) {
        static AntiguidadeDoFornecedor de(SaldosDasContas.Antiguidade a) {
            return new AntiguidadeDoFornecedor(a.fornecedor(), a.nome(), a.corrente().toPlainString(), a.de1a30().toPlainString(), a.de31a60().toPlainString(), a.de61a90().toPlainString(), a.mais90().toPlainString(), a.total().toPlainString());
        }
    }

    private final ContasNaBase contas;
    private final SaldosDasContas saldos;
    private final Pagamentos pagamentos;
    private final MeiosDePagamento meios;
    private final PedidosDasRecepcoes pedidos;
    private final Pessoas pessoas;

    OperacoesDeContasAPagar(ContasNaBase contas, SaldosDasContas saldos, Pagamentos pagamentos, MeiosDePagamento meios, PedidosDasRecepcoes pedidos, Pessoas pessoas) {
        this.contas = contas;
        this.saldos = saldos;
        this.pagamentos = pagamentos;
        this.meios = meios;
        this.pedidos = pedidos;
        this.pessoas = pessoas;
    }

    private static String aparar(String texto) {
        return texto == null || texto.isBlank() ? null : texto.strip();
    }

    private static BigDecimal dinheiro(String valor) {
        return new BigDecimal(valor).setScale(2);
    }

    /** Ao milissegundo, como a base guarda. */
    private static Instant data(Instant data) {
        if (data.isBefore(DESDE) || !data.isBefore(ATE)) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return data.truncatedTo(ChronoUnit.MILLIS);
    }

    /** Os anos do contrato têm quatro algarismos; os que o Java aceita a mais não cabem na base. */
    private static void exigirDia(LocalDate dia) {
        if (dia != null && (dia.getYear() < 1 || dia.getYear() > 9999)) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "fornecedores:ver")
    PaginaContasAPagar listarContasAPagar(@RequestParam(defaultValue = "") String pesquisa, @RequestParam(required = false) SaldosDasContas.Situacao situacao, @RequestParam(required = false) UUID fornecedor,
            @RequestParam(required = false) @DateTimeFormat(pattern = "uuuu-MM-dd") LocalDate venceDesde, @RequestParam(required = false) @DateTimeFormat(pattern = "uuuu-MM-dd") LocalDate venceAte, @RequestParam(defaultValue = "0") int pagina) {
        if (pagina < 0 || pagina > 100_000 || !pesquisa.matches(ATE_100)) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        exigirDia(venceDesde);
        exigirDia(venceAte);
        var p = saldos.listar(new SaldosDasContas.Filtros(aparar(pesquisa), situacao, fornecedor, venceDesde, venceAte), pagina);
        var i = p.indicadores();
        return new PaginaContasAPagar(p.itens().stream().map(ResumoDaContaAPagar::de).toList(), p.total(), new Indicadores(i.total(), i.emDivida().toPlainString(), i.vencidas(), i.liquidadas()));
    }

    @GetMapping("/antiguidade")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "fornecedores:ver")
    List<AntiguidadeDoFornecedor> consultarAntiguidadeDasContasAPagar() {
        return saldos.antiguidade().stream().map(AntiguidadeDoFornecedor::de).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = NUCLEO, permissao = "compras:conta-pagar:criar")
    ContaAPagar registarContaAPagar(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovaContaAPagar p) {
        contas.registar(p.pedido(), autor.id());
        return consultarContaAPagar(p.id());
    }

    @GetMapping("/contas-a-debitar")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "compras:conta-pagar:criar")
    List<ContasNaBase.ContaADebitar> listarContasADebitar() {
        return contas.contasADebitar();
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "fornecedores:ver")
    ContaAPagar consultarContaAPagar(@PathVariable UUID id) {
        var tudo = saldos.conta(id);
        var quem = tudo.pagamentos().stream().map(PagamentoFornecedorRecord::getAutor).collect(Collectors.toSet());
        if (tudo.cancelamento() != null) quem.add(tudo.cancelamento().getAutor());
        // Ao lado da conta, e não na mesma leitura: nem a origem nem quem pagou mudam depois.
        return ContaAPagar.de(tudo, tudo.conta().getOrigemId() == null ? null : pedidos.daRecepcao(tudo.conta().getOrigemId()), pessoas.nomes(quem));
    }

    @PostMapping("/{id}/cancelamento")
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "compras:conta-pagar:cancelar")
    ContaAPagar cancelarContaAPagar(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody MotivoDeCompra p) {
        contas.cancelar(id, p.motivo(), autor.id());
        return consultarContaAPagar(id);
    }

    @PostMapping("/{id}/pagamentos")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = NUCLEO, permissao = "compras:pagamento:registar")
    PagamentoAoFornecedorFeito pagarContaAPagar(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody NovoPagamentoAoFornecedor p) {
        var feito = pagamentos.pagar(id, p.pedido(), autor);
        var conta = consultarContaAPagar(id);
        return new PagamentoAoFornecedorFeito(conta.pagamentos().stream().filter(x -> x.id().equals(p.id())).findFirst().orElseThrow(), conta, meios.impulso(feito.getSessaoCaixa(), autor.posto()));
    }
}
