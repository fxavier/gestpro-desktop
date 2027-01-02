package mz.gestpro.nucleo.series;

import mz.gestpro.contratos.Auditoria;
import static mz.gestpro.nucleo.series.RegistoDeSeries.encerrada;
import static mz.gestpro.nucleo.series.RegistoDeSeries.ultimo;
import static mz.gestprobd.Tables.RESTAURO;
import static mz.gestprobd.Tables.SERIE_DOCUMENTO;
import static mz.gestprobd.Tables.SERIE_LACUNA;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.CopiaDoRegisto;
import mz.gestpro.nucleo.Maputo;
import mz.gestpro.nucleo.NaturezaDaBase;
import mz.gestpro.nucleo.Series.Tipo;
import mz.gestpro.nucleo.series.RegistoDeSeries.Destino;
import mz.gestpro.nucleo.series.RegistoDeSeries.Entrada;
import mz.gestpro.nucleo.series.RegistoDeSeries.Ficheiro;
import mz.gestpro.nucleo.series.RegistoDeSeries.Motivo;
import mz.gestpro.nucleo.series.RegistoDeSeries.Nome;
import mz.gestprobd.tables.records.RestauroRecord;
import mz.gestprobd.tables.records.SerieDocumentoRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** O que o administrador faz às séries quando a base e o registo não batem certo. É o único a encerrar séries. */
@Service
class DecisaoDasSeries {
    // Sem 0, 1, I nem O: este nome copia-se à mão.
    private static final String ALFABETO = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom ACASO = new SecureRandom();
    private static final Logger LOG = LoggerFactory.getLogger(DecisaoDasSeries.class);

    enum Decisao { CONTINUAR, ENCERRAR }

    enum Situacao { EM_DIA, ATRASADO, POR_CONFIRMAR }

    /** Porque é que só se aceita ENCERRAR. Só para o ecrã: quem decide é {@code decidir}. */
    enum SoEncerrar { RELOGIO_ADIANTADO, DESMENTIDO, OUTRA_NATUREZA, DESTINO_SEM_RESPOSTA, SEM_PROVA }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Linha(String serie, boolean encerrada, Integer base, Integer registo, Integer destino) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Estado(Situacao situacao, Motivo motivo, Instant detectadoEm, Instant copiaDe, boolean podeContinuar, SoEncerrar soEncerrar, Boolean destinoIlegivel, List<Linha> series) {}

    private final DSLContext bd;
    private final Clock clock;
    private final RegistoDeSeries registo;
    private final NaturezaNaBase natureza;
    /** Até o registo ficar gravado, e não só até ao COMMIT: senão, o segundo de dois pedidos ainda o via em falta. */
    private final ReentrantLock vez = new ReentrantLock();
    private final TransactionTemplate leitura;
    private final TransactionTemplate escrita;

    private final Auditoria auditoria;

    DecisaoDasSeries(DSLContext bd, Clock clock, RegistoDeSeries registo, NaturezaNaBase natureza, Auditoria auditoria, PlatformTransactionManager gestor) {
        this.leitura = new TransactionTemplate(gestor);
        this.leitura.setReadOnly(true);
        this.escrita = new TransactionTemplate(gestor);
        this.bd = bd;
        this.clock = clock;
        this.registo = registo;
        this.natureza = natureza;
        this.auditoria = auditoria;
    }

    Estado consultar() {
        registo.iniciar();
        var destino = registo.ouvirODestino();
        return leitura.execute(t -> consultar(destino));
    }

