package mz.gestpro.caixa;

import static mz.gestprobd.Tables.MOVIMENTO_CAIXA;
import static mz.gestprobd.Tables.SESSAO_CAIXA;
import static mz.gestprobd.Tables.TERMINAL_POS;

import java.util.List;
import mz.gestpro.contratos.DadosExportaveis;
import org.springframework.stereotype.Component;

@Component
class DadosDoCaixa implements DadosExportaveis {
    @Override
    public List<Ficheiro> ficheiros() {
        return List.of(
            new Ficheiro("caixa-sessoes", SESSAO_CAIXA, "Sessões de caixa, com o fecho e a diferença"),
            new Ficheiro("caixa-movimentos", MOVIMENTO_CAIXA, "Entradas e saídas de dinheiro de cada sessão de caixa. O valor é sempre positivo: o sentido vem do tipo"),
            new Ficheiro("terminais-pos", TERMINAL_POS, "Terminais POS"));
    }
}
