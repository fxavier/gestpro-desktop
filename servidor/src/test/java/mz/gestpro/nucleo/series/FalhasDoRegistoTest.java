package mz.gestpro.nucleo.series;

import static mz.gestpro.contratos.CodigoErro.ERRO_INTERNO;
import static mz.gestpro.contratos.CodigoErro.REGISTO_DE_SERIES_INDISPONIVEL;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import mz.gestpro.CenarioDeReposicao;
import mz.gestpro.ServidorQuePara;
import org.junit.jupiter.api.Test;

/** Provas 5 a 8 das séries (desenho, C.3): COMMIT, depois registo, depois resposta. */
class FalhasDoRegistoTest extends CenarioDeReposicao {
    /** Um gatilho diferido como os que conferem o equilíbrio: a recusa só aparece no COMMIT. */
    private void commitQueFalha() {
        naBase(b -> b.execute("""
            CREATE FUNCTION falhar_no_commit() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN IF NEW.observacoes = 'falha no COMMIT' THEN RAISE EXCEPTION 'falha de teste'; END IF; RETURN NULL; END $$;
            CREATE CONSTRAINT TRIGGER falha_de_teste AFTER INSERT ON fatura DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION falhar_no_commit()"""));
    }

    /** Prova 5, e a que a prova 8 tem de fazer falhar: com o registo antes do COMMIT, ele avançava sem documento. */
    @Test
    void umCommitQueFalhaNaoAvancaORegisto() {
        commitQueFalha();
        numero(fatura());
        assertThat(noRegisto("FAT/2027")).isEqualTo(1);
        assertThat(emitir(fatura("observacoes", "falha no COMMIT")).codigo()).isEqualTo(ERRO_INTERNO);
        assertThat(noRegisto("FAT/2027")).isEqualTo(1);
        assertThat(numero(fatura())).as("nem alarme falso, nem número gasto").isEqualTo("FAT/2027/000002");
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
    }

