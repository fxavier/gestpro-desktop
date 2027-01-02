package mz.gestpro.copias;

import static mz.gestpro.contratos.CodigoErro.CODIGO_RECUPERACAO_INVALIDO;
import static mz.gestpro.contratos.CodigoErro.COPIAS_SEM_CODIGO;
import static mz.gestpro.contratos.CodigoErro.COPIA_EM_CURSO;
import static mz.gestpro.contratos.CodigoErro.COPIAS_SEM_ESCOLHA;
import static mz.gestpro.contratos.CodigoErro.DESTINO_DAS_COPIAS_INDISPONIVEL;
import static mz.gestpro.contratos.CodigoErro.INSTALACAO_EM_LEITURA;
import static mz.gestpro.contratos.CodigoErro.SEM_PERMISSAO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import mz.gestpro.identidade.Codigo;
import mz.gestpro.nucleo.Reposicoes;
import org.junit.jupiter.api.Test;

/** Provas 9 a 11, 13 e 14 das cópias (desenho, C.1 e C.2), e o que acontece ao destino. */
class CopiasTest extends CenarioDeCopias {
    /** Prova 9. */
    @Test
    void abreComOCodigoEComOOpensslEContinuaAAbrirDepoisDeOTrocar() throws Exception {
        activarCopias();
        emitir(1);
        var antiga = copia();
        assertThat(ficheirosEm(antiga)).extracting(f -> f.getFileName().toString())
            .containsExactlyInAnyOrder("base.cms", "chave.p8", "licenca.cms", "registo-series.json", "manifesto.json");
        var codigo = codigoDeRecuperacao();
        var aberta = openssl(antiga, antiga, codigo);
        assertThat(new String(aberta, 0, 5, StandardCharsets.US_ASCII)).as("um pg_dump -Fc").isEqualTo("PGDMP");
        assertThatThrownBy(() -> openssl(antiga, antiga, "AAAA-BBBB-CCCC-DDDD-EEEE-FFFF")).isInstanceOf(IOException.class);
        var semChave = new ByteArrayOutputStream();
        assertThatThrownBy(() -> CopiaGuardada.abrir(antiga).decifrarBase(Cifra.novoPar().getPrivate(), semChave)).isInstanceOf(Cifra.NaoAbre.class);
        assertThat(semChave.size()).isZero();
        assertThat(abrir(antiga, FORNECEDOR.getPrivate())).as("com a chave do fornecedor, que o cliente autorizou").isEqualTo(aberta);

        assertThat(gerar(Map.of("palavraPasse", PALAVRA_PASSE, "codigoActual", "AAAA-BBBB-CCCC-DDDD-EEEE-FFFF")).codigo()).isEqualTo(CODIGO_RECUPERACAO_INVALIDO);
        var novo = gerar(Map.of("palavraPasse", PALAVRA_PASSE, "codigoActual", codigo.toLowerCase())).texto("codigoRecuperacao");
        var posterior = copia();
        assertThat(openssl(antiga, posterior, novo)).as("a cópia antiga, com a chave da nova").isEqualTo(aberta);
        assertThatThrownBy(() -> openssl(antiga, posterior, codigo)).as("o código antigo já não abre a chave nova").isInstanceOf(IOException.class);
        assertThat(openssl(antiga, antiga, codigo)).isEqualTo(aberta);
    }

    /** A recuperação do acesso também troca o código, e também não pode perder as cópias. */
    @Test
    void recuperarOAcessoMantemAChaveDasCopiasEGerarSemOCodigoCriaOutra() throws Exception {
        activarCopias();
        var antiga = copia();
        var aberta = openssl(antiga, antiga, codigoDeRecuperacao());
        assertThat(recuperar(mz.gestpro.PostosDeTeste.principal(dados), codigoDeRecuperacao()).estado()).isEqualTo(200);
        admin = entrar("admin");
        assertThat(openssl(antiga, copia(), codigoDeRecuperacao())).isEqualTo(aberta);

        var semOAntigo = gerar(Map.of("palavraPasse", PALAVRA_PASSE)).texto("codigoRecuperacao");
        var nova = copia();
        assertThat(openssl(nova, nova, semOAntigo)).startsWith("PGDMP".getBytes(StandardCharsets.US_ASCII));
        assertThatThrownBy(() -> openssl(antiga, nova, semOAntigo)).as("as anteriores só abrem com o código antigo").isInstanceOf(IOException.class);
    }