    private Estado consultar(Destino visto) {
        // Primeiro o ficheiro e depois a base, como em toda a parte. Se não se conseguir ler, a resposta é a do registo indisponível.
        var destino = visto.ficheiro();
        var ficheiro = registo.ler();
        var base = registo.base();
        var porDecidir = registo.porDecidir();
        var motivo = registo.motivo(ficheiro, base, destino);
        var entradas = series(ficheiro);
        var noDestino = series(destino);
        var nomes = new TreeSet<>(base.keySet());
        nomes.addAll(entradas.keySet());
        nomes.addAll(noDestino.keySet());
        var linhas = nomes.stream().map(n -> {
            var s = base.get(n);
            var e = entradas.get(n);
            var d = noDestino.get(n);
            return new Linha(n, s != null ? encerrada(s) : e != null ? e.encerrada() : d.encerrada(), s == null ? null : ultimo(s), e == null ? null : e.ultimo(),
                d == null ? null : d.ultimo());
        }).toList();

        var ilegivel = visto.estado() == CopiaDoRegisto.Estado.ILEGIVEL ? true : null;
        if (porDecidir.isEmpty() && motivo == null) {
            var atrasado = linhas.stream().anyMatch(l -> l.base() != null && (l.registo() == null || l.registo() < l.base()));
            return new Estado(atrasado ? Situacao.ATRASADO : Situacao.EM_DIA, null, null, null, false,
                presa(base, Maputo.dia(clock.instant())) ? SoEncerrar.RELOGIO_ADIANTADO : null, ilegivel, linhas);
        }
        var soEncerrar = desmentido(porDecidir) ? SoEncerrar.DESMENTIDO : !prova(motivo) ? SoEncerrar.SEM_PROVA
            : natureza.contraria(ficheiro) ? SoEncerrar.OUTRA_NATUREZA : semResposta(visto) ? SoEncerrar.DESTINO_SEM_RESPOSTA : null;
        return new Estado(Situacao.POR_CONFIRMAR, porDecidir.map(r -> Motivo.valueOf(r.getMotivo())).orElse(motivo), porDecidir.map(RestauroRecord::getDetectadoEm).orElse(null),
            porDecidir.map(RestauroRecord::getCopiaDe).orElse(null), soEncerrar == null, soEncerrar, ilegivel, linhas);
    }

    private static Map<String, Entrada> series(Ficheiro ficheiro) {
        return ficheiro == null ? Map.of() : ficheiro.series();
    }

    void decidir(Decisao decisao, UUID autor) {
        registo.iniciar();
        var destino = registo.ouvirODestino(); // antes das trancas: um disco lento não pára as vendas
        escrita.executeWithoutResult(t -> decidir(decisao, autor, destino));
    }

