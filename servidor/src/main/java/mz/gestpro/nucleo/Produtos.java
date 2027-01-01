package mz.gestpro.nucleo;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface Produtos {
    /** Recusa com {@code NAO_ENCONTRADO} se algum não existir. Um produto inactivo ainda pode ser faturado, como no gespro. */
    void exigir(Set<UUID> produtos);

    /** Os pedidos, com os inactivos. Recusa com {@code NAO_ENCONTRADO} se algum não existir. */
    Map<UUID, Produto> obter(Set<UUID> produtos);

    /** Como {@code obter}, para vender: com a taxa do dia de {@code data}, que até ao fim da transacção de quem chama nenhum pacote muda. */
    Map<UUID, Produto> obter(Set<UUID> produtos, Instant data);

    /** Por SKU, tal como está escrito, os que existirem, com os inactivos. */
    Map<String, Produto> porSku(Set<String> skus);

    /**
     * Como {@code obter}, mas até ao fim da transacção de quem chama ninguém os altera. Chama-se antes de trancar saldos e de decidir por
     * {@code controlaStock}; não impede outros de os trancarem também.
     */
    Map<UUID, Produto> trancar(Set<UUID> produtos);

    /** Para vender: só os activos, por parte do nome ou do SKU, ou pelo código de barras inteiro. Um código certo vem à frente, o resto por nome. */
    List<Produto> pesquisar(String texto, int limite);

    /**
     * Os que controlam stock, por nome e com os inactivos. {@code pesquisa} e {@code categoria} podem ser {@code null}.
     * Recusa com {@code NAO_ENCONTRADO} uma categoria que não exista.
     */
    List<UUID> queControlamStock(String pesquisa, UUID categoria);

    /** O mínimo de cada produto activo que controla stock e tem um, por nome. */
    Map<UUID, BigDecimal> stockMinimos();

    /**
     * @param taxaIva a que a categoria dele tem no dia pedido, ou hoje. Nula se não tiver nenhuma: não se vende
     * @param codigoBarras nulo se não tiver
     * @param contaVendas a da categoria que tem agora, ou 711
     */
    record Produto(UUID id, String sku, String codigoBarras, String nome, String unidadeMedida, BigDecimal precoVenda, BigDecimal taxaIva, boolean controlaStock,
        boolean activo, String contaVendas) {}
}
