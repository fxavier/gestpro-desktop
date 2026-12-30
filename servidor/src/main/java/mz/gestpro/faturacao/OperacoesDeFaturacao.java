package mz.gestpro.faturacao;

import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.EMISSAO;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.Faturas.Conteudo;
import mz.gestpro.faturacao.Faturas.Fatura;
import mz.gestpro.nucleo.Maputo;
import mz.gestprobd.tables.records.FaturaRecord;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/faturas")
class OperacoesDeFaturacao {
    private static final String FALTA = "É obrigatório.", PRECO = "[0-9]{1,12}(\\.[0-9]{1,2})?", DUAS_CASAS = "Indique um valor com até 2 casas decimais.";

    /** Os anos de um documento no gespro: de 2000 a 2100. */
    private static final Instant DESDE = Instant.parse("2000-01-01T00:00:00Z"), ATE = Instant.parse("2101-01-01T00:00:00Z");

    record PedidoDeLinha(UUID produto,
        @NotNull(message = FALTA) @Size(min = 1, max = 500, message = "Tem de ter entre 1 e 500 caracteres.") String descricao,
        @NotNull(message = FALTA) @Pattern(regexp = "[0-9]{1,10}(\\.[0-9]{1,4})?", message = "Indique uma quantidade com até 4 casas decimais.")
        @DecimalMin(value = "0", inclusive = false, message = "Tem de ser maior do que zero.") String quantidade,
        @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) String precoUnitario,
        @Pattern(regexp = PRECO, message = DUAS_CASAS) String desconto,
        @NotNull(message = FALTA) @Pattern(regexp = "0(\\.[0-9]{1,6})?", message = "Indique a taxa como fracção, por exemplo 0.16.") String taxaIva,
        @Size(max = 500, message = "Tem no máximo 500 caracteres.") String motivoIsencao) {

        LinhaDeFatura calcular() {
            return LinhaDeFatura.calcular(produto, guardavel(descricao), new BigDecimal(quantidade), new BigDecimal(precoUnitario),
                desconto == null ? BigDecimal.ZERO : new BigDecimal(desconto), new BigDecimal(taxaIva), guardavel(motivoIsencao));
        }
    }

    record PedidoDeFatura(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) UUID cliente, @NotNull(message = FALTA) Instant dataEmissao,
        @NotNull(message = FALTA) Instant dataVencimento, @Size(max = 1000, message = "Tem no máximo 1000 caracteres.") String observacoes,
        @NotEmpty(message = "Tem de ter pelo menos uma linha.") @Size(max = 200, message = "Tem no máximo 200 linhas.")
        List<@NotNull(message = FALTA) @Valid PedidoDeLinha> linhas) {

        Conteudo conteudo() {
            for (var data : List.of(dataEmissao, dataVencimento)) if (data.isBefore(DESDE) || !data.isBefore(ATE)) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
            return new Conteudo(cliente, dataEmissao.truncatedTo(ChronoUnit.MILLIS), dataVencimento.truncatedTo(ChronoUnit.MILLIS),
                observacoes == null || observacoes.isBlank() ? null : guardavel(observacoes), linhas.stream().map(PedidoDeLinha::calcular).toList());
        }
    }

    record Resumo(UUID id, String numero, String clienteNome, Instant dataEmissao, Instant dataVencimento, boolean vencida, String total) {}

    record PaginaFaturas(List<Resumo> itens, int total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Linha(UUID produto, String descricao, String quantidade, String precoUnitario, String desconto, String taxaIva, String motivoIsencao, String subtotal, String iva, String total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record FaturaCompleta(@JsonUnwrapped Resumo resumo, UUID cliente, String clienteNuit, String clienteMorada, String subtotal, String ivaTotal, String observacoes,
        String hash, UUID lancamento, List<Linha> linhas) {}

    private final Faturas faturas;
    private final Integridade integridade;
    private final PdfsDasFaturas pdfs;
    private final Clock clock;

    OperacoesDeFaturacao(Faturas faturas, Integridade integridade, PdfsDasFaturas pdfs, Clock clock) {
        this.faturas = faturas;
        this.integridade = integridade;
        this.pdfs = pdfs;
        this.clock = clock;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:ver")
    PaginaFaturas listarFaturas(@RequestParam(defaultValue = "") String pesquisa, @RequestParam(defaultValue = "0") int pagina) {
        if (pagina < 0 || pagina > 100_000 || pesquisa.length() > 100) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var p = faturas.listar(guardavel(pesquisa), pagina);
        return new PaginaFaturas(p.itens().stream().map(this::resumo).toList(), p.total());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = Modulo.FATURACAO, permissao = "faturacao:fatura:emitir")
    FaturaCompleta emitirFatura(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody PedidoDeFatura p) {
        return completa(faturas.emitir(p.id(), p.conteudo(), autor.id()));
    }

    @GetMapping("/integridade")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura", transaccaoPropria = true)
    Integridade.Resultado verificarFaturas() {
        return integridade.verificar(Integridade.LOTE);
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:ver")
    FaturaCompleta consultarFatura(@PathVariable UUID id) {
        return completa(faturas.obter(id));
    }

    @GetMapping("/{id}/pdf")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:ver", transaccaoPropria = true)
    ResponseEntity<byte[]> descarregarFatura(@PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).body(pdfs.obter(id));
    }

    private Resumo resumo(FaturaRecord f) {
        var vencida = Maputo.dia(clock.instant()).isAfter(Maputo.dia(f.getDataVencimento()));
        return new Resumo(f.getId(), f.getNumero(), f.getClienteNome(), f.getDataEmissao(), f.getDataVencimento(), vencida, f.getTotal().toPlainString());
    }

    private FaturaCompleta completa(Fatura fatura) {
        var f = fatura.cabecalho();
        return new FaturaCompleta(resumo(f), f.getCliente(), f.getClienteNuit(), f.getClienteMorada(), f.getSubtotal().toPlainString(), f.getIvaTotal().toPlainString(),
            f.getObservacoes(), f.getHash(), f.getLancamento(), fatura.linhas().stream().map(l -> new Linha(l.produto(), l.descricao(), l.quantidade().toPlainString(),
                l.precoUnitario().toPlainString(), l.desconto().toPlainString(), l.taxaIva().stripTrailingZeros().toPlainString(), l.motivoIsencao(),
                l.subtotal().toPlainString(), l.iva().toPlainString(), l.total().toPlainString())).toList());
    }

    /** O PostgreSQL não guarda o carácter nulo, e meio par substituto mudava ao gravar: o hash deixava de bater. */
    private static String guardavel(String texto) {
        if (texto != null && (texto.indexOf('\0') >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(texto))) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return texto;
    }
}
