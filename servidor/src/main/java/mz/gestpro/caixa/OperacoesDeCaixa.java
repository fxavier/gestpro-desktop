package mz.gestpro.caixa;

import static mz.gestpro.contratos.Modulo.CAIXA;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ENCERRAMENTO;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import mz.gestpro.caixa.SessoesDeCaixa.Estado;
import mz.gestpro.caixa.SessoesDeCaixa.Manual;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.Talao;
import mz.gestprobd.tables.records.MovimentoCaixaRecord;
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

@RestController
@RequestMapping("/api/v1/caixa/sessoes")
class OperacoesDeCaixa {
    private static final String QUANTIA = "[0-9]{1,12}(\\.[0-9]{1,2})?", DUAS_CASAS = "Indique um valor com até 2 casas decimais.";

    record AberturaDeCaixa(@NotNull(message = Texto.FALTA) UUID id, @NotNull(message = Texto.FALTA) UUID terminal,
        @NotNull(message = Texto.FALTA) @Pattern(regexp = QUANTIA, message = DUAS_CASAS) String fundoInicial) {}

    record MovimentoManual(@NotNull(message = Texto.FALTA) UUID id,
        @NotNull(message = Texto.FALTA) @Pattern(regexp = QUANTIA, message = DUAS_CASAS)
        @DecimalMin(value = "0", inclusive = false, message = "Tem de ser maior do que zero.") String valor,
        @NotNull(message = Texto.FALTA) @Pattern(regexp = Texto.CARACTER + "{1,255}", message = "No máximo 255 caracteres, sem o carácter nulo.") String motivo) {

        MovimentoManual {
            motivo = Texto.aparar(motivo);
        }
    }

    record FechoDeCaixa(@NotNull(message = Texto.FALTA) @Pattern(regexp = QUANTIA, message = DUAS_CASAS) String contado,
        @Pattern(regexp = Texto.CARACTER + "{1,500}", message = "No máximo 500 caracteres, sem o carácter nulo.") String observacoes) {

        FechoDeCaixa {
            observacoes = Texto.aparar(observacoes);
        }
    }

    record Motivo(@NotNull(message = Texto.FALTA) @Pattern(regexp = Texto.CARACTER + "{5,500}", message = "Entre 5 e 500 caracteres, sem o carácter nulo.") String motivo) {
        Motivo {
            motivo = Texto.aparar(motivo);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Sessao(UUID id, String numero, UUID terminal, UUID responsavel, String estado, Instant abertaEm, Instant terminadaEm, UUID terminadaPor,
        String fundoInicial, String totalEntradas, String totalSaidas, String esperado, String contado, String diferenca, String observacoes, String motivoCancelamento,
        byte[] abrirGaveta) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Movimento(UUID id, String tipo, String valor, String descricao, String documentoTipo, UUID documento, UUID criadoPor, Instant criadoEm) {}

    private final SessoesDeCaixa sessoes;
    private final NaturezaDaBase natureza;

    OperacoesDeCaixa(SessoesDeCaixa sessoes, NaturezaDaBase natureza) {
        this.sessoes = sessoes;
        this.natureza = natureza;
    }

    @GetMapping
    @Operacao(classe = CONSULTA, modulo = CAIXA, permissao = "caixa:leitura", porPin = true)
    SessoesDeCaixa.Pagina<Sessao> listarSessoesDeCaixa(@RequestParam(required = false) UUID terminal, @RequestParam(required = false) Estado estado,
        @RequestParam(defaultValue = "0") int pagina) {
        var p = sessoes.listar(terminal, estado, valida(pagina));
        return new SessoesDeCaixa.Pagina<>(p.itens().stream().map(OperacoesDeCaixa::sessao).toList(), p.total());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = CAIXA, permissao = "caixa:abertura", porPin = true)
    Sessao abrirCaixa(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody AberturaDeCaixa p) {
        return sessao(sessoes.abrir(p.id(), p.terminal(), dinheiro(p.fundoInicial()), autor));
    }

    @GetMapping("/{id}")
    @Operacao(classe = CONSULTA, modulo = CAIXA, permissao = "caixa:leitura", porPin = true)
    Sessao consultarSessaoDeCaixa(@PathVariable UUID id) {
        return sessao(sessoes.consultar(id));
    }

    @GetMapping("/{id}/movimentos")
    @Operacao(classe = CONSULTA, modulo = CAIXA, permissao = "caixa:leitura", porPin = true)
    SessoesDeCaixa.Pagina<Movimento> listarMovimentosDeCaixa(@PathVariable UUID id, @RequestParam(defaultValue = "0") int pagina) {
        var p = sessoes.movimentos(id, valida(pagina));
        return new SessoesDeCaixa.Pagina<>(p.itens().stream().map(OperacoesDeCaixa::movimento).toList(), p.total());
    }

    @PostMapping("/{id}/reforcos")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = CAIXA, permissao = "caixa:reforco", porPin = true)
    Sessao reforcarCaixa(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody MovimentoManual p) {
        return sessao(sessoes.mover(p.id(), id, Manual.REFORCO, dinheiro(p.valor()), p.motivo(), autor), sessoes.impulso(id, autor.posto()));
    }

