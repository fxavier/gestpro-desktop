package mz.gestpro.contratos;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Regista quem mudou o quê, na transacção da mudança. Os documentos fiscais já dizem quem os emitiu: não se repetem aqui. */
public interface Auditoria {
    /**
     * @param entidade nome da tabela
     * @param antes    só os campos que mudaram, ou vazio ao criar. Nunca palavras-passe, PIN ou códigos
     * @param depois   os mesmos campos, com o valor novo
     * @param autor    nulo só quando foi o próprio Servidor, a importar a Licença ou as taxas na renovação automática: a base recusa-o no resto
     */
    void registar(String entidade, String id, String operacao, Map<String, ?> antes, Map<String, ?> depois, UUID autor);

    /** O mesmo para muitas de uma vez: uma importação traz milhares de fichas. */
    void registar(List<Mudanca> mudancas, UUID autor);

    record Mudanca(String entidade, String id, String operacao, Map<String, ?> antes, Map<String, ?> depois) {}
}
