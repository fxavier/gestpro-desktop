package mz.gestpro.licenciamento;

import static mz.gestprobd.Tables.DESBLOQUEIO_APLICADO;
import static mz.gestprobd.Tables.RELOGIO;
import static org.jooq.impl.DSL.excluded;
import static org.jooq.impl.DSL.greatest;
import static org.jooq.impl.DSL.select;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.HoraDoServidor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** O último instante visto, para detectar um relógio recuado. Só um desbloqueio assinado o faz recuar. */
@Service
public class RelogioDaInstalacao implements HoraDoServidor {
    private static final Duration ATRASO_ACEITE = Duration.ofMinutes(5);
    /**
     * Grava-se no máximo uma vez por minuto, a partir das consultas da licença. O que se perde: até um minuto do
     * tempo já visto, e o tempo em que ninguém fez pedidos. Um recuo pode assim passar até 6 minutos, e não 5.
     */
    private static final Duration ENTRE_GRAVACOES = Duration.ofMinutes(1);

    private final VerificadorDeFicheiros verificador;
    private final DSLContext bd;
    private final Clock clock;

    RelogioDaInstalacao(VerificadorDeFicheiros verificador, DSLContext bd, Clock clock) {
        this.verificador = verificador;
        this.bd = bd;
        this.clock = clock;
    }

    @Override
    public Instant agora() {
        var agora = clock.instant();
        return ultimo().filter(agora::isBefore).orElse(agora);
    }

    @Override
    public boolean recuado() {
        return ultimo().filter(u -> clock.instant().isBefore(u.minus(ATRASO_ACEITE))).isPresent();
    }

    /** Só para as operações da classe EMISSAO: tudo o resto continua com o relógio recuado. */
    public void exigirCertoParaEmitir() {
        if (recuado()) throw new Recusa(CodigoErro.RELOGIO_RECUADO);
    }

    /** Aplica um ficheiro de desbloqueio, e devolve o instante que passa a valer. Não toca na Licença nem na Revisão. */
    @Transactional
    public Instant desbloquear(String ficheiro) {
        var desbloqueio = verificador.desbloqueio(ficheiro);
        int novos = bd.insertInto(DESBLOQUEIO_APLICADO)
            .set(DESBLOQUEIO_APLICADO.ID, desbloqueio.id())
            .set(DESBLOQUEIO_APLICADO.APLICADO_EM, clock.instant())
            .onConflictDoNothing().execute();
        if (novos == 0) throw new Recusa(CodigoErro.DESBLOQUEIO_JA_USADO);
        bd.insertInto(RELOGIO).set(RELOGIO.ULTIMO_INSTANTE, desbloqueio.instante())
            .onConflict(RELOGIO.UNICA).doUpdate().set(RELOGIO.ULTIMO_INSTANTE, excluded(RELOGIO.ULTIMO_INSTANTE)).execute();
        return desbloqueio.instante();
    }

    /**
     * Regista a hora do servidor e devolve o instante que conta para a validade da Licença: nunca antes do último
     * visto, para que atrasar o relógio não ressuscite uma licença expirada.
     */
    Instant ver(Instant agora) {
        var ultimo = ultimo();
        if (ultimo.isEmpty()) contar(agora);
        else if (agora.isAfter(ultimo.get().plus(ENTRE_GRAVACOES)))
            // SKIP LOCKED: se outra transacção tem a linha, não se espera por ela; grava-se no pedido seguinte.
            bd.update(RELOGIO).set(RELOGIO.ULTIMO_INSTANTE, agora)
                .where(RELOGIO.UNICA.in(select(RELOGIO.UNICA).from(RELOGIO).where(RELOGIO.ULTIMO_INSTANTE.lt(agora)).forUpdate().skipLocked()))
                .execute();
        return ultimo.filter(agora::isBefore).orElse(agora);
    }

    /** Conta já, sem esperar pelo minuto, e nunca faz recuar. */
    void contar(Instant instante) {
        bd.insertInto(RELOGIO).set(RELOGIO.ULTIMO_INSTANTE, instante)
            .onConflict(RELOGIO.UNICA).doUpdate()
            .set(RELOGIO.ULTIMO_INSTANTE, greatest(RELOGIO.ULTIMO_INSTANTE, excluded(RELOGIO.ULTIMO_INSTANTE))).execute();
    }

    private Optional<Instant> ultimo() {
        return bd.select(RELOGIO.ULTIMO_INSTANTE).from(RELOGIO).fetchOptional(RELOGIO.ULTIMO_INSTANTE);
    }
}
