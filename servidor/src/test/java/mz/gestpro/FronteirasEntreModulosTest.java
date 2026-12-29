package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.core.Violations;

class FronteirasEntreModulosTest {
    @Test
    void nenhumModuloEntraNosInternosDeOutro() {
        var modulos = ApplicationModules.of(GestProServidor.class);
        assertThat(modulos.stream().count()).isEqualTo(20); // 15 vendidos e 5 técnicos
        modulos.verify();
    }

    /** Prova que a verificação acima apanha mesmo uma violação. */
    @Test
    void entrarNosInternosDeOutroModuloEDetectado() {
        assertThatThrownBy(() -> ApplicationModules.of("fixtura").verify())
            .isInstanceOf(Violations.class).hasMessageContaining("Interno");
    }
}
