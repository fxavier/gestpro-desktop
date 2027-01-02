package mz.gestpro.contratos;

import java.time.Instant;
import java.util.Map;

/**
 * O que precisa de atenção agora. Os códigos e as chaves de {@code dados} estão em docs/contratos/avisos.md.
 *
 * @param desde     nulo quando não se sabe
 * @param dados     só números, datas e códigos. Nunca nomes, NUIT nem caminhos
 * @param permissao a de quem o pode ver, e nula se é para todos. Não sai na resposta
 */
public record Aviso(String codigo, Gravidade gravidade, Instant desde, Map<String, Object> dados, String permissao) {
    public enum Gravidade { AVISO, FORTE, URGENTE }
}
