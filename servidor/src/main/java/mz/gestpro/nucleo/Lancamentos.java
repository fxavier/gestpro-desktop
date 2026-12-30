package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface Lancamentos {
    /** O tipo de documento dos que {@link #estornar} grava; o documento é o lançamento que desfazem. */
    String ESTORNO = "Lancamento";

    /**
     * Grava um lançamento automático na transacção de quem chama e devolve o seu id. Tranca o diário para numerar:
     * chama-se depois de {@link Series#numerar}, nunca antes. Partidas desequilibradas ou contas que não aceitam
     * lançamentos são defeitos de quem chama e dão {@link IllegalArgumentException}, que desfaz tudo.
     */
    UUID registar(Lancamento lancamento);

    /**
     * Desfaz um lançamento com outro, das mesmas contas e com os lados trocados. Cada um só se desfaz uma vez: quem chama
     * verifica-o antes, com o documento trancado.
     */
    UUID estornar(UUID lancamento, Instant data, UUID autor);

    /** Se a conta existe no plano e aceita lançamentos. */
    boolean aceita(String conta);

    /** Todos os que vieram de documentos deste tipo, para quem os emitiu os conferir. */
    List<DeDocumento> deDocumentos(String documentoTipo);

    /** @param total o do lançamento, ou {@code null} se as partidas não baterem com ele */
    record DeDocumento(UUID lancamento, UUID documento, String historico, BigDecimal total) {}

    /** Os valores vêm já a 2 casas. O período é o mês de Maputo de {@code data}. */
    record Lancamento(String diario, Instant data, String origem, String documentoTipo, UUID documentoId, String historico,
        UUID autor, List<Partida> partidas) {}

    record Partida(String conta, Lado lado, BigDecimal valor, String historico) {}

    enum Lado { DEBITO, CREDITO }
}
