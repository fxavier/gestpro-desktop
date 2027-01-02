package mz.gestpro.nucleo.series;

import static mz.gestpro.contratos.CodigoErro.DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE;
import static mz.gestpro.contratos.CodigoErro.LICENCA_EM_FALTA;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import mz.gestpro.CenarioDeReposicao;
import mz.gestpro.PostosDeTeste;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Histórias ao acaso: copiar, repor no mesmo computador, num novo que já arrancou ou num antigo que volta, com e sem
 * ferramenta, com e sem registo, com o relógio certo ou errado, e as duas decisões. Nenhum número respondido se repete, e
 * nunca se fica sem poder emitir.
 */
class HistoriasDasSeriesTest extends CenarioDeReposicao {
    @ParameterizedTest
    @ValueSource(longs = {3, 4})
    void nenhumNumeroRespondidoSeRepete(long semente) throws Exception {
        var acaso = new Random(semente);
        var agora = INICIO;
        var sairam = new ArrayList<String>();
        var copias = new ArrayList<String>();
        var computadores = new ArrayList<>(List.of(dados));
        var passos = new StringBuilder("semente " + semente + ":");
        copias.add(copiar());
        for (int i = 0; i < 12; i++) {
            agora = agora.plus(Duration.ofDays(acaso.nextInt(5) == 0 ? 200 : 1));
            int passo = acaso.nextInt(10);
            if (passo < 3) {
                passos.append(" copia").append(copias.size());
                copias.add(copiar());
            } else {
                int onde = acaso.nextInt(4), qual = acaso.nextInt(copias.size());
                boolean semRegisto = onde > 0 && acaso.nextInt(3) == 0, ferramenta = acaso.nextBoolean();
                relogio.agora = acaso.nextBoolean() ? agora : agora.plus(Duration.ofDays(acaso.nextInt(-900, 1200)));
                if (onde == 0) {
                    computadorNovo();
                    computadores.add(dados);
                } else if (onde == 1) {
                    parar();
                    var segredo = PostosDeTeste.principal(dados);
                    dados = computadores.get(acaso.nextInt(computadores.size()));
                    PostosDeTeste.principal(dados, segredo);
                }
                parar();
                if (semRegisto) Files.deleteIfExists(ficheiroDoRegisto());
                if (ferramenta) repor(copias.get(qual));
                else reporAMao(copias.get(qual));
                admin = entrar("admin");
                passos.append(" repor").append(qual).append(new String[] {"-novo", "-outro", "", ""}[onde]).append(semRegisto ? "-sem" : "").append(ferramenta ? "" : "-à-mão").append('@').append(relogio.agora);
                if (situacao().get("situacao").asString().equals("POR_CONFIRMAR")) {
                    var continua = situacao().get("podeContinuar").asBoolean() && acaso.nextInt(3) > 0;
                    passos.append(continua ? "=continuar" : "=encerrar");
                    var r = decidir(continua ? "CONTINUAR" : "ENCERRAR");
                    if (r.codigo() == LICENCA_EM_FALTA) {
                        // Uma base que nunca numerou, num computador ainda sem Licença: primeiro importa-se.
                        passos.append("-licença");
                        acertarRelogio(relogio.agora);
                        r = decidir("ENCERRAR");
                    }
                    assertThat(r.estado()).as("%s", passos).isEqualTo(204);
                }
            }
            acertarRelogio(agora);
            for (int k = acaso.nextInt(1, 4); k > 0; k--) {
                var pedido = acaso.nextInt(4) == 0 ? notaDeDebito() : fatura();
                var caminho = pedido.containsKey("natureza") ? "/notas-debito" : "/faturas";
                var r = pedir("POST", caminho, admin, pedido);
                if (r.codigo() == DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE) {
                    passos.append(" presa");
                    assertThat(decidir("ENCERRAR").estado()).as("%s", passos).isEqualTo(204);
                    r = pedir("POST", caminho, admin, pedido);
                }
                assertThat(r.estado()).as("%s %s", passos, r.corpo()).isEqualTo(201);
                assertThat(sairam).as("%s", passos).doesNotContain(r.texto("numero"));
                sairam.add(r.texto("numero"));
            }
        }
        assertThat(integridade().get("falhas")).as("%s", passos).isEmpty();
    }
}
