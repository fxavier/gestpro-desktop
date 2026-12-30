package mz.gestpro.contratos;

/** Quantos armazéns contam para o limite da Licença. O Inventário implementa-a; o ponto único usa-a para dizer {@code excedida}. */
public interface ArmazensActivos {
    int contar();
}
