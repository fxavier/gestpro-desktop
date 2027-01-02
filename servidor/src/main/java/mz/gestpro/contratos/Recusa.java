package mz.gestpro.contratos;

import java.util.List;
import java.util.Map;

/**
 * Uma regra recusou a operação. Desfaz a transacção do ponto único e chega ao cliente com o seu código.
 * As operações com transacção própria (docs/contratos/servidor.md) decidem o que gravar apesar dela.
 */
public class Recusa extends RuntimeException {
    private final CodigoErro codigo;
    private final Map<String, String> detalhes;
    private final List<Impedimento> impedimentos;

    public Recusa(CodigoErro codigo) {
        this(codigo, Map.of());
    }

    /** Os detalhes chegam ao cliente: nada que ele não possa ver. */
    public Recusa(CodigoErro codigo, Map<String, String> detalhes) {
        this(codigo, detalhes, List.of());
    }

    /** PERIODO_COM_IMPEDIMENTOS, com todos de uma vez. */
    public Recusa(List<Impedimento> impedimentos) {
        this(CodigoErro.PERIODO_COM_IMPEDIMENTOS, Map.of(), impedimentos);
    }

    private Recusa(CodigoErro codigo, Map<String, String> detalhes, List<Impedimento> impedimentos) {
        super(codigo.name());
        this.codigo = codigo;
        this.detalhes = Map.copyOf(detalhes);
        this.impedimentos = List.copyOf(impedimentos);
    }

    public List<Impedimento> impedimentos() {
        return impedimentos;
    }

    public Map<String, String> detalhes() {
        return detalhes;
    }

    public CodigoErro codigo() {
        return codigo;
    }
}
