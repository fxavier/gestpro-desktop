package mz.gestpro.compras;

enum Quorum {
    QUALQUER_UM, TODOS, MAIORIA;

    /** Quantos têm de aprovar. A maioria é metade arredondada para cima, como no gespro: de dois basta um. */
    int de(int aprovadores) {
        return switch (this) {
            case QUALQUER_UM -> 1;
            case TODOS -> aprovadores;
            case MAIORIA -> (aprovadores + 1) / 2;
        };
    }
}
