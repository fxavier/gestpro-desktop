package mz.gestpro.copias;

import java.io.IOException;
import mz.gestpro.copias.ErroDeCopia.Falha;
import mz.gestpro.nucleo.RegistoParaCopiar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Leva o Registo externo de séries para o destino, num fio à parte, sempre que ele muda. Se o destino não estiver lá, fica
 * para a mudança seguinte ou para quando a {@link Vigia} o acordar: uma venda nunca espera por uma pen.
 */
@Component
class CopiadorDoRegisto implements SmartLifecycle {
    private static final Logger LOG = LoggerFactory.getLogger(CopiadorDoRegisto.class);

    private final DestinoDasCopias destino;
    private final RegistoParaCopiar registo;
    private final DiscoDoDestino disco;
    private volatile Thread fio;

    CopiadorDoRegisto(DestinoDasCopias destino, RegistoParaCopiar registo, DiscoDoDestino disco) {
        this.destino = destino;
        this.registo = registo;
        this.disco = disco;
    }

    @Override
    public void start() {
        if (destino.actual().isEmpty()) return;
        fio = Thread.ofPlatform().name("copia-do-registo").daemon().start(() -> {
            try {
                while (true) {
                    destino.esperarMudanca();
                    copiar(destino.actual().orElseThrow());
                }
            } catch (InterruptedException e) {
                // O servidor está a parar. O arranque seguinte copia o que faltar.
            }
        });
    }

    private void copiar(Destino onde) {
        try {
            onde.exigir();
            var novo = registo.paraODestino(destino.lerRegisto());
            if (novo.isPresent()) disco.<RuntimeException>gravar(onde.pasta(Destino.REGISTO), saida -> saida.write(novo.get()));
        } catch (Falha | IOException | RuntimeException e) {
            LOG.warn("O Registo externo de séries não se copiou para o destino: {}", e instanceof Falha f ? f.erro : e.getClass().getName());
        }
    }

    @Override
    public void stop() {
        var actual = fio;
        fio = null;
        if (actual != null) actual.interrupt();
    }

    @Override
    public boolean isRunning() {
        return fio != null;
    }
}
