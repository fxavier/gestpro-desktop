package mz.gestpro.nucleo;

/**
 * Se esta base é de ensaio: fixa-se com a primeira série, ou com a primeira factura em papel, e nunca mais muda. A marca e o
 * prefixo estão só aqui; quem criar um papel ou um ficheiro com valores usa-os (docs/contratos/servidor.md, «Marca de ensaio»).
 */
public interface NaturezaDaBase {
    String MARCA = "SEM VALOR FISCAL: DOCUMENTO DE ENSAIO", PREFIXO = "ENS-";

    /** Só para ler: antes de se fixar, a que teria com o Registo externo e a Licença de agora. */
    boolean deEnsaio();

    /**
     * Para quem regista um documento sem passar por {@link Series}, já com a tranca da cadeia dele. Toma a tabela das séries e fixa-a, se ainda não estiver, na
     * transacção de quem chama, e recusa se a Licença for da outra natureza.
     */
    void fixar();

    /** Só para um número nosso. O de um papel é o que lá está escrito, e pode começar assim numa base normal. */
    static boolean deEnsaio(String numero) {
        return numero.startsWith(PREFIXO);
    }

    /** Em duas linhas: numa só não cabe em 32 colunas. */
    static void marcar(Talao t) {
        t.destacado(() -> {
            t.centrado("SEM VALOR FISCAL:");
            t.centrado("DOCUMENTO DE ENSAIO");
        });
    }
}