    @Test
    void semConseguirGravarORegistoNadaSaiAteEleSePoderEscrever() {
        numero(fatura());
        var fatura = fatura();
        disco.falha = () -> true;
        var r = emitir(fatura);
        assertThat(r.estado()).isEqualTo(503);
        assertThat(r.codigo()).isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        assertThat(r.corpo().get("detalhes").has("emitido")).as("diz que o documento foi emitido").isTrue();
        assertThat(contar("fatura")).isEqualTo(2);
        assertThat(noRegisto("FAT/2027")).isEqualTo(1);
        assertThat(situacao().get("situacao").asString()).isEqualTo("ATRASADO");

        assertThat(pedirBytes("/faturas/" + fatura.get("id") + "/pdf", admin).codigo()).as("não se entrega").isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        assertThat(emitir(fatura).codigo()).as("nem repetindo").isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        var outra = emitir(fatura());
        assertThat(outra.codigo()).isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        assertThat(outra.corpo().has("detalhes")).as("esta não foi emitida").isFalse();
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).codigo()).as("nem noutra série").isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        assertThat(contar("fatura")).isEqualTo(2);
        var primeira = pedir("GET", "/faturas", admin, null).corpo().get("itens").valueStream().filter(f -> f.get("numero").asString().endsWith("1")).findFirst().orElseThrow();
        assertThat(pedirBytes("/faturas/" + primeira.get("id").asString() + "/pdf", admin).estado()).as("o que já está no registo entrega-se").isEqualTo(200);

        disco.falha = () -> false;
        assertThat(emitir(fatura).texto("numero")).as("repetir acerta-o e devolve o mesmo").isEqualTo("FAT/2027/000002");
        assertThat(noRegisto("FAT/2027")).isEqualTo(2);
        assertThat(pedirBytes("/faturas/" + fatura.get("id") + "/pdf", admin).estado()).isEqualTo(200);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000003");
    }

    @Test
    void comPoucoEspacoRecusaAntesDeGastarNumero() {
        numero(fatura());
        disco.livre = 100L << 20;
        var r = emitir(fatura());
        assertThat(r.codigo()).isEqualTo(REGISTO_DE_SERIES_INDISPONIVEL);
        assertThat(r.corpo().has("detalhes")).isFalse();
        assertThat(contar("fatura")).isEqualTo(1);
        disco.livre = Long.MAX_VALUE;
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000002");
    }

    /** O primeiro arranque sem espaço não impede a consulta, e a emissão volta sem reiniciar. */
    @Test
    void oRegistoCriaSeQuandoHouverEspaco() throws Exception {
        parar();
        // Uma Instalação que ainda não o tinha criado: base vazia e pasta nova.
        base = novaBase("");
        dados = pasta.resolve("nova").toString();
        disco.falha = () -> true;
        arrancar();
        assertThat(pedir("GET", "/arranque", null, null).estado()).isEqualTo(200);
        assertThat(ficheiroDoRegisto()).doesNotExist();
        disco.falha = () -> false;
        assertThat(pedir("GET", "/arranque", null, null).estado()).isEqualTo(200);
        assertThat(Files.exists(ficheiroDoRegisto())).isTrue();
    }

    /** Prova 6: um processo verdadeiro, morto à força com o COMMIT feito e o registo por escrever. */
    @Test
    void mortoEntreOCommitEORegistoAcertaAoArrancar() throws Exception {
        emitir(2);
        parar();
        var fatura = fatura();
        try (var outro = ServidorQuePara.arrancar(base, dados, emissor.chaves(), relogio.agora, pasta)) {
            porto = outro.porto();
            outro.pararNoProximoRegisto();
            var pedido = Thread.ofVirtual().start(() -> {
                try {
                    emitir(fatura);
                } catch (IllegalStateException cortado) {
                    // O processo morre com o pedido por responder.
                }
            });
            outro.esperarQuePare();
            assertThat(contar("fatura")).as("o COMMIT está feito").isEqualTo(3);
            outro.matar();
            pedido.join(30_000);
        }
        assertThat(noRegisto("FAT/2027")).isEqualTo(2);

        arrancar();
        assertThat(noRegisto("FAT/2027")).as("ao arrancar, avança sozinho").isEqualTo(3);
        assertThat(emitir(fatura).texto("numero")).isEqualTo("FAT/2027/000003");
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000004");
        assertThat(integridade().get("falhas")).isEmpty();
    }

    /** Prova 7. Em cada resposta boa, o número já está no ficheiro; e o ficheiro nunca anda para trás. */
    @Test
    void oitoPostosComFalhasAoAcasoNuncaRecebemUmNumeroQueNaoEstejaNoRegisto() throws Exception {
        commitQueFalha();
        numero(fatura()); // cria as séries sem corrida pelo primeiro cliente
        var semente = System.nanoTime();
        var acaso = new Random(semente);
        disco.falha = () -> {
            synchronized (acaso) {
                return acaso.nextInt(5) == 0;
            }
        };
        var respondidos = new ConcurrentLinkedQueue<String>();
        var falhas = new AtomicInteger();
        var pessoas = java.util.stream.IntStream.range(0, 8).mapToObj(i -> entrarComo("GESTOR")).toList();
        aoMesmoTempo(8, posto -> {
            var meu = new Random(semente + posto);
            for (int i = 0; i < 12; i++) {
                var fatura = meu.nextBoolean();
                var pedido = !fatura ? notaDeDebito() : meu.nextInt(6) == 0 ? fatura("observacoes", "falha no COMMIT") : fatura();
                for (int vez = 0; vez < 6; vez++) {
                    var r = pedir("POST", fatura ? "/faturas" : "/notas-debito", pessoas.get(posto), pedido);
                    if (r.estado() == 201) {
                        var numero = r.texto("numero");
                        assertThat(noRegisto(serie(numero))).as("%s, semente %d", numero, semente).isGreaterThanOrEqualTo(sequencia(numero));
                        respondidos.add(numero);
                        break;
                    }
                    falhas.incrementAndGet();
                    assertThat(r.codigo()).as("semente %d: %s", semente, r.corpo()).isIn(REGISTO_DE_SERIES_INDISPONIVEL, ERRO_INTERNO);
                }
            }
            return null;
        });
        disco.falha = () -> false;
        numero(fatura());
        assertThat(falhas.get()).as("houve falhas").isPositive();
        assertThat(respondidos).hasSizeGreaterThan(40).doesNotHaveDuplicates();
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(integridade().get("falhas")).as("sem buracos").isEmpty();
        for (var s : List.of("FAT/2027", "ND/2027"))
            assertThat(noRegisto(s)).isEqualTo(naBase(b -> b.fetchSingle("SELECT proximo_numero - 1 FROM serie_documento WHERE prefixo || '/' || ano = ?", s).get(0, Integer.class)));
    }
}
