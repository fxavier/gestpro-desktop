package mz.gestpro.licenciamento;

import static mz.gestpro.contratos.Modulo.*;
import static mz.gestpro.licenciamento.EstadoDoModulo.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import mz.gestpro.contratos.Modulo;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Os casos e a ordem são os de gerar-estados.mjs, que corre o estadoModulos do gespro. */
class EstadoDosModulosTest {
    static final List<Modulo> LIGADOS_ENTRE_SI = List.of(FATURACAO, INVENTARIO, ATIVOS, CAIXA, VENDAS_POS, COMPRAS, PRODUCAO);
    static final List<Modulo> INDEPENDENTES = List.of(SERVICOS, TESOURARIA, RH, PROJETOS, TRANSPORTE, TICKETS, ANALYTICS);

    /** Os sete módulos com dependências entre si em todas as 8^7 combinações de direito, desligado e já usado. */
    @Test
    void igualAoGesproEmTodasAsCombinacoesDosModulosComDependencias() throws Exception {
        var resumo = MessageDigest.getInstance("SHA-256");
        for (int caso = 0; caso < 1 << 21; caso++)
            resumo.update(linha(digitos(caso, 0), digitos(caso, 1), digitos(caso, 2)));
        assertThat(HexFormat.of().formatHex(resumo.digest())).isEqualTo(esperado("dependencias"));
    }

    @Test
    void igualAoGesproEmTodasAs16384ListasDeModulos() throws Exception {
        var resumo = MessageDigest.getInstance("SHA-256");
        int x = 1;
        for (int licenca = 0; licenca < 1 << 14; licenca++)
            for (int v = 0; v < 16; v++) {
                x = x * 1664525 + 1013904223;
                resumo.update(linha(mascara(licenca), mascara(x >>> 4 & 16383), mascara(x >>> 18)));
            }
        assertThat(HexFormat.of().formatHex(resumo.digest())).isEqualTo(esperado("licencas"));
    }

    @Test
    void semDireitoSoONucleoFicaActivo() {
        assertThat(EstadoDosModulos.calcular(Set.of(), Set.of(), Set.of(FATURACAO)))
            .hasSize(15)
            .containsEntry(NUCLEO, ACTIVO)
            .containsEntry(FATURACAO, LEITURA)
            .containsEntry(RH, INDISPONIVEL)
            .satisfies(r -> assertThat(r.values()).containsOnlyOnce(ACTIVO));
    }

    /** O que o Licenciador tem de acrescentar à lista, sem o Núcleo, que está sempre incluído. */
    private static Set<Modulo> emFalta(Set<Modulo> modulos) {
        var falta = EstadoDosModulos.comDependencias(modulos);
        falta.removeAll(modulos);
        falta.remove(NUCLEO);
        return falta;
    }

    @Test
    void dizQueDependenciasFaltam() {
        assertThat(emFalta(Set.of(VENDAS_POS, CAIXA))).containsExactlyInAnyOrder(FATURACAO, INVENTARIO);
        assertThat(emFalta(Set.of(ATIVOS))).containsExactly(INVENTARIO);
        assertThat(emFalta(Set.of(VENDAS_POS, CAIXA, FATURACAO, INVENTARIO, RH))).isEmpty();
    }

    /** O número da análise: das 16 384 listas possíveis, só 5 632 se podem emitir. */
    @Test
    void so5632ListasRespeitamAsDependencias() {
        int completas = 0;
        for (int n = 0; n < 1 << 14; n++) if (emFalta(mascara(n)).isEmpty()) completas++;
        assertThat(completas).isEqualTo(5632);
    }

    @Test
    void usarUmModuloContaComoUsarAsSuasDependencias() {
        assertThat(EstadoDosModulos.comDependencias(Set.of(VENDAS_POS)))
            .containsExactlyInAnyOrder(NUCLEO, FATURACAO, INVENTARIO, CAIXA, VENDAS_POS);
    }

    private static byte[] linha(Set<Modulo> direito, Set<Modulo> desligados, Set<Modulo> usados) {
        var estados = EstadoDosModulos.calcular(direito, desligados, usados);
        var letras = new StringBuilder();
        for (var m : Modulo.values()) letras.append(String.valueOf(estados.get(m)).charAt(0));
        return letras.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static Set<Modulo> digitos(int caso, int bit) {
        var s = EnumSet.noneOf(Modulo.class);
        for (int i = 0; i < 7; i++)
            if ((caso >> 3 * i + bit & 1) == 1) {
                s.add(LIGADOS_ENTRE_SI.get(i));
                s.add(INDEPENDENTES.get(i));
            }
        return s;
    }

    private static Set<Modulo> mascara(int n) {
        var s = EnumSet.noneOf(Modulo.class);
        for (var m : Modulo.values()) if (m != NUCLEO && (n >> m.ordinal() - 1 & 1) == 1) s.add(m);
        return s;
    }

    private static String esperado(String parte) {
        return JsonMapper.shared().readTree(EstadoDosModulosTest.class.getResourceAsStream("/licenciamento/estados-4362766.json")).get(parte).asString();
    }
}
