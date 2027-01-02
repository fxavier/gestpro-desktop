package mz.gestpro.identidade;

import static mz.gestpro.identidade.ApoioDeIdentidade.PALAVRA_PASSE;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.Pessoas;
import mz.gestpro.contratos.Pessoas.Pessoa;
import mz.gestpro.identidade.ApoioDeIdentidade.Instalacao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

/** O que os outros módulos sabem de quem usa a Instalação. */
@TesteDeIdentidade
class PessoasTest {
    private static final String DECIDIR = "compras:aprovacao:decidir";

    @Autowired Pessoas pessoas;
    @Autowired Acesso acesso;
    @Autowired Utilizadores utilizadores;
    @Autowired @Lazy Instalacao instalacao;
    UUID admin;

    @BeforeEach
    void preparar() {
        admin = acesso.entrar(instalacao.novoPosto(), "administrador", PALAVRA_PASSE).utilizador().id();
    }

    private UUID criar(String nome, String... papeis) {
        return utilizadores.criar(admin, "p" + UUID.randomUUID().toString().substring(0, 12), nome, PALAVRA_PASSE, Set.of(papeis)).id();
    }

    @Test
    void osNomesSaoTambemOsDosDesactivados() {
        var activa = criar("Marta Cossa", "OPERADOR");
        var saiu = criar("Zito Langa", "OPERADOR");
        utilizadores.desactivar(admin, saiu);

        assertThat(pessoas.nomes(Set.of(activa, saiu, UUID.randomUUID()))).as("quem não existe não aparece").isEqualTo(Map.of(activa, "Marta Cossa", saiu, "Zito Langa"));
        assertThat(pessoas.nomes(Set.of())).isEmpty();
    }

    @Test
    void soContamOsActivosComAPermissaoEUmaVezCadaUm() {
        var zulmira = criar("Zulmira", "GESTOR");
        var abel = criar("Abel", "GESTOR", "FINANCEIRO", "ADMIN");
        var semPermissao = criar("Beto", "OPERADOR");
        var desactivada = criar("Carla", "GESTOR");
        utilizadores.desactivar(admin, desactivada);

        var podem = pessoas.activasCom(DECIDIR);
        assertThat(podem).as("por nome").containsSubsequence(new Pessoa(abel, "Abel"), new Pessoa(zulmira, "Zulmira")).doesNotHaveDuplicates();
        assertThat(podem).extracting(Pessoa::id).contains(admin).doesNotContain(semPermissao, desactivada);
        assertThat(pessoas.activasCom("nao:existe")).isEmpty();
    }
}
