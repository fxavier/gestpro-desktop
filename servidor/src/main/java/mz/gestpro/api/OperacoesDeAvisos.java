package mz.gestpro.api;

import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.FonteDeAvisos;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.ConfigurableTransactionManager;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

/** O que precisa de atenção, de todos os módulos (docs/contratos/avisos.md). Uma fonte que falhe ou demore não derruba as outras. */
@RestController
class OperacoesDeAvisos {
    private static final Logger REGISTO = LoggerFactory.getLogger(OperacoesDeAvisos.class);
    private static final Duration PRAZO = Duration.ofSeconds(2);
    /** Primeiro o mais grave e, com a mesma gravidade, o que pára a venda. */
    private static final Comparator<Aviso> ORDEM = Comparator.comparing(Aviso::gravidade).reversed().thenComparing(a -> a.permissao() != null);

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Visto(String codigo, Gravidade gravidade, Instant desde, Map<String, Object> dados) {}

    record Avisos(List<Visto> itens) {}

    /** @param fim contado de quando começou, e não de quando cada pedido chega */
    private record Calculo(CompletableFuture<List<Aviso>> avisos, Thread fio, long fim) {}

    private static final ScopedValue<Boolean> A_AVISAR = ScopedValue.newInstance();

    private final List<FonteDeAvisos> fontes;
    /** Um por fonte em todo o servidor: com um por pedido, os Postos juntos ficavam com todas as ligações à base. */
    private final Map<FonteDeAvisos, Calculo> calculos = new ConcurrentHashMap<>();

    OperacoesDeAvisos(List<FonteDeAvisos> fontes, DSLContext bd, ConfigurableTransactionManager gestor) {
        this.fontes = fontes;
        // Cada fonte abre a sua transacção só para ler a base, e não para ler o disco; o prazo vale em todas.
        gestor.addListener(new TransactionExecutionListener() {
            @Override
            public void afterBegin(TransactionExecution transaccao, Throwable falha) {
                if (falha == null && A_AVISAR.isBound()) bd.execute("SET LOCAL statement_timeout = " + PRAZO.toMillis());
            }
        });
    }

    @PreDestroy
    void parar() {
        calculos.values().forEach(c -> c.fio().interrupt());
    }

    @GetMapping("/api/v1/avisos")
    @Operacao(classe = CONSULTA, modulo = Modulo.NUCLEO, porPin = true, transaccaoPropria = true)
    Avisos listarAvisos(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado quem) {
        var pedidos = fontes.stream().map(f -> Map.entry(f, calculo(f))).toList(); // todas ao mesmo tempo, antes de esperar por alguma
        return new Avisos(pedidos.stream().flatMap(p -> esperar(p.getKey().nome(), p.getValue()).stream())
            // As permissões são as dos papéis, e não as que o estado dos módulos deixa: em Leitura continuam a valer.
            .filter(a -> a.permissao() == null || quem.permissoes().contains(a.permissao()))
            .distinct().sorted(ORDEM).map(a -> new Visto(a.codigo(), a.gravidade(), a.desde(), a.dados())).toList());
    }

    /**
     * O que está em curso serve a todos, e só se começa outro quando ele acabar, bem ou mal. Quem acabou de mudar alguma coisa
     * pode apanhar um começado instantes antes: aceita-se, e o pedido seguinte já traz o novo.
     */
    private Calculo calculo(FonteDeAvisos fonte) {
        return calculos.compute(fonte, (f, c) -> c != null && !c.avisos().isDone() ? c : comecar(f));
    }

    private static Calculo comecar(FonteDeAvisos fonte) {
        var avisos = new CompletableFuture<List<Aviso>>();
        var fio = Thread.ofVirtual().name("aviso " + fonte.nome()).unstarted(() -> ScopedValue.where(A_AVISAR, true).run(() -> {
            try {
                avisos.complete(fonte.avisos());
            } catch (Throwable e) {
                avisos.completeExceptionally(e); // se ficasse por acabar, a fonte não se calculava mais
            }
        }));
        var calculo = new Calculo(avisos, fio, System.nanoTime() + PRAZO.toNanos());
        fio.start();
        CompletableFuture.delayedExecutor(PRAZO.toMillis(), TimeUnit.MILLISECONDS).execute(fio::interrupt);
        return calculo;
    }

    private static List<Aviso> esperar(String nome, Calculo calculo) {
        try {
            return calculo.avisos().get(Math.max(0, calculo.fim() - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            REGISTO.warn("Uma fonte de avisos não respondeu a tempo: {}", nome);
        } catch (ExecutionException e) {
            REGISTO.warn("Uma fonte de avisos falhou: {}, {}", nome, e.getCause().getClass().getName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return List.of(new Aviso("AVISO_INDISPONIVEL", Gravidade.AVISO, null, Map.of("fonte", nome), "core_tenancy:configurar"));
    }
}
