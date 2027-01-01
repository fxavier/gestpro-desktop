package mz.gestpro.vendaspos;

import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.nucleo.TalaoLido;
import org.junit.jupiter.api.Test;

/** O registo de impressões e a «2.ª via», pela API. */
class ImpressoesTest extends CenarioDoPos {
    static final String PAGINA = "windows-1252", MARCA = "2.ª via";

    static Map<String, Object> pedido(Object... mudancas) {
        return com(Map.of("id", UUID.randomUUID(), "colunas", 42, "paginaDeCodigo", Map.of("nome", PAGINA, "numero", 16)), mudancas);
    }

    R imprimir(String quem, String documento, Map<String, Object> pedido) {
        return pedir("POST", documento + "/impressoes", quem, pedido);
    }

    TalaoLido impresso(String documento) {
        return impresso(admin, documento);
    }

    TalaoLido impresso(String quem, String documento) {
        var r = feito(201, imprimir(quem, documento, pedido()));
        var talao = TalaoLido.de(r.texto("conteudo"), PAGINA);
        assertThat(talao.linhas().stream().anyMatch(l -> l.strip().equals(MARCA))).as("a resposta diz o que está no papel").isEqualTo(r.corpo().get("segundaVia").asBoolean());
        return talao;
    }

    R resultado(Object impressao, String resultado) {
        return pedir("PUT", "/impressoes/" + impressao + "/resultado", admin, Map.of("resultado", resultado));
    }

    boolean marcada(R r) {
        return feito(201, r).corpo().get("segundaVia").asBoolean();
    }

