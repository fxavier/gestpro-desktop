package mz.gestpro.licenciamento;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.util.Optional;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Motivo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Sem acesso ao ficheiro da licença, o servidor arranca na mesma e os documentos continuam a consultar-se. */
@TesteDoServidor
class FicheiroIlegivelTest {
    @Autowired LicencaDaInstalacao licenca;

    @Test
    void ficaEmLeituraEmVezDeFalhar() {
        assertThat(licenca.consultar().situacao()).isEqualTo(Situacao.LEITURA);
        assertThat(licenca.consultar().motivo()).contains(Motivo.FICHEIRO_RECUSADO);
    }

    @TestConfiguration
    static class DiscoSemAcesso {
        @Bean
        @Primary
        Ficheiros semAcesso() {
            return new Ficheiros() {
                @Override
                public Optional<byte[]> ler(String caminho) {
                    if (caminho.equals(LicencaDaInstalacao.FICHEIRO)) throw new UncheckedIOException(new IOException("acesso negado"));
                    return Optional.empty();
                }

                @Override
                public void gravar(String caminho, byte[] conteudo) {}

                @Override
                public void apagar(String caminho) {}

                @Override
                public FileChannel temporario() {
                    throw new UnsupportedOperationException();
                }
            };
        }
    }
}
