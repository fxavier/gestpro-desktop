package mz.gestpro.identidade;

import static mz.gestpro.contratos.CodigoErro.CREDENCIAIS_INVALIDAS;
import static mz.gestpro.contratos.CodigoErro.NAO_ENCONTRADO;
import static mz.gestpro.contratos.CodigoErro.NOME_UTILIZADOR_EM_USO;
import static mz.gestpro.contratos.CodigoErro.PEDIDO_INVALIDO;
import static mz.gestpro.contratos.CodigoErro.SEM_PERMISSAO;
import static mz.gestpro.contratos.CodigoErro.ULTIMO_ADMINISTRADOR;
import static mz.gestpro.identidade.ApoioDeIdentidade.PALAVRA_PASSE;
import static mz.gestpro.identidade.ApoioDeIdentidade.accoes;
import static mz.gestpro.identidade.ApoioDeIdentidade.aoMesmoTempo;
import static mz.gestpro.identidade.ApoioDeIdentidade.recusa;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import mz.gestpro.contratos.Autenticacao;
import mz.gestpro.contratos.Pessoas;
import mz.gestpro.contratos.UtilizadoresActivos;
import mz.gestpro.identidade.ApoioDeIdentidade.Instalacao;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

@TesteDeIdentidade
class UtilizadoresTest {
    private static final AtomicInteger NUMERO = new AtomicInteger();

    @Autowired Acesso acesso;
    @Autowired Utilizadores utilizadores;
    @Autowired UtilizadoresActivos activos;
    @Autowired Autenticacao autenticacao;
    @Autowired Pessoas pessoas;
    @Autowired DSLContext bd;
    @Autowired @Lazy Instalacao instalacao;
    UUID admin;

    @BeforeEach
    void prepararInstalacao() {
        assertThat(instalacao.toString()).isNotNull();
        admin = acesso.entrar(instalacao.novoPosto(), "administrador", PALAVRA_PASSE).utilizador().id();
    }

    private Utilizador criar(String... papeis) {
        return utilizadores.criar(admin, "conta" + NUMERO.incrementAndGet(), "Conta", PALAVRA_PASSE, Set.of(papeis));
    }

