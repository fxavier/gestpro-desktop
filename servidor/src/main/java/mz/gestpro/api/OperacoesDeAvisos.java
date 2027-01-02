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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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

    /** @param avisos nulo se nem se pediu, por a vez anterior ainda não ter acabado */
    private record Pedida(FonteDeAvisos fonte, CompletableFuture<List<Aviso>> avisos) {}

    private final List<FonteDeAvisos> fontes;
    private final DSLContext bd;
    private final TransactionTemplate transaccao;
    private final ExecutorService fios = Executors.newVirtualThreadPerTaskExecutor();
    /** As que passaram do prazo. Enquanto não acabarem não se pedem outra vez: cada pedido prendia mais uma ligação. */
    private final Map<FonteDeAvisos, CompletableFuture<?>> presas = new ConcurrentHashMap<>();

    OperacoesDeAvisos(List<FonteDeAvisos> fontes, DSLContext bd, PlatformTransactionManager gestor) {
        this.fontes = fontes;
        this.bd = bd;
        this.transaccao = new TransactionTemplate(gestor);
    }

    @PreDestroy
    void parar() {
        fios.shutdownNow();
    }

    @GetMapping("/api/v1/avisos")
    @Operacao(classe = CONSULTA, modulo = Modulo.NUCLEO, porPin = true, transaccaoPropria = true)
    Avisos listarAvisos(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado quem) {
        var fim = System.nanoTime() + PRAZO.toNanos();
        var pedidas = fontes.stream().map(this::pedir).toList(); // todas ao mesmo tempo, antes de esperar por alguma
        return new Avisos(pedidas.stream().flatMap(p -> esperar(p, fim).stream())
            // As permissões são as dos papéis, e não as que o estado dos módulos deixa: em Leitura continuam a valer.
            .filter(a -> a.permissao() == null || quem.permissoes().contains(a.permissao()))
            .distinct().sorted(ORDEM).map(a -> new Visto(a.codigo(), a.gravidade(), a.desde(), a.dados())).toList());
    }

    private Pedida pedir(FonteDeAvisos fonte) {
        var presa = presas.get(fonte);
        if (presa != null && !presa.isDone()) return new Pedida(fonte, null);
        return new Pedida(fonte, CompletableFuture.supplyAsync(() -> transaccao.execute(t -> {
            // Quem desiste de esperar não liberta a ligação à base: isto sim.
            bd.execute("SET LOCAL statement_timeout = " + PRAZO.toMillis());
            return fonte.avisos();
        }), fios));
    }

    private List<Aviso> esperar(Pedida pedida, long fim) {
        var nome = pedida.fonte().nome();
        try {
            if (pedida.avisos() != null) return pedida.avisos().get(Math.max(0, fim - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            presas.put(pedida.fonte(), pedida.avisos());
            REGISTO.warn("Uma fonte de avisos não respondeu a tempo: {}", nome);
        } catch (ExecutionException e) {
            REGISTO.warn("Uma fonte de avisos falhou: {}, {}", nome, e.getCause().getClass().getName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return List.of(new Aviso("AVISO_INDISPONIVEL", Gravidade.AVISO, null, Map.of("fonte", nome), "core_tenancy:configurar"));
    }
}
