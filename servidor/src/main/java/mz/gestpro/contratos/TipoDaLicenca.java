package mz.gestpro.contratos;

import java.util.Optional;

/** O tipo da Licença, para o Núcleo saber se a primeira série da base é de ensaio. O licenciamento implementa-a. */
public interface TipoDaLicenca {
    enum Tipo { PRODUCAO, DEMONSTRACAO }

    /**
     * O da Licença desta Instalação, mesmo expirada; sem ela, o da que veio na cópia reposta, esteja ou não a decorrer o Período
     * provisório. Vazio se não houver nenhuma das duas que se verifique.
     */
    Optional<Tipo> tipo();
}
