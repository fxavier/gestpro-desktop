package mz.gestpro.faturacao;

import java.util.ArrayList;
import java.util.List;
import mz.gestpro.nucleo.Series;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Volta a fazer as contas e os hashes de tudo o que foi emitido. Apanha o que se mude na base com os triggers desligados. */
@Service
class Integridade {
    private static final int LOTE = 500;

    enum Motivo { HASH_NAO_BATE, NUMERO_EM_FALTA, TOTAIS_NAO_BATEM }

    record Falha(String numero, Motivo motivo) {}

    record Resultado(int verificadas, List<Falha> falhas) {}

    private final Faturas faturas;
    private final Series series;

    Integridade(Faturas faturas, Series series) {
        this.faturas = faturas;
        this.series = series;
    }

    @Transactional(readOnly = true)
    Resultado verificar() {
        var falhas = new ArrayList<Falha>();
        int verificadas = 0;
        // Os últimos números lêem-se antes das faturas: o que se emitir entretanto fica para a próxima vez.
        for (var serie : series.estados(Series.Tipo.FATURA)) {
            var anterior = "";
            int esperado = 1;
            for (int desde = 1; desde <= serie.ultimo(); desde += LOTE)
                for (var f : faturas.daSerie(serie.serie(), desde, Math.min(desde + LOTE, serie.ultimo() + 1))) {
                    for (; esperado < f.cabecalho().getSequencia(); esperado++) falhas.add(new Falha(serie.numero(esperado), Motivo.NUMERO_EM_FALTA));
                    esperado++;
                    verificadas++;
                    if (!totaisCertos(f)) falhas.add(new Falha(f.cabecalho().getNumero(), Motivo.TOTAIS_NAO_BATEM));
                    if (!HashDaFatura.calcular(f.serializacao(), anterior).equals(f.cabecalho().getHash())) falhas.add(new Falha(f.cabecalho().getNumero(), Motivo.HASH_NAO_BATE));
                    // O gravado, e não o calculado: uma fatura alterada não acusa todas as seguintes.
                    anterior = f.cabecalho().getHash();
                }
            for (; esperado <= serie.ultimo(); esperado++) falhas.add(new Falha(serie.numero(esperado), Motivo.NUMERO_EM_FALTA));
        }
        return new Resultado(verificadas, falhas);
    }

    private static boolean totaisCertos(Faturas.Fatura f) {
        var c = f.cabecalho();
        return Faturas.somar(f.linhas(), LinhaDeFatura::subtotal).compareTo(c.getSubtotal()) == 0
            && Faturas.somar(f.linhas(), LinhaDeFatura::iva).compareTo(c.getIvaTotal()) == 0 && c.getSubtotal().add(c.getIvaTotal()).compareTo(c.getTotal()) == 0;
    }
}
