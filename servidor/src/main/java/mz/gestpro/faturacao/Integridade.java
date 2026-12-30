package mz.gestpro.faturacao;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.DeDocumento;
import mz.gestpro.nucleo.Series;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Volta a fazer as contas e os hashes de tudo o que foi emitido e confere cada fatura com o seu lançamento. Apanha o
 * que se mude com os triggers desligados no que o hash cobre; o que fica de fora está em docs/contratos/servidor.md.
 */
@Service
class Integridade {
    static final int LOTE = 500, MAXIMO = 1000;

    enum Motivo { HASH_NAO_BATE, NUMERO_EM_FALTA, NUMERO_ACIMA_DO_ULTIMO, TOTAIS_NAO_BATEM, LANCAMENTO_NAO_BATE, FATURA_EM_FALTA }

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

    /** Um só instantâneo da base: o que se emitir entretanto não se vê, por isso tudo o que sobra é falha. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Resultado verificar(int lote) {
        var falhas = new LinkedHashSet<Falha>();
        int verificadas = 0;
        var porLancar = new LinkedHashMap<UUID, DeDocumento>();
        for (var l : lancamentos.deDocumentos(Faturas.DOCUMENTO)) porLancar.put(l.lancamento(), l);
        for (var serie : series.estados(Series.Tipo.FATURA)) {
            var anterior = "";
            int esperado = 1;
            List<Faturas.Fatura> seguintes;
            do {
                seguintes = faturas.daSerie(serie.serie(), esperado, lote);
                for (var f : seguintes) {
                    var c = f.cabecalho();
                    emFalta(serie, esperado, c.getSequencia(), falhas);
                    esperado = c.getSequencia() + 1;
                    verificadas++;
                    if (c.getSequencia() > serie.ultimo()) falhas.add(new Falha(c.getNumero(), Motivo.NUMERO_ACIMA_DO_ULTIMO));
                    var l = porLancar.remove(c.getLancamento());
                    if (l == null || !l.documento().equals(c.getId()) || l.total() == null || l.total().compareTo(c.getTotal()) != 0) falhas.add(new Falha(c.getNumero(), Motivo.LANCAMENTO_NAO_BATE));
                    if (!totaisCertos(f)) falhas.add(new Falha(c.getNumero(), Motivo.TOTAIS_NAO_BATEM));
                    if (!HashDaFatura.calcular(f.serializacao(), anterior).equals(c.getHash())) falhas.add(new Falha(c.getNumero(), Motivo.HASH_NAO_BATE));
                    // O gravado, e não o calculado: uma fatura alterada não acusa todas as seguintes.
                    anterior = c.getHash();
                }
            } while (seguintes.size() == lote);
            emFalta(serie, esperado, serie.ultimo() + 1, falhas);
        }
        // Os que sobram: a fatura foi apagada, ou já tem outro lançamento.
        var existem = faturas.existentes(porLancar.values().stream().map(DeDocumento::documento).toList());
        for (var l : porLancar.values())
            falhas.add(new Falha(l.historico().replaceFirst("^Fatura ", ""), existem.contains(l.documento()) ? Motivo.LANCAMENTO_NAO_BATE : Motivo.FATURA_EM_FALTA));
        return new Resultado(verificadas, falhas.stream().limit(MAXIMO).toList());
    }

    /** Um contador adulterado pode saltar milhões de números: param no máximo, para não esgotar a memória. */
    private static void emFalta(Series.Estado serie, int desde, int ate, Set<Falha> falhas) {
        for (int n = desde; n < ate && falhas.size() < MAXIMO; n++) falhas.add(new Falha(serie.numero(n), Motivo.NUMERO_EM_FALTA));
    }

    private static boolean totaisCertos(Faturas.Fatura f) {
        var c = f.cabecalho();
        return f.linhas().size() == c.getNumeroDeLinhas() && Faturas.somar(f.linhas(), LinhaDeFatura::subtotal).compareTo(c.getSubtotal()) == 0
            && Faturas.somar(f.linhas(), LinhaDeFatura::iva).compareTo(c.getIvaTotal()) == 0 && c.getSubtotal().add(c.getIvaTotal()).compareTo(c.getTotal()) == 0;
    }
}
