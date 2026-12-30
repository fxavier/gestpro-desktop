package mz.gestpro.nucleo.series;

import static mz.gestpro.contratos.CodigoErro.DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE;
import static mz.gestpro.contratos.CodigoErro.NAO_ENCONTRADO;
import static mz.gestpro.contratos.CodigoErro.SEM_PERMISSAO;
import static mz.gestpro.contratos.CodigoErro.SEM_PROVA;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static mz.gestpro.contratos.CodigoErro.SERIE_NAO_ENCONTRADA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.CenarioDeReposicao;
import mz.gestpro.PostosDeTeste;
import org.junit.jupiter.api.Test;

/** Provas 1 a 4 das séries (desenho, C.3): repor uma cópia nunca faz sair o mesmo número duas vezes. */
class RestauroDasSeriesTest extends CenarioDeReposicao {
    @Test
    void comORegistoEmDiaContinuaDoUltimoNumeroQueSaiu() throws Exception {
        emitir(5);
        var copia = copiar();
        assertThat(emitir(3)).last().isEqualTo("FAT/2027/000008");
        var registado = registo();
        repor(copia);

        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        var s = situacao();
        assertThat(s.get("situacao").asString()).isEqualTo("POR_CONFIRMAR");
        assertThat(s.get("motivo").asString()).isEqualTo("REPOSICAO");
        assertThat(s.get("copiaDe").asString()).startsWith("2027-01-15T09:00");
        assertThat(s.get("podeContinuar").asBoolean()).isTrue();
        assertThat(s.get("series").valueStream().filter(l -> l.get("serie").asString().equals("FAT/2027")).findFirst().orElseThrow().toString())
            .isEqualTo("{\"serie\":\"FAT/2027\",\"encerrada\":false,\"base\":5,\"registo\":8}");
        assertThat(registo()).as("nem o arranque nem a recusa tocam na prova").isEqualTo(registado);

        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        var nono = emitir(fatura());
        assertThat(nono.texto("numero")).isEqualTo("FAT/2027/000009");
        assertThat(pedirBytes("/faturas/" + nono.texto("id") + "/pdf", admin).estado()).as("o hash do 9 confere com o do 8, que se perdeu").isEqualTo(200);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000010");
        assertThat(integridade().toString()).isEqualTo("{\"verificadas\":7,\"perdidos\":[{\"desde\":\"FAT/2027/000006\",\"ate\":\"FAT/2027/000008\"}],\"falhas\":[]}");

        assertThat(decidir("CONTINUAR").codigo()).as("já não há o que decidir").isEqualTo(NAO_ENCONTRADO);
        for (var sql : List.of("UPDATE restauro SET decisao = 'ENCERRAR'", "DELETE FROM restauro", "TRUNCATE restauro", "UPDATE serie_lacuna SET ate = 7", "DELETE FROM registo_externo"))
            assertThatThrownBy(() -> naBase(b -> b.execute(sql))).as(sql).isInstanceOf(RuntimeException.class);
    }