    /** O gancho corre na mesma transacção: se a chave não muda, o código também não. */
    @Test
    void ouMudamOCodigoEAChaveOuNenhum() {
        var codigo = codigoDeRecuperacao();
        naBase(b -> b.execute("CREATE TRIGGER avaria BEFORE UPDATE ON chave_das_copias EXECUTE FUNCTION recusar_alteracao()"));
        assertThat(gerar(Map.of("palavraPasse", PALAVRA_PASSE, "codigoActual", codigo)).estado()).isEqualTo(500);
        naBase(b -> b.execute("DROP TRIGGER avaria ON chave_das_copias"));
        assertThat(gerar(Map.of("palavraPasse", PALAVRA_PASSE, "codigoActual", codigo)).estado()).as("o código antigo ainda é o que vale").isEqualTo(201);
    }

    /** Prova 10. O fluxo acaba como se tivesse corrido bem: só o código de saída o distingue. */
    @Test
    void sePgDumpMorrerAMeioNaoApareceUmaCopiaNova() {
        activarCopias();
        var boa = copia();
        aoDespejar = p -> {
            p.destroyForcibly();
            try {
                p.waitFor(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
        assertThat(pedirCopia().get("erro").asString()).isEqualTo("PG_DUMP_FALHOU");
        assertThat(noDestino()).containsExactly(boa.getFileName().toString());
        assertThat(estado().get("ultimaCopia").get("pasta").asString()).as("a idade não rejuvenesce").isEqualTo(boa.getFileName().toString());
        assertThat(partes()).isEmpty();
        relogio.agora = relogio.agora.plus(Duration.ofHours(25));
        admin = entrar("admin");
        assertThat(estado().get("atrasada").asBoolean()).isTrue();
        aoDespejar = p -> {};
        copia();
        assertThat(estado().get("atrasada").asBoolean()).isFalse();
    }

    /** Prova 11, e a pen de outra loja. */
    @Test
    void semOFicheiroQueMarcaODestinoNadaSeEscreve() throws Exception {
        assertThat(pedir("PUT", "/copias/chave-do-fornecedor", admin, Map.of("autorizar", false)).estado()).isEqualTo(204);
        Files.createDirectories(destino); // onde a pen estava montada
        relogio.agora = relogio.agora.plus(Duration.ofMinutes(1));
        assertThat(pedir("POST", "/copias", admin, null).codigo()).isEqualTo(DESTINO_DAS_COPIAS_INDISPONIVEL);
        peca(Vigia.class).verificar();
        emitir(1);
        assertThat(ficheirosEm(destino)).isEmpty();
        assertThat(estado().get("ultimaTentativa").get("erro").asString()).isEqualTo("DESTINO_EM_FALTA");
        assertThat(estado().get("destino").get("erro").asString()).isEqualTo("DESTINO_EM_FALTA");

        Files.writeString(destino.resolve(Destino.MARCA), "GP-AAAA-BBBB\n");
        relogio.agora = relogio.agora.plus(Duration.ofMinutes(1));
        peca(Vigia.class).verificar();
        assertThat(ficheirosEm(destino)).hasSize(1);
        assertThat(estado().get("ultimaTentativa").get("erro").asString()).isEqualTo("DESTINO_DE_OUTRA_INSTALACAO");
        assertThat(ferramenta("", "destino", destino.toString()).codigo()).as("nem a ferramenta lhe toca").isEqualTo(10);
        assertThat(numero(fatura())).as("as vendas continuam").isEqualTo("FAT/2027/000002");
    }

    /** A pen sai enquanto se copia: a pasta onde estava montada continua lá, vazia. */
    @Test
    void seODestinoSairAMeioACopiaNaoFicaNoSitioDele() throws Exception {
        activarCopias();
        aoDespejar = p -> {
            try {
                Files.delete(destino.resolve(Destino.MARCA));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        };
        assertThat(pedirCopia().get("erro").asString()).isEqualTo("DESTINO_EM_FALTA");
        assertThat(noDestino()).isEmpty();
        assertThat(partes()).isEmpty();
    }

    @Test
    void comODestinoCheioFalhaDizPorqueEASeguinteLimpaEAcerta() throws Exception {
        activarCopias();
        emitir(1);
        pen.cabem = 20_000;
        assertThat(pedirCopia().get("erro").asString()).isEqualTo("DESTINO_CHEIO");
        assertThat(noDestino()).isEmpty();
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000002");

        pen.cabem = Long.MAX_VALUE;
        var parte = destino.resolve("2027-01-01T000000Z.parte"); // de um corte de energia
        Files.createDirectories(parte);
        Files.writeString(parte.resolve("base.cms.parte"), "a meio");
        copia();
        assertThat(partes()).isEmpty();
    }

    /** Prova 13. */
    @Test
    void aCopiaNaoLevaAsClarasNemAChaveDaInstalacaoNemONuit() throws Exception {
        activarCopias();
        var id = comPdf(emitir(fatura()).texto("id"));
        var copia = copia();
        var chave = Files.readString(Path.of(dados, "chave-instalacao.pem")).lines().filter(l -> !l.startsWith("-----")).toList();
        var local = Files.readString(Path.of(dados, ChavesDasCopias.LOCAL)).lines().filter(l -> !l.startsWith("-----")).toList();
        var nuits = naBase(b -> b.fetchValues("SELECT nuit FROM cliente WHERE nuit IS NOT NULL")).stream().map(Object::toString).toList();
        var titular = pedir("GET", "/empresa", admin, null).texto("nuit");
        assertThat(nuits).isNotEmpty();
        assertThat(ficheirosEm(destino)).anyMatch(f -> f.toString().contains(id));
        for (var f : ficheirosEm(destino)) {
            var texto = new String(ler(f), StandardCharsets.ISO_8859_1);
            assertThat(texto).as("%s", f).doesNotContain(chave).doesNotContain(local).doesNotContain(nuits).doesNotContain(titular, "Mercearia Central", "Cimento", codigoDeRecuperacao(),
                Codigo.normalizar(codigoDeRecuperacao()), "BEGIN PRIVATE KEY");
        }
        // Nem lá dentro, para quem tenha o código: a chave da Instalação levava a Licença para qualquer máquina.
        assertThat(new String(ProgramasEmTexto.sql(copia, abrir(copia, FORNECEDOR.getPrivate())), StandardCharsets.UTF_8)).contains("Mercearia Central").doesNotContain(chave);
    }

    /** Prova 14: copiar, decidir as séries e gerar o código; e emitir continua recusado. */
    @Test
    void emLeituraCopiaSeDecideSeEGeraSeCodigo() {
        activarCopias();
        relogio.agora = relogio.agora.plus(Duration.ofDays(230));
        admin = entrar("admin");
        assertThat(emitir(fatura()).codigo()).isEqualTo(INSTALACAO_EM_LEITURA);
        copia();
        assertThat(gerar(Map.of("palavraPasse", PALAVRA_PASSE)).estado()).isEqualTo(201);
        assertThat(pedir("PUT", "/copias/chave-do-fornecedor", admin, Map.of("autorizar", false)).estado()).isEqualTo(204);
        assertThat(pedir("POST", "/recuperacao/codigo/confirmacao", admin, Map.of("codigoRecuperacao", codigoDeRecuperacao())).estado()).isEqualTo(200);
        parar();
        naBase(b -> {
            new Reposicoes(b, relogio).registar(relogio.agora);
            return null;
        });
        arrancar();
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        var operador = entrarComoOperador();
        for (var pedido : List.of("POST /copias", "PUT /copias/chave-do-fornecedor", "POST /recuperacao/codigo/confirmacao"))
            assertThat(pedir(pedido.split(" ")[0], pedido.split(" ")[1], operador, Map.of("autorizar", true, "codigoRecuperacao", "x")).codigo()).as(pedido).isEqualTo(SEM_PERMISSAO);
        assertThat(pedir("GET", "/copias", operador, null).estado()).as("ver se há cópias pode qualquer um").isEqualTo(200);
    }

    private String entrarComoOperador() {
        // Em Leitura não se criam contas: antes de lá chegar não havia nenhuma.
        acertarRelogio(relogio.agora);
        return entrarComo("OPERADOR");
    }

    /** O retrato é de um só instante, e vender não espera por ele. */
    @Test
    void copiarEnquantoSeVendeDaUmaCopiaCoerente() throws Exception {
        comoAdministrador("CREATE DATABASE " + base + "_prova OWNER " + CONTA);
        activarCopias();
        emitir(2);
        var aVender = new AtomicBoolean(true);
        try (var fios = java.util.concurrent.Executors.newFixedThreadPool(3)) {
            var vendas = java.util.stream.IntStream.range(0, 3).mapToObj(i -> fios.submit(() -> {
                int n = 0;
                while (aVender.get()) {
                    numero(fatura());
                    n++;
                }
                return n;
            })).toList();
            aoDespejar = p -> esperarMais(3); // o pg_dump já corre: só se vê se as vendas andam
            for (int i = 0; i < 2; i++) {
                copia();
            }
            aVender.set(false);
            for (var v : vendas) assertThat(v.get()).isPositive();
        }
        aoDespejar = p -> {};
        peca(Vigia.class).verificar();
        assertThat(estado().get("ultimoTeste").has("erro")).as("%s", estado()).isFalse();
    }

    private void esperarMais(int quantas) {
        int antes = contar("fatura");
        ate(() -> contar("fatura") >= antes + quantas);
    }

    /** Os PDF vão uma só vez; mas quando mudam as chaves vão outra vez, senão a cópia nova não os abria. */
    @Test
    void osPdfCopiamSeUmaVezPorConjuntoDeChaves() throws Exception {
        activarCopias();
        var um = comPdf(emitir(fatura()).texto("id"));
        var primeira = copia();
        var ficheiro = documentoNoDestino(primeira, um);
        var octetos = ler(ficheiro);
        var dois = comPdf(emitir(fatura()).texto("id"));
        var segunda = copia();
        assertThat(ler(ficheiro)).as("não se volta a cifrar").isEqualTo(octetos);
        assertThat(documentoNoDestino(segunda, dois)).exists();

        var codigo = gerar(Map.of("palavraPasse", PALAVRA_PASSE)).texto("codigoRecuperacao");
        var terceira = copia();
        var chave = Cifra.desproteger(ler(terceira.resolve("chave.p8")), Codigo.normalizar(codigo));
        var claro = new ByteArrayOutputStream();
        try (var cifrado = Files.newInputStream(documentoNoDestino(terceira, um))) {
            Cifra.decifrar(cifrado, chave, claro);
        }
        assertThat(claro.toByteArray()).isEqualTo(ler(Path.of(dados, "faturas", um + ".pdf")));

        // Recusar a chave do fornecedor vale daqui para a frente.
        assertThat(pedir("PUT", "/copias/chave-do-fornecedor", admin, Map.of("autorizar", false)).estado()).isEqualTo(204);
        var quarta = copia();
        assertThatThrownBy(() -> abrir(quarta, FORNECEDOR.getPrivate())).isInstanceOf(Cifra.NaoAbre.class);
        assertThatThrownBy(() -> Cifra.decifrar(Files.newInputStream(documentoNoDestino(quarta, um)), FORNECEDOR.getPrivate(), new ByteArrayOutputStream())).isInstanceOf(Cifra.NaoAbre.class);
        assertThat(abrir(primeira, FORNECEDOR.getPrivate())).isNotEmpty();
    }

    /** O código de saída, sem que nada mais corra mal: escreve uma parte, fecha tudo em ordem e sai com 1. */
    @Test
    void umPgDumpQueSaiComErroNaoDaCopia() {
        activarCopias();
        pgDump = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"), PgDumpQueFalha.class.getName());
        assertThat(pedirCopia().get("erro").asString()).isEqualTo("PG_DUMP_FALHOU");
        assertThat(noDestino()).isEmpty();
        assertThat(partes()).isEmpty();
    }

    /** Uma pen avariada aceita tudo e guarda outra coisa. */
    @Test
    void oQueSeReleTemDeSerOQueSeEscreveu() {
        activarCopias();
        for (var ficheiro : List.of(CopiaGuardada.BASE, CopiaGuardada.CHAVE)) {
            pen.estraga = ficheiro;
            assertThat(pedirCopia().get("erro").asString()).as(ficheiro).isEqualTo("COPIA_NAO_CONFERE");
            assertThat(noDestino()).isEmpty();
        }
        pen.estraga = null;
        copia();
    }

    /** Sem o par do cliente entre quem a abre, era uma cópia que ele nunca conseguia usar. */
    @Test
    void umaCopiaQueOClienteNaoAbreNaoFica() throws Exception {
        activarCopias();
        var par = naBase(b -> ChavesDasCopias.doCliente(b).orElseThrow());
        var copiador = new Copiador(peca(Ligacao.class), peca(ProgramasDoPostgres.class), pen, ficheiros, instalacao.id());
        assertThatThrownBy(() -> copiador.paraODestino(new Destino(destino, instalacao.id()), relogio.agora, par, List.of(FORNECEDOR.getPublic()), new mz.gestpro.faturacao.PdfsGuardados()))
            .hasMessage("COPIA_NAO_CONFERE");
        assertThat(noDestino()).isEmpty();
    }

    @Test
    void umaDeCadaVez() throws Exception {
        activarCopias();
        var preso = new java.util.concurrent.CountDownLatch(1);
        var solta = new java.util.concurrent.CountDownLatch(1);
        aoDespejar = p -> {
            preso.countDown();
            esperar(solta);
        };
        relogio.agora = relogio.agora.plus(Duration.ofMinutes(1));
        assertThat(pedir("POST", "/copias", admin, null).estado()).isEqualTo(202);
        assertThat(preso.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(estado().get("emCurso").asBoolean()).isTrue();
        assertThat(pedir("POST", "/copias", admin, null).codigo()).isEqualTo(COPIA_EM_CURSO);
        relogio.agora = relogio.agora.plus(Duration.ofMinutes(15));
        peca(Vigia.class).verificar();
        solta.countDown();
        ate(() -> !estado().get("emCurso").asBoolean());
        assertThat(noDestino()).hasSize(1);
        assertThat(contar("copia")).isEqualTo(1);
    }

    private static void esperar(java.util.concurrent.CountDownLatch solta) {
        try {
            solta.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** O código trocou-se com o relógio adiantado: a cópia já o leva, e a data da mudança continua no futuro. */
    @Test
    void umaMudancaComDataFuturaNaoFazCopiarSempre() {
        activarCopias();
        relogio.agora = relogio.agora.plus(Duration.ofDays(20));
        admin = entrar("admin");
        assertThat(gerar(Map.of("palavraPasse", PALAVRA_PASSE)).estado()).isEqualTo(201);
        relogio.agora = relogio.agora.minus(Duration.ofDays(20));
        for (int i = 0; i < 4; i++) {
            passar(Duration.ofMinutes(15));
            peca(Vigia.class).verificar();
        }
        assertThat(noDestino()).hasSize(1);
    }

    /** Um PDF perdido no servidor não pode parar as cópias para sempre, mas tem de se saber. */
    @Test
    void umPdfEmFaltaNoServidorNaoImpedeACopia() throws Exception {
        activarCopias();
        var um = comPdf(emitir(fatura()).texto("id"));
        Files.delete(Path.of(dados, "faturas", um + ".pdf"));
        copia();
        assertThat(estado().get("ultimaCopia").get("documentosEmFalta").asInt()).isEqualTo(1);
        // Alterado no disco é o mesmo que perdido: não se leva como se fosse o documento.
        Files.writeString(Path.of(dados, "faturas", um + ".pdf"), "outro");
        var copia = copia();
        assertThat(estado().get("ultimaCopia").get("documentosEmFalta").asInt()).isEqualTo(1);
        assertThat(documentoNoDestino(copia, um)).doesNotExist();
    }

    @Test
    void oDiagnosticoDizSeHaCopiasSemDizerOnde() throws Exception {
        activarCopias();
        var boa = relogio.agora.plus(Duration.ofMinutes(1));
        copia();
        pen.cabem = 1000;
        pedirCopia();
        String texto = null;
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(pedirBytes("/diagnostico", admin).corpo()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                var conteudo = new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                assertThat(conteudo).as(e.getName()).doesNotContain(destino.toString(), pasta.getFileName().toString());
                if (e.getName().equals("copias.json")) texto = conteudo;
            }
        }
        var copias = tools.jackson.databind.json.JsonMapper.shared().readTree(texto);
        assertThat(copias.get("situacao").asString()).isEqualTo("ACTIVAS");
        assertThat(java.time.Instant.parse(copias.get("ultimaCopia").asString())).isEqualTo(boa);
        assertThat(copias.has("ultimoTesteBom")).isFalse();
        assertThat(copias.get("ultimaFalha").get("tipo").asString()).isEqualTo("COPIA");
        assertThat(copias.get("ultimaFalha").get("erro").asString()).isEqualTo("DESTINO_CHEIO");
    }

    @Test
    void aVigiaCopiaDeQuatroEmQuatroHorasOuQuandoAlgoMuda() throws Exception {
        activarCopias();
        var vigia = peca(Vigia.class);
        passar(Duration.ofMinutes(1));
        vigia.verificar();
        assertThat(noDestino()).hasSize(1);
        passar(Duration.ofMinutes(15));
        vigia.verificar();
        assertThat(noDestino()).as("ainda não passaram quatro horas").hasSize(1);
        passar(Duration.ofHours(4));
        vigia.verificar();
        assertThat(noDestino()).hasSize(2);

        admin = entrar("admin");
        assertThat(gerar(Map.of("palavraPasse", PALAVRA_PASSE)).estado()).isEqualTo(201);
        passar(Duration.ofMinutes(15));
        vigia.verificar();
        assertThat(noDestino()).as("a chave nova tem de ir já").hasSize(3);

        // Uma pen nova, no mesmo sítio.
        DiscoDoDestino.apagarPasta(destino);
        assertThat(ferramenta("", "destino", destino.toString()).codigo()).isZero();
        passar(Duration.ofMinutes(15));
        vigia.verificar();
        assertThat(noDestino()).hasSize(1);

        // O relógio andou para trás: não se fica dias à espera de lá chegar outra vez.
        passar(Duration.ofDays(-3));
        vigia.verificar();
        assertThat(noDestino()).hasSize(2);
    }

    private void passar(Duration quanto) {
        relogio.agora = relogio.agora.plus(quanto);
    }

    @Test
    void antesDeEstarTudoEscolhidoNaoSeCopiaEDizSeOQueFalta() {
        assertThat(ferramenta("", "destino", destino.toString()).texto()).contains("AVISO", "mesmo disco");
        var e = estado();
        assertThat(e.get("situacao").asString()).isEqualTo("SEM_ESCOLHA");
        assertThat(e.has("chaveDoFornecedor")).as("não há resposta por omissão").isFalse();
        assertThat(e.get("haChaveDoFornecedor").asBoolean()).isTrue();
        assertThat(e.get("destino").get("noDiscoDosDados").asBoolean()).isTrue();
        assertThat(pedir("POST", "/copias", admin, null).codigo()).isEqualTo(COPIAS_SEM_ESCOLHA);
        peca(Vigia.class).verificar();
        assertThat(noDestino()).isEmpty();
        assertThat(pedir("PUT", "/copias/chave-do-fornecedor", admin, "{}").estado()).isEqualTo(400);
        assertThat(pedir("PUT", "/copias/chave-do-fornecedor", admin, Map.of("autorizar", false)).estado()).isEqualTo(204);
        assertThat(estado().get("situacao").asString()).isEqualTo("ACTIVAS");
        assertThat(estado().get("chaveDoFornecedor").asBoolean()).isFalse();
        assertThat(estado().get("atrasada").asBoolean()).as("activas, e ainda sem nenhuma").isTrue();
    }

    /** O código que o cliente guardou é de antes das cópias, e o servidor só tem o resumo dele: não o pode usar para proteger uma chave. */
    @Test
    void umaInstalacaoDeAntesDasCopiasPedeUmCodigoNovo() {
        assertThat(ferramenta("", "destino", destino.toString()).codigo()).isZero();
        parar();
        naBase(b -> {
            voltarAV23(b);
            b.execute("ALTER TABLE recebimento_anulacao DROP COLUMN nao_cobrado, DROP COLUMN ficou_recebido, DROP COLUMN ficou_devolvido");
            b.execute("DROP INDEX fatura_contingencia");
            b.execute("ALTER TABLE fatura DROP CONSTRAINT contingencia, ALTER serie SET NOT NULL");
            b.execute("DELETE FROM papel_permissao WHERE permissao = 'faturacao:contingencia:registar'");
            b.execute("DELETE FROM permissao WHERE codigo = 'faturacao:contingencia:registar'");
            b.execute("DROP TABLE origem, periodo_provisorio, copia, copia_config, chave_das_copias, impressao_resultado, impressao");
            b.execute("DROP INDEX movimento_caixa_documento");
            b.execute("ALTER TABLE restauro DROP desmentido_em");
            return b.execute("DELETE FROM flyway_schema_history WHERE version::int >= 18");
        });
        arrancar();
        assertThat(estado().get("situacao").asString()).isEqualTo("SEM_CODIGO");
        assertThat(pedir("POST", "/copias", admin, null).codigo()).isEqualTo(COPIAS_SEM_CODIGO);
        assertThat(gerar(Map.of("palavraPasse", PALAVRA_PASSE, "codigoActual", codigoDeRecuperacao())).estado()).isEqualTo(201);
        assertThat(estado().get("situacao").asString()).isEqualTo("SEM_ESCOLHA");
    }

    @Test
    void confirmarOCodigoExperimentaOContraODestino() {
        activarCopias();
        assertThat(confirmar(codigoDeRecuperacao()).codigo()).as("ainda não há cópias").isEqualTo(DESTINO_DAS_COPIAS_INDISPONIVEL);
        copia();
        assertThat(confirmar(codigoDeRecuperacao().toLowerCase().replace('-', ' ')).corpo().get("abre").asBoolean()).isTrue();
        assertThat(confirmar("AAAA-BBBB-CCCC-DDDD-EEEE-FFFF").corpo().get("abre").asBoolean()).isFalse();
    }

    /** De quando o relógio esteve adiantado: pelo nome é a última, mas o código que ela pede já foi trocado. */
    @Test
    void confirmarOCodigoNaoUsaUmaCopiaDeDataFutura() {
        activarCopias();
        var certo = relogio.agora;
        relogio.agora = certo.plus(Duration.ofDays(20));
        admin = entrar("admin");
        copia();
        var novo = gerar(Map.of("palavraPasse", PALAVRA_PASSE, "codigoActual", codigoDeRecuperacao())).texto("codigoRecuperacao");
        relogio.agora = certo;
        admin = entrar("admin");
        copia();
        assertThat(confirmar(novo).corpo().get("abre").asBoolean()).isTrue();
    }

    private R confirmar(String codigo) {
        return pedir("POST", "/recuperacao/codigo/confirmacao", admin, Map.of("codigoRecuperacao", codigo));
    }

    private R gerar(Map<String, ?> pedido) {
        return pedir("POST", "/recuperacao/codigo", admin, pedido);
    }

    /** Como o cliente faria daqui a dez anos, sem o GestPro. */
    private byte[] openssl(Path copia, Path daChave, String codigo) throws Exception {
        var claro = Files.createTempFile(pasta, "claro", null);
        var comando = new ProcessBuilder("openssl", "cms", "-decrypt", "-binary", "-inform", "DER", "-in", copia.resolve("base.cms").toString(), "-inkey",
            daChave.resolve("chave.p8").toString(), "-passin", "env:CODIGO", "-out", claro.toString()).redirectErrorStream(true);
        comando.environment().put("CODIGO", Codigo.normalizar(codigo));
        exigirOpenssl3();
        var processo = comando.start();
        var texto = new String(processo.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (processo.waitFor() != 0) throw new IOException(texto);
        return Files.readAllBytes(claro);
    }

    /** O LibreSSL que vem com o macOS também se chama openssl, e não lê este formato. */
    private static void exigirOpenssl3() throws Exception {
        var processo = new ProcessBuilder("openssl", "version").redirectErrorStream(true).start();
        var versao = new String(processo.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        if (!versao.matches("(?s)OpenSSL ([3-9]|[1-9]\\d).*"))
            throw new IllegalStateException("É preciso o OpenSSL 3 no PATH, e o que lá está é «" + versao + "». Em macOS: $(brew --prefix openssl@3)/bin.");
    }

    private static byte[] abrir(Path copia, java.security.PrivateKey chave) throws Exception {
        var claro = new ByteArrayOutputStream();
        CopiaGuardada.abrir(copia).decifrarBase(chave, claro);
        return claro.toByteArray();
    }

    private Path documentoNoDestino(Path copia, String id) throws Exception {
        return destino.resolve("documentos").resolve(CopiaGuardada.abrir(copia).manifesto().documentos()).resolve("faturas/" + id + ".pdf.cms");
    }

    private String comPdf(String id) {
        assertThat(pedirBytes("/faturas/" + id + "/pdf", admin).estado()).isEqualTo(200);
        return id;
    }

    private List<String> partes() {
        return Arrays.stream(destino.toFile().list()).filter(n -> n.endsWith(".parte")).toList();
    }
}