    String fatura() {
        return "/faturas/" + feito(201, pedir("POST", "/faturas", admin, Map.of("id", UUID.randomUUID(), "cliente", cliente(), "dataEmissao", INICIO, "dataVencimento", INICIO,
            "linhas", List.of(Map.of("descricao", "Cimento", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16"))))).texto("id");
    }

    String notaDeCredito(String fatura) {
        return "/notas-credito/" + feito(201, pedir("POST", "/notas-credito", admin, Map.of("id", UUID.randomUUID(), "fatura", fatura.substring(9), "motivo", MOTIVO, "dataEmissao", INICIO,
            "linhas", List.of(Map.of("ordem", 0, "quantidade", "0.5"))))).texto("id");
    }

    String notaDeDebito() {
        return "/notas-debito/" + feito(201, pedir("POST", "/notas-debito", admin, Map.of("id", UUID.randomUUID(), "cliente", cliente(), "natureza", "JUROS_MORA", "motivo", "Atraso", "dataEmissao", INICIO,
            "linhas", List.of(Map.of("descricao", "Juros", "quantidade", "1", "precoUnitario", "10", "desconto", "0", "taxaIva", "0.16"))))).texto("id");
    }

    /** Prova 4 do desenho. */
    @Test
    void aPrimeiraSaiSemMarcaEAsSeguintesComEla() {
        for (var documento : List.of(fatura(), notaDeCredito(fatura()), notaDeDebito())) {
            assertThat(impresso(documento).corrido()).as(documento).doesNotContain(MARCA);
            assertThat(impresso(documento).corrido()).as("%s: sem resultado não se sabe, e conta", documento).contains(MARCA);
            assertThat(impresso(documento).corrido()).as(documento).contains(MARCA);
        }
    }

    @Test
    void soUmaImpressaoFalhadaDeixaASeguinteSemMarca() {
        for (var r : List.of("IMPRESSA", "SEM_CONFIRMACAO", "FALHOU")) {
            var f = fatura();
            var primeira = pedido();
            assertThat(marcada(imprimir(admin, f, primeira))).isFalse();
            feito(204, resultado(primeira.get("id"), r));
            assertThat(marcada(imprimir(admin, f, pedido()))).as(r).isEqualTo(!r.equals("FALHOU"));
        }
    }

    /** Falhar a segunda via não apaga a primeira, que ninguém sabe se saiu. */
    @Test
    void contaQualquerOutraQueNaoSeSaibaTerFalhado() {
        var f = fatura();
        imprimir(admin, f, pedido());
        var segunda = pedido();
        assertThat(marcada(imprimir(admin, f, segunda))).isTrue();
        feito(204, resultado(segunda.get("id"), "FALHOU"));
        assertThat(marcada(imprimir(admin, f, pedido()))).isTrue();
    }

    @Test
    void oitoAoMesmoTempoSoUmaSemMarca() throws Exception {
        for (int vez = 0; vez < 3; vez++) {
            var f = fatura();
            var marcas = aoMesmoTempo(8, i -> marcada(imprimir(admin, f, pedido())));
            assertThat(marcas.stream().collect(groupingBy(m -> m, counting()))).isEqualTo(Map.of(false, 1L, true, 7L));
        }
    }

    @Test
    void repetirOPedidoDevolveOsMesmosOctetosSemOutroRegisto() throws Exception {
        var b = balcao();
        var venda = "/faturas/" + vendida(b, venda(b, comStock("5"))).texto("fatura");
        var p = pedido();
        var respostas = aoMesmoTempo(5, i -> feito(201, imprimir(b.quem(), venda, p)).corpo());
        assertThat(respostas).allSatisfy(r -> assertThat(r).isEqualTo(respostas.getFirst()));
        assertThat(respostas.getFirst().get("segundaVia").asBoolean()).isFalse();
        impresso(venda);
        assertThat(imprimir(b.quem(), venda, p).corpo()).as("mesmo depois de outra").isEqualTo(respostas.getFirst());
        assertThat(feito(200, pedir("GET", venda + "/impressoes", admin, null)).corpo().get("total").asInt()).isEqualTo(2);
    }

    @Test
    void comOMesmoIdEOutrosDadosRecusa() {
        var f = fatura();
        var outraFatura = fatura();
        var p = pedido();
        feito(201, imprimir(admin, f, p));
        recusa(OPERACAO_JA_REGISTADA, () -> imprimir(admin, outraFatura, p));
        for (var outro : List.of(com(p, "colunas", 48), com(p, "paginaDeCodigo", Map.of("nome", PAGINA, "numero", 17)), com(p, "paginaDeCodigo", Map.of("nome", "IBM860", "numero", 16))))
            recusa(OPERACAO_JA_REGISTADA, () -> imprimir(admin, f, outro));
        var colega = entrarComo("OPERADOR");
        recusa(OPERACAO_JA_REGISTADA, () -> imprimir(colega, f, p));
    }

    /** Senão, dizia-se que falhou, imprimia-se outra sem marca e voltava-se a pedir esta: dois originais. */
    @Test
    void depoisDeSeDizerOResultadoNaoSeVoltaAPedirAMesma() {
        var f = fatura();
        var p = pedido();
        feito(201, imprimir(admin, f, p));
        feito(204, resultado(p.get("id"), "FALHOU"));
        recusa(OPERACAO_JA_REGISTADA, () -> imprimir(admin, f, p));
    }

    @Test
    void cadaImpressaoTemUmSoResultado() throws Exception {
        var p = pedido();
        feito(201, imprimir(admin, fatura(), p));
        assertThat(aoMesmoTempo(4, i -> resultado(p.get("id"), "SEM_CONFIRMACAO").estado())).containsOnly(204);
        recusa(OPERACAO_JA_REGISTADA, () -> resultado(p.get("id"), "FALHOU"));
        recusa(NAO_ENCONTRADO, () -> resultado(UUID.randomUUID(), "FALHOU"));
        recusa(PEDIDO_INVALIDO, () -> resultado(p.get("id"), "TALVEZ"));
        recusa(PEDIDO_INVALIDO, () -> pedir("PUT", "/impressoes/" + p.get("id") + "/resultado", admin, Map.of("resultado", "FALHOU", "motivo", "x".repeat(201))));
    }

    @Test
    void oRegistoDizQuemPediuDeOndeEQuemDisseQueFalhou() {
        var f = fatura();
        var quem = entrarComo("OPERADOR");
        var dono = idDe(quem);
        var p = pedido();
        feito(201, imprimir(quem, f, p));
        var colega = entrarNoPostoDe(quem);
        feito(204, pedir("PUT", "/impressoes/" + p.get("id") + "/resultado", colega, Map.of("resultado", "FALHOU", "motivo", "SEM_PAPEL")));
        feito(201, imprimir(admin, f, pedido()));
        var r = feito(200, pedir("GET", f + "/impressoes", admin, null));
        assertThat(lista(r, "itens", "formato", "segundaVia", "pedidaPor", "posto", "resultado", "motivo", "registadoPor")).containsExactlyInAnyOrder(
            List.of("TALAO", "false", dono, postoDe(colega), "FALHOU", "SEM_PAPEL", idDe(colega)),
            java.util.Arrays.asList("TALAO", "false", idDe(admin), postoDe(admin), null, null, null));
        assertThat(pedir("GET", "/faturas/" + UUID.randomUUID() + "/impressoes", admin, null).codigo()).isEqualTo(NAO_ENCONTRADO);
    }

    @Test
    void umaImpressoraQueNaoExisteRecusaSe() {
        var f = fatura();
        var pagina = Map.of("nome", PAGINA, "numero", 16);
        for (var mau : List.of(com(pedido(), "colunas", 40), com(pedido(), "colunas", "42"), com(pedido(), "paginaDeCodigo", com(Map.copyOf(pagina), "nome", "UTF-8")),
            com(pedido(), "paginaDeCodigo", com(Map.copyOf(pagina), "numero", 256)), com(pedido(), "paginaDeCodigo", com(Map.copyOf(pagina), "numero", -1)), com(pedido(), "id", "x")))
            recusa(PEDIDO_INVALIDO, () -> imprimir(admin, f, mau));
        for (var falta : List.of("id", "colunas", "paginaDeCodigo")) {
            var sem = new HashMap<>(pedido());
            sem.remove(falta);
            recusa(PEDIDO_INVALIDO, () -> imprimir(admin, f, sem));
        }
        recusa(NAO_ENCONTRADO, () -> imprimir(admin, "/faturas/" + UUID.randomUUID(), pedido()));
        recusa(NAO_ENCONTRADO, () -> imprimir(admin, "/notas-credito/" + f.substring(9), pedido()));
    }

    /** Prova 5 do desenho. */
    @Test
    void aGavetaSoAbreNaPrimeiraViaDeUmaVendaComNumerario() {
        var b = balcao();
        var p = comStock("50");
        var emDinheiro = "/faturas/" + vendida(b, venda(b, p)).texto("fatura");
        var perdida = pedido();
        assertThat(TalaoLido.de(feito(201, imprimir(b.quem(), emDinheiro, perdida)).texto("conteudo"), PAGINA).gaveta()).isEqualTo(1);
        feito(204, pedir("PUT", "/impressoes/" + perdida.get("id") + "/resultado", b.quem(), Map.of("resultado", "FALHOU")));
        assertThat(impresso(b.quem(), emDinheiro).gaveta()).as("a primeira falhou, esta é a primeira via").isEqualTo(1);
        assertThat(impresso(b.quem(), emDinheiro).gaveta()).as("2.ª via").isZero();

        var banco = balcao("ADMIN", "0");
        assertThat(impresso(banco.quem(), "/faturas/" + vendida(banco, venda(banco, List.of(linha(p, "1")), por("CARTAO", "116"))).texto("fatura")).gaveta()).as("a cartão").isZero();
        assertThat(impresso(banco.quem(), "/faturas/" + vendida(banco, venda(banco, List.of(linha(p, "1")), por("CARTAO", "100"), por("DINHEIRO", "16"))).texto("fatura")).gaveta()).as("parte em dinheiro").isEqualTo(1);
        assertThat(impresso(banco.quem(), fatura()).gaveta()).as("a crédito").isZero();
        var devolvida = feito(201, devolver(banco.quem(), vendida(banco, venda(banco, p)).texto("id"), devolucao(por("DINHEIRO", "116")))).corpo().get("devolucoes").get(0).get("id").asString();
        assertThat(impresso(banco.quem(), "/notas-credito/" + devolvida).gaveta()).as("nota de crédito").isZero();
    }

    /** Noutro Posto, a gaveta que lá estivesse não é a da venda: o talão sai sem o impulso, mesmo sendo a primeira via. */
    @Test
    void aPrimeiraViaNoutroPostoNaoAbreAGaveta() {
        var b = balcao();
        var venda = "/faturas/" + vendida(b, venda(b, comStock("5"))).texto("fatura");
        var noutroPosto = entrar("admin", emparelhar());
        var p = pedido();
        var primeira = imprimir(noutroPosto, venda, p);
        var fora = feito(201, primeira).corpo();
        assertThat(TalaoLido.de(fora.get("conteudo").asString(), PAGINA).gaveta()).isZero();
        assertThat(marcada(primeira)).as("é a primeira via").isFalse();
        assertThat(feito(201, imprimir(noutroPosto, venda, p)).corpo()).isEqualTo(fora);
        feito(204, pedir("PUT", "/impressoes/" + p.get("id") + "/resultado", noutroPosto, Map.of("resultado", "FALHOU")));
        assertThat(impresso(b.quem(), venda).gaveta()).as("no Posto do Terminal").isEqualTo(1);
    }

    /** A contagem e as vendas do operador são por PIN: tem de poder entregar o talão que acabou de vender, e o da devolução. */
    @Test
    void umOperadorPorPinImprimeASuaVenda() {
        var pessoa = comPin("OPERADOR");
        var posto = PostosDeTeste.da(pessoa, dados);
        var r = feito(201, pedirDe(posto, "POST", "/sessao/pin", null, Map.of("utilizador", idDe(pessoa), "pin", PIN)));
        var porPin = r.texto("testemunho");
        PostosDeTeste.abriu(porPin, posto);
        var b = balcaoDe(porPin, "500");
        var venda = vendida(b, venda(b, comStock("5")));
        var p = pedido();
        var talao = TalaoLido.de(feito(201, imprimir(porPin, "/faturas/" + venda.texto("fatura"), p)).texto("conteudo"), PAGINA);
        assertThat(talao.corrido()).contains("Factura-Recibo", venda.texto("faturaNumero"));
        assertThat(talao.gaveta()).isEqualTo(1);
        feito(204, pedir("PUT", "/impressoes/" + p.get("id") + "/resultado", porPin, Map.of("resultado", "IMPRESSA")));

        var supervisor = comPin("GESTOR");
        var devolucao = devolucao(por("DINHEIRO", "116"));
        feito(201, devolverComAprovacao(porPin, venda.texto("id"), com(devolucao, "totalAprovado", "116.00"), supervisor, PIN));
        assertThat(impresso(porPin, "/notas-credito/" + devolucao.get("id")).corrido()).contains("Nota de crédito", "Refere-se à factura " + venda.texto("faturaNumero"));
        assertThat(pedir("GET", "/faturas/" + venda.texto("fatura") + "/impressoes", porPin, null).codigo()).isEqualTo(EXIGE_PALAVRA_PASSE);
    }

    @Test
    void semSessaoNaoSeImprimeNemSeDizOResultado() {
        var f = fatura();
        var p = pedido();
        feito(201, imprimir(admin, f, p));
        var codigos = new ArrayList<>();
        codigos.add(imprimir(null, f, pedido()).codigo());
        codigos.add(pedir("PUT", "/impressoes/" + p.get("id") + "/resultado", null, Map.of("resultado", "FALHOU")).codigo());
        assertThat(codigos).containsOnly(SESSAO_INVALIDA);
    }

    /** Prova 6 do desenho, do lado do servidor: a venda já está gravada quando se imprime, e o que corra mal depois não lhe toca. */
    @Test
    void aImpressoraFalharNaoTocaNaVenda() {
        var b = balcao();
        var produto = comStock("5");
        var venda = vendida(b, venda(b, produto));
        var antes = retrato();
        var p = pedido();
        feito(201, imprimir(b.quem(), "/faturas/" + venda.texto("fatura"), p));
        feito(204, pedir("PUT", "/impressoes/" + p.get("id") + "/resultado", b.quem(), Map.of("resultado", "FALHOU")));
        assertThat(imprimir(b.quem(), "/faturas/" + venda.texto("fatura"), com(pedido(), "colunas", 7)).estado()).isEqualTo(400);
        var depois = retrato();
        assertThat(depois.keySet()).allSatisfy(t -> {
            if (!t.startsWith("impressao")) assertThat(depois.get(t)).as(t).isEqualTo(antes.get(t));
        });
        assertThat(saldo(produto)).isEqualTo("4.0000");
        assertThat(esperado(b.caixa())).isEqualTo("1116.00");
    }

    /** Outra pessoa, no mesmo computador: a sessão anterior acaba. */
    private String entrarNoPostoDe(String quem) {
        var nome = "u" + unico();
        feito(201, pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", "Colega", "palavraPasse", PALAVRA_PASSE, "papeis", List.of("OPERADOR"))));
        return entrar(nome, PostosDeTeste.da(quem, dados));
    }

    /** Só quem está à frente da impressora viu se o papel saiu. */
    @Test
    void deOutroPostoNemSeDizOResultadoNemSeRepeteOPedido() {
        var nome = "u" + unico();
        feito(201, pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", "Uma Pessoa", "palavraPasse", PALAVRA_PASSE, "papeis", List.of("OPERADOR"))));
        var f = fatura();
        var p = pedido();
        feito(201, imprimir(entrar(nome), f, p));
        var noutroPosto = entrar(nome);
        recusa(OPERACAO_JA_REGISTADA, () -> imprimir(noutroPosto, f, p));
        recusa(NAO_ENCONTRADO, () -> pedir("PUT", "/impressoes/" + p.get("id") + "/resultado", noutroPosto, Map.of("resultado", "FALHOU")));
    }

    /** O Spring atende um HEAD com o método do GET: gastava-se o original sem ninguém o receber. */
    @Test
    void umHeadNaoGastaOOriginal() {
        for (var documento : List.of(fatura(), notaDeCredito(fatura()), notaDeDebito())) {
            var antes = retrato();
            assertThat(pedirDe(PostosDeTeste.da(admin, dados), "HEAD", documento + "/pdf", admin, null).estado()).isEqualTo(404);
            assertThat(retrato()).isEqualTo(antes);
            assertThat(textoDoPdf(documento)).doesNotContain(MARCA);
        }
        assertThat(pedirDe(PostosDeTeste.da(admin, dados), "HEAD", "/faturas", admin, null).estado()).as("numa consulta não faz mal").isEqualTo(200);
    }

    /** Quem recebeu o PDF tem-no: dizer que falhou punha outro original a circular. */
    @Test
    void umPdfEntregueContaSempre() {
        var f = fatura();
        assertThat(textoDoPdf(f)).doesNotContain(MARCA);
        var id = lista(feito(200, pedir("GET", f + "/impressoes", admin, null)), "itens", "id").getFirst().getFirst();
        recusa(PEDIDO_INVALIDO, () -> resultado(id, "FALHOU"));
        assertThat(textoDoPdf(f)).contains(MARCA);
        assertThat(marcada(imprimir(admin, f, pedido()))).isTrue();
    }

    @Test
    void aQuantidadeEAMesmaNoPdfENoTalao() {
        var b = balcao();
        var f = "/faturas/" + vendida(b, venda(b, List.of(linha(comStock("9", "precoVenda", "1250.75"), "0.335")), por("DINHEIRO", "486.04"))).texto("fatura");
        assertThat(impresso(f).corrido()).contains("0,335 x 1250,75");
        assertThat(textoDoPdf(f)).contains("0,335").doesNotContain("0,34");
    }

    /** Como o gespro: o que o cliente entregou e o troco que levou. O troco só o POS o sabe. */
    @Test
    void oTalaoDaVendaMostraCadaMeioOTrocoEOQueFicouACredito() {
        var b = balcao();
        var p = comStock("50");
        var emDinheiro = impresso("/faturas/" + vendida(b, venda(b, List.of(linha(p, "1")), com(por("DINHEIRO", "116"), "recebido", "200"))).texto("fatura"));
        assertThat(emDinheiro.linhas()).contains(par("Recebido (Dinheiro)", "MZN 200,00"), par("Troco", "MZN 84,00"));
        assertThat(emDinheiro.corrido()).doesNotContain("A crédito");

        var certo = impresso("/faturas/" + vendida(b, venda(b, p)).texto("fatura"));
        assertThat(certo.linhas()).contains(par("Recebido (Dinheiro)", "MZN 116,00"));
        assertThat(certo.corrido()).doesNotContain("Troco");

        var repartida = com(venda(b, List.of(linha(p, "1")), por("CARTAO", "10"), por("MPESA", "20"), por("EMOLA", "5"), por("TRANSFERENCIA", "1"), com(por("DINHEIRO", "30"), "recebido", "50"), por("CREDITO", "50")), "cliente", cliente());
        var papel = impresso("/faturas/" + vendida(b, repartida).texto("fatura"));
        assertThat(papel.linhas()).containsSubsequence(par("Recebido (Cartão)", "MZN 10,00"), par("Recebido (M-Pesa)", "MZN 20,00"), par("Recebido (e-Mola)", "MZN 5,00"), par("Recebido (Transferência)", "MZN 1,00"),
            par("Recebido (Dinheiro)", "MZN 50,00"), par("Troco", "MZN 20,00"), par("A crédito", "MZN 50,00"));
        assertThat(impresso(fatura()).corrido()).as("fora do POS").doesNotContain("Recebido", "Troco", "A crédito");
    }

    private static String par(String nome, String valor) {
        return nome + " ".repeat(42 - nome.length() - valor.length()) + valor;
    }

    /** O dinheiro sai da gaveta: abre com a resposta, também ao repetir, enquanto o caixa estiver aberto. */
    @Test
    void devolverOuAnularEmNumerarioAbreAGaveta() {
        var b = balcaoDe(admin, "0");
        var p = comStock("50");
        var parcial = vendida(b, venda(b, List.of(linha(p, "2")), por("DINHEIRO", "232"))).texto("id");
        assertThat(feito(201, devolver(b.quem(), parcial, parte(0, "1", por("DINHEIRO", "116")))).texto("abrirGaveta")).isEqualTo(IMPULSO);
        var anulacao = devolucao(por("DINHEIRO", "116"));
        for (int vez = 0; vez < 2; vez++) assertThat(feito(201, devolver(b.quem(), parcial, anulacao)).texto("abrirGaveta")).isEqualTo(IMPULSO);
        assertThat(feito(200, pedir("GET", "/pos/vendas/" + parcial, b.quem(), null)).corpo().has("abrirGaveta")).as("consultar não abre").isFalse();
        var noutroPosto = entrar("admin", emparelhar());
        assertThat(feito(201, devolver(noutroPosto, parcial, anulacao)).corpo().has("abrirGaveta")).as("repetida de outro Posto: a gaveta não é a dele").isFalse();

        var aCartao = vendida(b, venda(b, List.of(linha(p, "1")), por("CARTAO", "116")));
        assertThat(aCartao.corpo().has("abrirGaveta")).isFalse();
        assertThat(feito(201, devolver(b.quem(), aCartao.texto("id"), devolucao(por("CARTAO", "116")))).corpo().has("abrirGaveta")).as("a cartão").isFalse();

        feito(200, fecharCaixa(b, "0"));
        assertThat(feito(201, devolver(b.quem(), parcial, anulacao)).corpo().has("abrirGaveta")).as("repetida depois do fecho").isFalse();
    }

    static final String IMPULSO = java.util.Base64.getEncoder().encodeToString(mz.gestpro.nucleo.Talao.soGaveta());

    @Test
    void aListaDasImpressoesTemPaginas() {
        var f = fatura();
        for (int i = 0; i < 52; i++) feito(201, imprimir(admin, f, pedido()));
        var primeira = lista(feito(200, pedir("GET", f + "/impressoes", admin, null)), "itens", "id");
        var segunda = feito(200, pedir("GET", f + "/impressoes?pagina=1", admin, null));
        assertThat(primeira).hasSize(50);
        assertThat(lista(segunda, "itens", "id")).hasSize(2).doesNotContainAnyElementsOf(primeira);
        assertThat(segunda.corpo().get("total").asInt()).isEqualTo(52);
    }

    private String textoDoPdf(String documento) {
        var r = pedirBytes(documento + "/pdf", admin);
        assertThat(r.estado()).isEqualTo(200);
        try (var d = org.apache.pdfbox.Loader.loadPDF(r.corpo())) {
            return new org.apache.pdfbox.text.PDFTextStripper().getText(d);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void oRegistoSoAceitaAcrescimos() {
        var p = pedido();
        feito(201, imprimir(admin, fatura(), p));
        feito(204, resultado(p.get("id"), "IMPRESSA"));
        for (var sql : List.of("UPDATE impressao SET segunda_via = NOT segunda_via", "DELETE FROM impressao", "UPDATE impressao_resultado SET resultado = 'FALHOU'", "DELETE FROM impressao_resultado", "TRUNCATE impressao_resultado"))
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> bd.execute(sql)).as(sql).isInstanceOf(org.jooq.exception.DataAccessException.class);
    }
}
