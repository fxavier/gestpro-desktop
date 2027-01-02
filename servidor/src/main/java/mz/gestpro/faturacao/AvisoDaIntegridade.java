package mz.gestpro.faturacao;

import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.Aviso.Gravidade;
import mz.gestpro.contratos.FonteDeAvisos;
import org.springframework.stereotype.Component;

@Component
class AvisoDaIntegridade implements FonteDeAvisos {
    private final Verificacoes verificacoes;

    AvisoDaIntegridade(Verificacoes verificacoes) {
        this.verificacoes = verificacoes;
    }

    @Override
    public String nome() {
        return "FATURACAO";
    }

    @Override
    public List<Aviso> avisos() {
        var ultima = verificacoes.ultima();
        if (ultima.resultado() == null || ultima.resultado().falhas().isEmpty()) return List.of();
        // Um documento pode falhar por mais de um motivo.
        var documentos = ultima.resultado().falhas().stream().map(Integridade.Falha::numero).distinct().count();
        // Não se sabe desde quando: só quando se deu por isso.
        return List.of(new Aviso("INTEGRIDADE_FALHADA", Gravidade.URGENTE, null, Map.of("falhas", documentos, "verificadaEm", ultima.feitaEm()), "core_tenancy:configurar"));
    }
}
