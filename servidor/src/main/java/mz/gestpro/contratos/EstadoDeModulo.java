package mz.gestpro.contratos;

/** Para quem é chamado por outro módulo, e não pela API: o ponto único só viu o estado do módulo do endpoint. */
public interface EstadoDeModulo {
    /** Recusa com {@code MODULO_EM_LEITURA}, {@code MODULO_DESLIGADO} ou {@code MODULO_INDISPONIVEL}, como o ponto único a uma escrita. */
    void exigirActivo(Modulo modulo);
}
