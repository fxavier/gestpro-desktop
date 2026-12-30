package mz.gestpro.faturacao;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.DeDocumento;
import mz.gestpro.nucleo.Series;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Volta a fazer as contas e os hashes de tudo o que foi emitido e confere cada fatura com o seu lançamento. Apanha o
 * que se mude com os triggers desligados no que o hash cobre; o que fica de fora está em docs/contratos/servidor.md.
 */
@Service
class Integridade {
    static final int LOTE = 500;

    enum Motivo { HASH_NAO_BATE, NUMERO_EM_FALTA, TOTAIS_NAO_BATEM, LANCAMENTO_NAO_BATE, FATURA_EM_FALTA }

    record Falha(String numero, Motivo motivo) {}

    record Resultado(int verificadas, List<Falha> falhas) {}

    private final Faturas faturas;
    private final Series series;
    private final Lancamentos lancamentos;

    Integridade(Faturas faturas, Series series, Lancamentos lancamentos) {
        this.faturas = faturas;
        this.series = series;
        this.lancamentos = lancamentos;
    }

    @Transactional(readOnly = true)
    Resultado verificar(int lote) {
        var falhas = new ArrayList<Falha>();
        int verificadas = 0;
        // Os últimos números lêem-se antes das faturas: o que se emitir entretanto fica para a próxima vez.
        var estados = series.estados(Series.Tipo.FATURA);
        var porLancar = new LinkedHashMap<UUID, DeDocumento>();
        for (var l : lancamentos.deDocumentos(Faturas.DOCUMENTO)) porLancar.put(l.lancamento(), l);
        for (var serie : estados) {
            var anterior = "";
            int esperado = 1;
            for (int desde = 1; desde <= serie.ultimo(); desde += lote)
                for (var f : faturas.daSerie(serie.serie(), desde, Math.min(desde + lote, serie.ultimo() + 1))) {
                    for (; esperado < f.cabecalho().getSequencia(); esperado++) falhas.add(new Falha(serie.numero(esperado), Motivo.NUMERO_EM_FALTA));
                    esperado++;
                    verificadas++;
                    var l = porLancar.remove(f.cabecalho().getLancamento());
                    if (l == null || !l.documento().equals(f.cabecalho().getId()) || l.total() == null || l.total().compareTo(f.cabecalho().getTotal()) != 0)
                        falhas.add(new Falha(f.cabecalho().getNumero(), Motivo.LANCAMENTO_NAO_BATE));
                    if (!totaisCertos(f)) falhas.add(new Falha(f.cabecalho().getNumero(), Motivo.TOTAIS_NAO_BATEM));
                    if (!HashDaFatura.calcular(f.serializacao(), anterior).equals(f.cabecalho().getHash())) falhas.add(new Falha(f.cabecalho().getNumero(), Motivo.HASH_NAO_BATE));
                    // O gravado, e não o calculado: uma fatura alterada não acusa todas as seguintes.
                    anterior = f.cabecalho().getHash();
                }
            for (; esperado <= serie.ultimo(); esperado++) falhas.add(new Falha(serie.numero(esperado), Motivo.NUMERO_EM_FALTA));
        }
        // Os que sobram são de faturas emitidas entretanto, ou apagadas.
        var existem = faturas.existentes(porLancar.values().stream().map(DeDocumento::documento).toList());
        for (var l : porLancar.values()) if (!existem.contains(l.documento())) falhas.add(new Falha(l.historico().replaceFirst("^Fatura ", ""), Motivo.FATURA_EM_FALTA));
        return new Resultado(verificadas, falhas);
    }

    private static boolean totaisCertos(Faturas.Fatura f) {
        var c = f.cabecalho();
        return f.linhas().size() == c.getNumeroDeLinhas() && Faturas.somar(f.linhas(), LinhaDeFatura::subtotal).compareTo(c.getSubtotal()) == 0
            && Faturas.somar(f.linhas(), LinhaDeFatura::iva).compareTo(c.getIvaTotal()) == 0 && c.getSubtotal().add(c.getIvaTotal()).compareTo(c.getTotal()) == 0;
    }
}
