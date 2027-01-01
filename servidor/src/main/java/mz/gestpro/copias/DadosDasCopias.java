package mz.gestpro.copias;

import static mz.gestprobd.Tables.CHAVE_DAS_COPIAS;
import static mz.gestprobd.Tables.COPIA;
import static mz.gestprobd.Tables.COPIA_CONFIG;

import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.DadosExportaveis;
import org.jooq.Table;
import org.springframework.stereotype.Component;

@Component
class DadosDasCopias implements DadosExportaveis {
    @Override
    public List<Ficheiro> ficheiros() {
        return List.of();
    }

    @Override
    public Map<Table<?>, String> deFora() {
        return Map.of(
            CHAVE_DAS_COPIAS, "as chaves das cópias de segurança",
            COPIA_CONFIG, "a escolha sobre quem abre as cópias. Quem a fez está na auditoria",
            COPIA, "quando correu cada cópia de segurança, e se correu bem");
    }
}
