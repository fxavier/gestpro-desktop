package mz.gestpro.contratos;

import java.util.List;

/** O que um módulo tem a avisar agora. Calcula-se sempre, nunca se grava. */
public interface FonteDeAvisos {
    /** O que vai em {@code AVISO_INDISPONIVEL} se esta falhar: {@code COPIAS}, {@code LICENCIAMENTO} e assim. */
    String nome();

    List<Aviso> avisos();
}
