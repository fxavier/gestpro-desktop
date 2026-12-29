package mz.gestpro.contratos;

/** Uma regra recusou a operação. Desfaz a transacção e chega ao cliente com o seu código. */
public class Recusa extends RuntimeException {
    private final CodigoErro codigo;

    public Recusa(CodigoErro codigo) {
        super(codigo.name());
        this.codigo = codigo;
    }

    public CodigoErro codigo() {
        return codigo;
    }
}
