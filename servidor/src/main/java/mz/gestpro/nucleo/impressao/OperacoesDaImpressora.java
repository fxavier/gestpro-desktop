package mz.gestpro.nucleo.impressao;

import static mz.gestpro.contratos.Modulo.NUCLEO;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;

import java.util.List;
import java.util.stream.Stream;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.nucleo.Talao;
import mz.gestpro.nucleo.Talao.PaginaDeCodigo;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OperacoesDaImpressora {
    /** Com o número que a Epson lhes dá, e que quase todas as outras copiam. */
    private static final List<PaginaDeCodigo> HABITUAIS = List.of(new PaginaDeCodigo("windows-1252", 16), new PaginaDeCodigo("IBM00858", 19), new PaginaDeCodigo("IBM860", 3), new PaginaDeCodigo("IBM850", 2));

    /** Não precisa de permissão: não mostra nada da empresa. */
    @PostMapping("/api/v1/impressoes/prova")
    @Operacao(classe = CONSULTA, modulo = NUCLEO, porPin = true)
    Talao.Octetos folhaDeTeste(@RequestBody Talao.Impressora impressora) {
        var t = new Talao(impressora);
        t.destacado(() -> t.centrado("GestPro - folha de teste"));
        t.texto("Largura: " + impressora.colunas() + " colunas. Esta linha tem de caber inteira:");
        t.texto("1234567890".repeat(5).substring(0, impressora.colunas()));
        t.espaco();
        t.texto("Escolha a primeira página de código em que os acentos se lêem bem:");
        var pedida = impressora.paginaDeCodigo();
        Stream.concat(Stream.of(pedida).filter(p -> !HABITUAIS.contains(p)), HABITUAIS.stream()).forEach(p -> {
            t.mudarPara(p);
            t.separador();
            t.texto(p.nome() + ", número " + p.numero());
            t.texto("ção ÁÉÍÓÚ ãõ ª º");
        });
        return new Talao.Octetos(t.terminar(false));
    }
}
