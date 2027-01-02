package mz.gestpro.faturacao;

import static mz.gestpro.nucleo.Formatos.numero;

import java.math.BigDecimal;
import java.util.List;
import mz.gestpro.faturacao.PagamentosDaVenda.Pago;
import mz.gestpro.faturacao.Vendas.Meio;
import mz.gestpro.nucleo.Formatos;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.Talao;

/**
 * O documento fiscal em papel de talão. Não é um comprovativo: leva tudo o que o {@link PdfDaFatura} leva, com o mesmo hash.
 * Só muda a quantidade, que aqui mostra as casas que tiver: 0,335 kg não pode sair como 0,34.
 */
final class TalaoFiscal {
    static final String SEGUNDA_VIA = "2.ª via", DE_TESTE = "PACOTE DE TESTE, SEM VALOR FISCAL";

    private TalaoFiscal() {}

    static byte[] compor(Documento<?> d, boolean deTeste, boolean segundaVia, boolean abrirGaveta, List<Pago> pagamentos, Talao.Impressora impressora) {
        var t = new Talao(impressora);
        var fatura = d.especie() == Especie.FATURA;

        if (d.deEnsaio()) NaturezaDaBase.marcar(t);
        if (deTeste) t.destacado(() -> t.centrado(DE_TESTE));
        if (segundaVia) t.destacado(() -> t.centrado(SEGUNDA_VIA));
        t.destacado(() -> t.centrado(d.texto("emitente_nome")));
        t.centrado("NUIT: " + d.texto("emitente_nuit"));
        t.centrado(d.texto("emitente_morada"));
        if (d.texto("emitente_contacto") != null) t.centrado(d.texto("emitente_contacto"));
        t.separador();

        t.destacado(() -> {
            t.texto(d.designacao());
            t.texto("Nº " + d.texto("numero"));
        });
        t.texto("Data de emissão: " + Formatos.dia(d.instante("data_emissao")));
        if (fatura) t.texto("Vencimento: " + Formatos.dia(d.instante("data_vencimento")));
        else if (d.texto("fatura_numero") != null) t.texto("Refere-se à factura " + d.texto("fatura_numero"));
        t.texto("Moeda: MZN");
        t.texto("Regime IVA: " + d.texto("emitente_regime_iva"));
        t.separador();

        t.texto("Adquirente: " + d.texto("cliente_nome"));
        t.texto("NUIT: " + d.texto("cliente_nuit"));
        if (d.texto("cliente_morada") != null) t.texto(d.texto("cliente_morada"));
        if (!fatura) t.texto("Motivo: " + d.texto("motivo"));
        t.separador();

        for (var l : d.linhas()) {
            t.destacado(() -> t.texto(l.descricao()));
            t.texto(Formatos.quantidade(l.quantidade()) + " x " + numero(l.precoUnitario()) + (l.desconto().signum() == 0 ? "" : " - desc. " + numero(l.desconto())));
            t.par("Incid. " + numero(l.subtotal()) + " + IVA " + Formatos.percentagem(l.taxaIva()) + " " + numero(l.iva()), numero(l.total()));
            if (l.motivoIsencao() != null) t.texto("Motivo de isenção: " + l.motivoIsencao());
        }
        t.separador();

        t.texto("Resumo de IVA");
        d.porTaxa().forEach((taxa, linhas) ->
            t.par(taxa + " sobre " + numero(Documento.somar(linhas, LinhaDeFatura::subtotal)), numero(Documento.somar(linhas, LinhaDeFatura::iva))));
        t.separador();

        t.par("Subtotal (incidência)", dinheiro(d.valor("subtotal")));
        t.par("IVA", dinheiro(d.valor("iva_total")));
        t.destacado(() -> t.par("TOTAL", dinheiro(d.valor("total"))));
        if (!pagamentos.isEmpty()) pagamentos(t, pagamentos);
        else if (fatura && d.valor("recebido_na_emissao").signum() > 0) t.par("Recebido", dinheiro(d.valor("recebido_na_emissao")));
        t.separador();

        if (fatura && d.texto("observacoes") != null) for (var paragrafo : ("Observações: " + d.texto("observacoes")).split("\\R")) t.texto(paragrafo);
        t.texto("Hash de integridade");
        t.texto(d.texto("hash"));
        t.espaco();
        d.mencoes().forEach(t::texto);
        if (d.deEnsaio()) NaturezaDaBase.marcar(t);
        return t.terminar(abrirGaveta);
    }

    /** Como o gespro, o recebido é o que o cliente entregou, com o troco. «A crédito» é o que ficou assim ao emitir, e não a dívida de hoje. */
    private static void pagamentos(Talao t, List<Pago> pagamentos) {
        for (var p : pagamentos) {
            if (p.meio() == Meio.CREDITO) continue;
            t.par("Recebido (" + switch (p.meio()) {
                case DINHEIRO -> "Dinheiro";
                case CARTAO -> "Cartão";
                case TRANSFERENCIA -> "Transferência";
                case CHEQUE -> "Cheque";
                case MPESA -> "M-Pesa";
                case EMOLA -> "e-Mola";
                case CREDITO -> throw new IllegalStateException();
            } + ")", dinheiro(p.valor().add(p.troco())));
            if (p.troco().signum() > 0) t.par("Troco", dinheiro(p.troco()));
        }
        var aCredito = Documento.somar(pagamentos.stream().filter(p -> p.meio() == Meio.CREDITO).toList(), Pago::valor);
        if (aCredito.signum() > 0) t.par("A crédito", dinheiro(aCredito));
    }

    private static String dinheiro(BigDecimal valor) {
        return "MZN " + numero(valor);
    }
}
