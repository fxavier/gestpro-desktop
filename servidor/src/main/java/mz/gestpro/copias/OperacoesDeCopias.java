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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.copias.ErroDeCopia.Falha;
import mz.gestpro.identidade.Codigo;
import mz.gestprobd.tables.records.CopiaRecord;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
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
    private static final Duration ATRASADA = Duration.ofHours(24);
    private static final String FALTA = "Falta preencher.";

    enum Situacao { ACTIVAS, SEM_DESTINO, SEM_CODIGO, SEM_ESCOLHA }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record EstadoDoDestino(String pasta, boolean noDiscoDosDados, ErroDeCopia erro) {}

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

    OperacoesDeCopias(Vigia vigia, DestinoDasCopias destino, ChavesDasCopias chaves, Auditoria auditoria, DSLContext bd, Clock clock) {
        this.vigia = vigia;
        this.destino = destino;
        this.chaves = chaves;
        this.auditoria = auditoria;
        this.bd = bd;
        this.clock = clock;
    }

    @GetMapping("/copias")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "core_tenancy:ver")
    Estado consultarCopias() {
        var situacao = vigia.impedimento().map(c -> switch (c) {
            case COPIAS_SEM_DESTINO -> Situacao.SEM_DESTINO;
            case COPIAS_SEM_CODIGO -> Situacao.SEM_CODIGO;
            default -> Situacao.SEM_ESCOLHA;
        }).orElse(Situacao.ACTIVAS);
        var ultima = vigia.ultimaCopia();
        var atrasada = situacao == Situacao.ACTIVAS
            && ultima.map(u -> Duration.between(u.getIniciadaEm(), clock.instant()).abs().compareTo(ATRASADA) >= 0).orElse(true);
        return new Estado(situacao, vigia.emCurso(), atrasada, destino.actual().map(this::estado).orElse(null), chaves.haDoFornecedor(), escolhida(),
            tentativa(ultima), tentativa(vigia.ultimaTentativa()), tentativa(vigia.ultimoTeste()));
    }

    private EstadoDoDestino estado(Destino d) {
        ErroDeCopia erro = null;
        try {
            d.exigir();
        } catch (Falha e) {
            erro = e.erro;
        }
        return new EstadoDoDestino(d.raiz().toString(), destino.noVolumeDosDados(), erro);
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
    void copiarAgora() {
        vigia.pedirCopia();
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
    Resultado confirmarCodigo(@Valid @RequestBody Confirmacao p) {
        var d = destino.actual().orElseThrow(() -> new Recusa(CodigoErro.COPIAS_SEM_DESTINO));
        byte[] protegida;
        try {
            d.exigir();
            List<String> copias = d.copias();
            if (copias.isEmpty()) throw Vigia.indisponivel("SEM_COPIAS");
            protegida = Files.readAllBytes(d.pasta(copias.getFirst()).resolve(CopiaGuardada.CHAVE));
        } catch (Falha e) {
            throw Vigia.indisponivel(e.erro.name());
        } catch (IOException e) {
            throw Vigia.indisponivel(ErroDeCopia.DESTINO_INACESSIVEL.name());
        }
        try {
            Cifra.desproteger(protegida, Codigo.normalizar(p.codigoRecuperacao()));
            return new Resultado(true);
        } catch (Cifra.NaoAbre e) {
            return new Resultado(false);
        }
    }
}
