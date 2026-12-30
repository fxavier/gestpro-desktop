package mz.gestpro.contratos;

import java.util.Map;
import java.util.UUID;

/** Regista quem mudou o quê, na transacção da mudança. Os documentos fiscais já dizem quem os emitiu: não se repetem aqui. */
public interface Auditoria {
    /**
     * @param entidade nome da tabela
     * @param antes    só os campos que mudaram, ou vazio ao criar. Nunca palavras-passe, PIN ou códigos
     * @param depois   os mesmos campos, com o valor novo
     */
    void registar(String entidade, String id, String operacao, Map<String, ?> antes, Map<String, ?> depois, UUID autor);
}
