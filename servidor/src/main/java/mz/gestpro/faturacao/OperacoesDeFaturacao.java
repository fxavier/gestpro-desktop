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
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.Campos.Linha;
import mz.gestpro.faturacao.Faturas.Conteudo;
import mz.gestpro.faturacao.OperacoesDeRecebimentos.NovoRecebimento;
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
    record PedidoDeLinha(UUID produto,
        @NotNull(message = FALTA) @Size(min = 1, max = 500, message = DE_1_A_500) String descricao,
        @NotNull(message = FALTA) @Pattern(regexp = QUANTIDADE, message = QUATRO_CASAS)
        @DecimalMin(value = "0", inclusive = false, message = POSITIVO) String quantidade,
        @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) String precoUnitario,
        @Pattern(regexp = PRECO, message = DUAS_CASAS) String desconto,
        @NotNull(message = FALTA) @Pattern(regexp = TAXA, message = FRACCAO) String taxaIva,
        @Size(max = 500, message = ATE_500) String motivoIsencao) {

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
            return new Conteudo(cliente, data(dataEmissao), data(dataVencimento), opcional(observacoes), linhas.stream().map(PedidoDeLinha::calcular).toList());
        }
    }

    /** O papel só diz o dia: sem hora, o fuso do Posto não o pode mudar. */
    record PedidoDeContingencia(@NotNull(message = FALTA) UUID id,
        @NotNull(message = FALTA) @Size(max = 30, message = "Tem no máximo 30 caracteres.")
        @Pattern(regexp = Contingencia.NUMERO, message = "Escreva o número que está no papel: letras, algarismos, espaços, ponto, traço e barra. Não pode ter a forma dos números do GestPro.") String numero,
        @NotNull(message = FALTA) UUID cliente, @NotNull(message = FALTA) LocalDate dataEmissao,
        @NotNull(message = FALTA) LocalDate dataVencimento, @Size(max = 1000, message = "Tem no máximo 1000 caracteres.") String observacoes,
        @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) String total,
        @NotEmpty(message = "Tem de ter pelo menos uma linha.") @Size(max = 200, message = "Tem no máximo 200 linhas.")
        List<@NotNull(message = FALTA) @Valid PedidoDeLinha> linhas,
        @Size(max = 20, message = "Tem no máximo 20 recebimentos.") List<@NotNull(message = FALTA) @Valid NovoRecebimento> recebimentos) {

        List<Recebimentos.Pedido> pagos() {
            return recebimentos == null ? List.of() : recebimentos.stream().map(NovoRecebimento::pedido).toList();
        }

        Conteudo conteudo() {
            return new Conteudo(cliente, dia(dataEmissao), dia(dataVencimento), opcional(observacoes), linhas.stream().map(PedidoDeLinha::calcular).toList());
        }

        private static Instant dia(LocalDate dia) {
            return data(dia.atStartOfDay(Maputo.FUSO).toInstant());
        }
    }

    /** @param contingencia só nas registadas do papel */
    record Resumo(UUID id, String numero, String clienteNome, Instant dataEmissao, Instant dataVencimento, boolean vencida, String total, String tipo, String emAberto,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean contingencia) {}

    record PaginaFaturas(List<Resumo> itens, int total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record FaturaCompleta(@JsonUnwrapped Resumo resumo, UUID cliente, String clienteNuit, String clienteMorada, String subtotal, String ivaTotal, String observacoes,
        String hash, UUID lancamento, List<Linha> linhas, AvisoDeCredito avisoDeCredito,
        byte[] abrirGaveta) {}

    record AvisoDeCredito(String utilizado, String limite) {}

    private final Faturas faturas;
    private final Contingencia contingencia;
    private final Verificacoes verificacoes;
    private final PdfsDasFaturas pdfs;
    private final Saldos saldos;
    private final Meios meios;

    OperacoesDeFaturacao(Faturas faturas, Contingencia contingencia, Verificacoes verificacoes, PdfsDasFaturas pdfs, Saldos saldos, Meios meios) {
        this.faturas = faturas;
        this.contingencia = contingencia;
        this.verificacoes = verificacoes;
        this.pdfs = pdfs;
        this.saldos = saldos;
        this.meios = meios;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:ver")
    PaginaFaturas listarFaturas(@RequestParam(defaultValue = "") String pesquisa, @RequestParam(defaultValue = "0") int pagina) {
        Campos.pagina(pagina);
        var p = faturas.listar(Campos.pesquisa(pesquisa), pagina);
        return new PaginaFaturas(p.itens().stream().map(f -> resumo(f.fatura(), f.emAberto())).toList(), p.total());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = EMISSAO, modulo = Modulo.FATURACAO, permissao = "faturacao:fatura:emitir")
    FaturaCompleta emitirFatura(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody PedidoDeFatura p) {
        return comAviso(faturas.emitir(p.id(), p.conteudo(), autor.id()), null);
    }

    /** ESCRITA e não EMISSAO: a factura já foi passada, e o que se confirma no fim de uma emissão é o Registo externo, onde esta não entra. */
    @PostMapping("/contingencia")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = Modulo.FATURACAO, permissao = "faturacao:contingencia:registar")
    FaturaCompleta registarFaturaDeContingencia(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody PedidoDeContingencia p) {
        var pagos = p.pagos();
        var registada = contingencia.registar(p.id(), p.numero(), new BigDecimal(p.total()).setScale(2), p.conteudo(), pagos, autor);
        var caixa = pagos.stream().map(r -> r.por().sessaoCaixa()).filter(Objects::nonNull).findFirst().orElse(null);
        return comAviso(registada, meios.impulso(caixa, autor.posto()));
    }

    private FaturaCompleta comAviso(Documento<FaturaRecord> fatura, byte[] abrirGaveta) {
        var aviso = saldos.avisoDeCredito(fatura.uuid("cliente"));
        return completa(fatura, aviso == null ? null : new AvisoDeCredito(aviso.utilizado().toPlainString(), aviso.limite().toPlainString()), abrirGaveta);
    }

    @GetMapping("/integridade")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura", transaccaoPropria = true)
    Integridade.Resultado verificarFaturas() {
        return verificacoes.verificar();
    }

    @GetMapping("/integridade/ultima")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    Verificacoes.Ultima consultarUltimaVerificacao() {
        return verificacoes.ultima();
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:ver")
    FaturaCompleta consultarFatura(@PathVariable UUID id) {
        return completa(faturas.obter(id), null, null);
    }

    @GetMapping("/{id}/pdf")
    @Operacao(classe = MANUTENCAO, modulo = Modulo.FATURACAO, permissao = "faturacao:ver", transaccaoPropria = true)
    ResponseEntity<byte[]> descarregarFatura(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).body(pdfs.entregar(Especie.FATURA, id, autor));
    }

    private Resumo resumo(FaturaRecord f, BigDecimal emAberto) {
        return new Resumo(f.getId(), f.getNumero(), f.getClienteNome(), f.getDataEmissao(), f.getDataVencimento(), saldos.vencida(f.getDataVencimento(), emAberto),
            f.getTotal().toPlainString(), f.getTipo(), emAberto.toPlainString(), f.getSerie() == null ? true : null);
    }

    private FaturaCompleta completa(Documento<FaturaRecord> fatura, AvisoDeCredito aviso, byte[] abrirGaveta) {
        var f = fatura.cabecalho();
        return new FaturaCompleta(resumo(f, saldos.daFatura(f.getId()).emAberto()), f.getCliente(), f.getClienteNuit(), f.getClienteMorada(), f.getSubtotal().toPlainString(),
            f.getIvaTotal().toPlainString(), f.getObservacoes(), f.getHash(), f.getLancamento(), fatura.linhas().stream().map(Linha::de).toList(), aviso, abrirGaveta);
    }
}
