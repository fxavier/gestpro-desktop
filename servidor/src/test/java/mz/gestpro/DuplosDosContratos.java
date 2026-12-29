package mz.gestpro;

import java.util.Base64;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Modulo;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Fallback;
import tools.jackson.databind.json.JsonMapper;

/** Cada duplo cede o lugar assim que existir um bean verdadeiro do mesmo tipo. */
@TestConfiguration
public class DuplosDosContratos {
    @Bean
    @Fallback
    Ficheiros ficheirosEmMemoria() {
        Map<String, byte[]> conteudos = new ConcurrentHashMap<>();
        return new Ficheiros() {
            @Override
            public Optional<byte[]> ler(String caminho) {
                return Optional.ofNullable(conteudos.get(caminho)).map(byte[]::clone);
            }

            @Override
            public void gravar(String caminho, byte[] conteudo) {
                conteudos.put(caminho, conteudo.clone());
            }

            @Override
            public void apagar(String caminho) {
                conteudos.remove(caminho);
            }
        };
    }

    /** A Instalação dos vectores do contrato da licença. */
    @Bean
    @Fallback
    IdentidadeDaInstalacao instalacaoDosVectores() {
        var instalacao = JsonMapper.shared().readTree(java.nio.file.Path.of("../docs/contratos/vectores/licenca-v1.json")).get("instalacao");
        var id = instalacao.get("id").asString();
        var chave = Base64.getDecoder().decode(instalacao.get("chavePublica").asString());
        return new IdentidadeDaInstalacao() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public byte[] chavePublica() {
                return chave.clone();
            }
        };
    }

    @Bean
    @Fallback
    DireitoAosModulos direitoATudo() {
        var todos = EnumSet.complementOf(EnumSet.of(Modulo.NUCLEO));
        return () -> new DireitoAosModulos.Direito(DireitoAosModulos.Situacao.VALIDA, todos, OptionalInt.empty());
    }
}
