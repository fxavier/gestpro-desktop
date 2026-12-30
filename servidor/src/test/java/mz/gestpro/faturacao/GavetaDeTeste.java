package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Gaveta;
import org.jooq.DSLContext;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Faz o que a interface promete, numa tabela só dos testes: assim o que se desfaz com a transacção desfaz-se mesmo. */
@TestComponent
@Primary
class GavetaDeTeste implements Gaveta {
    private final DSLContext bd;
    /** Avaria a meio: aceita a sessão e falha ao registar. */
    private volatile boolean avariada;

    GavetaDeTeste(DSLContext bd) {
        this.bd = bd;
        bd.execute("CREATE TABLE gaveta_de_teste (sessao uuid PRIMARY KEY, aberta boolean NOT NULL)");
        bd.execute("CREATE TABLE gaveta_de_teste_movimento (id serial, sessao uuid, tipo text, valor numeric(18,2), descricao text, documento_tipo text, documento uuid)");
    }

    /** Um método, porque o Spring entrega um intermediário e um campo mudava-se nele. */
    void avariar(boolean avariada) {
        this.avariada = avariada;
    }

    UUID abrir(String fundo) {
        var sessao = UUID.randomUUID();
        bd.execute("INSERT INTO gaveta_de_teste (sessao, aberta) VALUES (?, true)", sessao);
        bd.execute("INSERT INTO gaveta_de_teste_movimento (sessao, tipo, valor) VALUES (?, 'ABERTURA', ?)", sessao, new BigDecimal(fundo));
        return sessao;
    }

    void fechar(UUID sessao) {
        bd.execute("UPDATE gaveta_de_teste SET aberta = false WHERE sessao = ?", sessao);
    }

    List<String> movimentos(UUID sessao) {
        return bd.fetch("SELECT tipo || ' ' || valor || ' ' || descricao || ' ' || documento_tipo FROM gaveta_de_teste_movimento WHERE sessao = ? AND tipo <> 'ABERTURA' ORDER BY id", sessao).getValues(0, String.class);
    }

    BigDecimal saldo(UUID sessao) {
        return bd.fetchSingle("SELECT sum(CASE WHEN tipo IN ('ABERTURA', 'VENDA', 'RECEBIMENTO') THEN valor ELSE -valor END) FROM gaveta_de_teste_movimento WHERE sessao = ?", sessao).get(0, BigDecimal.class);
    }

    private Aberta exigir(UUID sessao, String tranca) {
        var s = bd.fetchOptional("SELECT aberta FROM gaveta_de_teste WHERE sessao = ? FOR " + tranca, sessao).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        if (!s.get(0, Boolean.class)) throw new Recusa(CodigoErro.SESSAO_CAIXA_FECHADA);
        return new Aberta(sessao, sessao, sessao);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Aberta exigirAberta(UUID sessao) {
        return exigir(sessao, "SHARE");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Aberta exigirAbertaComSaldo(UUID sessao, BigDecimal valor) {
        var a = exigir(sessao, "UPDATE");
        if (saldo(sessao).compareTo(valor) < 0) throw new Recusa(CodigoErro.SALDO_DE_CAIXA_INSUFICIENTE);
        return a;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void registar(UUID sessao, Movimento tipo, BigDecimal valor, String descricao, String documentoTipo, UUID documento, UUID autor) {
        exigir(sessao, "SHARE");
        bd.execute("INSERT INTO gaveta_de_teste_movimento (sessao, tipo, valor, descricao, documento_tipo, documento) VALUES (?, ?, ?, ?, ?, ?)", sessao, tipo.name(), valor, descricao, documentoTipo, documento);
        if (avariada) throw new IllegalStateException("A gaveta avariou");
    }
}
