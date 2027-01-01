package mz.gestpro.faturacao;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.ContasBancarias.Tipo;
import mz.gestpro.nucleo.cadastros.ContasBancariasDeTeste;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Com um caixa aberto, um banco e uma carteira móvel. */
@Import({GavetaDeTeste.class, ContasBancariasDeTeste.class})
@TestPropertySource(properties = "teste.contexto=com-dinheiro")
abstract class CenarioComDinheiro extends CenarioDeFaturacao {
    @Autowired GavetaDeTeste gaveta;
    @Autowired ContasBancariasDeTeste contas;
    @Autowired TransactionTemplate transaccao;
    UUID caixa, banco, carteira, autor;

    @BeforeEach
    void ondeEntraODinheiro() {
        gaveta.avariar(false);
        caixa = abrirCaixa("1000.00");
        banco = contas.criar("Banco " + unico(), Tipo.BANCO, "121");
        carteira = contas.criar("Carteira " + unico(), Tipo.CARTEIRA_MOVEL, "122");
        autor = bd.fetchSingle("SELECT id FROM utilizador WHERE nome_utilizador = 'admin'").get(0, UUID.class);
    }

    /** O que se fez no teste deixa tudo a bater certo: documentos, lançamentos e séries. */
    @AfterEach
    void tudoIntacto() {
        assertThat(pedir("GET", "/faturas/integridade", admin, null).corpo().get("falhas")).isEmpty();
    }

    UUID abrirCaixa(String fundo) {
        var terminal = pedir("POST", "/terminais-pos", admin, Map.of("codigo", "T" + unico(), "nome", "Balcão")).texto("id");
        assertThat(pedir("PUT", "/terminais-pos/" + terminal + "/posto", admin, Map.of("posto", postoDe(admin))).estado()).isEqualTo(204);
        var r = pedir("POST", "/caixa/sessoes", admin, Map.of("id", UUID.randomUUID(), "terminal", terminal, "fundoInicial", fundo));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return UUID.fromString(r.texto("id"));
    }

    /** O último a abrir ficou com o Posto; isto devolve-o a este. */
    void voltarAoCaixa(UUID sessao) {
        var terminal = bd.fetchSingle("SELECT terminal FROM sessao_caixa WHERE id = '" + sessao + "'").get(0, UUID.class);
        assertThat(pedir("PUT", "/terminais-pos/" + terminal + "/posto", admin, Map.of("posto", postoDe(admin))).estado()).isEqualTo(204);
    }

    void fecharCaixa(UUID sessao) {
        assertThat(pedir("POST", "/caixa/sessoes/" + sessao + "/fecho", admin, Map.of("contado", "0")).estado()).isEqualTo(200);
    }

    /** Sem a abertura nem o fecho. */
    List<String> movimentosDeCaixa(UUID sessao) {
        return bd.fetch("SELECT tipo || ' ' || valor || ' ' || descricao || ' ' || documento_tipo FROM movimento_caixa WHERE documento_id IS NOT NULL AND sessao = '" + sessao + "' ORDER BY criado_em, tipo DESC")
            .getValues(0, String.class);
    }

    BigDecimal saldoDeCaixa(UUID sessao) {
        return d(pedir("GET", "/caixa/sessoes/" + sessao, admin, null).texto("esperado"));
    }

    <T> T emTransaccao(Supplier<T> accao) {
        return transaccao.execute(t -> accao.get());
    }

    /** No Posto do administrador, que é o dos caixas daqui. */
    UtilizadorAutenticado quem(UUID id, String... permissoes) {
        return new UtilizadorAutenticado(id, "x", "X", Set.of(), Set.of(permissoes), UUID.fromString(postoDe(admin)), UtilizadorAutenticado.Origem.PALAVRA_PASSE, Optional.empty());
    }

    static BigDecimal d(String valor) {
        return new BigDecimal(valor);
    }

    /** Uma linha de 100,00 mais 16,00 de IVA. */
    String faturaDe116() {
        return emitida(fatura("linhas", List.of(linha("quantidade", "1", "precoUnitario", "100")))).texto("id");
    }

    String emAberto(Object fatura) {
        return pedir("GET", "/faturas/" + fatura, admin, null).texto("emAberto");
    }

