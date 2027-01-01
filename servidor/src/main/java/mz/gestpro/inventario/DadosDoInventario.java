package mz.gestpro.inventario;

import static mz.gestprobd.Tables.ARMAZEM;
import static mz.gestprobd.Tables.CONTAGEM_STOCK;
import static mz.gestprobd.Tables.CONTAGEM_STOCK_ITEM;
import static mz.gestprobd.Tables.MOVIMENTO_STOCK;
import static mz.gestprobd.Tables.SALDO_STOCK;

import java.util.List;
import mz.gestpro.contratos.DadosExportaveis;
import org.springframework.stereotype.Component;

@Component
class DadosDoInventario implements DadosExportaveis {
    @Override
    public List<Ficheiro> ficheiros() {
        return List.of(
            new Ficheiro("armazens", ARMAZEM, "Armazéns"),
            new Ficheiro("stock-saldos", SALDO_STOCK, "Stock de cada produto em cada armazém"),
            new Ficheiro("stock-movimentos", MOVIMENTO_STOCK, "Entradas e saídas de stock. A quantidade é sempre positiva: o sentido vem do tipo"),
            new Ficheiro("stock-contagens", CONTAGEM_STOCK, "Contagens de stock"),
            new Ficheiro("stock-contagens-linhas", CONTAGEM_STOCK_ITEM, "O que se contou de cada produto em cada contagem"));
    }
}
