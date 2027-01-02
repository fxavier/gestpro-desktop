package mz.gestpro.nucleo.contabilidade;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import mz.gestpro.TesteDoServidor;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.nucleo.Lancamentos;
import mz.gestpro.nucleo.Lancamentos.Lado;
import mz.gestpro.nucleo.Lancamentos.Lancamento;
import mz.gestpro.nucleo.Lancamentos.Partida;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Os lançamentos das faturas da bancada dão aqui os mesmos números, períodos e balancetes que no gespro. */
@TesteDoServidor
@TestPropertySource(properties = "teste.contexto=paridade-lancamentos") // os balancetes contam tudo o que houver na base
class LancamentosParidadeTest {
    @LocalServerPort int porto;
    @Value("${gestpro.dados}") String dados;
    @Autowired Ficheiros ficheiros;
    @Autowired Lancamentos lancamentos;
    @Autowired PlatformTransactionManager gestor;

    @Test
    void osLancamentosEOsBalancetesSaoOsDoGespro() throws Exception {
        JsonNode bancada;
        try (var ficheiro = getClass().getResourceAsStream("/paridade/fatura-4362766.json")) {
            bancada = JsonMapper.shared().readTree(new String(ficheiro.readAllBytes(), StandardCharsets.UTF_8));
        }
        var esperados = bancada.get("passos").valueStream().filter(p -> p.has("lancamento")).map(p -> p.get("lancamento")).toList();
        assertThat(esperados).hasSize(13);
        assertThat(bancada.get("balancetes")).hasSize(3);

        try (var api = new ApiDeTeste(dados, porto, ficheiros)) {
            for (var esperado : esperados) {
                var obtido = api.consultar("/contabilidade/lancamentos/" + registar(esperado));
                for (var campo : new String[] {"diario", "numero", "periodo", "historico", "valorTotal"})
                    assertThat(obtido.get(campo)).as("%s de %s", campo, esperado).isEqualTo(esperado.get(campo));
                assertThat(Instant.parse(texto(obtido, "data"))).isEqualTo(texto(esperado, "data"));
                assertThat(obtido.get("partidas").valueStream().map(p -> partida(p, "lado")).toList()).isEqualTo(partidas(esperado));
            }
            for (var esperado : bancada.get("balancetes")) {
                var obtido = api.consultar("/contabilidade/balancete?de=" + texto(esperado, "dataInicio") + "&ate=" + texto(esperado, "dataFim"));
                assertThat(obtido.get("contas").valueStream().map(c -> conta(c, "saldoActual")).toList())
                    .isEqualTo(esperado.get("contas").valueStream().map(c -> conta(c, "saldoAtual")).toList());
                assertThat(obtido.get("totalDebitos")).isEqualTo(esperado.get("totalDebitos"));
                assertThat(obtido.get("totalCreditos")).isEqualTo(esperado.get("totalCreditos"));
            }
        }
    }

    private UUID registar(JsonNode l) {
        var data = Instant.parse(texto(l, "data"));
        return new TransactionTemplate(gestor).execute(t -> {
            lancamentos.exigirPeriodoAberto(data, true);
            return lancamentos.registar(new Lancamento(texto(l, "diario"), data, texto(l, "origem"), "FATURA", UUID.randomUUID(), texto(l, "historico"), UUID.randomUUID(), partidas(l)));
        });
    }

    private static List<Partida> partidas(JsonNode lancamento) {
        var partidas = new ArrayList<Partida>();
        for (var p : lancamento.get("partidas")) partidas.add(partida(p, "tipo"));
        return partidas;
    }

    private static Partida partida(JsonNode p, String lado) {
        return new Partida(texto(p, "conta"), Lado.valueOf(texto(p, lado)), new BigDecimal(texto(p, "valor")), texto(p, "historico"));
    }

    private static List<String> conta(JsonNode c, String saldo) {
        return List.of(texto(c, "codigo"), texto(c, "nome"), texto(c, "saldoAnterior"), texto(c, "debitos"), texto(c, "creditos"), texto(c, saldo));
    }

    private static String texto(JsonNode n, String campo) {
        return n.get(campo).asString();
    }
}
