package mz.gestpro.caixa;

import static mz.gestpro.nucleo.Formatos.numero;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mz.gestpro.caixa.SessoesDeCaixa.Estado;
import mz.gestpro.nucleo.Formatos;
import mz.gestpro.nucleo.Talao;
import mz.gestprobd.tables.records.MovimentoCaixaRecord;
import mz.gestprobd.tables.records.TerminalPosRecord;

/** O fecho em papel, para quem entrega o dinheiro assinar. Não é um documento fiscal. */
final class ResumoDeCaixa {
    /** A soma de cada tipo, já com o sinal com que conta para o esperado. */
    record Soma(String tipo, int quantos, BigDecimal valor) {}

    /** @param manuais as sangrias e os reforços, pela ordem em que se fizeram */
    record Dados(SessoesDeCaixa.Sessao sessao, TerminalPosRecord terminal, List<Soma> somas, List<MovimentoCaixaRecord> manuais) {}

    private static final Map<String, String> NOMES = new LinkedHashMap<>();

    static {
        NOMES.put("VENDA", "Vendas");
        NOMES.put("RECEBIMENTO", "Recebimentos");
        NOMES.put("REFORCO", "Reforços");
        NOMES.put("DEVOLUCAO", "Devoluções");
        NOMES.put("PAGAMENTO", "Pagamentos");
        NOMES.put("SANGRIA", "Sangrias");
    }

    private ResumoDeCaixa() {}

    static byte[] compor(Dados d, String impressoPor, Talao.Impressora impressora) {
        var t = new Talao(impressora);
        var s = d.sessao().dados();
        var estado = Estado.valueOf(s.getEstado());

        t.destacado(() -> {
            t.centrado("Resumo de caixa");
            if (estado == Estado.ABERTA) t.centrado("PROVISÓRIO");
        });
        t.separador();
        t.texto("Sessão " + s.getNumero());
        t.texto("Terminal " + d.terminal().getCodigo() + " - " + d.terminal().getNome());
        t.texto("Estado: " + switch (estado) {
            case ABERTA -> "Aberta";
            case FECHADA -> "Fechada";
            case CANCELADA -> "Cancelada";
        });
        t.texto("Aberta em " + Formatos.momento(s.getAbertaEm()));
        if (estado != Estado.ABERTA) t.texto((estado == Estado.FECHADA ? "Fechada em " : "Cancelada em ") + Formatos.momento(s.getTerminadaEm()));
        if (s.getMotivoCancelamento() != null) t.texto("Motivo: " + s.getMotivoCancelamento());
        t.separador();

        t.par("Fundo inicial", numero(s.getFundoInicial()));
        NOMES.forEach((tipo, nome) -> d.somas().stream().filter(x -> x.tipo().equals(tipo)).forEach(x -> t.par(nome + " (" + x.quantos() + ")", numero(x.valor()))));
        t.separador();
        t.par("Esperado", numero(d.sessao().esperado()));
        if (estado == Estado.FECHADA) {
            t.par("Contado", numero(s.getContado()));
            t.destacado(() -> t.par("DIFERENÇA", numero(s.getDiferenca())));
        }
        t.texto("Valores em MZN");
        t.separador();

        if (!d.manuais().isEmpty()) {
            for (var m : d.manuais()) t.par(m.getDescricao(), numero(comSinal(m.getTipo(), m.getValor())));
            t.separador();
        }
        if (s.getObservacoes() != null) for (var paragrafo : ("Observações: " + s.getObservacoes()).split("\\R")) t.texto(paragrafo);
        t.texto("Impresso por " + impressoPor);
        t.espaco();
        t.espaco();
        t.texto("Assinatura " + "_".repeat(impressora.colunas() - 11));
        return t.terminar(false);
    }

    static BigDecimal comSinal(String tipo, BigDecimal valor) {
        return SessoesDeCaixa.SAEM.contains(tipo) ? valor.negate() : valor;
    }
}
