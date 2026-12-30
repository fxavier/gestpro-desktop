package mz.gestpro.contratos;

import java.util.Map;

/**
 * Uma regra recusou a operação. Desfaz a transacção do ponto único e chega ao cliente com o seu código.
 * As operações com transacção própria (docs/contratos/servidor.md) decidem o que gravar apesar dela.
 */
public class Recusa extends RuntimeException {
    private final CodigoErro codigo;
    private final Map<String, String> detalhes;

    public Recusa(CodigoErro codigo) {
        this(codigo, Map.of());
    }

    /** Os detalhes chegam ao cliente: nada que ele não possa ver. */
    public Recusa(CodigoErro codigo, Map<String, String> detalhes) {
        super(codigo.name());
        this.codigo = codigo;
        this.detalhes = Map.copyOf(detalhes);
    }

    public Map<String, String> detalhes() {
        return detalhes;
    }

    public CodigoErro codigo() {
        return codigo;
    }
}
