package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.util.UUID;
import mz.gestpro.caixa.Caixas;
import mz.gestpro.nucleo.Gaveta;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Primary;

/** O Caixa verdadeiro, que se pode avariar a meio: grava o movimento e falha depois. */
@TestComponent
@Primary
class GavetaDeTeste implements Gaveta {
    private final Caixas caixas;
    private volatile boolean avariada;

    GavetaDeTeste(Caixas caixas) {
        this.caixas = caixas;
    }

    void avariar(boolean avariada) {
        this.avariada = avariada;
    }

    @Override
    public Aberta exigirAberta(UUID sessao, UUID posto) {
        return caixas.exigirAberta(sessao, posto);
    }

    @Override
    public Aberta exigirAbertaComSaldo(UUID sessao, UUID posto, BigDecimal valor) {
        return caixas.exigirAbertaComSaldo(sessao, posto, valor);
    }

    @Override
    public void registar(UUID sessao, Movimento tipo, BigDecimal valor, String descricao, String documentoTipo, UUID documento, UUID autor) {
        caixas.registar(sessao, tipo, valor, descricao, documentoTipo, documento, autor);
        if (avariada) throw new IllegalStateException("A gaveta avariou");
    }

    @Override
    public boolean recebeuNaVenda(UUID documento, UUID posto) {
        return caixas.recebeuNaVenda(documento, posto);
    }

    @Override
    public byte[] impulso(UUID sessao, UUID posto) {
        return caixas.impulso(sessao, posto);
    }
}
