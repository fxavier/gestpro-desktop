package mz.gestpro.api;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;
import static mz.gestpro.contratos.Operacao.Classe.MANUTENCAO;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.contratos.UtilizadoresActivos;
import mz.gestpro.identidade.Acesso;
import mz.gestpro.identidade.Operador;
import mz.gestpro.identidade.SessaoAberta;
import mz.gestpro.identidade.Utilizador;
import mz.gestpro.identidade.Utilizadores;
import mz.gestpro.licenciamento.ModulosDaInstalacao;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class OperacoesDeIdentidade {
    private static final String NOME_UTILIZADOR = "^[a-z0-9._-]{3,64}$";
    private static final String PIN = "[0-9]{4,6}";
    private static final String PIN_INVALIDO = "Tem de ter 4 a 6 algarismos.";
    private static final String FALTA = "É obrigatório.";
    private static final String NOME_INVALIDO = "Use 3 a 64 letras minúsculas sem acento, algarismos, ponto, hífen ou traço baixo.";
    private static final String TAMANHO_DA_PALAVRA_PASSE = "Tem de ter entre 10 e 128 caracteres.";

    record Arranque(boolean faltaAdministrador) {}

    record NovoAdministrador(@NotBlank(message = FALTA) String codigoArranque,
        @NotNull(message = FALTA) @Pattern(regexp = NOME_UTILIZADOR, message = NOME_INVALIDO) String nomeUtilizador,
        @NotBlank(message = FALTA) @Size(max = 120, message = "No máximo 120 caracteres.") String nome,
        @NotNull(message = FALTA) @Size(min = 10, max = 128, message = TAMANHO_DA_PALAVRA_PASSE) String palavraPasse) {}

    record Recuperacao(@NotBlank(message = FALTA) String codigoRecuperacao,
        @NotNull(message = FALTA) @Pattern(regexp = NOME_UTILIZADOR, message = NOME_INVALIDO) String nomeUtilizador,
        @NotNull(message = FALTA) @Size(min = 10, max = 128, message = TAMANHO_DA_PALAVRA_PASSE) String palavraPasse) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CodigoRecuperacao(String codigoRecuperacao, String postoSubstituido) {}

    record NovoCodigo(@NotNull(message = FALTA) String palavraPasse, String codigoActual) {}

    record Credenciais(@NotNull(message = FALTA) String nomeUtilizador, @NotNull(message = FALTA) String palavraPasse) {}

    record Sessao(String testemunho, Instant expiraEm, Autenticado utilizador) {}

    record Autenticado(UUID id, String nomeUtilizador, String nome, Set<String> papeis, List<String> permissoes) {}

    record MudancaDePalavraPasse(@NotNull(message = FALTA) String actual,
        @NotNull(message = FALTA) @Size(min = 10, max = 128, message = TAMANHO_DA_PALAVRA_PASSE) String nova) {}

    record EntradaPorPin(@NotNull(message = FALTA) UUID utilizador, @NotNull(message = FALTA) @Pattern(regexp = PIN, message = PIN_INVALIDO) String pin) {}

    record DefinicaoDePin(@NotNull(message = FALTA) String palavraPasse, @NotNull(message = FALTA) @Pattern(regexp = PIN, message = PIN_INVALIDO) String pin) {}

    record Operadores(List<Operador> itens) {}

    record NovoUtilizador(@NotNull(message = FALTA) @Pattern(regexp = NOME_UTILIZADOR, message = NOME_INVALIDO) String nomeUtilizador,
        @NotBlank(message = FALTA) @Size(max = 120, message = "No máximo 120 caracteres.") String nome,
        @NotNull(message = FALTA) @Size(min = 10, max = 128, message = TAMANHO_DA_PALAVRA_PASSE) String palavraPasse,
        @NotEmpty(message = "Escolha pelo menos um papel.") Set<@NotNull String> papeis) {}

    private final Acesso acesso;
    private final Utilizadores utilizadores;
    private final UtilizadoresActivos activos;
    private final DireitoAosModulos direito;
    private final ModulosDaInstalacao modulos;
    private final DSLContext bd;

    OperacoesDeIdentidade(Acesso acesso, Utilizadores utilizadores, UtilizadoresActivos activos, DireitoAosModulos direito,
            ModulosDaInstalacao modulos, DSLContext bd) {
        this.acesso = acesso;
        this.utilizadores = utilizadores;
        this.activos = activos;
        this.direito = direito;
        this.modulos = modulos;
        this.bd = bd;
    }

    @GetMapping("/arranque")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, publica = true, semPosto = true)
    Arranque consultarArranque() {
        return new Arranque(acesso.faltaAdministrador());
    }

    @PostMapping("/arranque/administrador")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, publica = true, semPosto = true, transaccaoPropria = true)
    CodigoRecuperacao criarPrimeiroAdministrador(@RequestHeader(name = PontoUnico.SEGREDO_DO_POSTO, required = false) String segredo,
            @Valid @RequestBody NovoAdministrador p) {
        return new CodigoRecuperacao(acesso.criarPrimeiroAdministrador(segredo, p.codigoArranque(), p.nomeUtilizador(), p.nome(), p.palavraPasse()), null);
    }

    @PostMapping("/recuperacao")
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, publica = true, semPosto = true, transaccaoPropria = true)
    CodigoRecuperacao recuperarAdministrador(@RequestHeader(name = PontoUnico.SEGREDO_DO_POSTO, required = false) String segredo,
            @Valid @RequestBody Recuperacao p) {
        var dado = acesso.recuperarAdministrador(segredo, p.codigoRecuperacao(), p.nomeUtilizador(), p.palavraPasse());
        return new CodigoRecuperacao(dado.codigoRecuperacao(), dado.postoSubstituido().orElse(null));
    }

    @PostMapping("/recuperacao/codigo")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "core_tenancy:configurar", transaccaoPropria = true)
    CodigoRecuperacao gerarCodigoDeRecuperacao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovoCodigo p) {
        return new CodigoRecuperacao(acesso.gerarCodigoDeRecuperacao(autor, p.palavraPasse(), p.codigoActual()), null);
    }

    @PostMapping("/sessao")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, publica = true, transaccaoPropria = true)
    Sessao entrar(@RequestAttribute(PontoUnico.POSTO) UUID posto, @Valid @RequestBody Credenciais p) {
        return sessao(acesso.entrar(posto, p.nomeUtilizador(), p.palavraPasse()));
    }

    @GetMapping("/sessao/operadores")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, publica = true)
    Operadores listarOperadores() {
        return new Operadores(acesso.operadores());
    }

    @PostMapping("/sessao/pin")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, publica = true, transaccaoPropria = true)
    Sessao entrarComPin(@RequestAttribute(PontoUnico.POSTO) UUID posto, @Valid @RequestBody EntradaPorPin p) {
        return sessao(acesso.entrarComPin(posto, p.utilizador(), p.pin()));
    }

    @PutMapping("/sessao/pin")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, transaccaoPropria = true)
    void definirPin(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado utilizador, @Valid @RequestBody DefinicaoDePin p) {
        acesso.definirPin(utilizador, p.palavraPasse(), p.pin());
    }

    @GetMapping("/sessao")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, porPin = true)
    Autenticado consultarSessao(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado utilizador) {
        return autenticado(utilizador);
    }

    @DeleteMapping("/sessao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, porPin = true)
    void sair(@RequestAttribute(PontoUnico.TESTEMUNHO) String testemunho) {
        acesso.sair(testemunho);
    }

    @PutMapping("/sessao/palavra-passe")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, transaccaoPropria = true)
    void mudarPalavraPasse(@RequestAttribute(PontoUnico.POSTO) UUID posto, @RequestAttribute(PontoUnico.TESTEMUNHO) String testemunho,
            @Valid @RequestBody MudancaDePalavraPasse p) {
        acesso.mudarPalavraPasse(posto, testemunho, p.actual(), p.nova());
    }

    @GetMapping("/utilizadores")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, permissao = "admin:ver_utilizadores")
    List<Utilizador> listarUtilizadores() {
        return utilizadores.listar();
    }

    @PostMapping("/utilizadores")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "admin:gerir_utilizadores")
    Utilizador criarUtilizador(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovoUtilizador p) {
        return dentroDoLimite(() -> utilizadores.criar(autor.id(), p.nomeUtilizador(), p.nome(), p.palavraPasse(), p.papeis()));
    }

    @PutMapping("/utilizadores/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = NUCLEO, permissao = "admin:gerir_utilizadores")
    void activarUtilizador(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        dentroDoLimite(() -> {
            utilizadores.activar(autor.id(), id);
            return id;
        });
    }

    @DeleteMapping("/utilizadores/{id}/activacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "admin:gerir_utilizadores")
    void desactivarUtilizador(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        utilizadores.desactivar(autor.id(), id);
    }

    @DeleteMapping("/utilizadores/{id}/pin")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = NUCLEO, permissao = "admin:gerir_utilizadores")
    void apagarPin(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id) {
        utilizadores.apagarPin(autor.id(), id);
    }

    /**
     * Compara depois de fazer: a recusa desfaz a transacção, e activar quem já estava activo não acrescenta ninguém,
     * por isso passa mesmo numa Instalação Excedida. A tranca impede dois pedidos simultâneos de passarem ambos.
     */
    private <T> T dentroDoLimite(Supplier<T> operacao) {
        bd.execute("SELECT pg_advisory_xact_lock(hashtext('api:limite-de-utilizadores'))");
        int antes = activos.contar();
        var resultado = operacao.get();
        int depois = activos.contar();
        var limite = direito.actual().utilizadores();
        if (depois > antes && limite.isPresent() && depois > limite.getAsInt()) throw new Recusa(CodigoErro.LIMITE_DE_UTILIZADORES);
        return resultado;
    }

    private Sessao sessao(SessaoAberta aberta) {
        return new Sessao(aberta.testemunho(), aberta.expiraEm(), autenticado(aberta.utilizador()));
    }

    private Autenticado autenticado(UtilizadorAutenticado u) {
        return new Autenticado(u.id(), u.nomeUtilizador(), u.nome(), u.papeis(), PermissoesEfectivas.calcular(u.permissoes(), modulos.estados()));
    }
}
