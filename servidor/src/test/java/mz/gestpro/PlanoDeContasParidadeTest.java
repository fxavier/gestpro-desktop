package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** O plano de contas da migração é o do gespro no commit 4362766, sem as contas repetidas. */
@TesteDoServidor
class PlanoDeContasParidadeTest {
    record Conta(String nome, int classe, String natureza, int nivel, String mae, boolean aceitaLancamento) {}

    @Autowired DSLContext bd;

    @Test
    void asContasSaoAsDoGespro() {
        var esperadas = new LinkedHashMap<String, Conta>();
        for (var c : ContratosTest.recurso("/paridade/plano-de-contas-4362766.json"))
            esperadas.putIfAbsent(c.get("codigo").asString(), new Conta(c.get("nome").asString(), c.get("classe").asInt(), c.get("natureza").asString(),
                c.get("nivel").asInt(), c.get("contaMaeCodigo").isNull() ? null : c.get("contaMaeCodigo").asString(), c.get("aceitaLancamento").asBoolean()));
        // Como no gespro, uma mãe que não existe no plano fica por preencher.
        esperadas.replaceAll((codigo, c) -> esperadas.containsKey(c.mae()) ? c : new Conta(c.nome(), c.classe(), c.natureza(), c.nivel(), null, c.aceitaLancamento()));

        Map<String, Conta> obtidas = bd.fetch("SELECT codigo, nome, classe, natureza, nivel, conta_mae, aceita_lancamento FROM conta_pgc")
            .intoMap(r -> r.get(0, String.class), r -> new Conta(r.get(1, String.class), r.get(2, int.class), r.get(3, String.class), r.get(4, int.class), r.get(5, String.class), r.get(6, boolean.class)));
        assertThat(obtidas).hasSize(504).isEqualTo(esperadas);
    }
}
