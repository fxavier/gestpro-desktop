package mz.gestpro.nucleo;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Quando se desactivou e activou um cliente, por quem e porquê. Sai da Auditoria, que só o Núcleo lê. */
public interface MudancasDeSituacao {
    List<Situacao> doCliente(UUID cliente);

    /** @param motivo nulo se não se deu um */
    record Situacao(UUID id, boolean activo, Instant em, UUID autor, String motivo) {}
}
