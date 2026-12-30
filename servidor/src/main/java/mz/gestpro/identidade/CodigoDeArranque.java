package mz.gestpro.identidade;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import mz.gestpro.contratos.Ficheiros;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/** Prova que quem cria o primeiro administrador tem acesso à pasta de dados do servidor. */
@Component
class CodigoDeArranque implements SmartInitializingSingleton {
    static final String FICHEIRO = "arranque/codigo-administrador.txt";
    private static final Logger REGISTOS = LoggerFactory.getLogger(CodigoDeArranque.class);

    private final Ficheiros ficheiros;
    private final Contas contas;

    CodigoDeArranque(Ficheiros ficheiros, Contas contas) {
        this.ficheiros = ficheiros;
        this.contas = contas;
    }

    /** Antes de o porto abrir: quem instala espera por ele e mostra logo o código. */
    @Override
    public void afterSingletonsInstantiated() {
        if (contas.existeAlguma()) apagar();
        else if (guardado().isEmpty()) ficheiros.gravar(FICHEIRO, Codigo.gerar(4).getBytes(StandardCharsets.UTF_8));
    }

    boolean confere(String codigo) {
        var escrito = Codigo.normalizar(codigo).getBytes(StandardCharsets.UTF_8);
        return guardado().filter(g -> MessageDigest.isEqual(g.getBytes(StandardCharsets.UTF_8), escrito)).isPresent();
    }

    /** Uma falha aqui não pode esconder o Código de recuperação, que só se mostra uma vez. O arranque seguinte repete. */
    void apagar() {
        try {
            ficheiros.apagar(FICHEIRO);
        } catch (RuntimeException e) {
            REGISTOS.warn("Não foi possível apagar {}. Já não serve para nada; tenta-se outra vez no próximo arranque.", FICHEIRO, e);
        }
    }

    /** Vazio também se o conteúdo não for um código completo. */
    private Optional<String> guardado() {
        return ficheiros.ler(FICHEIRO).map(b -> Codigo.normalizar(new String(b, StandardCharsets.UTF_8))).filter(c -> c.length() == 16);
    }
}
