package mz.gestpro.nucleo.cadastros;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.Auditoria.Mudanca;
import org.jooq.Field;
import org.jooq.UpdatableRecord;
import org.springframework.stereotype.Component;

/** Leva à auditoria o que mudou numa ficha, com os nomes das colunas. Chama-se antes de gravar, enquanto o registo ainda sabe o que tinha. */
@Component
class Historico {
    private final Auditoria auditoria;

    Historico(Auditoria auditoria) {
        this.auditoria = auditoria;
    }

    void criar(UpdatableRecord<?> ficha, UUID autor) {
        criar(List.of(ficha), autor);
    }

    void criar(List<? extends UpdatableRecord<?>> fichas, UUID autor) {
        auditoria.registar(fichas.stream().map(Historico::criada).toList(), autor);
    }

    private static Mudanca criada(UpdatableRecord<?> ficha) {
        var depois = new LinkedHashMap<String, Object>();
        for (var campo : ficha.fields())
            if (ficha.get(campo) != null && !campo.getName().equals("id") && !campo.getName().equals("criado_em")) depois.put(campo.getName(), valor(campo, ficha.get(campo)));
        return new Mudanca(ficha.getTable().getName(), ficha.get("id").toString(), "CRIAR", Map.of(), depois);
    }

    void alterar(UpdatableRecord<?> ficha, UUID autor) {
        mudar(ficha, "ALTERAR", null, autor);
    }

    void activar(UpdatableRecord<?> ficha, boolean activo, UUID autor) {
        activar(ficha, activo, null, autor);
    }

    void activar(UpdatableRecord<?> ficha, boolean activo, String motivo, UUID autor) {
        mudar(ficha, activo ? "ACTIVAR" : "DESACTIVAR", motivo, autor);
    }

    /** O que ficou igual não se regista. */
    private void mudar(UpdatableRecord<?> ficha, String operacao, String motivo, UUID autor) {
        var antes = new LinkedHashMap<String, Object>();
        var depois = new LinkedHashMap<String, Object>();
        for (var campo : ficha.fields()) {
            var era = valor(campo, ficha.original(campo));
            var fica = valor(campo, ficha.get(campo));
            if (Objects.equals(era, fica)) continue;
            antes.put(campo.getName(), era);
            depois.put(campo.getName(), fica);
        }
        if (depois.isEmpty()) return;
        if (motivo != null) depois.put("motivo", motivo);
        auditoria.registar(ficha.getTable().getName(), ficha.get("id").toString(), operacao, antes, depois, autor);
    }

    /** Dinheiro e quantidades em texto, com as casas da coluna: 450 e 450.00 são o mesmo. */
    private static Object valor(Field<?> campo, Object valor) {
        return valor instanceof BigDecimal numero ? numero.setScale(campo.getDataType().scale()).toPlainString() : valor;
    }
}