    /** O mesmo sem a ferramenta: a base recuou e ninguém o disse. */
    @Test
    void umaReposicaoFeitaAMaoTambemSeDescobre() {
        emitir(2);
        var copia = copiar();
        emitir(1);
        reporAMao(copia);
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).codigo()).as("bloqueia todos os tipos").isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(situacao().get("motivo").asString()).isEqualTo("BASE_ATRASADA");
        assertThat(pedir("POST", "/series/decisao", entrarComo("OPERADOR"), Map.of("decisao", "CONTINUAR")).codigo()).isEqualTo(SEM_PERMISSAO);
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000004");

        // Repor outra vez a mesma cópia: a lacuna recalcula-se inteira.
        repor(copia);
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000005");
        assertThat(integridade().get("perdidos").toString()).isEqualTo("[{\"desde\":\"FAT/2027/000003\",\"ate\":\"FAT/2027/000004\"}]");
        assertThat(integridade().get("falhas")).isEmpty();
    }

    /** Prova 2. Com um sufixo sequencial, a segunda reposição voltava a abrir a mesma série. */
    @Test
    void semRegistoEncerraENenhumNumeroSeRepeteMesmoRepondoDuasVezesAMesmaCopia() throws Exception {
        var sairam = new ArrayList<>(emitir(2));
        var antiga = pedir("GET", "/faturas", admin, null).corpo().get("itens").get(0).get("id").asString();
        var copia = copiar();
        sairam.addAll(emitir(2));
        for (int vez = 0; vez < 2; vez++) {
            parar();
            Files.delete(ficheiroDoRegisto());
            repor(copia);
            assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
            assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
            assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
            assertThat(pedirBytes("/faturas/" + antiga + "/pdf", admin).estado()).as("os documentos continuam acessíveis").isEqualTo(200);
            assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
            var novas = emitir(2);
            assertThat(novas.getFirst()).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
            sairam.addAll(novas);
        }
        assertThat(sairam).doesNotHaveDuplicates();
        assertThat(integridade().get("falhas")).isEmpty();
        assertThatThrownBy(() -> naBase(b -> b.execute("UPDATE serie_documento SET proximo_numero = proximo_numero + 1 WHERE prefixo = 'FAT'"))).hasMessageContaining("encerrada");
        assertThatThrownBy(() -> naBase(b -> b.execute("UPDATE serie_documento SET encerrada_em = NULL, encerrada_por = NULL WHERE prefixo = 'FAT'"))).hasMessageContaining("encerrada");
    }

    /** Prova 3: a cópia do registo no destino pode estar parada no tempo. Só o ficheiro local prova. */
    @Test
    void aCopiaDoRegistoNoutroSitioNaoProva() throws Exception {
        emitir(2);
        var copia = copiar();
        Files.createDirectories(pasta.resolve("destino"));
        Files.copy(ficheiroDoRegisto(), pasta.resolve("destino/registo-series.json"));
        parar();
        Files.delete(ficheiroDoRegisto());
        repor(copia);
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(ficheiroDoRegisto()).as("recusar não cria uma prova").doesNotExist();
    }

    /** Prova 4, sem registo: a cópia de Dezembro não sabe que Janeiro já emitiu. */
    @Test
    void depoisDaPassagemDeAnoSemRegistoNaoNasceOPrefixoSimples() throws Exception {
        var copia = passarOAno();
        parar();
        Files.delete(ficheiroDoRegisto());
        repor(copia);
        admin = entrar("admin");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(emitir(fatura("dataEmissao", relogio.agora.minus(Duration.ofDays(1)))).codigo()).as("antes do dia da decisão").isEqualTo(DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE);
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2028/000001");
        assertThat(naBase(b -> b.fetchValues("SELECT DISTINCT prefixo || '/' || ano FROM serie_documento WHERE encerrada_em IS NULL AND tipo = 'FATURA' ORDER BY 1")).toString())
            .matches("\\[FAT-(....)/2028, FAT-\\1/2029]");

        // Só dois anos depois volta o prefixo simples.
        relogio.agora = em("2029-02-01T10:00:00Z");
        licenciarAte(3);
        assertThat(numero(fatura())).startsWith("FAT-");
        relogio.agora = em("2030-01-02T10:00:00Z");
        licenciarAte(4);
        assertThat(numero(fatura())).isEqualTo("FAT/2030/000001");
    }

    /** Prova 4, com registo: ele tem uma série que a base não conhece. */
    @Test
    void depoisDaPassagemDeAnoComRegistoASerieNaoComecaDoZero() {
        var copia = passarOAno();
        reporAMao(copia);
        admin = entrar("admin");
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(situacao().get("series").toString()).contains("{\"serie\":\"FAT/2028\",\"encerrada\":false,\"registo\":2}");
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2028/000003");
        assertThat(integridade().get("falhas")).isEmpty();
    }

    /** Emite 2 num ano, copia, e emite 2 no ano seguinte. */
    private String passarOAno() {
        relogio.agora = em("2027-05-31T10:00:00Z");
        admin = entrar("admin");
        emitir(2);
        var copia = copiar();
        relogio.agora = em("2028-01-03T10:00:00Z");
        licenciarAte(2);
        assertThat(emitir(2)).last().isEqualTo("FAT/2028/000002");
        return copia;
    }

    private void licenciarAte(int revisao) {
        admin = entrar("admin");
        var ficheiro = emissor.licenca(instalacao, revisao, relogio.agora, relogio.agora.plus(Duration.ofDays(200)), this::alterarLicenca);
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
    }

    /** Encerrar por escolha, com prova: o que se perdeu fica escrito, e uma cópia anterior à decisão não a desfaz. */
    @Test
    void umaCopiaAnteriorAoEncerramentoNaoReabreASerie() {
        emitir(2);
        var antes = copiar();
        emitir(1);
        reporAMao(antes);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(integridade().get("perdidos").toString()).isEqualTo("[{\"desde\":\"FAT/2027/000003\",\"ate\":\"FAT/2027/000003\"}]");
        var nova = serie(numero(fatura()));
        assertThat(nova).matches("FAT-..../2027");
        assertThat(registo().get("FAT/2027").get("encerrada").asBoolean()).isTrue();

        reporAMao(antes);
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo(nova + "/000002");
        assertThat(integridade().get("falhas")).isEmpty();
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
    }

    /** Os números são os mesmos e os documentos não: duas histórias. Só se resolve encerrando. */
    @Test
    void duasHistoriasDiferentesSoSeResolvemEncerrando() throws Exception {
        emitir(2);
        var copia = copiar();
        var deEntao = Files.readAllBytes(ficheiroDoRegisto());
        emitir(1);
        parar();
        var meu = Files.readAllBytes(ficheiroDoRegisto());
        // A mesma máquina, voltada atrás por inteiro (base e registo): continua sem se saber e emite outro número 3.
        base = novaBase(copia);
        Files.write(ficheiroDoRegisto(), deEntao);
        arrancar();
        assertThat(numero(fatura("observacoes", "Outra história"))).isEqualTo("FAT/2027/000003");
        numero(fatura());
        parar();
        Files.write(ficheiroDoRegisto(), meu);
        arrancar();

        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_DIVERGENTE");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).startsWith("FAT-");
        assertThat(noRegisto("FAT/2027")).isEqualTo(4);
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
    }

    /** Um registo estragado, ou de outra máquina, vale o mesmo que nenhum. */
    @Test
    void umRegistoIlegivelOuDeOutraInstalacaoBloqueia() throws Exception {
        emitir(1);
        var bom = Files.readString(ficheiroDoRegisto());
        for (var mau : List.of("", "{", "null", "[]", "{\"versao\":1}", bom.replace("\"versao\":1", "\"versao\":2"), bom.replaceFirst("GP-....", "GP-XXXX"), bom.replace("\"FAT/2027\"", "\"XYZ/2027\""),
            bom.replace("\"ultimo\":1", "\"ultimo\":null"))) {
            assertThat(mau).isNotEqualTo(bom);
            Files.writeString(ficheiroDoRegisto(), mau);
            assertThat(emitir(fatura()).codigo()).as(mau).isEqualTo(SERIES_POR_CONFIRMAR);
            assertThat(situacao().get("motivo").asString()).as(mau).isEqualTo("REGISTO_EM_FALTA");
            assertThat(decidir("CONTINUAR").codigo()).as(mau).isEqualTo(SEM_PROVA);
            assertThat(Files.readString(ficheiroDoRegisto())).as("não se escreve por cima").isEqualTo(mau);
        }
        Files.writeString(ficheiroDoRegisto(), bom);
        assertThat(numero(fatura())).as("o ficheiro certo voltou").isEqualTo("FAT/2027/000002");

        // Se faltava ao arrancar, fica por decidir mesmo que volte; mas já se pode continuar.
        parar();
        bom = Files.readString(ficheiroDoRegisto());
        Files.delete(ficheiroDoRegisto());
        arrancar();
        Files.writeString(ficheiroDoRegisto(), bom);
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000003");
    }

    /** Noutra máquina e em Leitura: decide-se na mesma, e só depois se emite com a Licença nova. */
    @Test
    void noutraMaquinaDecideSeEmLeitura() {
        emitir(2);
        var copia = copiar();
        parar();
        var segredo = PostosDeTeste.principal(dados);
        dados = pasta.resolve("outra-maquina").toString();
        PostosDeTeste.principal(dados, segredo);
        repor(copia);
        admin = entrar("admin");
        assertThat(pedir("GET", "/licenca", admin, null).texto("situacao")).isEqualTo("LEITURA");
        assertThat(ficheiroDoRegisto()).as("não se cria a partir de uma cópia").doesNotExist();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        licenciarAte(1);
        assertThat(numero(fatura())).startsWith("FAT-");
    }

    @Test
    void doisPedidosDeDecisaoAoMesmoTempoDaoUmaSo() throws Exception {
        emitir(1);
        parar();
        Files.delete(ficheiroDoRegisto());
        arrancar();
        var respostas = aoMesmoTempo(4, i -> decidir("ENCERRAR"));
        assertThat(respostas.stream().map(R::estado).sorted().toList()).containsExactly(204, 404, 404, 404);
        assertThat(contar("restauro")).isEqualTo(1);
        assertThat(emitir(fatura("dataEmissao", em("2026-12-31T10:00:00Z"), "id", UUID.randomUUID())).codigo()).isEqualTo(SERIE_NAO_ENCONTRADA);
    }
}
