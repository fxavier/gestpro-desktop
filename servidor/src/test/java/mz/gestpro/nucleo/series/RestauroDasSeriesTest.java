package mz.gestpro.nucleo.series;

import static mz.gestpro.contratos.CodigoErro.DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE;
import static mz.gestpro.contratos.CodigoErro.NAO_ENCONTRADO;
import static mz.gestpro.contratos.CodigoErro.SEM_PERMISSAO;
import static mz.gestpro.contratos.CodigoErro.SEM_PROVA;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static mz.gestpro.contratos.CodigoErro.SERIE_INCOMPLETA;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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

    @Test
    void comAsSeriesPorDecidirNaoSeFechaUmMes() throws Exception {
        emitir(1);
        var copia = copiar();
        emitir(1);
        repor(copia);
        assertThat(impedimentosDeDezembro()).contains("SERIES_POR_CONFIRMAR");
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(impedimentosDeDezembro()).containsExactly("IVA_POR_APURAR", "INTEGRIDADE_POR_VERIFICAR");
    }

    private List<String> impedimentosDeDezembro() {
        return pedir("GET", "/contabilidade/periodos/2026-12", admin, null).corpo().get("impedimentos").valueStream().map(i -> i.get("codigo").asString()).toList();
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
            .matches("\\[FAT-(....)/2027, FAT-\\1/2028, FAT-\\1/2029]");

        // As que nascerem depois herdam o nome: o prefixo simples não volta.
        relogio.agora = em("2029-02-01T10:00:00Z");
        licenciarAte(3);
        assertThat(numero(fatura())).startsWith("FAT-");
        relogio.agora = em("2030-01-02T10:00:00Z");
        licenciarAte(4);
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2030/000001");
    }

    /** Decidido com o relógio em 2031, FAT/2028 ficava por abrir e, acertado o relógio, nascia outra vez do 1. */
    @Test
    void comORelogioAdiantadoAoEncerrarNenhumAnoFicaPorProteger() throws Exception {
        var copia = passarOAno();
        parar();
        Files.delete(ficheiroDoRegisto());
        relogio.agora = em("2031-01-03T10:00:00Z");
        repor(copia);
        admin = entrar("admin");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        relogio.agora = em("2028-01-04T10:00:00Z");
        admin = entrar("admin");
        assertThat(pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, relogio.agora))).estado()).isLessThan(300);
        licenciarAte(3);
        assertThat(numero(fatura())).as("a data mínima deste ano não é 2031").matches("FAT-[2-9A-HJ-NP-Z]{4}/2028/000001");
        assertThat(numero(fatura("dataEmissao", em("2027-12-30T10:00:00Z")))).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
        assertThat(emitir(fatura("dataEmissao", em("2027-05-30T10:00:00Z"))).codigo()).as("antes do último que se conhece desse ano").isEqualTo(DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE);
    }

    /** O simétrico: relógio atrasado, e uma cópia que não conhece série nenhuma. */
    @Test
    void comORelogioAtrasadoENenhumaSerieNaCopiaTambemNaoNasceOPrefixoSimples() throws Exception {
        var copia = copiar();
        relogio.agora = em("2029-02-01T10:00:00Z");
        licenciarAte(2);
        assertThat(numero(fatura())).isEqualTo("FAT/2029/000001");
        parar();
        Files.delete(ficheiroDoRegisto());
        relogio.agora = INICIO;
        repor(copia);
        admin = entrar("admin");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        relogio.agora = em("2029-02-02T10:00:00Z");
        licenciarAte(3);
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2029/000001");
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).texto("numero")).startsWith("ND-");
    }

    /** Todas as linhas da tabela «Quando não batem certo», e as misturas que duas histórias permitem. */
    @Test
    void encerrarNuncaFalhaPeloEstadoDasSeries() throws Exception {
        var vazia = copiar();
        emitir(2);
        var dois = copiar();
        var r2 = Files.readString(ficheiroDoRegisto());
        emitir(2);
        var quatro = copiar();
        var r4 = Files.readString(ficheiroDoRegisto());
        // A outra história, a partir da mesma cópia: os mesmos números, mais tarde.
        parar();
        base = novaBase(dois);
        Files.writeString(ficheiroDoRegisto(), r2);
        arrancar();
        relogio.agora = relogio.agora.plus(Duration.ofDays(2));
        admin = entrar("admin");
        numero(fatura("observacoes", "Outra"));
        var outraDeTres = copiar();
        emitir(2);
        var outraDeCinco = copiar();

        var sairam = new ArrayList<String>();
        encerrarCom("iguais", quatro, r4, sairam);
        parar();
        var encerrada = novaBase(base);
        var rEncerrada = Files.readString(ficheiroDoRegisto());
        encerrarCom("registo atrasado", quatro, r2, sairam);
        encerrarCom("registo atrasado, outro hash", outraDeCinco, r4, sairam);
        encerrarCom("registo à frente", dois, r4, sairam);
        encerrarCom("registo à frente com data anterior", outraDeTres, r4, sairam);
        encerrarCom("série que a base não conhece", vazia, r4, sairam);
        encerrarCom("sem registo", dois, null, sairam);
        parar();
        var outraEncerrada = novaBase(base);
        encerrarCom("sem registo nem séries", vazia, null, sairam);
        encerrarCom("ilegível", dois, "{", sairam);
        encerrarCom("de outra Instalação", dois, r4.replaceFirst("GP-....", "GP-XXXX"), sairam);
        encerrarCom("sem hash", dois, r4.replaceAll("\"hash(Completo)?\":\"[^\"]*\",", ""), sairam);
        encerrarCom("encerrada no registo", dois, rEncerrada, sairam);
        encerrarCom("encerrada na base", encerrada, r4, sairam);
        encerrarCom("encerrada no registo, outra história", outraDeCinco, rEncerrada, sairam);
        encerrarCom("encerradas dos dois lados com nomes diferentes", outraEncerrada, rEncerrada, sairam);
        assertThat(sairam).hasSize(15).doesNotHaveDuplicates();
    }

    private void encerrarCom(String caso, String copia, String ficheiro, List<String> sairam) throws Exception {
        parar();
        if (ficheiro == null) Files.deleteIfExists(ficheiroDoRegisto());
        else Files.writeString(ficheiroDoRegisto(), ficheiro);
        repor(copia);
        admin = entrar("admin");
        var r = decidir("ENCERRAR");
        assertThat(r.estado()).as("%s: %s", caso, r.corpo()).isEqualTo(204);
        var numero = numero(fatura());
        assertThat(numero).as(caso).startsWith("FAT-");
        sairam.add(numero);
        assertThat(situacao().get("situacao").asString()).as(caso).isEqualTo("EM_DIA");
        assertThat(integridade().get("falhas")).as(caso).isEmpty();
    }

    /** O registo está à frente e parecia provar, mas a base tem documentos mais recentes do que ele: são duas histórias. */
    @Test
    void umRegistoAFrenteComDataAnteriorADaBaseNaoProva() throws Exception {
        emitir(1);
        var copia = copiar();
        var deEntao = Files.readAllBytes(ficheiroDoRegisto());
        emitir(2);
        parar();
        var meu = Files.readAllBytes(ficheiroDoRegisto());
        base = novaBase(copia);
        Files.write(ficheiroDoRegisto(), deEntao);
        arrancar();
        relogio.agora = relogio.agora.plus(Duration.ofDays(2));
        admin = entrar("admin");
        assertThat(numero(fatura("observacoes", "Outra"))).isEqualTo("FAT/2027/000002");
        parar();
        Files.write(ficheiroDoRegisto(), meu);
        arrancar();
        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_DIVERGENTE");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).startsWith("FAT-");
    }

    /** Base e registo recuados à mão, os dois: ninguém os apanha a comparar, mas o documento ainda lá está. */
    @Test
    void comABaseEORegistoRecuadosJuntosNaoSeEmitePorCimaDeUmDocumento() throws Exception {
        emitir(1);
        var deEntao = Files.readAllBytes(ficheiroDoRegisto());
        emitir(1);
        aAdulterar("UPDATE serie_documento s SET proximo_numero = 2, ultimo_hash = f.hash, ultimo_hash_completo = f.hash_completo FROM fatura f WHERE f.serie = s.id AND f.sequencia = 1");
        Files.write(ficheiroDoRegisto(), deEntao);
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIE_INCOMPLETA);
        assertThat(contar("fatura")).isEqualTo(2);
    }

    /** O que faria quem tem a palavra-passe da base: chamar «perdido no restauro» a um documento que apagou. */
    @Test
    void umaLacunaInventadaEUmaFalha() {
        emitir(5);
        var lacuna = "INSERT INTO serie_lacuna SELECT serie, %d, %d, hash, hash_completo, emitida_por, now() FROM fatura WHERE sequencia = %2$d";
        aAdulterar(lacuna.formatted(3, 3), "CREATE TEMP TABLE l AS SELECT id, lancamento FROM fatura WHERE sequencia = 3", "DELETE FROM fatura_linha WHERE fatura IN (SELECT id FROM l)",
            "DELETE FROM fatura WHERE sequencia = 3", "DELETE FROM partida WHERE lancamento IN (SELECT lancamento FROM l)", "DELETE FROM lancamento WHERE id IN (SELECT lancamento FROM l)");
        assertThat(falhas()).contains("FAT/2027/000003 LACUNA_NAO_BATE", "FAT/2027/000003 NUMERO_EM_FALTA");
        assertThat(integridade().has("perdidos")).isFalse();

        // Com uma decisão a condizer, mas por cima de um documento que existe.
        naBase(b -> {
            b.execute("INSERT INTO restauro (id, motivo, detectado_em) VALUES (gen_random_uuid(), 'BASE_ATRASADA', now())");
            b.execute("UPDATE restauro SET decisao = 'CONTINUAR', decidido_em = '2027-01-16T10:00:00Z', decidido_por = (SELECT emitida_por FROM fatura LIMIT 1)");
            return b.execute("INSERT INTO serie_lacuna SELECT serie, 5, 5, hash, hash_completo, emitida_por, '2027-01-16T10:00:00Z' FROM fatura WHERE sequencia = 5");
        });
        assertThat(falhas()).contains("FAT/2027/000005 LACUNA_NAO_BATE").doesNotContain("FAT/2027/000004 LACUNA_NAO_BATE");
    }

    private List<String> falhas() {
        return integridade().get("falhas").valueStream().map(f -> f.get("numero").asString() + " " + f.get("motivo").asString()).toList();
    }

    private void aAdulterar(String... comandos) {
        naBase(b -> {
            b.execute("SET session_replication_role = replica");
            for (var sql : comandos) b.execute(sql);
            return null;
        });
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
            bom.replace("\"ultimo\":1", "\"ultimo\":null"), bom.replace("\"ultimo\":1", "\"ultimo\":2147483647"), bom.replaceFirst("\"data\":\"[^\"]*\",", ""),
            bom.replaceFirst("\"historia\":\"[^\"]*\",", ""), bom.replaceFirst("\"hash\":\"[^\"]*\",", ""), bom.replaceAll("\"hash(Completo)?\":\"[^\"]*\",", ""))) {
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

    /** O registo que o computador novo criou ao arrancar é de outra história: não prova nada, por mais certo que pareça. */
    @ParameterizedTest
    @CsvSource({"3, true", "3, false", "0, true", "0, false", "1, true"})
    void umComputadorNovoQueJaArrancouNaoProva(int antes, boolean comFerramenta) {
        var sairam = new ArrayList<>(emitir(antes));
        var copia = copiar();
        sairam.addAll(emitir(3));
        computadorNovo();
        if (comFerramenta) repor(copia);
        else reporAMao(copia);
        acertarRelogio(relogio.agora);
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(situacao().get("motivo").asString()).isEqualTo(comFerramenta ? "REPOSICAO" : "REGISTO_DIVERGENTE");
        assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        sairam.addAll(emitir(2));
        assertThat(sairam).doesNotHaveDuplicates();

        // Encerrar deu-lhe uma história sua: a partir daqui já prova.
        var nova = copiar();
        sairam.addAll(emitir(1));
        repor(nova);
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        sairam.addAll(emitir(1));
        assertThat(sairam).doesNotHaveDuplicates();
        assertThat(integridade().get("falhas")).isEmpty();
    }

    /** Na mesma máquina: o registo refez-se ao encerrar, e já não sabe do que uma cópia mais nova perdeu. */
    @Test
    void oRegistoRefeitoAoEncerrarNaoProvaUmaCopiaDeAntes() throws Exception {
        emitir(2);
        var a = copiar();
        acertarRelogio(em("2029-02-01T10:00:00Z"));
        var sairam = new ArrayList<>(emitir(2));
        var c = copiar();
        sairam.addAll(emitir(2));
        parar();
        Files.delete(ficheiroDoRegisto());
        relogio.agora = INICIO.plus(Duration.ofDays(1));
        repor(a);
        admin = entrar("admin");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        relogio.agora = em("2029-02-02T10:00:00Z");
        repor(c);
        acertarRelogio(relogio.agora);
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        sairam.addAll(emitir(2));
        assertThat(sairam).doesNotHaveDuplicates();
    }

    /** Um corte entre gravar o ficheiro e o COMMIT da base, na primeira execução: não há o que decidir. */
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void umCorteAoCriarORegistoNaoPedeDecisao(int documentos) {
        emitir(documentos);
        parar();
        aAdulterar("DELETE FROM registo_externo");
        arrancar();
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(numero(fatura())).isEqualTo("FAT/2027/00000" + (documentos + 1));
        var copia = copiar();
        emitir(1);
        repor(copia);
        assertThat(decidir("CONTINUAR").estado()).as("a base ficou com a história do ficheiro").isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/00000" + (documentos + 3));
    }

    /** A segunda defesa: ao registo de uma base sã falta no máximo o último número de cada série. */
    @Test
    void umRegistoAntigoPostoAMaoNaoProva() throws Exception {
        emitir(1);
        var um = Files.readAllBytes(ficheiroDoRegisto());
        emitir(1);
        var dois = Files.readAllBytes(ficheiroDoRegisto());
        Files.write(ficheiroDoRegisto(), um);
        assertThat(situacao().get("situacao").asString()).as("falta só o último: pode ter sido um corte").isEqualTo("ATRASADO");
        emitir(1);
        Files.write(ficheiroDoRegisto(), um);
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_DIVERGENTE");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);

        // Depois de uma reposição, nem o último pode faltar.
        parar();
        var copia = novaBase(base);
        Files.write(ficheiroDoRegisto(), dois);
        repor(copia);
        assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
    }

    /** O número está no registo, mas é de outra fatura: entregá-la dava dois papéis com o mesmo número. */
    @Test
    void oPdfDeUmDocumentoQueNaoEODoRegistoNaoSai() throws Exception {
        emitir(1);
        var copia = copiar();
        var um = Files.readAllBytes(ficheiroDoRegisto());
        var retida = emitir(fatura("observacoes", "Ficou por registar"));
        assertThat(retida.texto("numero")).isEqualTo("FAT/2027/000002");
        parar();
        var primeira = base;
        base = novaBase(copia);
        Files.write(ficheiroDoRegisto(), um);
        arrancar();
        assertThat(numero(fatura("observacoes", "A que saiu"))).isEqualTo("FAT/2027/000002");
        parar();
        base = primeira;
        arrancar();
        assertThat(pedirBytes("/faturas/" + retida.texto("id") + "/pdf", admin).estado()).isEqualTo(409);
    }

    /** Uma série atrás e outra à frente são duas histórias, mesmo que só por um. */
    @Test
    void umaSerieAtrasEOutraAFrenteNaoProva() throws Exception {
        emitir(1);
        var copia = copiar();
        var um = Files.readAllBytes(ficheiroDoRegisto());
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).estado()).isEqualTo(201);
        var comNota = Files.readAllBytes(ficheiroDoRegisto());
        parar();
        base = novaBase(copia);
        Files.write(ficheiroDoRegisto(), um);
        arrancar();
        emitir(1);
        parar();
        Files.write(ficheiroDoRegisto(), comNota);
        arrancar();
        assertThat(situacao().get("motivo").asString()).isEqualTo("REGISTO_DIVERGENTE");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
    }

    /** Sem saída, eram dez meses sem facturar. */
    @Test
    void encerrarComORelogioAdiantadoNoMesmoAnoTemSaida() throws Exception {
        var sairam = new ArrayList<>(emitir(2));
        parar();
        Files.delete(ficheiroDoRegisto());
        relogio.agora = em("2027-11-20T10:00:00Z");
        arrancar();
        admin = entrar("admin");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(situacao().has("soEncerrar")).isFalse();
        assertThat(decidir("ENCERRAR").codigo()).as("com o relógio como estava, não há o que decidir").isEqualTo(NAO_ENCONTRADO);
        acertarRelogio(em("2027-01-16T10:00:00Z"));
        assertThat(emitir(fatura()).codigo()).isEqualTo(DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE);
        assertThat(situacao().get("situacao").asString()).isEqualTo("EM_DIA");
        assertThat(situacao().path("soEncerrar").asString("")).isEqualTo("RELOGIO_ADIANTADO");
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(situacao().has("soEncerrar")).isFalse();
        sairam.addAll(emitir(2));
        assertThat(sairam).doesNotHaveDuplicates();
        assertThat(decidir("ENCERRAR").codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(integridade().get("falhas")).isEmpty();
    }

    /** O tipo com documentos de datas futuras não se solta encerrando: cada tentativa só abria mais catorze séries. */
    @Test
    void oQueSeEmitiuComORelogioAdiantadoNaoPedeParaEncerrarSemFim() throws Exception {
        emitir(2);
        relogio.agora = em("2027-06-20T10:00:00Z");
        admin = entrar("admin");
        emitir(1);
        parar();
        Files.delete(ficheiroDoRegisto());
        arrancar();
        admin = entrar("admin");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        acertarRelogio(em("2027-01-16T10:00:00Z"));
        assertThat(situacao().path("soEncerrar").asString("")).as("os outros tipos ainda se soltam").isEqualTo("RELOGIO_ADIANTADO");
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).codigo()).isEqualTo(DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);

        var series = contar("serie_documento");
        assertThat(situacao().has("soEncerrar")).isFalse();
        assertThat(decidir("ENCERRAR").codigo()).isEqualTo(NAO_ENCONTRADO);
        assertThat(contar("serie_documento")).isEqualTo(series);
        assertThat(pedir("POST", "/notas-debito", admin, notaDeDebito()).estado()).isEqualTo(201);
        assertThat(emitir(fatura()).codigo()).as("a data mínima é regra fiscal").isEqualTo(DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE);
        acertarRelogio(em("2027-06-20T11:00:00Z"));
        emitir(1);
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
