package mz.gestpro.faturacao;

import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;
import static mz.gestpro.faturacao.Campos.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.faturacao.Meios.Escolha;
import mz.gestpro.faturacao.Vendas.Meio;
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

/** Recebimentos de faturas e notas de débito, e a conta corrente de cada cliente. */
@RestController
@RequestMapping("/api/v1")
class OperacoesDeRecebimentos {
    record NovoRecebimento(@NotNull(message = FALTA) UUID id,
        @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = DUAS_CASAS) @DecimalMin(value = "0", inclusive = false, message = POSITIVO) String valor,
        @NotNull(message = FALTA) Instant recebidoEm, @NotNull(message = FALTA) Meio meio, UUID contaBancaria, UUID sessaoCaixa, @Size(max = 500, message = ATE_500) String observacoes) {

        Recebimentos.Pedido pedido() {
            return new Recebimentos.Pedido(id, new BigDecimal(valor).setScale(2), data(recebidoEm), escolha(meio, contaBancaria, sessaoCaixa), opcional(observacoes));
        }
    }

    record AnulacaoDeRecebimento(@NotNull(message = FALTA) @Size(min = 5, max = 500, message = DE_5_A_500) String motivo, UUID sessaoCaixa, Boolean naoCobrado) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Recebimento(UUID id, String valor, Instant recebidoEm, String meio, UUID contaBancaria, UUID sessaoCaixa, String observacoes, UUID lancamento, UUID autor, boolean anulado, String motivoAnulacao, Boolean naoCobrado,
            byte[] abrirGaveta) {
        static Recebimento de(Recebimentos.Recebido recebido) {
            return de(recebido, null);
        }

        static Recebimento de(Recebimentos.Recebido recebido, byte[] abrirGaveta) {
            var r = recebido.recebimento();
            return new Recebimento(r.getId(), r.getValor().toPlainString(), r.getRecebidoEm(), r.getMeio(), r.getContaBancaria(), r.getSessaoCaixa(), r.getObservacoes(), r.getLancamento(), r.getAutor(),
                recebido.motivoDaAnulacao() != null, recebido.motivoDaAnulacao(), recebido.naoCobrado() ? true : null, abrirGaveta);
        }
    }

    record ListaDeRecebimentos(List<Recebimento> itens) {}

    record MovimentoDaConta(UUID documento, String tipo, String numero, Instant data, String debito, String credito) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ContaCorrente(String emAberto, String vencido, String creditoUtilizado, String limiteCredito, List<MovimentoDaConta> itens, int total) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record FactoDoCliente(UUID id, String tipo, Instant data, String numero, String debito, String credito, String venda, String motivo, UUID autor, String valor, String fatura) {
        static FactoDoCliente de(Saldos.Facto f) {
            var m = f.movimento();
            // Uma mudança de situação não tem número, nem por isso valores.
            var documento = m.numero() != null;
            var compensacao = f.abatida() != null;
            var partida = documento && !compensacao;
            return new FactoDoCliente(m.documento(), m.tipo(), m.data(), m.numero(), partida ? m.debito().toPlainString() : null, partida ? m.credito().toPlainString() : null,
                f.venda(), f.motivo(), f.autor(), compensacao ? m.debito().toPlainString() : null, f.abatida());
        }
    }

    record HistoricoDoCliente(List<FactoDoCliente> itens, int total) {}

    private final Recebimentos recebimentos;
    private final Saldos saldos;
    private final Meios meios;

    OperacoesDeRecebimentos(Recebimentos recebimentos, Saldos saldos, Meios meios) {
        this.recebimentos = recebimentos;
        this.saldos = saldos;
        this.meios = meios;
    }

    /** O cartão e o crédito são só do POS. */
    static Escolha escolha(Meio meio, UUID contaBancaria, UUID sessaoCaixa) {
        if (meio == Meio.CARTAO || meio == Meio.CREDITO) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return new Escolha(meio, contaBancaria, sessaoCaixa);
    }

    @GetMapping("/faturas/{id}/recebimentos")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    ListaDeRecebimentos listarRecebimentos(@PathVariable UUID id) {
        return new ListaDeRecebimentos(recebimentos.daFatura(id).stream().map(Recebimento::de).toList());
    }

    @PostMapping("/faturas/{id}/recebimentos")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = Modulo.FATURACAO, permissao = "faturacao:fatura:pagar")
    Recebimento receberFatura(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody NovoRecebimento p) {
        return feito(recebimentos.receberFatura(id, p.pedido(), autor), autor);
    }

    @PostMapping("/notas-debito/{id}/recebimentos")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = Modulo.FATURACAO, permissao = "faturacao:nd:liquidar")
    Recebimento receberNotaDeDebito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody NovoRecebimento p) {
        return feito(recebimentos.receberNotaDeDebito(id, p.pedido(), autor), autor);
    }

    private Recebimento feito(Recebimentos.Recebido recebido, UtilizadorAutenticado autor) {
        return Recebimento.de(recebido, meios.impulso(recebido.recebimento().getSessaoCaixa(), autor.posto()));
    }

    @PostMapping("/recebimentos/{id}/anulacao")
    @Operacao(classe = ESCRITA, modulo = Modulo.FATURACAO, permissao = "faturacao:fatura:gerir")
    Recebimento anularRecebimento(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody AnulacaoDeRecebimento p) {
        return Recebimento.de(recebimentos.anular(id, obrigatorio(p.motivo()), p.sessaoCaixa(), Boolean.TRUE.equals(p.naoCobrado()), autor), meios.impulso(p.sessaoCaixa(), autor.posto()));
    }

    @GetMapping("/clientes/{id}/conta-corrente")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    ContaCorrente consultarContaCorrente(@PathVariable UUID id, @RequestParam(defaultValue = "0") int pagina) {
        Campos.pagina(pagina);
        var c = saldos.contaCorrente(id, pagina);
        var s = c.saldos();
        return new ContaCorrente(s.emAberto().toPlainString(), s.vencido().toPlainString(), s.creditoUtilizado().toPlainString(), s.limiteCredito().signum() == 0 ? null : s.limiteCredito().toPlainString(),
            c.itens().stream().map(m -> new MovimentoDaConta(m.documento(), m.tipo(), m.numero(), m.data(), m.debito().toPlainString(), m.credito().toPlainString())).toList(), c.total());
    }

    @GetMapping("/clientes/{id}/historico")
    @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO, permissao = "faturacao:leitura")
    HistoricoDoCliente consultarHistoricoDoCliente(@PathVariable UUID id, @RequestParam(defaultValue = "0") int pagina) {
        Campos.pagina(pagina);
        var h = saldos.historico(id, pagina);
        return new HistoricoDoCliente(h.itens().stream().map(FactoDoCliente::de).toList(), h.total());
    }
}
