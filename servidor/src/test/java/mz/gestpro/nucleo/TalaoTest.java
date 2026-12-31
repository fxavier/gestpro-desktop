package mz.gestpro.nucleo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.List;
import java.util.function.Consumer;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Talao.Impressora;
import mz.gestpro.nucleo.Talao.PaginaDeCodigo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TalaoTest {
    private static TalaoLido papel(int colunas, String pagina, Consumer<Talao> partes) {
        var t = new Talao(new Impressora(colunas, new PaginaDeCodigo(pagina, 16)));
        partes.accept(t);
        return TalaoLido.de(t.terminar(false), pagina);
    }

    private static List<String> linhas(int colunas, Consumer<Talao> partes) {
        return papel(colunas, "windows-1252", partes).linhas();
    }

    /** Todas as letras do português, em todas as páginas: nenhuma se troca. */
    @ParameterizedTest
    @ValueSource(strings = {"windows-1252", "IBM00858", "IBM860", "IBM850"})
    void oPortuguesSaiInteiro(String pagina) {
        var letras = "áàâãéêíóôõúüç ÁÀÂÃÉÊÍÓÔÕÚÜÇ ªº «»";
        assertThat(papel(48, pagina, t -> t.texto(letras)).linhas()).containsExactly(letras);
    }

    @ParameterizedTest
    @ValueSource(strings = {"windows-1252", "IBM00858", "IBM860", "IBM850"})
    void oQueAPaginaNaoTemSaiPorUmEquivalenteENuncaPorLixo(String pagina) {
        var tem = Charset.forName(pagina).newEncoder();
        var original = "5–6 € “a” ‘b’ c… ş ž ﬁ 中 🍞";
        var esperado = new StringBuilder();
        var trocas = java.util.Map.of("–", "-", "€", "EUR", "“", "\"", "”", "\"", "‘", "'", "’", "'", "…", "...", "ş", "s", "ž", "z", "ﬁ", "fi");
        original.codePoints().mapToObj(Character::toString).forEach(c -> esperado.append(tem.canEncode(c) ? c : trocas.getOrDefault(c, "?")));
        assertThat(papel(48, pagina, t -> t.texto(original)).linhas()).containsExactly(esperado.toString());
        assertThat(esperado.toString()).endsWith("? ?");
    }

    /** Um nome não dá ordens à impressora, venha o carácter que vier: {@link TalaoLido} recusa um comando que não conheça. */
    @ParameterizedTest
    @ValueSource(strings = {"windows-1252", "IBM00858", "IBM860", "IBM850"})
    void nenhumCaracterViraComando(String pagina) {
        for (int c = 0; c <= 0x1ffff; c++) {
            if (c >= 0xd800 && c <= 0xdfff) continue;
            var letra = "-" + Character.toString(c) + "b";
            var lido = papel(32, pagina, t -> t.texto(letra));
            assertThat(lido.legivel()).as("U+%04X", c).startsWith("[início][página 16]-").endsWith("b\n[corte]");
        }
        var hostil = papel(32, pagina, t -> t.texto("Pão\u001bp\u0000\u0019\u00fa\u001dVB\u0000"));
        assertThat(hostil.gaveta()).isZero();
        assertThat(hostil.cortes()).isEqualTo(1);
    }

    @Test
    void parteSePorPalavrasESoParteUmaPalavraSeNaoCouberNumaLinha() {
        assertThat(linhas(32, t -> t.texto("Arroz agulha extra longo do Chókwè 5 kg"))).containsExactly("Arroz agulha extra longo do", "Chókwè 5 kg");
        assertThat(linhas(32, t -> t.texto("a " + "W".repeat(70)))).containsExactly("a", "W".repeat(32), "W".repeat(32), "W".repeat(6));
        assertThat(linhas(32, t -> t.texto("W".repeat(32) + " b"))).containsExactly("W".repeat(32), "b");
        assertThat(linhas(32, t -> t.texto("  duas\nlinhas\t "))).containsExactly("duas linhas");
    }

    @Test
    void osMilharesNaoSePartemEntreLinhas() {
        assertThat(linhas(32, t -> t.texto("Quantidade e preço: " + Formatos.numero(new BigDecimal("999999999.99"))))).containsExactly("Quantidade e preço:", "999 999 999,99");
    }

    @Test
    void umValorEncostaADireitaOuPassaParaALinhaDeBaixo() {
        assertThat(linhas(32, t -> t.par("Total", "116,00"))).containsExactly("Total" + " ".repeat(21) + "116,00");
        assertThat(linhas(32, t -> t.par("x".repeat(25), "116,00"))).containsExactly("x".repeat(25) + " 116,00");
        assertThat(linhas(32, t -> t.par("x".repeat(26), "116,00"))).containsExactly("x".repeat(26), " ".repeat(26) + "116,00");
        assertThat(linhas(32, t -> t.par("", "116,00"))).containsExactly(" ".repeat(26) + "116,00");
    }

    @Test
    void aGavetaAbreAntesDoTextoEOCorteEOFim() {
        var t = new Talao(new Impressora(32, new PaginaDeCodigo("IBM860", 3)));
        t.centrado("ção");
        assertThat(TalaoLido.de(t.terminar(true), "IBM860").legivel()).isEqualTo("[início][gaveta][página 3]" + " ".repeat(14) + "ção\n[corte]");
        assertThat(TalaoLido.de(Talao.soGaveta(), "IBM860").legivel()).isEqualTo("[início][gaveta]");
        assertThat(Talao.soGaveta()).containsExactly(0x1b, '@', 0x1b, 'p', 0, 25, 250);
    }

    @Test
    void soExistemEstasLargurasEPaginas() {
        for (var n : List.of(-1, 256)) assertThatThrownBy(() -> new PaginaDeCodigo("IBM860", n)).isInstanceOf(Recusa.class);
        for (var nome : new String[] {null, "", "UTF-8", "ibm860"}) assertThatThrownBy(() -> new PaginaDeCodigo(nome, 3)).isInstanceOf(Recusa.class);
        for (var colunas : List.of(0, 31, 40, 80)) assertThatThrownBy(() -> new Impressora(colunas, new PaginaDeCodigo("IBM860", 3))).isInstanceOf(Recusa.class);
        assertThatThrownBy(() -> new Impressora(32, null)).isInstanceOf(Recusa.class);
    }

    @Test
    void aQuantidadeMostraAsCasasQueTem() {
        assertThat(List.of("1", "0.335", "2.5000", "12000.1234")).extracting(v -> Formatos.quantidade(new BigDecimal(v))).containsExactly("1,00", "0,335", "2,50", "12\u00a0000,1234");
    }
}