    @PostMapping("/{id}/sangrias")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = CAIXA, permissao = "caixa:sangria", porPin = true)
    Sessao sangrarCaixa(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody MovimentoManual p) {
        return sessao(sessoes.mover(p.id(), id, Manual.SANGRIA, dinheiro(p.valor()), p.motivo(), autor), sessoes.impulso(id, autor.posto()));
    }

    @PostMapping("/{id}/fecho")
    @Operacao(classe = ENCERRAMENTO, modulo = CAIXA, permissao = "caixa:fecho", porPin = true, aprovavel = true)
    Sessao fecharCaixa(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody FechoDeCaixa p) {
        return sessao(sessoes.fechar(id, dinheiro(p.contado()), p.observacoes(), autor));
    }

    @PostMapping("/{id}/cancelamento")
    @Operacao(classe = ENCERRAMENTO, modulo = CAIXA, permissao = "caixa:cancelar", porPin = true, aprovavel = true)
    Sessao cancelarCaixa(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Motivo p) {
        return sessao(sessoes.cancelar(id, p.motivo(), autor));
    }

    @PostMapping("/{id}/resumo")
    @Operacao(classe = CONSULTA, modulo = CAIXA, permissao = "caixa:leitura", porPin = true)
    Talao.Octetos imprimirResumoDeCaixa(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @RequestBody Talao.Impressora impressora) {
        return new Talao.Octetos(ResumoDeCaixa.compor(sessoes.resumir(id), natureza.deEnsaio(), autor.nome(), impressora));
    }

    private static int valida(int pagina) {
        if (pagina < 0 || pagina > 100_000) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return pagina;
    }

    /** O padrão já limitou as casas: aqui só se completam. */
    private static BigDecimal dinheiro(String texto) {
        return new BigDecimal(texto).setScale(2);
    }

    private static Sessao sessao(SessoesDeCaixa.Sessao sessao) {
        return sessao(sessao, null);
    }

    /** @param abrirGaveta só numa sangria ou num reforço: para o Posto mandar à impressora */
    private static Sessao sessao(SessoesDeCaixa.Sessao sessao, byte[] abrirGaveta) {
        var s = sessao.dados();
        return new Sessao(s.getId(), s.getNumero(), s.getTerminal(), s.getResponsavel(), s.getEstado(), instante(s.getAbertaEm()), instante(s.getTerminadaEm()),
            s.getTerminadaPor(), texto(s.getFundoInicial()), texto(sessao.entradas()), texto(sessao.saidas()), texto(sessao.esperado()), texto(s.getContado()),
            texto(s.getDiferenca()), s.getObservacoes(), s.getMotivoCancelamento(), abrirGaveta);
    }

    private static Movimento movimento(MovimentoCaixaRecord m) {
        return new Movimento(m.getId(), m.getTipo(), texto(m.getValor()), m.getDescricao(), m.getDocumentoTipo(), m.getDocumentoId(), m.getCriadoPor(), instante(m.getCriadoEm()));
    }

    private static String texto(BigDecimal valor) {
        return valor == null ? null : valor.toPlainString();
    }

    /** O contrato pára nos milissegundos; a base guarda mais, para os movimentos ficarem por ordem. */
    private static Instant instante(Instant i) {
        return i == null ? null : i.truncatedTo(ChronoUnit.MILLIS);
    }
}