    private Utilizador ler(UUID id) {
        return utilizadores.listar().stream().filter(u -> u.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void umUtilizadorCriadoEntraEApareceNaLista() {
        var antes = activos.contar();
        var criado = utilizadores.criar(admin, "maria.jose", " Maria José ", PALAVRA_PASSE, Set.of("OPERADOR", "FINANCEIRO"));

        assertThat(criado).isEqualTo(new Utilizador(criado.id(), "maria.jose", "Maria José", Set.of("OPERADOR", "FINANCEIRO"), true, false));
        assertThat(ler(criado.id())).isEqualTo(criado);
        assertThat(utilizadores.listar()).extracting(Utilizador::nomeUtilizador).isSorted();
        assertThat(activos.contar()).isEqualTo(antes + 1);
        assertThat(accoes(bd)).endsWith("UTILIZADOR_CRIADO");
        assertThat(acesso.entrar(instalacao.novoPosto(), "maria.jose", PALAVRA_PASSE).utilizador().papeis()).containsExactlyInAnyOrder("OPERADOR", "FINANCEIRO");

        recusa(NOME_UTILIZADOR_EM_USO, () -> utilizadores.criar(admin, "maria.jose", "Outra", PALAVRA_PASSE, Set.of("LEITURA")));
    }

    @Test
    void osOutrosModulosSabemQuemSaoEQuemPodeOQue() {
        var ze = utilizadores.criar(admin, "pessoa.ze", "Zé", PALAVRA_PASSE, Set.of("FINANCEIRO", "GESTOR"));
        var eva = utilizadores.criar(admin, "pessoa.eva", "Eva", PALAVRA_PASSE, Set.of("FINANCEIRO"));
        var rui = utilizadores.criar(admin, "pessoa.rui", "Rui", PALAVRA_PASSE, Set.of("LEITURA"));

        assertThat(pessoas.nomes(Set.of(ze.id(), rui.id(), UUID.randomUUID()))).isEqualTo(Map.of(ze.id(), "Zé", rui.id(), "Rui"));
        assertThat(pessoas.activasCom("financas:fechar_periodo")).as("por nome, uma vez cada").containsSubsequence(new Pessoas.Pessoa(eva.id(), "Eva"), new Pessoas.Pessoa(ze.id(), "Zé"))
            .doesNotHaveDuplicates().doesNotContain(new Pessoas.Pessoa(rui.id(), "Rui"));
        utilizadores.desactivar(admin, eva.id());
        assertThat(pessoas.activasCom("financas:fechar_periodo")).extracting(Pessoas.Pessoa::id).contains(ze.id()).doesNotContain(eva.id());
        assertThat(pessoas.nomes(Set.of(eva.id()))).as("quem saiu continua a ter nome").containsValue("Eva");
    }

    @Test
    void osDadosInvalidosSaoRecusados() {
        recusa(PEDIDO_INVALIDO, () -> utilizadores.criar(admin, "Maria", "Maria", PALAVRA_PASSE, Set.of("LEITURA")));
        recusa(PEDIDO_INVALIDO, () -> utilizadores.criar(admin, "valido", "", PALAVRA_PASSE, Set.of("LEITURA")));
        recusa(PEDIDO_INVALIDO, () -> utilizadores.criar(admin, "valido", "x".repeat(121), PALAVRA_PASSE, Set.of("LEITURA")));
        recusa(PEDIDO_INVALIDO, () -> utilizadores.criar(admin, "valido", "Nome", "123456789", Set.of("LEITURA")));
        recusa(PEDIDO_INVALIDO, () -> utilizadores.criar(admin, "valido", "Nome", "x".repeat(129), Set.of("LEITURA")));
        recusa(PEDIDO_INVALIDO, () -> utilizadores.criar(admin, "valido", "Nome", PALAVRA_PASSE, Set.of()));
        recusa(PEDIDO_INVALIDO, () -> utilizadores.criar(admin, "valido", "Nome", PALAVRA_PASSE, Set.of("LEITURA", "INVENTADO")));
        recusa(NAO_ENCONTRADO, () -> utilizadores.desactivar(admin, UUID.randomUUID()));
    }

    @Test
    void ninguemDaNemGereMaisDoQueTem() {
        var gestor = criar("GESTOR").id();
        var outroAdmin = criar("ADMIN").id();
        var operador = criar("OPERADOR").id();

        recusa(SEM_PERMISSAO, () -> utilizadores.criar(gestor, "intruso", "Intruso", PALAVRA_PASSE, Set.of("ADMIN")));
        recusa(SEM_PERMISSAO, () -> utilizadores.desactivar(gestor, outroAdmin));
        utilizadores.desactivar(admin, outroAdmin);
        recusa(SEM_PERMISSAO, () -> utilizadores.activar(gestor, outroAdmin));

        assertThat(ler(outroAdmin)).matches(u -> !u.activo() && u.papeis().equals(Set.of("ADMIN")));
        utilizadores.desactivar(gestor, operador);
        utilizadores.activar(gestor, operador);
        assertThat(ler(operador).activo()).isTrue();
    }

    @Test
    void umAutorEntretantoDesactivadoNaoGereNinguem() {
        var autor = criar("ADMIN").id();
        utilizadores.criar(autor, "antes", "Antes", PALAVRA_PASSE, Set.of("ADMIN"));
        utilizadores.desactivar(admin, autor);
        recusa(SEM_PERMISSAO, () -> utilizadores.criar(autor, "depois", "Depois", PALAVRA_PASSE, Set.of("LEITURA")));
    }

    @Test
    void desactivarTerminaAsSessoesEActivarNaoAsDevolve() {
        var conta = criar("OPERADOR");
        var sessao = acesso.entrar(instalacao.novoPosto(), conta.nomeUtilizador(), PALAVRA_PASSE);
        var antes = activos.contar();

        utilizadores.desactivar(admin, conta.id());
        assertThat(accoes(bd)).endsWith("UTILIZADOR_DESACTIVADO");
        assertThat(autenticacao.porTestemunho(sessao.testemunho(), sessao.utilizador().posto())).isEmpty();
        assertThat(activos.contar()).isEqualTo(antes - 1);
        recusa(CREDENCIAIS_INVALIDAS, () -> acesso.entrar(instalacao.novoPosto(), conta.nomeUtilizador(), PALAVRA_PASSE));

        utilizadores.activar(admin, conta.id());
        assertThat(accoes(bd)).endsWith("UTILIZADOR_ACTIVADO");
        assertThat(autenticacao.porTestemunho(sessao.testemunho(), sessao.utilizador().posto())).isEmpty();
        acesso.entrar(instalacao.novoPosto(), conta.nomeUtilizador(), PALAVRA_PASSE);

        var registos = accoes(bd).size();
        utilizadores.activar(admin, conta.id());
        assertThat(accoes(bd)).hasSize(registos);
    }

    @Test
    void ficaSempreUmAdministradorActivo() throws Exception {
        for (var u : utilizadores.listar())
            if (u.activo() && u.papeis().contains("ADMIN") && !u.id().equals(admin)) utilizadores.desactivar(admin, u.id());
        recusa(ULTIMO_ADMINISTRADOR, () -> utilizadores.desactivar(admin, admin));

        // Dois administradores que saem ao mesmo tempo: um deles tem de ficar.
        var segundo = criar("ADMIN").id();
        var vez = new AtomicInteger();
        var ids = new UUID[] {admin, segundo};
        var resultados = aoMesmoTempo(2, () -> {
            var id = ids[vez.getAndIncrement()];
            utilizadores.desactivar(id, id);
            return null;
        });
        assertThat(resultados).containsExactlyInAnyOrder("OK", "ULTIMO_ADMINISTRADOR");
        var resta = utilizadores.listar().stream().filter(u -> u.activo() && u.papeis().contains("ADMIN")).toList();
        assertThat(resta).hasSize(1);
        utilizadores.activar(resta.getFirst().id(), admin);
    }
}
