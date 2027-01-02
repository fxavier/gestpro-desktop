package mz.gestpro.compras;

import static mz.gestprobd.Tables.APROVACAO_APROVADOR;
import static mz.gestprobd.Tables.APROVACAO_DECISAO;
import static mz.gestprobd.Tables.APROVACAO_NIVEL;
import static mz.gestprobd.Tables.CIRCUITO_APROVACAO;
import static mz.gestprobd.Tables.CIRCUITO_APROVADOR;
import static mz.gestprobd.Tables.CIRCUITO_NIVEL;
import static mz.gestprobd.Tables.COTACAO_COMPRA;
import static mz.gestprobd.Tables.COTACAO_COMPRA_FORNECEDOR;
import static mz.gestprobd.Tables.COTACAO_COMPRA_LINHA;
import static mz.gestprobd.Tables.COTACAO_COMPRA_RESPOSTA;
import static mz.gestprobd.Tables.PEDIDO_COMPRA;
import static mz.gestprobd.Tables.PEDIDO_COMPRA_LINHA;
import static mz.gestprobd.Tables.RECEPCAO_COMPRA;
import static mz.gestprobd.Tables.RECEPCAO_COMPRA_LINHA;
import static mz.gestprobd.Tables.REQUISICAO_COMPRA;
import static mz.gestprobd.Tables.REQUISICAO_COMPRA_LINHA;

import java.util.List;
import mz.gestpro.contratos.DadosExportaveis;
import org.springframework.stereotype.Component;

@Component
class DadosDasCompras implements DadosExportaveis {
    @Override
    public List<Ficheiro> ficheiros() {
        return List.of(
            new Ficheiro("compras-circuitos", CIRCUITO_APROVACAO, "Circuitos de aprovação"),
            new Ficheiro("compras-circuitos-niveis", CIRCUITO_NIVEL, "Níveis de cada circuito e os valores de cada um"),
            new Ficheiro("compras-circuitos-aprovadores", CIRCUITO_APROVADOR, "Quem aprova em cada nível"),
            new Ficheiro("compras-requisicoes", REQUISICAO_COMPRA, "Requisições de compra"),
            new Ficheiro("compras-requisicoes-linhas", REQUISICAO_COMPRA_LINHA, "O que se pediu em cada requisição"),
            new Ficheiro("compras-cotacoes", COTACAO_COMPRA, "Pedidos de cotação"),
            new Ficheiro("compras-cotacoes-linhas", COTACAO_COMPRA_LINHA, "O que se pediu em cada cotação"),
            new Ficheiro("compras-cotacoes-fornecedores", COTACAO_COMPRA_FORNECEDOR, "Fornecedores convidados para cada cotação e o que responderam"),
            new Ficheiro("compras-cotacoes-respostas", COTACAO_COMPRA_RESPOSTA, "Preço de cada fornecedor para cada linha"),
            new Ficheiro("compras-pedidos", PEDIDO_COMPRA, "Pedidos de compra"),
            new Ficheiro("compras-pedidos-linhas", PEDIDO_COMPRA_LINHA, "O que se encomendou em cada pedido"),
            new Ficheiro("compras-aprovacoes-niveis", APROVACAO_NIVEL, "Níveis que cada requisição ou pedido teve de passar"),
            new Ficheiro("compras-aprovacoes-aprovadores", APROVACAO_APROVADOR, "Quem podia decidir em cada um desses níveis"),
            new Ficheiro("compras-aprovacoes-decisoes", APROVACAO_DECISAO, "O que cada um decidiu"),
            new Ficheiro("compras-recepcoes", RECEPCAO_COMPRA, "Recepções de mercadoria"),
            new Ficheiro("compras-recepcoes-linhas", RECEPCAO_COMPRA_LINHA, "O que se recebeu, aceitou e rejeitou em cada recepção"));
    }
}
