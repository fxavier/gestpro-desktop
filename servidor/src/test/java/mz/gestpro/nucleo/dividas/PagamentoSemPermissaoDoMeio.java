package mz.gestpro.nucleo.dividas;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.dividas.MeiosDePagamento.Meio;
import org.springframework.boot.test.context.TestConfiguration;

/** Pela API não se chega aqui: os três papéis que pagam têm também a permissão de todos os meios. */
@TestConfiguration
public class PagamentoSemPermissaoDoMeio {
    private final Pagamentos pagamentos;

    PagamentoSemPermissaoDoMeio(Pagamentos pagamentos) {
        this.pagamentos = pagamentos;
    }

    /** Em dinheiro, por quem pode pagar mas não mexe no caixa. Devolve a recusa, ou nulo se pagou. */
    public CodigoErro pagar(UUID conta, String valor, Instant em, UUID quem, UUID posto) {
        var autor = new UtilizadorAutenticado(quem, "comprador", "Comprador", Set.of(), Set.of("compras:pagamento:registar"), posto, UtilizadorAutenticado.Origem.PALAVRA_PASSE, Optional.empty());
        try {
            pagamentos.pagar(conta, new Pagamentos.NovoPagamento(UUID.randomUUID(), new BigDecimal(valor).setScale(2), em, Meio.DINHEIRO, null, null, null, null), autor);
            return null;
        } catch (Recusa r) {
            return r.codigo();
        }
    }
}
