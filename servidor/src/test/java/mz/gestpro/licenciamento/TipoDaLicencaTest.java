package mz.gestpro.licenciamento;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import mz.gestpro.contratos.TipoDaLicenca;
import mz.gestpro.contratos.TipoDaLicenca.Tipo;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/** A Licença que veio numa cópia está provada em {@code copias.EnsaioNasCopiasTest}. */
class TipoDaLicencaTest extends CenarioDeLicenciamento {
    @Autowired TipoDaLicenca tipo;
    @Autowired DSLContext bd;

    @ParameterizedTest
    @EnumSource
    void eODaLicencaDestaInstalacaoMesmoExpirada(Tipo qual) {
        assertThat(tipo.tipo()).isEmpty();
        licenca.importar(emitir(1, c -> c.put("tipo", qual.name())));
        assertThat(tipo.tipo()).contains(qual);
        agora.instante = FIM.plus(Duration.ofDays(100));
        assertThat(tipo.tipo()).contains(qual);
    }

    @Test
    void umFicheiroQueNaoSeVerificaNaoDizNada() {
        licenca.importar(emitir(2));
        ficheiros.gravar(LicencaDaInstalacao.FICHEIRO, emitir(1, c -> c.put("tipo", "DEMONSTRACAO")).getBytes(StandardCharsets.US_ASCII));
        assertThat(tipo.tipo()).as("Revisão inferior").isEmpty();
        ficheiros.gravar(LicencaDaInstalacao.FICHEIRO, "x".getBytes(StandardCharsets.US_ASCII));
        assertThat(tipo.tipo()).isEmpty();
    }

    /** Pergunta-se com as séries trancadas: registar a Revisão tomava aí a tranca da Licença, fora da ordem. */
    @Test
    void perguntarNaoRegistaUmaRevisaoQueFalteNaBase() {
        semCommit(() -> licenca.importar(emitir(1, c -> c.put("tipo", "DEMONSTRACAO"))));
        assertThat(tipo.tipo()).contains(Tipo.DEMONSTRACAO);
        assertThat(bd.fetchCount(org.jooq.impl.DSL.table("licenca_revisao"), org.jooq.impl.DSL.condition("instalacao = ?", instalacao.id()))).isZero();
    }
}
