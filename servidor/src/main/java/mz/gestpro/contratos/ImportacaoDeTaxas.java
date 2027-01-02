package mz.gestpro.contratos;

import java.util.UUID;

/** Por onde a renovação da Licença entrega as taxas que vieram com ela. O Núcleo implementa-a, com as verificações da importação à mão. */
public interface ImportacaoDeTaxas {
    /**
     * Numa transacção própria, com a auditoria. Recusa com os códigos de docs/contratos/taxas-v1.md.
     *
     * @param autor nulo só na renovação automática: foi o próprio Servidor
     * @return se entrou um pacote mais novo. Falso se era o que já cá estava
     */
    boolean importar(String ficheiro, UUID autor);
}
