package mz.gestpro.copias;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.MANUTENCAO;
import static mz.gestprobd.Tables.COPIA_CONFIG;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.identidade.Codigo;
import mz.gestprobd.tables.records.CopiaRecord;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class OperacoesDeCopias {
    static final Duration ATRASADA = Duration.ofHours(24);
    private static final String FALTA = "Falta preencher.";

    enum Situacao { ACTIVAS, SEM_DESTINO, SEM_CODIGO, SEM_ESCOLHA }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record EstadoDoDestino(String pasta, boolean noDiscoDosDados, ErroDeCopia erro) {
        EstadoDoDestino(Destino d, DestinoDasCopias.Visto visto) {
            this(d.raiz().toString(), visto.noVolumeDosDados(), visto.erro());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Tentativa(Instant em, String pasta, Integer documentosEmFalta, ErroDeCopia erro) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Estado(Situacao situacao, boolean emCurso, boolean atrasada, EstadoDoDestino destino, boolean haChaveDoFornecedor, Boolean chaveDoFornecedor,
        Tentativa ultimaCopia, Tentativa ultimaTentativa, Tentativa ultimoTeste) {}

    record Escolha(@NotNull(message = FALTA) Boolean autorizar) {}

    record Confirmacao(@NotNull(message = FALTA) String codigoRecuperacao) {}

    record Resultado(boolean abre) {}

    private final Vigia vigia;
    private final DestinoDasCopias destino;
    private final ChavesDasCopias chaves;
    private final Auditoria auditoria;
    private final DSLContext bd;
    private final Clock clock;
    private final TransactionTemplate transaccao;

    OperacoesDeCopias(Vigia vigia, DestinoDasCopias destino, ChavesDasCopias chaves, Auditoria auditoria, DSLContext bd, Clock clock, PlatformTransactionManager gestor) {
        this.vigia = vigia;
        this.destino = destino;
        this.chaves = chaves;
        this.auditoria = auditoria;
        this.bd = bd;
        this.clock = clock;
        this.transaccao = new TransactionTemplate(gestor);
    }

    @GetMapping("/copias")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "core_tenancy:ver", transaccaoPropria = true)
    Estado consultarCopias() {
        // Antes de pedir uma ligação à base: o disco pode não responder.
        var visto = destino.actual().map(d -> new EstadoDoDestino(d, destino.ver())).orElse(null);
        var situacao = situacao(vigia);
        var ultima = vigia.ultimaCopia();
        return new Estado(situacao, vigia.emCurso(), atrasada(situacao, ultima, clock.instant()), visto, chaves.haDoFornecedor(), escolhida(),
            tentativa(ultima), tentativa(vigia.ultimaTentativa()), tentativa(vigia.ultimoTeste()));
    }

    static boolean atrasada(Situacao situacao, Optional<CopiaRecord> ultima, Instant agora) {
        return situacao == Situacao.ACTIVAS && ultima.map(u -> Duration.between(u.getIniciadaEm(), agora).abs().compareTo(ATRASADA) >= 0).orElse(true);
    }

    static Situacao situacao(Vigia vigia) {
        return vigia.impedimento().map(c -> switch (c) {
            case COPIAS_SEM_DESTINO -> Situacao.SEM_DESTINO;
            case COPIAS_SEM_CODIGO -> Situacao.SEM_CODIGO;
            default -> Situacao.SEM_ESCOLHA;
        }).orElse(Situacao.ACTIVAS);
    }

    private static Tentativa tentativa(Optional<CopiaRecord> linha) {
        return linha.map(c -> new Tentativa(c.getIniciadaEm(), c.getPasta(), c.getErro() == null && c.getTipo().equals("COPIA") ? c.getDocumentosEmFalta() : null,
            c.getErro() == null ? null : ErroDeCopia.valueOf(c.getErro()))).orElse(null);
    }

    private Boolean escolhida() {
        return bd.select(COPIA_CONFIG.CHAVE_DO_FORNECEDOR).from(COPIA_CONFIG).fetchOne(COPIA_CONFIG.CHAVE_DO_FORNECEDOR);
    }

    @PostMapping("/copias")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "core_tenancy:configurar", transaccaoPropria = true)
    void copiarAgora(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor) {
        vigia.pedirCopia(() -> auditar("copia", "PEDIR", Map.of(), autor));
    }

    /** Só depois de ouvir o disco: estas operações não têm transacção à volta. */
    private void auditar(String entidade, String operacao, Map<String, ?> depois, UtilizadorAutenticado autor) {
        transaccao.executeWithoutResult(t -> auditoria.registar(entidade, "unica", operacao, Map.of(), depois, autor.id()));
    }

    /** Vale para as cópias seguintes: as que já existem continuam a abrir com as chaves que tinham. */
    @PutMapping("/copias/chave-do-fornecedor")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "core_tenancy:configurar")
    void escolherChaveDoFornecedor(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody Escolha p) {
        var antes = escolhida();
        if (p.autorizar().equals(antes)) return;
        var c = COPIA_CONFIG;
        bd.insertInto(c).set(c.CHAVE_DO_FORNECEDOR, p.autorizar()).set(c.DECIDIDO_POR, autor.id()).set(c.DECIDIDO_EM, clock.instant())
            .onConflict(c.UNICA).doUpdate().setAllToExcluded().execute();
        auditoria.registar("copia_config", "unica", antes == null ? "CRIAR" : "ALTERAR", antes == null ? Map.of() : Map.of("chaveDoFornecedor", antes),
            Map.of("chaveDoFornecedor", p.autorizar()), autor.id());
    }

    /** Contra o que está no destino, e não contra a base: é com isso que se repõe num computador novo. */
    @PostMapping("/recuperacao/codigo/confirmacao")
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "core_tenancy:configurar", transaccaoPropria = true)
    Resultado confirmarCodigo(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody Confirmacao p) {
        var d = destino.actual().orElseThrow(() -> new Recusa(CodigoErro.COPIAS_SEM_DESTINO));
        vigia.exigirDestino();
        byte[] protegida;
        try {
            var ultima = d.ultima(clock.instant()).orElseThrow(() -> Vigia.indisponivel("SEM_COPIAS"));
            protegida = Files.readAllBytes(d.pasta(ultima).resolve(CopiaGuardada.CHAVE));
        } catch (IOException e) {
            throw Vigia.indisponivel(ErroDeCopia.DESTINO_INACESSIVEL.name());
        }
        boolean abre;
        try {
            Cifra.desproteger(protegida, Codigo.normalizar(p.codigoRecuperacao()));
            abre = true;
        } catch (Cifra.NaoAbre e) {
            abre = false;
        }
        auditar("chave_das_copias", "EXPERIMENTAR_CODIGO", Map.of("abre", abre), autor);
        return new Resultado(abre);
    }
}
