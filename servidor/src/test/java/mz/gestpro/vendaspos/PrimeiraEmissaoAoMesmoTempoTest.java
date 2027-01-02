package mz.gestpro.vendaspos;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * Duas transacções que querem fixar a natureza da base, cruzadas no pior sítio: a primeira já a fixou e ainda vai pedir séries e
 * diários, e a segunda está à espera dela. Um impasse seria {@code ERRO_INTERNO} numa das duas.
 */
@TestPropertySource(properties = "teste.contexto=pos-natureza")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD) // só a primeira emissão de uma base a fixa
@Timeout(120)
class PrimeiraEmissaoAoMesmoTempoTest extends CenarioDoPos {
    /** A venda a crédito numera VENDA e depois FATURA, a mesma série da factura de balcão. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aVendaEAFacturaDeBalcao(boolean aVendaPrimeiro) throws Exception {
        var venda = vendaACredito();
        var outro = cliente();
        cruzar(venda, () -> pedir("POST", "/faturas", admin, Map.of("id", UUID.randomUUID(), "cliente", outro, "dataEmissao", INICIO, "dataVencimento", INICIO, "linhas", LINHAS)), aVendaPrimeiro);
        assertThat(bd.fetch("SELECT numero FROM fatura ORDER BY numero").getValues(0, String.class)).containsExactly("FAT/2027/000001", "FAT/2027/000002");
    }

    /** O papel fixa a natureza sem numerar nenhuma série. Os recebimentos dele vão aos mesmos diários da venda. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aVendaEUmPapelComRecebimentos(boolean aVendaPrimeiro) throws Exception {
        var venda = vendaACredito();
        var banco = feito(201, pedir("POST", "/contas-bancarias", admin, Map.of("nome", "Banco " + unico(), "tipo", "BANCO", "conta", "121"))).texto("id");
        var b = balcao("GESTOR", "1000"); // outro caixa: no mesmo esperavam um pelo outro antes de chegarem aqui
        porFixar();
        var papel = Map.of("id", UUID.randomUUID(), "numero", "P/" + unico(), "cliente", cliente(), "dataEmissao", "2027-01-10", "dataVencimento", "2027-01-10", "total", "116", "linhas", LINHAS,
            "recebimentos", List.of(recebimento("48", "TRANSFERENCIA", "contaBancaria", banco), recebimento("68", "DINHEIRO", "sessaoCaixa", b.caixa())));
        cruzar(venda, () -> pedir("POST", "/faturas/contingencia", b.quem(), papel), aVendaPrimeiro);
        assertThat(valor(int.class, "SELECT count(*) FROM fatura")).isEqualTo(2);
        assertThat(valor(int.class, "SELECT count(*) FROM recebimento")).isEqualTo(2);
    }

    private static final List<Map<String, String>> LINHAS = List.of(Map.of("descricao", "Areia", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16"));

    private static Map<String, Object> recebimento(String valor, String meio, String onde, String qual) {
        return Map.of("id", UUID.randomUUID(), "valor", valor, "meio", meio, onde, qual, "recebidoEm", INICIO);
    }

    private Supplier<R> vendaACredito() {
        var b = balcao();
        var venda = com(venda(b, List.of(linha(comStock("5"), "1")), por("CREDITO", "116")), "cliente", cliente());
        porFixar();
        return () -> vender(b, venda);
    }

    /** Abrir o caixa numera uma série, e por isso já a fixou: uma venda verdadeira só a encontra por fixar se a linha se tirar. */
    private void porFixar() {
        bd.transaction(t -> {
            t.dsl().execute("SET LOCAL session_replication_role = replica"); // só aceita acréscimos
            t.dsl().execute("DELETE FROM natureza");
        });
    }

    private void cruzar(Supplier<R> venda, Supplier<R> outra, boolean aVendaPrimeiro) throws Exception {
        assertThat(valor(int.class, "SELECT count(*) FROM serie_documento WHERE tipo <> 'SESSAO_CAIXA'")).isZero();
        var c = aMeio(aVendaPrimeiro ? venda : outra, "natureza", aVendaPrimeiro ? outra : venda);
        feito(201, c.primeiro());
        feito(201, c.segundo());
        assertThat(c.esperou()).as("cruzaram-se").isTrue();
        assertThat(valor(int.class, "SELECT count(*) FROM natureza")).isEqualTo(1);
    }
}
