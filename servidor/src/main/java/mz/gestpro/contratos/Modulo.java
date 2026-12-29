package mz.gestpro.contratos;

import java.util.List;

/**
 * Catálogo dos 15 módulos, igual ao do gespro-frontend no commit 4362766.
 * Uma constante só pode referir as anteriores: não há ciclos e a ordem é topológica.
 */
public enum Modulo {
    NUCLEO("Núcleo", List.of(), "core_tenancy", "admin", "assinatura", "clientes", "fornecedores", "produtos", "financas", "compras:conta-pagar", "compras:pagamento"),
    FATURACAO("Faturação", List.of(NUCLEO), "faturacao"),
    INVENTARIO("Inventário", List.of(NUCLEO), "inventario"),
    ATIVOS("Activos", List.of(INVENTARIO), "ativos"),
    CAIXA("Caixa", List.of(NUCLEO), "caixa"),
    VENDAS_POS("Vendas e POS", List.of(CAIXA, FATURACAO, INVENTARIO), "vendas", "pos", "comissoes"),
    COMPRAS("Compras", List.of(INVENTARIO), "compras"),
    SERVICOS("Serviços", List.of(NUCLEO), "servicos"),
    TESOURARIA("Tesouraria", List.of(NUCLEO), "financas:tesouraria", "financas:conciliar", "financas:banca:reconciliacao"),
    RH("Recursos Humanos", List.of(NUCLEO), "rh"),
    PROJETOS("Projectos", List.of(NUCLEO), "projetos"),
    PRODUCAO("Produção", List.of(INVENTARIO), "producao"),
    TRANSPORTE("Transporte", List.of(NUCLEO), "transporte"),
    TICKETS("Tickets", List.of(NUCLEO), "tickets"),
    ANALYTICS("Analytics", List.of(NUCLEO), "analytics");

    private final String nome;
    private final List<Modulo> dependeDe;
    private final List<String> prefixosPermissao;

    Modulo(String nome, List<Modulo> dependeDe, String... prefixosPermissao) {
        this.nome = nome;
        this.dependeDe = dependeDe;
        this.prefixosPermissao = List.of(prefixosPermissao);
    }

    public String nome() {
        return nome;
    }

    public List<Modulo> dependeDe() {
        return dependeDe;
    }

    /** Segmentos iniciais das permissões deste módulo. Decide sempre o prefixo mais comprido. */
    public List<String> prefixosPermissao() {
        return prefixosPermissao;
    }
}
