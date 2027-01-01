package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.Modulo.VENDAS_POS;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.EMISSAO;
import static mz.gestpro.contratos.Operacao.Classe.ENCERRAMENTO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import mz.gestpro.caixa.Caixas;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.LinhaDeFatura;
import mz.gestpro.faturacao.Vendas;
import mz.gestpro.faturacao.Vendas.LinhaACreditar;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestpro.inventario.Stock;
import mz.gestpro.nucleo.Produtos;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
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
@RequestMapping("/api/v1/pos")
class OperacoesDoPos {
    private static final int MAXIMO_DE_PRODUTOS = 50;
    private static final String FALTA = "É obrigatório.", QUANTIA = "[0-9]{1,12}(\\.[0-9]{1,2})?", DUAS_CASAS = "Indique um valor com até 2 casas decimais.";
    private static final String QUANTIDADE = "(?=.*[1-9])[0-9]{1,10}(\\.[0-9]{1,4})?", QUATRO_CASAS = "Indique uma quantidade maior do que zero, com até 4 casas decimais.";
    /** Conta caracteres e não unidades UTF-16, e recusa o carácter nulo e os substitutos soltos, que a base não aceita. */
    private static final String CARACTER = "[^\\x00\\p{Cs}]";

    record ArmazemDoTerminal(@NotNull(message = FALTA) UUID armazem) {}

    record NovaSessaoPos(@NotNull(message = FALTA) UUID terminal) {}

