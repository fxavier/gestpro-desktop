package mz.gestpro.caixa;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class SessoesDeCaixa implements Caixas {
    enum Estado { ABERTA, FECHADA, CANCELADA }

    public Optional<Aberta> abertaNoTerminal(UUID terminal) { throw new UnsupportedOperationException(); }
    public Aberta exigirAberta(UUID sessao) { throw new UnsupportedOperationException(); }
    public Aberta exigirAbertaComSaldo(UUID sessao, BigDecimal valor) { throw new UnsupportedOperationException(); }
    public void registar(UUID sessao, Movimento tipo, BigDecimal valor, String descricao, String documentoTipo, UUID documento, UUID autor) { throw new UnsupportedOperationException(); }
}
