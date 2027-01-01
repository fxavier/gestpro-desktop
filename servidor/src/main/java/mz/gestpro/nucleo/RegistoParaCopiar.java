package mz.gestpro.nucleo;

import java.util.Optional;

/** O outro lado de {@link CopiaDoRegisto}: decide o que se escreve no destino. */
public interface RegistoParaCopiar {
    /**
     * Se o destino estiver à frente do registo local, não se lhe toca: grava-se em {@code restauro} e deixa de se numerar.
     *
     * @param noDestino o que lá está, lido <b>antes</b> de chamar
     * @return o que lá gravar, ou vazio se não houver nada a mudar
     */
    Optional<byte[]> paraODestino(Optional<byte[]> noDestino);
}
