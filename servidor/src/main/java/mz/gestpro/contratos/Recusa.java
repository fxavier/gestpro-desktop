package mz.gestpro.contratos;

/**
 * Uma regra recusou a operação. Desfaz a transacção do ponto único e chega ao cliente com o seu código.
 * As operações com transacção própria (docs/contratos/servidor.md) decidem o que gravar apesar dela.
 */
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
