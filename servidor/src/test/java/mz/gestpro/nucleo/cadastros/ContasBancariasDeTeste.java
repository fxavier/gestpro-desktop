package mz.gestpro.nucleo.cadastros;

import java.util.UUID;
import mz.gestpro.nucleo.ContasBancarias.Tipo;
import org.springframework.boot.test.context.TestComponent;

/** Cria contas pelo serviço, para os testes dos outros módulos: os endpoints delas ainda não existem. */
@TestComponent
public class ContasBancariasDeTeste {
    private final ContasBancariasNaBase contas;

    ContasBancariasDeTeste(ContasBancariasNaBase contas) {
        this.contas = contas;
    }

    public UUID criar(String nome, Tipo tipo, String conta) {
        return contas.criar(nome, tipo, conta, UUID.randomUUID());
    }

    public void activar(UUID conta, boolean activa) {
        contas.activar(conta, activa, UUID.randomUUID());
    }
}
