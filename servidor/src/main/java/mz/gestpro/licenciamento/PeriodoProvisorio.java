package mz.gestpro.licenciamento;

import static mz.gestprobd.Tables.PERIODO_PROVISORIO;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.RegistoExterno;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Provisorio;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Num computador novo, com uma cópia reposta, trabalhar uns dias com a Licença do anterior (ADR 0002). Só a ferramenta de
 * restauro grava o ficheiro, e ele só vale com a base que o conhece: a Revisão aplicada na outra Instalação tem o mesmo resumo.
 */
@Service
class PeriodoProvisorio {
    /** Escrito por {@code copias.Restauro}. Nunca é a Licença desta Instalação, que está em {@link LicencaDaInstalacao#FICHEIRO}. */
    static final String FICHEIRO = "licenca/anterior.lic";
    static final Duration DURACAO = Duration.ofHours(7 * 24);
    private static final Logger REGISTO = LoggerFactory.getLogger(PeriodoProvisorio.class);

    /** @param iniciadoEm nulo se ainda não se iniciou */
    record Anterior(Licenca licenca, Instant iniciadoEm) {
        Instant ate(Instant agora) {
            var fim = (iniciadoEm == null ? agora : iniciadoEm).plus(DURACAO);
            return fim.isAfter(licenca.toleranciaAte()) ? licenca.toleranciaAte() : fim;
        }

        /** Antes do início também não: um desbloqueio pode fazer recuar o último instante visto, e isso não alonga o período. */
        boolean aDecorrer(Instant agora) {
            return iniciadoEm != null && !agora.isBefore(iniciadoEm) && !agora.isAfter(ate(agora));
        }

        boolean foraDaTolerancia(Instant agora) {
            return agora.isAfter(licenca.toleranciaAte());
        }

        Optional<Provisorio> informacao(Instant agora) {
            return iniciadoEm == null && foraDaTolerancia(agora) ? Optional.empty() : Optional.of(new Provisorio(iniciadoEm == null, ate(agora)));
        }
    }

    /** @param licenca nula se foi recusada */
    private record Lida(byte[] conteudo, Licenca licenca) {}

    private volatile Lida ultima;
    private final VerificadorDeFicheiros verificador;
    private final RelogioDaInstalacao relogio;
    private final IdentidadeDaInstalacao instalacao;
    private final Ficheiros ficheiros;
    private final RegistoExterno series;
    private final DSLContext bd;
    private final Clock clock;

    PeriodoProvisorio(VerificadorDeFicheiros verificador, RelogioDaInstalacao relogio, IdentidadeDaInstalacao instalacao, Ficheiros ficheiros,
            RegistoExterno series, DSLContext bd, Clock clock) {
        this.verificador = verificador;
        this.relogio = relogio;
        this.instalacao = instalacao;
        this.ficheiros = ficheiros;
        this.series = series;
        this.bd = bd;
        this.clock = clock;
    }

    /** Vazio assim que uma Licença desta Instalação tenha sido aplicada, mesmo que o ficheiro dela se perca ou ela expire. */
    Optional<Anterior> anterior() {
        if (RevisaoAplicada.maior(bd, instalacao.id()).isPresent()) return Optional.empty();
        return daCopia()
            .filter(l -> RevisaoAplicada.maior(bd, l.instalacao()).filter(m -> m.recusa(l).isEmpty()).isPresent())
            .map(l -> new Anterior(l, bd.select(PERIODO_PROVISORIO.INICIADO_EM).from(PERIODO_PROVISORIO)
                .where(PERIODO_PROVISORIO.INSTALACAO_ANTERIOR.eq(l.instalacao()), PERIODO_PROVISORIO.REVISAO.eq(l.revisao()))
                .fetchOne(PERIODO_PROVISORIO.INICIADO_EM)));
    }

    /** Só dentro de uma transacção. */
    void iniciar(UUID autor) {
        RevisaoAplicada.trancar(bd);
        var anterior = anterior().orElseThrow(() -> new Recusa(CodigoErro.PERIODO_PROVISORIO_INDISPONIVEL));
        if (anterior.iniciadoEm() != null) throw new Recusa(CodigoErro.PERIODO_PROVISORIO_JA_USADO);
        var agora = relogio.ver(clock.instant());
        if (anterior.foraDaTolerancia(agora)) throw new Recusa(CodigoErro.PERIODO_PROVISORIO_INDISPONIVEL);
        series.exigirSeriesDecididas();
        relogio.contar(agora); // sem esperar pelo minuto: o início fica sempre visto
        bd.insertInto(PERIODO_PROVISORIO)
            .set(PERIODO_PROVISORIO.INSTALACAO_ANTERIOR, anterior.licenca().instalacao())
            .set(PERIODO_PROVISORIO.REVISAO, anterior.licenca().revisao())
            .set(PERIODO_PROVISORIO.INICIADO_EM, agora)
            .set(PERIODO_PROVISORIO.INICIADO_POR, autor).execute();
    }

    private Optional<Licenca> daCopia() {
        try {
            var conteudo = ficheiros.ler(FICHEIRO);
            if (conteudo.isEmpty()) return Optional.empty();
            var lida = ultima;
            if (lida == null || !Arrays.equals(lida.conteudo(), conteudo.get())) ultima = lida = new Lida(conteudo.get(), verificar(conteudo.get()));
            return Optional.ofNullable(lida.licenca());
        } catch (RuntimeException e) {
            // Não impede a consulta dos documentos: vale como não haver.
            return Optional.empty();
        }
    }

    private Licenca verificar(byte[] conteudo) {
        try {
            return verificador.licencaDaCopia(new String(conteudo, StandardCharsets.UTF_8));
        } catch (Recusa e) {
            REGISTO.warn("A Licença que veio na cópia foi recusada: {}. Não dá Período provisório.", e.codigo());
            return null;
        }
    }
}
