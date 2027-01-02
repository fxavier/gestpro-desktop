package mz.gestpro.faturacao;

import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.FonteDeAvisos;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class AvisoDaIntegridade implements FonteDeAvisos {
    private final Verificacoes verificacoes;
    private final TransactionTemplate transaccao;

    AvisoDaIntegridade(Verificacoes verificacoes, PlatformTransactionManager gestor) {
        this.verificacoes = verificacoes;
        this.transaccao = new TransactionTemplate(gestor);
    }

    @Override
    public String nome() {
        return "FATURACAO";
    }

    @Override
    public List<Aviso> avisos() {
        var guardada = verificacoes.guardada(); // o disco, ainda sem ligação à base
        var ultima = transaccao.execute(t -> verificacoes.destaBase(guardada));
        if (ultima.resultado() == null || ultima.resultado().falhas().isEmpty()) return List.of();
        // Um documento pode falhar por mais de um motivo.
        var documentos = ultima.resultado().falhas().stream().map(Integridade.Falha::numero).distinct().count();
        // Não se sabe desde quando: só quando se deu por isso.
        return List.of(new Aviso("INTEGRIDADE_FALHADA", Gravidade.URGENTE, null, Map.of("falhas", documentos, "verificadaEm", ultima.feitaEm()), "core_tenancy:configurar"));
    }
}
