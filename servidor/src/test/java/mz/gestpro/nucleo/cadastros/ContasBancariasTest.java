package mz.gestpro.nucleo.cadastros;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.nucleo.ContasBancarias.Tipo;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@TesteDoServidor
class ContasBancariasTest {
    private static final UUID AUTOR = UUID.randomUUID();
    @Autowired ContasBancariasNaBase contas;
    @Autowired DSLContext bd;

    @Test
    void soServeActivaEDoTipoCertoEFicaNaAuditoria() {
        var id = contas.criar("Conta A", Tipo.BANCO, "121", AUTOR);
        assertThat(contas.exigir(id, Tipo.BANCO)).isEqualTo("121");
        assertThatThrownBy(() -> contas.exigir(id, Tipo.CARTEIRA_MOVEL)).hasMessage(CONTA_BANCARIA_INVALIDA.name());
        assertThatThrownBy(() -> contas.exigir(UUID.randomUUID(), Tipo.BANCO)).hasMessage(CONTA_BANCARIA_INVALIDA.name());
        contas.activar(id, false, AUTOR);
        contas.activar(id, false, AUTOR);
        assertThatThrownBy(() -> contas.exigir(id, Tipo.BANCO)).hasMessage(CONTA_BANCARIA_INVALIDA.name());
        contas.activar(id, true, AUTOR);
        assertThat(contas.exigir(id, Tipo.BANCO)).isEqualTo("121");
        assertThat(bd.fetch("SELECT operacao FROM registo_auditoria WHERE entidade_id = '" + id + "' ORDER BY operacao").getValues(0, String.class)).containsExactly("ACTIVAR", "CRIAR", "DESACTIVAR");
        assertThatThrownBy(() -> contas.activar(UUID.randomUUID(), true, AUTOR)).hasMessage(NAO_ENCONTRADO.name());
    }

    @Test
    void aContaDoPlanoTemDeSerDeDepositosEONomeNaoSeRepete() {
        for (var conta : new String[] {"12", "111", "129999"}) assertThatThrownBy(() -> contas.criar("Conta " + conta, Tipo.BANCO, conta, AUTOR)).as(conta).hasMessage(CONTA_BANCARIA_INVALIDA.name());
        contas.criar("Conta B", Tipo.BANCO, "121", AUTOR);
        assertThatThrownBy(() -> contas.criar("Conta B", Tipo.CARTEIRA_MOVEL, "122", AUTOR)).hasMessage(CONTA_BANCARIA_EM_USO.name());
    }
}