    private void decidir(Decisao decisao, UUID autor, Destino visto) {
        var destino = visto.ficheiro();
        vez.lock();
        // Sem prova nasce outra história: se não chegar ao ficheiro, ele não combina com a base e só outra decisão o acerta.
        var repetir = new AtomicBoolean();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    registo.refazer();
                } catch (Recusa e) {
                    throw repetir.get() ? RegistoDeSeries.com(e, "decidido", "repetir") : RegistoDeSeries.com(e, "decidido");
                }
            }

            @Override
            public void afterCompletion(int estado) {
                vez.unlock();
            }
        });
        // Quem estiver a numerar acaba primeiro; quem vier a seguir espera. Ler continua a poder-se.
        bd.execute("LOCK TABLE serie_documento IN EXCLUSIVE MODE");
        registo.exigirIniciado();
        var ficheiro = registo.ler();
        var base = registo.base();
        var motivo = registo.motivo(ficheiro, base, destino);
        var agora = clock.instant();
        var porDecidir = registo.porDecidir();
        if (porDecidir.isEmpty()) {
            if (motivo != null) registo.detectado(motivo); // apareceu com o servidor a andar
            else if (decisao != Decisao.ENCERRAR || !presa(base, Maputo.dia(agora))) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        }
        var provado = prova(motivo) && !desmentido(porDecidir);
        if (decisao == Decisao.CONTINUAR && !provado) throw new Recusa(CodigoErro.SEM_PROVA);
        if (decisao == Decisao.CONTINUAR && natureza.contraria(ficheiro)) throw new Recusa(CodigoErro.NATUREZA_DIFERENTE);
        if (decisao == Decisao.CONTINUAR && semResposta(visto)) throw new Recusa(CodigoErro.DESTINO_DAS_COPIAS_INDISPONIVEL);
        registo.exigirEspaco();
        var ensaio = natureza.aoDecidir(ficheiro, decisao == Decisao.ENCERRAR);

        if (ficheiro != null) trazerDoRegisto(ficheiro, base, autor, agora);
        if (decisao == Decisao.ENCERRAR) encerrar(ensaio, ficheiro, destino, autor, agora);
        if (!provado || semResposta(visto)) {
            registo.novaHistoria(destino);
            repetir.set(true);
        }
        bd.update(RESTAURO).set(RESTAURO.DECISAO, decisao.name()).set(RESTAURO.DECIDIDO_POR, autor).set(RESTAURO.DECIDIDO_EM, agora).where(RESTAURO.DECIDIDO_EM.isNull()).execute();
        auditoria.registar("serie_documento", "series", decisao.name(), Map.of(), motivo == null ? Map.of() : Map.of("motivo", motivo.name()), autor);
        LOG.info("Séries decididas: {}", decisao);
    }

    /**
     * Encerrou-se com o relógio adiantado: há uma série que ainda não deu números e que só os daria daqui a meses. Se há
     * documentos desse tipo e ano com data futura, encerrar não a solta: a que nascesse ficava com a mesma data mínima.
     */
    private static boolean presa(Map<String, SerieDocumentoRecord> base, LocalDate hoje) {
        return base.values().stream().anyMatch(s -> !encerrada(s) && ultimo(s) == 0 && depois(s.getUltimaData(), hoje)
            && !depois(minima(daNatureza(base, NaturezaDaBase.deEnsaio(s.getPrefixo())), Tipo.valueOf(s.getTipo()), s.getAno(), hoje), hoje));
    }

    private static boolean depois(LocalDate data, LocalDate hoje) {
        return data != null && data.isAfter(hoje);
    }

    private static boolean prova(Motivo motivo) {
        return motivo == null || motivo == Motivo.BASE_ATRASADA;
    }

    /**
     * O que o destino já mostrou não se desdiz: nem com a pen fora, nem com outra no lugar dela. Um destino que concorde
     * agora com o registo também não chega, porque pode ser uma pen mais antiga do que a que o desmentiu.
     */
    private static boolean desmentido(Optional<RestauroRecord> porDecidir) {
        return porDecidir.map(RestauroRecord::getDesmentidoEm).isPresent();
    }

    private static boolean semResposta(Destino visto) {
        return visto.estado() == CopiaDoRegisto.Estado.SEM_RESPOSTA;
    }

    /** Tudo o que o registo sabe a mais passa para a base: o que se perdeu fica em {@code serie_lacuna}. */
    private void trazerDoRegisto(Ficheiro ficheiro, Map<String, SerieDocumentoRecord> base, UUID autor, Instant agora) {
        // Primeiro as que a base conhece: uma série aberta que só o registo conhece encerra a que ela substituiu.
        ficheiro.series().entrySet().stream().sorted(Comparator.comparing(e -> !base.containsKey(e.getKey()))).forEach(par -> {
            var e = par.getValue();
            var s = base.get(par.getKey());
            if (s != null && encerrada(s)) return;
            int desde = s == null ? 1 : ultimo(s) + 1;
            if (s == null) {
                var nome = Nome.de(par.getKey()).orElseThrow();
                if (!e.encerrada()) encerrarAbertas(SERIE_DOCUMENTO.TIPO.eq(nome.tipo().name()).and(SERIE_DOCUMENTO.ANO.eq(nome.ano())), autor, agora);
                s = nova(nome.tipo(), nome.prefixo(), nome.ano(), null);
            }
            if (e.ultimo() >= desde) {
                s.setProximoNumero(e.ultimo() + 1);
                s.setUltimaData(maior(s.getUltimaData(), e.data()));
                s.setUltimoHash(e.hash());
                s.setUltimoHashCompleto(e.hashCompleto());
            } else if (s.getUltimaData() == null) s.setUltimaData(e.data());
            if (e.encerrada()) {
                s.setEncerradaEm(agora);
                s.setEncerradaPor(autor);
            }
            s.store();
            if (e.ultimo() >= desde) bd.insertInto(SERIE_LACUNA).set(SERIE_LACUNA.SERIE, s.getId()).set(SERIE_LACUNA.DESDE, desde).set(SERIE_LACUNA.ATE, e.ultimo())
                .set(SERIE_LACUNA.HASH, e.hash()).set(SERIE_LACUNA.HASH_COMPLETO, e.hashCompleto()).set(SERIE_LACUNA.DECIDIDA_POR, autor).set(SERIE_LACUNA.DECIDIDA_EM, agora).execute();
        });
    }

    /**
     * O nome leva quatro caracteres ao acaso e não um contador: quem repuser duas vezes a mesma cópia não sabe que já
     * houve um «FAT-2». Abre do último ano conhecido ao seguinte ao de hoje, porque a história que se perdeu podia já lá ter
     * chegado. Os outros anos, se o relógio estava errado, herdam o nome ao nascer ({@code SeriesNaBase.criarSeFaltar}).
     */
    private void encerrar(String ensaio, Ficheiro ficheiro, Ficheiro destino, UUID autor, Instant agora) {
        var hoje = Maputo.dia(agora);
        var conhecidas = registo.base();
        var usados = new TreeSet<>(conhecidas.keySet());
        usados.addAll(series(ficheiro).keySet());
        usados.addAll(series(destino).keySet());
        registo.mostrados().forEach(m -> usados.addAll(m.series().keySet()));
        String sufixo;
        do sufixo = "-" + ACASO.ints(4, 0, ALFABETO.length()).mapToObj(i -> ALFABETO.substring(i, i + 1)).collect(Collectors.joining());
        while (jaUsado(usados, sufixo));

        var daBase = daNatureza(conhecidas, !ensaio.isEmpty());
        int desde = Math.min(hoje.getYear(), daBase.stream().mapToInt(SerieDocumentoRecord::getAno).max().orElse(hoje.getYear()));
        encerrarAbertas(DSL.noCondition(), autor, agora);
        for (int ano = desde; ano <= hoje.getYear() + 1; ano++)
            for (var tipo : Tipo.values()) nova(tipo, ensaio + tipo.prefixo() + sufixo, ano, minima(daBase, tipo, ano, hoje)).store();
    }

    /** As da outra natureza vieram do registo, de outra base que houve neste computador: as datas delas não são as desta. */
    private static List<SerieDocumentoRecord> daNatureza(Map<String, SerieDocumentoRecord> conhecidas, boolean ensaio) {
        return conhecidas.values().stream().filter(s -> NaturezaDaBase.deEnsaio(s.getPrefixo()) == ensaio).toList();
    }

    /**
     * O dia da decisão, para nada nascer antes dos documentos perdidos. Num ano que já passou, isso fechava a série: vale o
     * último dia que se conhece dela. As que não deram números não contam: a data delas era só a de outra decisão.
     */
    private static LocalDate minima(List<SerieDocumentoRecord> daBase, Tipo tipo, int ano, LocalDate hoje) {
        return daBase.stream().filter(s -> s.getTipo().equals(tipo.name()) && s.getAno() == ano && ultimo(s) > 0).map(SerieDocumentoRecord::getUltimaData)
            .reduce(ano < hoje.getYear() ? null : hoje, DecisaoDasSeries::maior);
    }

    private static LocalDate maior(LocalDate a, LocalDate b) {
        return a == null || b != null && b.isAfter(a) ? b : a;
    }

    private static boolean jaUsado(Set<String> nomes, String sufixo) {
        return nomes.stream().anyMatch(n -> n.contains(sufixo + "/"));
    }

    private void encerrarAbertas(Condition quais, UUID autor, Instant agora) {
        bd.update(SERIE_DOCUMENTO).set(SERIE_DOCUMENTO.ENCERRADA_EM, agora).set(SERIE_DOCUMENTO.ENCERRADA_POR, autor)
            .where(SERIE_DOCUMENTO.ENCERRADA_EM.isNull(), quais).execute();
    }

    private SerieDocumentoRecord nova(Tipo tipo, String prefixo, int ano, LocalDate minima) {
        var s = bd.newRecord(SERIE_DOCUMENTO);
        s.setId(UUID.randomUUID());
        s.setTipo(tipo.name());
        s.setPrefixo(prefixo);
        s.setAno(ano);
        s.setUltimaData(minima);
        return s;
    }
}
