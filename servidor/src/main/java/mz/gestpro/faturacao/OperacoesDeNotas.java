package mz.gestpro.faturacao;

import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.EMISSAO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;
import static mz.gestpro.contratos.Operacao.Classe.MANUTENCAO;
import static mz.gestpro.faturacao.Campos.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.NotasDeDebito.Natureza;
import mz.gestpro.faturacao.OperacoesDeRecebimentos.Recebimento;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestprobd.tables.records.NotaCreditoRecord;
import mz.gestprobd.tables.records.NotaDebitoRecord;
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

/** Notas de crédito e de débito. */
@RestController
@RequestMapping("/api/v1")
class OperacoesDeNotas {
    private static final String SEM_LINHAS = "Tem de ter pelo menos uma linha.", DEMASIADAS = "Tem no máximo 200 linhas.";

    record LinhaACreditar(@NotNull(message = FALTA) @Min(value = 0, message = "É a ordem de uma linha da factura.") @Max(value = 199, message = "É a ordem de uma linha da factura.") Integer ordem,
        @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE, message = QUATRO_CASAS) @DecimalMin(value = "0", inclusive = false, message = POSITIVO) String quantidade) {}

    record NovaNotaDeCredito(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) UUID fatura, @NotNull(message = FALTA) @Size(min = 1, max = 500, message = DE_1_A_500) String motivo,
        @NotNull(message = FALTA) Instant dataEmissao, @NotEmpty(message = SEM_LINHAS) @Size(max = 200, message = DEMASIADAS) List<@NotNull(message = FALTA) @Valid LinhaACreditar> linhas) {

        NotasDeCredito.Conteudo conteudo() {
            return new NotasDeCredito.Conteudo(fatura, obrigatorio(motivo), data(dataEmissao),
                linhas.stream().map(l -> new Vendas.LinhaACreditar(l.ordem(), new BigDecimal(l.quantidade()).setScale(4))).toList());
        }
    }

    record LinhaADebitar(@NotNull(message = FALTA) @Size(min = 1, max = 500, message = DE_1_A_500) String descricao,
        @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE, message = QUATRO_CASAS) @DecimalMin(value = "0", inclusive = false, message = POSITIVO) String quantidade,
        @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) String precoUnitario, @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) String desconto,
        @NotNull(message = FALTA) @Pattern(regexp = TAXA, message = FRACCAO) String taxaIva, @Size(max = 500, message = ATE_500) String motivoIsencao) {

        LinhaDeFatura calcular() {
            return LinhaDeFatura.calcular(null, guardavel(descricao), new BigDecimal(quantidade), new BigDecimal(precoUnitario), new BigDecimal(desconto), new BigDecimal(taxaIva), guardavel(motivoIsencao));
        }
    }

    record NovaNotaDeDebito(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) UUID cliente, UUID fatura, @NotNull(message = FALTA) Natureza natureza,
        @Pattern(regexp = "[67][0-9]{1,9}", message = "Indique uma conta das classes 6 ou 7.") String contaCredito, @NotNull(message = FALTA) @Size(min = 1, max = 500, message = DE_1_A_500) String motivo,
        @NotNull(message = FALTA) Instant dataEmissao, @NotEmpty(message = SEM_LINHAS) @Size(max = 200, message = DEMASIADAS) List<@NotNull(message = FALTA) @Valid LinhaADebitar> linhas) {

        NotasDeDebito.Conteudo conteudo() {
            return new NotasDeDebito.Conteudo(cliente, fatura, natureza, contaCredito, obrigatorio(motivo), data(dataEmissao), linhas.stream().map(LinhaADebitar::calcular).toList());
        }
    }

    record LiquidacaoDeNota(Meio meio, UUID contaBancaria, UUID sessaoCaixa) {}

    record Motivo(@NotNull(message = FALTA) @Size(min = 5, max = 500, message = DE_5_A_500) String motivo) {}

    record ResumoDeCredito(UUID id, String numero, UUID fatura, String faturaNumero, String clienteNome, Instant dataEmissao, String total, NotasDeCredito.Estado estado) {}

    record PaginaDeCredito(List<ResumoDeCredito> itens, int total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LiquidacaoFeita(String forma, String valor, String meio) {}

    record NotaDeCredito(@JsonUnwrapped ResumoDeCredito resumo, UUID cliente, String clienteNuit, String subtotal, String ivaTotal, String motivo, String hash, UUID lancamento,
        List<Linha> linhas, List<LiquidacaoFeita> liquidacoes, @JsonInclude(JsonInclude.Include.NON_NULL) byte[] abrirGaveta) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ResumoDeDebito(UUID id, String numero, UUID fatura, String faturaNumero, String clienteNome, Instant dataEmissao, String total, NotasDeCredito.Estado estado, String natureza) {}

    record PaginaDeDebito(List<ResumoDeDebito> itens, int total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record NotaDeDebito(@JsonUnwrapped ResumoDeDebito resumo, String contaCredito, UUID cliente, String clienteNuit, String subtotal, String ivaTotal, String motivo, String hash, UUID lancamento,
        List<Linha> linhas, Recebimento recebimento) {}

    private final NotasDeCredito creditos;
    private final Liquidacoes liquidacoes;
    private final NotasDeDebito debitos;
    private final Recebimentos recebimentos;
    private final PdfsDasFaturas pdfs;
    private final Meios meios;

    OperacoesDeNotas(NotasDeCredito creditos, Liquidacoes liquidacoes, NotasDeDebito debitos, Recebimentos recebimentos, PdfsDasFaturas pdfs, Meios meios) {
        this.creditos = creditos;
        this.liquidacoes = liquidacoes;
        this.debitos = debitos;
        this.recebimentos = recebimentos;
        this.pdfs = pdfs;
        this.meios = meios;
    }

    @GetMapping("/notas-credito")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    PaginaDeCredito listarNotasDeCredito(@RequestParam(defaultValue = "") String pesquisa, @RequestParam(required = false) UUID fatura, @RequestParam(defaultValue = "0") int pagina) {
        Campos.pagina(pagina);
        var p = creditos.listar(Campos.pesquisa(pesquisa), fatura, pagina);
        return new PaginaDeCredito(p.itens().stream().map(n -> resumo(n.nota(), n.estado())).toList(), p.total());
    }

    @PostMapping("/notas-credito")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = Modulo.FATURACAO, permissao = "faturacao:nc:emitir")
    NotaDeCredito emitirNotaDeCredito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovaNotaDeCredito p) {
        return credito(creditos.emitir(p.id(), p.conteudo(), autor.id()));
    }

    @GetMapping("/notas-credito/{id}")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    NotaDeCredito consultarNotaDeCredito(@PathVariable UUID id) {
        return credito(creditos.obter(id));
    }

    @GetMapping("/notas-credito/{id}/pdf")
    @Operacao(classe = MANUTENCAO, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura", transaccaoPropria = true)
    ResponseEntity<byte[]> descarregarNotaDeCredito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).body(pdfs.entregar(Especie.NOTA_CREDITO, id, autor));
    }

    @PostMapping("/notas-credito/{id}/liquidacao")
    @Operacao(classe = ESCRITA, modulo = Modulo.FATURACAO, permissao = "faturacao:nc:liquidar")
    NotaDeCredito liquidarNotaDeCredito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody LiquidacaoDeNota p) {
        var caixa = liquidacoes.liquidar(id, p.meio() == null ? null : OperacoesDeRecebimentos.escolha(p.meio(), p.contaBancaria(), p.sessaoCaixa()), autor);
        return credito(creditos.obter(id), meios.impulso(caixa, autor.posto()));
    }

    @PostMapping("/notas-credito/{id}/cancelamento")
    @Operacao(classe = ESCRITA, modulo = Modulo.FATURACAO, permissao = "faturacao:nc:cancelar")
    NotaDeCredito cancelarNotaDeCredito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Motivo p) {
        creditos.cancelar(id, obrigatorio(p.motivo()), autor.id());
        return credito(creditos.obter(id));
    }

    @GetMapping("/notas-debito")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    PaginaDeDebito listarNotasDeDebito(@RequestParam(defaultValue = "") String pesquisa, @RequestParam(required = false) UUID cliente, @RequestParam(defaultValue = "0") int pagina) {
        Campos.pagina(pagina);
        var p = debitos.listar(Campos.pesquisa(pesquisa), cliente, pagina);
        return new PaginaDeDebito(p.itens().stream().map(n -> resumo(n.nota(), n.estado())).toList(), p.total());
    }

    @PostMapping("/notas-debito")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = Modulo.FATURACAO, permissao = "faturacao:nd:emitir")
    NotaDeDebito emitirNotaDeDebito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovaNotaDeDebito p) {
        return debito(debitos.emitir(p.id(), p.conteudo(), autor.id()));
    }

    @GetMapping("/notas-debito/{id}")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    NotaDeDebito consultarNotaDeDebito(@PathVariable UUID id) {
        return debito(debitos.obter(id));
    }

    @GetMapping("/notas-debito/{id}/pdf")
    @Operacao(classe = MANUTENCAO, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura", transaccaoPropria = true)
    ResponseEntity<byte[]> descarregarNotaDeDebito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).body(pdfs.entregar(Especie.NOTA_DEBITO, id, autor));
    }

    @PostMapping("/notas-debito/{id}/cancelamento")
    @Operacao(classe = ESCRITA, modulo = Modulo.FATURACAO, permissao = "faturacao:nd:cancelar")
    NotaDeDebito cancelarNotaDeDebito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Motivo p) {
        debitos.cancelar(id, obrigatorio(p.motivo()), autor.id());
        return debito(debitos.obter(id));
    }

    private static ResumoDeCredito resumo(NotaCreditoRecord n, NotasDeCredito.Estado estado) {
        return new ResumoDeCredito(n.getId(), n.getNumero(), n.getFatura(), n.getFaturaNumero(), n.getClienteNome(), n.getDataEmissao(), n.getTotal().toPlainString(), estado);
    }

    private NotaDeCredito credito(Documento<NotaCreditoRecord> nota) {
        return credito(nota, null);
    }

    private NotaDeCredito credito(Documento<NotaCreditoRecord> nota, byte[] abrirGaveta) {
        var n = nota.cabecalho();
        return new NotaDeCredito(resumo(n, creditos.estado(n.getId())), n.getCliente(), n.getClienteNuit(), n.getSubtotal().toPlainString(), n.getIvaTotal().toPlainString(), n.getMotivo(), n.getHash(),
            n.getLancamento(), nota.linhas().stream().map(Linha::de).toList(),
            liquidacoes.daNota(n.getId()).stream().map(l -> new LiquidacaoFeita(l.getForma(), l.getValor().toPlainString(), l.getMeio())).toList(), abrirGaveta);
    }

    private static ResumoDeDebito resumo(NotaDebitoRecord n, NotasDeCredito.Estado estado) {
        return new ResumoDeDebito(n.getId(), n.getNumero(), n.getFatura(), n.getFaturaNumero(), n.getClienteNome(), n.getDataEmissao(), n.getTotal().toPlainString(), estado, n.getNatureza());
    }

    private NotaDeDebito debito(Documento<NotaDebitoRecord> nota) {
        var n = nota.cabecalho();
        return new NotaDeDebito(resumo(n, debitos.estado(n.getId())), n.getContaCredito(), n.getCliente(), n.getClienteNuit(), n.getSubtotal().toPlainString(), n.getIvaTotal().toPlainString(), n.getMotivo(),
            n.getHash(), n.getLancamento(), nota.linhas().stream().map(Linha::de).toList(), recebimentos.daNotaDeDebito(n.getId()).map(Recebimento::de).orElse(null));
    }
}
