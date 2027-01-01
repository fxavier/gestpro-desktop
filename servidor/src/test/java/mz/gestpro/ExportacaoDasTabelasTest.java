package mz.gestpro;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import mz.gestpro.contratos.DadosExportaveis;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Os dados são do cliente: uma tabela nova vai na exportação integral, ou diz-se porque não vai. */
@TesteDoServidor
class ExportacaoDasTabelasTest {
    /** Colunas que parecem segredo pelo nome ou pelo tipo, e não são. */
    private static final Set<String> SEM_SEGREDO = Set.of("fatura_pdf.sha256", "nota_credito_pdf.sha256", "nota_debito_pdf.sha256", "importacao.sha256", "importacao.nome_ficheiro",
        "impressao.pagina_de_codigo", "cliente.codigo", "fornecedor.codigo", "armazem.codigo", "terminal_pos.codigo", "produto.codigo_barras", "conta_pgc.codigo", "diario.codigo");
    private static final Pattern SUSPEITA = Pattern.compile("palavra|pin$|segredo|testemunho|codigo|chave|privada|sha256|ficheiro$");

    @Autowired List<DadosExportaveis> modulos;

    @Test
    void cadaTabelaVaiUmaVezOuDizPorqueNaoVai() {
        var destino = new TreeMap<String, String>();
        for (var m : modulos) {
            var dono = m.getClass().getPackageName().split("\\.")[2];
            m.ficheiros().forEach(f -> assertThat(destino.put(f.tabela().getName(), dono)).as(f.nome()).isNull());
            m.deFora().forEach((t, razao) -> {
                assertThat(razao).as(t.getName()).isNotBlank();
                assertThat(destino.put(t.getName(), dono)).as(t.getName()).isNull();
            });
        }
        assertThat(destino).as("Uma tabela nova: exporte-a no DadosExportaveis do seu módulo, ou ponha-a em deFora com a razão").isEqualTo(new TreeMap<>(DonosDasTabelasTest.DONOS));
        assertThat(modulos.stream().flatMap(m -> m.ficheiros().stream()).map(DadosExportaveis.Ficheiro::nome)).doesNotHaveDuplicates().allMatch(n -> n.matches("[a-z-]+"));
    }

    @Test
    void nenhumaColunaComArDeSegredoVaiSemSeDizer() {
        for (var m : modulos)
            for (var f : m.ficheiros()) {
                assertThat(f.tabela().fields()).as(f.nome()).containsAll(f.semColunas().keySet());
                for (var c : f.tabela().fields()) {
                    var nome = f.tabela().getName() + "." + c.getName();
                    if ((c.getType() == byte[].class || SUSPEITA.matcher(c.getName()).find()) && !SEM_SEGREDO.contains(nome)) assertThat(f.semColunas()).as(nome).containsKey(c);
                }
            }
    }
}