    /** Cabeçalho e partidas, com os históricos: «VD VENDA Fatura | FT… | 411 DEBITO 1.00 …». */
    List<String> lancamento(String id) {
        var l = pedir("GET", "/contabilidade/lancamentos/" + id, admin, null).corpo();
        var tudo = new ArrayList<String>();
        tudo.add(bd.fetchSingle("SELECT diario || ' ' || origem || ' ' || documento_tipo || ' ' || historico FROM lancamento WHERE id = '" + id + "'").get(0, String.class));
        BigDecimal debito = BigDecimal.ZERO, credito = BigDecimal.ZERO;
        for (var p : l.get("partidas")) {
            tudo.add(p.get("conta").asString() + " " + p.get("lado").asString() + " " + p.get("valor").asString());
            var valor = d(p.get("valor").asString());
            if (p.get("lado").asString().equals("DEBITO")) debito = debito.add(valor);
            else credito = credito.add(valor);
        }
        assertThat(debito).as("equilibrado").isEqualByComparingTo(credito);
        return tudo;
    }

    /** Dos lançamentos de um documento, do mais antigo para o mais recente. */
    List<String> lancamentosDe(Object documento) {
        return bd.fetch("SELECT id FROM lancamento WHERE documento_id = '" + documento + "' ORDER BY criado_em, diario DESC").getValues(0, String.class);
    }

    Map<String, Object> recebimento(String valor, Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "valor", valor, "recebidoEm", INICIO, "meio", "DINHEIRO", "sessaoCaixa", caixa), mudancas);
    }

    Map<String, Object> porBanco(String valor, String meio, UUID conta) {
        return Map.of("id", UUID.randomUUID(), "valor", valor, "recebidoEm", INICIO, "meio", meio, "contaBancaria", conta);
    }

    R receber(String fatura, Map<String, Object> recebimento) {
        return pedir("POST", "/faturas/" + fatura + "/recebimentos", admin, recebimento);
    }

    R recebido(String fatura, Map<String, Object> recebimento) {
        var r = receber(fatura, recebimento);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r;
    }

    static Map<String, Object> aCreditar(int ordem, String quantidade) {
        return Map.of("ordem", ordem, "quantidade", quantidade);
    }

    Map<String, Object> nota(String fatura, Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "fatura", fatura, "motivo", "Artigo com defeito", "dataEmissao", INICIO, "linhas", List.of(aCreditar(0, "1"))), mudancas);
    }

    R creditar(Map<String, Object> nota) {
        return pedir("POST", "/notas-credito", admin, nota);
    }

    R creditada(Map<String, Object> nota) {
        var r = creditar(nota);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r;
    }

    R liquidar(Object nota, Map<String, Object> meio) {
        return pedir("POST", "/notas-credito/" + nota + "/liquidacao", admin, meio);
    }

    Map<String, Object> debito(Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "cliente", cliente, "natureza", "JUROS_MORA", "motivo", "Atraso de 30 dias", "dataEmissao", INICIO, "linhas",
            List.of(Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "100", "desconto", "0", "taxaIva", "0.16"))), mudancas);
    }

    R debitar(Map<String, Object> nota) {
        return pedir("POST", "/notas-debito", admin, nota);
    }

    R debitada(Map<String, Object> nota) {
        var r = debitar(nota);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        return r;
    }

    /** Tudo o que uma operação de Faturação pode escrever. Uma recusa tem de o deixar igual. */
    List<Object> retrato() {
        var tudo = new ArrayList<Object>(List.of(gravado(), bd.fetchSingle("SELECT count(*), coalesce(sum(valor), 0) FROM movimento_caixa").intoList()));
        for (var t : List.of("nota_credito", "nota_credito_linha", "nota_credito_liquidacao", "nota_credito_cancelamento", "nota_debito", "nota_debito_linha", "nota_debito_cancelamento", "recebimento",
            "recebimento_anulacao", "registo_auditoria")) tudo.add(t + " " + contar(t));
        return tudo;
    }

    void recusa(CodigoErro codigo, Supplier<R> pedido) {
        var antes = retrato();
        var r = pedido.get();
        assertThat(r.codigo()).as("%s", r.corpo()).isEqualTo(codigo);
        assertThat(retrato()).as("%s não deixa rasto", codigo).isEqualTo(antes);
    }

    static List<String> campos(JsonNode n, String... campos) {
        return java.util.Arrays.stream(campos).map(c -> n.has(c) ? n.get(c).asString() : null).toList();
    }
}