    /** O desconto está no contrato para quando houver quem o autorize. Até lá, só zero. */
    record LinhaDeVenda(@NotNull(message = FALTA) UUID produto, @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE, message = QUATRO_CASAS) String quantidade,
        @Pattern(regexp = "0{1,3}(\\.0{1,2})?", message = "Por agora não há descontos.") String descontoPercentagem) {}

    record PagamentoDeVenda(@NotNull(message = FALTA) @Pattern(regexp = "DINHEIRO|CARTAO|TRANSFERENCIA|MPESA|EMOLA|CREDITO", message = "Não é um meio de pagamento.") String meio,
        @NotNull(message = FALTA) @Pattern(regexp = QUANTIA, message = DUAS_CASAS) String valor, @Pattern(regexp = QUANTIA, message = DUAS_CASAS) String recebido,
        @Pattern(regexp = CARACTER + "{1,100}", message = "No máximo 100 caracteres, sem o carácter nulo.") String referencia) {

        PagamentoDeVenda {
            referencia = aparar(referencia);
        }
    }

    record NovaVenda(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) UUID sessaoPos, UUID cliente,
        @NotNull(message = FALTA) @Size(min = 1, max = 200, message = "Entre 1 e 200 linhas.") List<@NotNull(message = FALTA) @Valid LinhaDeVenda> linhas,
        @NotNull(message = FALTA) @Size(min = 1, max = 10, message = "Entre 1 e 10 pagamentos.") List<@NotNull(message = FALTA) @Valid PagamentoDeVenda> pagamentos) {}

    record LinhaDevolvida(@NotNull(message = FALTA) @Min(value = 0, message = "A primeira linha é a 0.") @Max(value = 199, message = "A última linha possível é a 199.") Integer ordem,
        @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE, message = QUATRO_CASAS) String quantidade) {}

    record PagamentoADevolver(@NotNull(message = FALTA) @Pattern(regexp = "DINHEIRO|CARTAO|TRANSFERENCIA|MPESA|EMOLA", message = "Não é um meio de devolução.") String meio,
        @NotNull(message = FALTA) @Pattern(regexp = "(?=.*[1-9])" + QUANTIA, message = "Indique um valor maior do que zero, com até 2 casas decimais.") String valor) {}

    record NovaDevolucao(@NotNull(message = FALTA) UUID id,
        @NotNull(message = FALTA) @Pattern(regexp = CARACTER + "{5,500}", message = "Entre 5 e 500 caracteres, sem o carácter nulo.") String motivo,
        @Size(min = 1, max = 200, message = "Entre 1 e 200 linhas, ou nenhum campo para anular tudo.") List<@NotNull(message = FALTA) @Valid LinhaDevolvida> linhas,
        @NotNull(message = FALTA) @Size(max = 5, message = "No máximo 5 meios.") List<@NotNull(message = FALTA) @Valid PagamentoADevolver> devolucao,
        @Pattern(regexp = "[0-9]{1,16}(\\.[0-9]{1,2})?", message = DUAS_CASAS) String totalAprovado) {

        NovaDevolucao {
            motivo = aparar(motivo);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SessaoPos(UUID id, UUID sessaoCaixa, UUID terminal, UUID operador, Instant abertaEm, Instant fechadaEm) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ProdutoPos(UUID id, String sku, String nome, String unidadeMedida, String precoVenda, String taxaIva, String codigoBarras, String disponivel) {}

    record ProdutosPos(List<ProdutoPos> itens) {}

    record ResumoDeVenda(UUID id, String numero, String faturaNumero, String clienteNome, Instant vendidaEm, String total, boolean anulada) {}

    record PaginaVendas(List<ResumoDeVenda> itens, int total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Linha(UUID produto, String descricao, String quantidade, String precoUnitario, String desconto, String taxaIva, String motivoIsencao, String subtotal, String iva, String total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PagamentoFeito(Meio meio, String valor, String troco, String referencia) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DevolucaoDeVenda(UUID id, boolean anulacao, String notaCredito, String motivo, UUID autor, UUID aprovadaPor, Instant feitaEm, String total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Venda(UUID id, String numero, UUID fatura, String faturaNumero, String faturaTipo, UUID sessaoPos, UUID operador, Instant vendidaEm, UUID cliente, String clienteNome,
        String subtotal, String ivaTotal, String total, boolean anulada, List<Linha> linhas, List<PagamentoFeito> pagamentos, List<DevolucaoDeVenda> devolucoes,
        AvisoDeCredito avisoDeCredito, byte[] abrirGaveta) {}

    record AvisoDeCredito(String utilizado, String limite) {}

    private final SessoesPos sessoes;
    private final VendasDoPos vendas;
    private final Produtos produtos;
    private final Stock stock;
    private final Caixas caixas;

    OperacoesDoPos(SessoesPos sessoes, VendasDoPos vendas, Produtos produtos, Stock stock, Caixas caixas) {
        this.sessoes = sessoes;
        this.vendas = vendas;
        this.produtos = produtos;
        this.stock = stock;
        this.caixas = caixas;
    }

    @PutMapping("/terminais/{id}/armazem")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = VENDAS_POS, permissao = "pos:configurar")
    void definirArmazemDoTerminal(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody ArmazemDoTerminal p) {
        sessoes.definirArmazem(id, p.armazem(), autor.id());
    }

    @GetMapping("/terminais/{id}/armazem")
    @Operacao(classe = CONSULTA, modulo = VENDAS_POS, permissao = "pos:operar")
    ArmazemDoTerminal consultarArmazemDoTerminal(@PathVariable UUID id) {
        return new ArmazemDoTerminal(sessoes.armazem(id).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO)));
    }

    @PostMapping("/sessoes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = VENDAS_POS, permissao = "pos:operar", porPin = true)
    SessaoPos abrirSessaoPos(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovaSessaoPos p) {
        return sessao(sessoes.abrir(p.terminal(), autor));
    }

    @PostMapping("/sessoes/{id}/fecho")
    @Operacao(classe = ENCERRAMENTO, modulo = VENDAS_POS, permissao = "pos:operar", porPin = true)
    SessaoPos fecharSessaoPos(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return sessao(sessoes.fechar(id, autor.id()));
    }

    @GetMapping("/produtos")
    @Operacao(classe = CONSULTA, modulo = VENDAS_POS, permissao = "pos:operar", porPin = true)
    ProdutosPos procurarProdutosPos(@RequestParam UUID terminal, @RequestParam(required = false) String pesquisa) {
        var armazem = sessoes.exigirArmazem(terminal);
        var encontrados = produtos.pesquisar(texto(pesquisa), MAXIMO_DE_PRODUTOS);
        var disponivel = stock.disponivel(armazem, encontrados.stream().map(Produtos.Produto::id).collect(Collectors.toSet()));
        return new ProdutosPos(encontrados.stream().map(p -> new ProdutoPos(p.id(), p.sku(), p.nome(), p.unidadeMedida(), p.precoVenda().setScale(2).toPlainString(), taxa(p.taxaIva()),
            p.codigoBarras(), disponivel.containsKey(p.id()) ? disponivel.get(p.id()).setScale(4).toPlainString() : null)).toList());
    }

    @GetMapping("/vendas")
    @Operacao(classe = CONSULTA, modulo = VENDAS_POS, permissao = "vendas:ver", porPin = true)
    PaginaVendas listarVendas(@RequestParam(required = false) String pesquisa, @RequestParam(required = false) UUID sessaoCaixa, @RequestParam(defaultValue = "0") int pagina) {
        if (pagina < 0 || pagina > 100_000) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var p = vendas.listar(texto(pesquisa), sessaoCaixa, pagina);
        return new PaginaVendas(p.itens().stream().map(r -> new ResumoDeVenda(r.dados().getId(), r.dados().getNumero(), r.fatura().numero(), r.fatura().clienteNome(),
            r.dados().getVendidaEm(), r.dados().getTotal().toPlainString(), r.anulada())).toList(), p.total());
    }

    @PostMapping("/vendas")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = VENDAS_POS, permissao = "pos:operar", porPin = true)
    Venda vender(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovaVenda p) {
        return venda(vendas.vender(new VendasDoPos.Pedido(p.id(), p.sessaoPos(), p.cliente(),
            p.linhas().stream().map(l -> new Vendas.Linha(l.produto(), quantidade(l.quantidade()), new BigDecimal("0.00"))).toList(),
            p.pagamentos().stream().map(OperacoesDoPos::pagamento).toList()), autor));
    }

    @GetMapping("/vendas/{id}")
    @Operacao(classe = CONSULTA, modulo = VENDAS_POS, permissao = "vendas:ver", porPin = true)
    Venda consultarVenda(@PathVariable UUID id) {
        return venda(vendas.consultar(id));
    }

    @PostMapping("/vendas/{id}/devolucoes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = VENDAS_POS, permissao = "pos:operar", porPin = true, aprovavel = true)
    Venda devolverVenda(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody NovaDevolucao p) {
        var v = vendas.devolver(id, new VendasDoPos.Devolucao(p.id(), p.motivo(),
            p.linhas() == null ? List.of() : p.linhas().stream().map(l -> new LinhaACreditar(l.ordem(), quantidade(l.quantidade()))).toList(),
            p.devolucao().stream().map(d -> new Vendas.Pagamento(Meio.valueOf(d.meio()), dinheiro(d.valor()))).toList(),
            p.totalAprovado() == null ? null : dinheiro(p.totalAprovado())), autor);
        // Só esta devolução: outra da mesma venda pode ter saído de outro caixa, ou não ter sido em numerário.
        var caixa = v.devolucoes().stream().map(VendasDoPos.DevolucaoFeita::dados).filter(d -> d.getId().equals(p.id())).findFirst().orElseThrow().getSessaoCaixa();
        return venda(v, caixa == null ? null : caixas.impulso(caixa, autor.posto()));
    }

    /** O troco é o que se recebeu a mais, e só o dinheiro o dá. */
    private static VendasDoPos.Pagamento pagamento(PagamentoDeVenda p) {
        var meio = Meio.valueOf(p.meio());
        var valor = dinheiro(p.valor());
        var troco = p.recebido() == null ? new BigDecimal("0.00") : dinheiro(p.recebido()).subtract(valor);
        if (troco.signum() < 0 || p.recebido() != null && meio != Meio.DINHEIRO) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return new VendasDoPos.Pagamento(meio, valor, troco, p.referencia());
    }

    /** Os padrões já limitaram as casas: aqui só se completam. */
    private static BigDecimal dinheiro(String texto) {
        return new BigDecimal(texto).setScale(2);
    }

    private static BigDecimal quantidade(String texto) {
        return new BigDecimal(texto).setScale(4);
    }

    /** Vazio vale como ausente. */
    private static String aparar(String texto) {
        return texto == null || texto.isBlank() ? null : texto.strip();
    }

    private static String texto(String pesquisa) {
        var aparado = aparar(pesquisa);
        if (aparado != null && !aparado.matches(CARACTER + "{1,100}")) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return aparado;
    }

    /** Sem taxa em vigor hoje fica ausente. */
    private static String taxa(BigDecimal taxa) {
        return taxa == null ? null : taxa.stripTrailingZeros().toPlainString();
    }

    /** O contrato pára nos milissegundos. */
    private static Instant instante(Instant i) {
        return i == null ? null : i.truncatedTo(ChronoUnit.MILLIS);
    }

    private static SessaoPos sessao(SessoesPos.Sessao sessao) {
        var s = sessao.dados();
        return new SessaoPos(s.getId(), s.getSessaoCaixa(), sessao.terminal(), s.getOperador(), instante(s.getAbertaEm()), instante(s.getFechadaEm()));
    }

    private static Linha linha(LinhaDeFatura l) {
        return new Linha(l.produto(), l.descricao(), l.quantidade().toPlainString(), l.precoUnitario().toPlainString(), l.desconto().toPlainString(), taxa(l.taxaIva()), l.motivoIsencao(),
            l.subtotal().toPlainString(), l.iva().toPlainString(), l.total().toPlainString());
    }

    private static Venda venda(VendasDoPos.Venda venda) {
        return venda(venda, null);
    }

    private static Venda venda(VendasDoPos.Venda venda, byte[] abrirGaveta) {
        var v = venda.dados();
        var f = venda.fatura();
        var aviso = venda.avisoDeCredito();
        return new Venda(v.getId(), v.getNumero(), v.getFatura(), f.numero(), f.tipo(), v.getSessaoPos(), venda.operador(), v.getVendidaEm(), v.getCliente(), f.clienteNome(),
            f.subtotal().toPlainString(), f.ivaTotal().toPlainString(), v.getTotal().toPlainString(), venda.anulada(), f.linhas().stream().map(OperacoesDoPos::linha).toList(),
            venda.pagamentos().stream().map(p -> new PagamentoFeito(p.meio(), p.valor().toPlainString(), p.troco().toPlainString(), p.referencia())).toList(),
            venda.devolucoes().stream().map(d -> new DevolucaoDeVenda(d.dados().getId(), d.dados().getAnulacao(), d.nota().numero(), d.dados().getMotivo(), d.dados().getAutor(),
                d.dados().getAprovadaPor(), instante(d.dados().getFeitaEm()), d.nota().total().toPlainString())).toList(),
            aviso == null ? null : new AvisoDeCredito(aviso.utilizado().toPlainString(), aviso.limite().toPlainString()), abrirGaveta);
    }
}
