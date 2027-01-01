package mz.gestpro.vendaspos;

import static mz.gestprobd.Tables.SESSAO_POS;
import static mz.gestprobd.Tables.TERMINAL_ARMAZEM;
import static mz.gestprobd.Tables.VENDA;
import static mz.gestprobd.Tables.VENDA_DEVOLUCAO;
import static mz.gestprobd.Tables.VENDA_LINHA;
import static mz.gestprobd.Tables.VENDA_PAGAMENTO;

import java.util.List;
import mz.gestpro.contratos.DadosExportaveis;
import org.springframework.stereotype.Component;

@Component
class DadosDoPos implements DadosExportaveis {
    @Override
    public List<Ficheiro> ficheiros() {
        return List.of(
            new Ficheiro("vendas", VENDA, "Vendas do POS. O documento fiscal de cada uma está nas facturas"),
            new Ficheiro("vendas-linhas", VENDA_LINHA, "Produtos de cada venda do POS. Os preços e o IVA estão nas linhas da factura"),
            new Ficheiro("vendas-pagamentos", VENDA_PAGAMENTO, "Como se pagou cada venda do POS. O valor não inclui o troco"),
            new Ficheiro("pos-devolucoes", VENDA_DEVOLUCAO, "Devoluções e anulações de vendas do POS. O que voltou está nas linhas da nota de crédito"),
            new Ficheiro("pos-sessoes", SESSAO_POS, "Sessões de cada operador no POS"),
            new Ficheiro("pos-terminais-armazens", TERMINAL_ARMAZEM, "De que armazém vende cada Terminal POS"));
    }
}
