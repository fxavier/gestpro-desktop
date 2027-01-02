package mz.gestpro.licenciamento;

import static mz.gestprobd.Tables.DESBLOQUEIO_APLICADO;
import static mz.gestprobd.Tables.LICENCA_REVISAO;
import static mz.gestprobd.Tables.MODULO_DESLIGADO;
import static mz.gestprobd.Tables.PERIODO_PROVISORIO;
import static mz.gestprobd.Tables.RELOGIO;
import static mz.gestprobd.Tables.RENOVACAO;

import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.DadosExportaveis;
import org.jooq.Table;
import org.springframework.stereotype.Component;

/** Nada do que está aqui são dados do cliente, e quem mudou o quê já vai na auditoria. */
@Component
class DadosDoLicenciamento implements DadosExportaveis {
    @Override
    public List<Ficheiro> ficheiros() {
        return List.of();
    }

    @Override
    public Map<Table<?>, String> deFora() {
        return Map.of(
            LICENCA_REVISAO, "que Revisões da Licença já se aplicaram",
            PERIODO_PROVISORIO, "que períodos provisórios já se usaram",
            DESBLOQUEIO_APLICADO, "que ficheiros de desbloqueio já se usaram",
            MODULO_DESLIGADO, "que módulos estão desligados. Quem os desligou está na auditoria",
            RENOVACAO, "se a renovação pela internet está ligada, e a última tentativa. Quem a ligou ou desligou está na auditoria",
            RELOGIO, "o último instante que o Servidor viu");
    }
}
