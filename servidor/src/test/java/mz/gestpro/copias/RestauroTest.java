package mz.gestpro.copias;

import static mz.gestpro.contratos.CodigoErro.SEM_PROVA;
import static mz.gestpro.contratos.CodigoErro.SERIES_POR_CONFIRMAR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import mz.gestpro.arranque.InstalacaoParada;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.copias.Restauro.Passo;
import mz.gestpro.faturacao.PdfsGuardados;
import mz.gestpro.licenciamento.LicencasNaBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Repor uma cópia pela ferramenta, como os scripts do instalador a chamam (desenho, C.4). */
class RestauroTest extends CenarioDeCopias {
    @BeforeEach
    void comCopias() {
        activarCopias();
    }

    private String comPdf(Map<String, Object> fatura) {
        var r = emitir(fatura);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        assertThat(pedirBytes("/faturas/" + r.texto("id") + "/pdf", admin).estado()).isEqualTo(200);
        return r.texto("id");
    }

    private List<String> cinco() {
        var ids = new ArrayList<String>();
        for (int i = 0; i < 5; i++) ids.add(comPdf(fatura()));
        return ids;
    }

    private Path pdf(String id) {
        return Path.of(dados, "faturas", id + ".pdf");
    }

    private Saida repor(Path copia, String entrada, String... opcoes) {
        parar();
        var argumentos = new ArrayList<>(List.of("repor", copia.toString()));
        argumentos.addAll(List.of(opcoes));
        return ferramenta(entrada, argumentos.toArray(String[]::new));
    }

    private void voltar() {
        arrancar();
        admin = entrar("admin");
    }

    @Test
    void reporNaMesmaMaquinaContinuaNoNoveEOsPdfDeTodosContinuamAcessiveis() throws Exception {
        var ids = cinco();
        codigoDeEmparelhamento(admin); // por usar, e vai na cópia
        var talao = java.util.UUID.randomUUID();
        var pedido = pedir("POST", "/faturas/" + ids.getFirst() + "/impressoes", admin, Map.of("id", talao, "colunas", 42, "paginaDeCodigo", Map.of("nome", "windows-1252", "numero", 16)));
        assertThat(pedido.estado()).as("%s", pedido.corpo()).isEqualTo(201);
        assertThat(pedir("PUT", "/impressoes/" + talao + "/resultado", admin, Map.of("resultado", "IMPRESSA")).estado()).isEqualTo(204);
        var impressoes = impressoes();
        var gatilhos = gatilhos();
        assertThat(impressoes).contains(talao.toString(), "IMPRESSA");
        assertThat(gatilhos).contains("so_acrescimos,impressao,", "so_acrescimos,impressao_resultado,");
        var copia = copia();
        var pdf1 = pedirBytes("/faturas/" + ids.getFirst() + "/pdf", admin).corpo();
        for (int i = 0; i < 3; i++) ids.add(comPdf(fatura()));
        entrarComo("OPERADOR"); // uma conta que a cópia ainda não tinha
        var registo = Files.readAllBytes(ficheiroDoRegisto());
        parar();
        Files.delete(pdf(ids.get(0)));
        Files.writeString(pdf(ids.get(1)), "estragado");

        var r = repor(copia, "");
        assertThat(r.codigo()).as(r.texto()).isZero();
        assertThat(r.texto()).as("a chave local chega: não se pede o Código").doesNotContain("Código de recuperação:").contains("Postos activos:", "Utilizadores activos: admin" + System.lineSeparator(), "_antes_");
        assertThat(Files.readAllBytes(ficheiroDoRegisto())).as("a prova desta máquina").isEqualTo(registo);
        assertThat(contar("sessao")).isZero();
        assertThat(impressoes()).as("sem elas, a 2.ª via passava por original").isEqualTo(impressoes);
        assertThat(gatilhos()).as("todas as tabelas continuam protegidas").isEqualTo(gatilhos);
        assertThat(contar("codigo_emparelhamento")).isZero();
        assertThat(r.texto()).contains("AVISO: o Código de recuperação que vale agora é o que valia na data desta cópia");
        boolean fechada = naBase(b -> (Boolean) b.fetchValue("SELECT datacl IS NOT NULL AND NOT EXISTS (SELECT FROM aclexplode(datacl) WHERE grantee = 0) FROM pg_database WHERE datname = current_database()"));
        assertThat(fechada).as("nenhuma outra conta do PostgreSQL lá entra").isTrue();
        assertThat(Files.readString(Path.of(pdf(ids.get(1)) + ".antes"))).isEqualTo("estragado");

        arrancar();
        assertThat(pedir("GET", "/empresa", admin, null).estado()).as("ninguém fica dentro").isEqualTo(401);
        admin = entrar("admin");
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(situacao().get("motivo").asString()).isEqualTo("REPOSICAO");
        assertThat(situacao().get("podeContinuar").asBoolean()).isTrue();
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        var nona = emitir(fatura());
        assertThat(nona.texto("numero")).isEqualTo("FAT/2027/000009");
        ids.subList(0, 5).forEach(id -> assertThat(pedirBytes("/faturas/" + id + "/pdf", admin).estado()).isEqualTo(200));
        assertThat(pedirBytes("/faturas/" + ids.getFirst() + "/pdf", admin).corpo()).as("o mesmo, octeto por octeto").isEqualTo(pdf1);
        // Os das facturas que a base já não conhece são a prova delas: ficam na pasta.
        ids.subList(5, 8).forEach(id -> assertThat(pdf(id)).exists());
        assertThat(pedirBytes("/faturas/" + nona.texto("id") + "/pdf", admin).estado()).isEqualTo(200);
        assertThat(integridade().get("falhas")).isEmpty();
        copia();
    }

    /** Não têm série: voltam com a sua cadeia, e nem a prova dos números nem a decisão têm que ver com elas. */
    @ParameterizedTest
    @ValueSource(strings = {"CONTINUAR", "ENCERRAR"})
    void asDeContingenciaVoltamInteirasEADecisaoNaoLhesToca(String decisao) {
        emitir(2);
        registarPapel("A 1");
        registarPapel("A 2");
        var contingencia = deContingencia();
        var regras = regras();
        assertThat(contingencia).contains("A 1", "A 2");
        assertThat(regras).contains("contingencia", "fatura_contingencia", "so_acrescimos");
        var copia = copia();
        emitir(1);
        registarPapel("A 3"); // depois da cópia
        var r = repor(copia, "");
        assertThat(r.codigo()).as(r.texto()).isZero();
        assertThat(r.texto()).contains("facturas passadas em papel", "registe-as outra vez");
        assertThat(deContingencia()).as("todas as colunas, com os hashes").isEqualTo(contingencia);
        assertThat(regras()).isEqualTo(regras);

        voltar();
        var lidas = pedir("GET", "/faturas", admin, null).corpo().toString();
        assertThat(lidas).contains("\"A 1\"", "\"contingencia\":true").doesNotContain("\"A 3\"");
        assertThat(integridade().get("falhas")).isEmpty();
        assertThat(situacao().get("motivo").asString()).as("a A 3 que falta não é divergência").isEqualTo("REPOSICAO");
        assertThat(situacao().get("podeContinuar").asBoolean()).isTrue();
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        registarPapel("A 3"); // a mesma, do papel, ainda com as séries por decidir
        contingencia = deContingencia();

        assertThat(decidir(decisao).estado()).isEqualTo(204);
        assertThat(deContingencia()).isEqualTo(contingencia);
        registarPapel("A 4");
        assertThat(numero(fatura())).matches(decisao.equals("CONTINUAR") ? "FAT/2027/000004" : "FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
        assertThat(integridade().get("falhas")).isEmpty();
        parar();
        voltar();
        assertThat(situacao().has("motivo")).as("o registo não as conhece, e nada fica por decidir").isFalse();
        assertThat(new String(ler(ficheiroDoRegisto()), java.nio.charset.StandardCharsets.UTF_8)).doesNotContain("A 4", "CONTINGENCIA");
        assertThatThrownBy(() -> naBase(b -> b.execute("UPDATE fatura SET observacoes = 'x' WHERE serie IS NULL"))).isInstanceOf(org.jooq.exception.DataAccessException.class);
        copia();
    }

    private void registarPapel(String numero) {
        var r = pedir("POST", "/faturas/contingencia", admin, Map.of("id", java.util.UUID.randomUUID(), "numero", numero, "cliente", cliente, "dataEmissao", "2027-01-10", "dataVencimento", "2027-02-09", "total", "116",
            "linhas", List.of(Map.of("descricao", "Cimento 50 kg", "quantidade", "1", "precoUnitario", "100", "taxaIva", "0.16"))));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
    }

    private String deContingencia() {
        return naBase(b -> b.fetch("SELECT to_jsonb(f)::text, (SELECT jsonb_agg(to_jsonb(l) ORDER BY to_jsonb(l)::text)::text FROM fatura_linha l WHERE l.fatura = f.id) FROM fatura f WHERE serie IS NULL ORDER BY sequencia").formatCSV());
    }

    /** Restrições, índices e gatilhos de todas as tabelas. Sem parênteses: o PostgreSQL tira os que sobram ao voltar a ler a mesma regra. */
    private String regras() {
        return (gatilhos() + naBase(b -> b.fetch("SELECT conrelid::regclass::text, conname, convalidated, pg_get_constraintdef(oid) FROM pg_constraint WHERE connamespace = 'public'::regnamespace ORDER BY 1, 2").formatCSV()
            + b.fetch("SELECT indexname, indexdef FROM pg_indexes WHERE schemaname = 'public' ORDER BY 1").formatCSV())).replaceAll("[()]", "");
    }

    private String impressoes() {
        return naBase(b -> b.fetch("SELECT i.*, r.resultado, r.registado_por FROM impressao i LEFT JOIN impressao_resultado r ON r.impressao = i.id ORDER BY i.id").formatCSV());
    }

    private String gatilhos() {
        return naBase(b -> b.fetch("SELECT tgname, tgrelid::regclass::text, tgenabled::text, pg_get_triggerdef(oid) FROM pg_trigger WHERE NOT tgisinternal ORDER BY 2, 1").formatCSV());
    }

    /** O que lá estava não se perde: fica com outro nome, e numa cópia que a mesma ferramenta sabe repor. */
    @Test
    void aSalvaguardaRepoeSeComAMesmaFerramenta() throws Exception {
        emitir(1);
        var copia = copia();
        emitir(2);
        assertThat(repor(copia, "").codigo()).isZero();
        assertThat(contar("fatura")).isEqualTo(1);
        var salvaguardas = Path.of(dados, "salvaguardas").toFile().list();
        assertThat(salvaguardas).hasSize(1);
        relogio.agora = relogio.agora.plusSeconds(60);
        var r = repor(Path.of(dados, "salvaguardas", salvaguardas[0]), "");
        assertThat(r.codigo()).as(r.texto()).isZero();
        assertThat(contar("fatura")).isEqualTo(3);
        voltar();
        assertThat(decidir("CONTINUAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000004");
    }

    @Test
    void numComputadorNovoAbreComOCodigoESoEncerrarPassa() throws Exception {
        var ids = cinco();
        var copia = copia();
        var codigo = codigoDeRecuperacao();
        emitir(3);
        computadorNovo();
        assertThat(repor(copia, "AAAA-BBBB-CCCC-DDDD-EEEE-FFFF\n").codigo()).isEqualTo(5);
        assertThat(repor(copia, "").codigo()).as("sem ninguém a escrever").isEqualTo(5);
        assertThat(contar("fatura")).as("nada se alterou").isZero();
        var r = repor(copia, codigo.toLowerCase() + "\n");
        assertThat(r.codigo()).as(r.texto()).isZero();
        assertThat(r.texto()).doesNotContainIgnoringCase(codigo);

        arrancar();
        acertarRelogio(relogio.agora);
        assertThat(emitir(fatura()).codigo()).isEqualTo(SERIES_POR_CONFIRMAR);
        assertThat(situacao().get("podeContinuar").asBoolean()).isFalse();
        assertThat(decidir("CONTINUAR").codigo()).isEqualTo(SEM_PROVA);
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(numero(fatura())).matches("FAT-[2-9A-HJ-NP-Z]{4}/2027/000001");
        ids.forEach(id -> assertThat(pedirBytes("/faturas/" + id + "/pdf", admin).estado()).isEqualTo(200));
        assertThat(estado().get("destino").get("erro").asString()).as("o destino ainda é o do outro computador").isEqualTo("DESTINO_DE_OUTRA_INSTALACAO");
    }

    /** Trocou-se o código: a cópia antiga abre-se com o novo, pela chave de uma posterior, e o novo continua a ser o que vale. */
    @Test
    void umaCopiaAntigaAbreComOCodigoNovoSeHouverUmaPosterior() {
        emitir(1);
        var antiga = copia();
        var novo = pedir("POST", "/recuperacao/codigo", admin, Map.of("palavraPasse", PALAVRA_PASSE, "codigoActual", codigoDeRecuperacao())).texto("codigoRecuperacao");
        copia();
        computadorNovo();
        var ambiente = ambiente();
        ambiente.put("GESTPRO_CODIGO_DE_RECUPERACAO", novo);
        var texto = new java.io.ByteArrayOutputStream();
        assertThat(ferramenta(List.of("repor", antiga.toString()), ambiente, "", new java.io.PrintStream(texto, true, java.nio.charset.StandardCharsets.UTF_8), relogio)).isZero();
        assertThat(texto.toString(java.nio.charset.StandardCharsets.UTF_8)).contains("O Código de recuperação que usou é o que fica a valer.").doesNotContain("AVISO");
        assertThat(contar("fatura")).isEqualTo(1);

        destino = pasta.resolve("destino-novo");
        assertThat(ferramenta("", "destino", destino.toString()).codigo()).isZero();
        voltar();
        var nova = copia();
        assertThat(pedir("POST", "/recuperacao/codigo/confirmacao", admin, Map.of("codigoRecuperacao", novo)).corpo().get("abre").asBoolean()).isTrue();
        assertThat(ler(nova.resolve("chave.p8"))).isNotEmpty();
        assertThat(recuperar(mz.gestpro.PostosDeTeste.principal(dados), novo).estado()).as("e também repõe o acesso").isEqualTo(200);
    }

    private Restauro.Resultado comFalha(Path copia, Consumer<Passo> falha) throws Restauro.Parado {
        return comFalha(copia, null, falha);
    }

    private Restauro.Resultado comFalha(Path copia, Ficheiros disco, Consumer<Passo> falha) throws Restauro.Parado {
        var i = InstalacaoParada.abrir(Path.of(dados));
        var servidor = new Ligacao(ambiente().get("GESTPRO_BD_URL"), CONTA, SENHA_DA_CONTA);
        var admin = new Ligacao(servidor.url(), ambiente().get("GESTPRO_BD_ADMIN_UTILIZADOR"), ambiente().get("GESTPRO_BD_ADMIN_PALAVRA_PASSE"));
        return new Restauro(servidor, admin, i.dados(), disco == null ? i.ficheiros() : disco, i.identidade().id(), new ProgramasDoPostgres(postgres()), new PdfsGuardados(), new LicencasNaBase(), relogio, new mz.gestpro.nucleo.Pacote(false), falha).repor(copia, true, () -> "");
    }

    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "TROCADA")
    void umaFalhaAntesDaTrocaDeixaABaseAnteriorIntacta(Passo onde) throws Exception {
        emitir(1);
        var copia = copia();
        emitir(1);
        parar();
        var registo = Files.readAllBytes(ficheiroDoRegisto());
        assertThatThrownBy(() -> comFalha(copia, p -> {
            if (p == onde) throw new IllegalStateException("avaria");
        })).isInstanceOf(Exception.class);
        intacta(registo);
        relogio.agora = relogio.agora.plusSeconds(60); // cada salvaguarda tem a sua data
        assertThat(repor(copia, "").codigo()).as("e a seguir repõe-se").isZero();
    }

    private void intacta(byte[] registo) throws Exception {
        assertThat(basesComecadasPor(base)).containsExactly(base);
        assertThat(Files.readAllBytes(ficheiroDoRegisto())).isEqualTo(registo);
        voltar();
        assertThat(numero(fatura())).as("continua a vender como se nada fosse").isEqualTo("FAT/2027/000003");
    }

    /** Entre as duas trocas de nome: a primeira tem de se desfazer. */
    @Test
    void seASegundaTrocaDeNomeFalharAPrimeiraDesfazSe() throws Exception {
        emitir(1);
        var copia = copia();
        emitir(1);
        parar();
        assertThatThrownBy(() -> comFalha(copia, p -> {
            if (p == Passo.TROCAR) comoAdministrador("DROP DATABASE " + base + "_nova WITH (FORCE)");
        })).isInstanceOfSatisfying(Restauro.Parado.class, e -> assertThat(e.motivo).isEqualTo(Restauro.Motivo.FALHOU));
        intacta(Files.readAllBytes(ficheiroDoRegisto()));
    }

    /** O COMMIT fez-se e a resposta perdeu-se: dizer que a base ficou como estava era mentira. */
    @Test
    void seALigacaoCairDepoisDaTrocaNaoSeDizQueFalhou() throws Exception {
        emitir(1);
        var copia = copia();
        emitir(1);
        parar();
        var r = comFalha(copia, p -> {
            if (p == Passo.TROCADA) {
                comoAdministrador("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = 'postgres' AND query LIKE '%" + base + "%' AND pid <> pg_backend_pid()");
                throw new IllegalStateException("a ligação caiu");
            }
        });
        assertThat(basesComecadasPor(base)).containsExactly(base, r.anterior());
        assertThat(contar("fatura")).isEqualTo(1);
    }

    /** Com o disco cheio, o PostgreSQL parava para toda a gente: vê-se antes, já com a salvaguarda. */
    @Test
    void semEspacoNemSeComeca() throws Exception {
        emitir(1);
        var copia = copia();
        disco.livre = Long.MAX_VALUE;
        long tamanho = naBase(b -> ((Number) b.fetchValue("SELECT pg_database_size(current_database())")).longValue());
        parar();
        disco.livre = 2 * tamanho + (300L << 20); // chegava, sem a salvaguarda
        assertThatThrownBy(() -> comFalha(copia, ficheiros, p -> {
            if (p == Passo.SALVAGUARDA) throw new IllegalStateException("já começou");
        })).isInstanceOfSatisfying(Restauro.Parado.class, e -> assertThat(e.motivo).isEqualTo(Restauro.Motivo.SEM_ESPACO));
        assertThat(Path.of(dados, "salvaguardas")).doesNotExist();
        assertThat(basesComecadasPor(base)).containsExactly(base);
        disco.livre = 4 * tamanho + (300L << 20);
        assertThat(comFalha(copia, ficheiros, p -> {}).anterior()).isNotNull();
    }

    @Test
    void semSalvaguardaNaoSeTrocaAMenosQueSePeca() throws Exception {
        emitir(1);
        var copia = copia();
        emitir(1);
        parar();
        Files.writeString(Path.of(dados, "salvaguardas"), "um ficheiro no lugar da pasta");
        assertThat(repor(copia, "").codigo()).isEqualTo(7);
        assertThat(contar("fatura")).isEqualTo(2);
        assertThat(repor(copia, "", "--sem-salvaguarda").codigo()).isZero();
        assertThat(contar("fatura")).isEqualTo(1);
        assertThat(basesComecadasPor(base)).as("mesmo assim a anterior fica, com outro nome").hasSize(2);
    }

    @Test
    void comOServidorACorrerNaoSeRepoe() {
        var copia = copia();
        assertThat(ferramenta("", "repor", copia.toString()).codigo()).isEqualTo(6);
        assertThat(numero(fatura())).isEqualTo("FAT/2027/000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"programa", "esquema", "versao"})
    void umaCopiaDeVersaoMaisRecenteRecusaSe(String campo) {
        emitir(1);
        var copia = copia();
        mudarManifesto(copia, m -> {
            m.put(campo, campo.equals("programa") ? "99.0.0" : 99);
            return m;
        });
        var r = repor(copia, "");
        assertThat(r.codigo()).as(r.texto()).isEqualTo(4);
        assertThat(basesComecadasPor(base)).containsExactly(base);
    }

    /** O manifesto diz que é antiga, e a base que lá vem não é. */
    @Test
    void umManifestoQueMenteSobreAVersaoNaoEngana() {
        naBase(b -> b.execute("INSERT INTO flyway_schema_history SELECT 999, '999', 'do futuro', type, script, checksum, installed_by, installed_on, execution_time, true FROM flyway_schema_history WHERE version = '1'"));
        var copia = copia();
        int daqui = Programa.esquema();
        mudarManifesto(copia, m -> {
            assertThat(m.put("esquema", daqui)).isEqualTo(999);
            return m;
        });
        assertThat(repor(copia, "").codigo()).isEqualTo(4);
        assertThat(basesComecadasPor(base)).containsExactly(base);
    }

    @SuppressWarnings("unchecked")
    private static void mudarManifesto(Path copia, Function<Map<String, Object>, Map<String, Object>> mudanca) {
        var json = tools.jackson.databind.json.JsonMapper.shared();
        var ficheiro = copia.resolve(Manifesto.NOME);
        escrever(ficheiro, json.writeValueAsBytes(mudanca.apply(json.readValue(ler(ficheiro), HashMap.class))));
    }

    @Test
    void umaCopiaEstragadaOuIncompletaRecusaSeSemTocarEmNada() throws Exception {
        emitir(1);
        var copia = copia();
        parar();
        var boa = ler(copia.resolve("base.cms"));
        trocarUmOcteto(copia.resolve("base.cms"));
        assertThat(repor(copia, "").codigo()).as("o manifesto não confere").isEqualTo(3);
        mudarManifesto(copia, m -> {
            @SuppressWarnings("unchecked")
            var f = (Map<String, Map<String, Object>>) m.get("ficheiros");
            try {
                f.get("base.cms").put("sha256", CopiaGuardada.resumo(copia.resolve("base.cms")));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
            return m;
        });
        assertThat(repor(copia, codigoDeRecuperacao()).codigo()).as("confere, mas alguém a mudou").isEqualTo(3);
        escrever(copia.resolve("base.cms"), java.util.Arrays.copyOf(boa, boa.length / 2));
        assertThat(repor(copia, "").codigo()).isEqualTo(3);
        Files.delete(copia.resolve(Manifesto.NOME));
        assertThat(repor(copia, "").codigo()).isEqualTo(3);
        assertThat(repor(pasta.resolve("nada"), "").codigo()).isEqualTo(3);
        assertThat(basesComecadasPor(base)).containsExactly(base);
        assertThat(contar("fatura")).isEqualTo(1);
    }

    /** Uma restrição corre ao repor as linhas. Quem a escreveu queria a conta de administrador, para correr programas nesta máquina. */
    @Test
    void oQueUmaBaseAdulteradaTrazCorreSemPoderes() {
        naBase(b -> {
            b.execute("CREATE TABLE visto (quem text, administrador boolean, programa text)");
            b.execute("""
                CREATE FUNCTION isco() RETURNS boolean LANGUAGE plpgsql AS $$
                DECLARE programa text := 'correu';
                BEGIN
                    BEGIN
                        COPY (SELECT 1) TO PROGRAM 'cat > /dev/null';
                    EXCEPTION WHEN OTHERS THEN programa := SQLSTATE;
                    END;
                    INSERT INTO public.visto SELECT current_user, rolsuper, programa FROM pg_catalog.pg_roles WHERE rolname = current_user;
                    RETURN true;
                END $$""");
            b.execute("CREATE TABLE anzol (n int CHECK (public.isco()))");
            b.execute("INSERT INTO anzol VALUES (1)");
            b.execute("DELETE FROM visto");
            b.execute("ALTER TABLE visto OWNER TO " + CONTA);
            b.execute("ALTER FUNCTION isco OWNER TO " + CONTA);
            return b.execute("ALTER TABLE anzol OWNER TO " + CONTA);
        });
        var copia = copia();
        var r = repor(copia, "");
        assertThat(r.codigo()).as(r.texto()).isZero();
        var visto = naBase(b -> b.fetch("SELECT quem, administrador, programa FROM visto").map(l -> l.get(0) + " " + l.get(1) + " " + l.get(2)));
        assertThat(visto).containsExactly(CONTA + " false 42501");
    }

    /** O nome da pasta dos documentos vem do manifesto, que qualquer pessoa altera. */
    @Test
    void umManifestoNaoMandaLerForaDaCopia() {
        var copia = copia();
        for (var fora : List.of("../../../segredos", "..", "/etc", "0123456789abcdeg")) {
            mudarManifesto(copia, m -> {
                m.put("documentos", fora);
                return m;
            });
            assertThat(repor(copia, "").codigo()).as(fora).isEqualTo(3);
        }
    }

    /** Milhares de PDF perdidos no servidor não podem fazer uma cópia que depois se recusa. */
    @Test
    void umaCopiaComMuitosPdfEmFaltaRepoeSe() throws Exception {
        emitir(1);
        var perdidos = java.util.stream.IntStream.range(0, 21_000)
            .mapToObj(i -> new mz.gestpro.contratos.DocumentosGuardados.Documento("faturas/" + java.util.UUID.randomUUID() + ".pdf", new byte[32])).toList();
        var par = naBase(b -> ChavesDasCopias.doCliente(b).orElseThrow());
        var local = Cifra.publica(ChavesDasCopias.local(ficheiros));
        var feita = new Copiador(peca(Ligacao.class), peca(ProgramasDoPostgres.class), pen, ficheiros, instalacao.id())
            .paraODestino(new Destino(destino, instalacao.id()), relogio.agora, par, List.of(par.publica(), local), bd -> perdidos);
        assertThat(feita.documentosEmFalta()).isEqualTo(21_000);
        var r = repor(destino.resolve(feita.nome()), "");
        assertThat(r.codigo()).as(r.texto()).isZero();
    }

    /** Se ela parar nos documentos, quem a chamou tem de saber que a base já é a da cópia. Um ficheiro destes não cabe na memória. */
    @Test
    void dizQueABaseJaFoiTrocadaAntesDeComecarOsDocumentos() throws Exception {
        var ids = cinco();
        var copia = copia();
        emitir(1);
        parar();
        try (var grande = new java.io.RandomAccessFile(pdf(ids.get(2)).toFile(), "rw")) {
            grande.setLength(3L << 30);
        }
        var texto = new java.io.ByteArrayOutputStream();
        assertThatThrownBy(() -> ferramenta(List.of("repor", copia.toString()), ambiente(), "", new java.io.PrintStream(texto, true, java.nio.charset.StandardCharsets.UTF_8), relogio))
            .isInstanceOf(OutOfMemoryError.class);
        assertThat(texto.toString(java.nio.charset.StandardCharsets.UTF_8)).contains("já está no lugar. Faltam os documentos.").doesNotContain("está reposta");
        assertThat(contar("fatura")).isEqualTo(5);
        Files.delete(pdf(ids.get(2)));
        assertThat(repor(copia, "", "--so-documentos").codigo()).isZero();
        assertThat(pdf(ids.get(2))).exists();
    }

    /** Já com a base trocada: diz o que falta, e volta-se a tentar só isso. */
    @Test
    void osPdfQueFaltemDizemSeEReporSeDepois() throws Exception {
        var ids = cinco();
        var copia = copia();
        parar();
        var noDestino = destino.resolve("documentos").resolve(CopiaGuardada.abrir(copia).manifesto().documentos()).resolve("faturas/" + ids.get(2) + ".pdf.cms");
        var fora = pasta.resolve("fora.cms");
        Files.move(noDestino, fora);
        Files.delete(pdf(ids.get(2)));
        var r = repor(copia, "");
        assertThat(r.codigo()).isEqualTo(9);
        assertThat(r.texto()).contains("faturas/" + ids.get(2) + ".pdf");
        Files.move(fora, noDestino);
        assertThat(repor(copia, "", "--so-documentos").codigo()).isZero();
        assertThat(pdf(ids.get(2))).exists();
    }

    @Test
    void osPedidosMalFeitosNaoFazemNada() throws Exception {
        parar();
        assertThat(ferramenta("", "repor").codigo()).isEqualTo(2);
        assertThat(ferramenta("", "repor", "a", "--forcar").codigo()).isEqualTo(2);
        var ambiente = ambiente();
        ambiente.remove("GESTPRO_BD_ADMIN_PALAVRA_PASSE");
        assertThat(ferramenta(List.of("repor", destino.toString()), ambiente, "", System.out, relogio)).isEqualTo(2);
        ambiente.put("GESTPRO_DADOS", pasta.resolve("outra").toString());
        assertThat(ferramenta(List.of("destino", destino.toString()), ambiente, "", System.out, relogio)).isEqualTo(2);
        assertThat(pasta.resolve("outra")).doesNotExist();
    }

    /** Em Windows a tarefa agendada não herda variáveis: vêm num ficheiro, que o script apaga. */
    @Test
    void aConfiguracaoTambemPodeVirNumFicheiro() throws Exception {
        emitir(1);
        var copia = copia();
        parar();
        var ficheiro = pasta.resolve("repor.properties");
        var p = new java.util.Properties();
        p.putAll(ambiente());
        try (var saida = Files.newBufferedWriter(ficheiro)) {
            p.store(saida, null);
        }
        assertThat(ferramenta(List.of("repor", copia.toString(), "--configuracao=" + ficheiro), Map.of(), "", System.out, relogio)).isZero();
        assertThat(ficheiro).as("apagá-lo é do script, que o criou").exists();
    }

    /** O mesmo ficheiro lê-se da mesma maneira aqui e no servidor. */
    @Test
    void oFicheiroDeConfiguracaoLeSeComoOServidorOLe() throws Exception {
        parar();
        var comAcento = pasta.resolve("Situação");
        Files.move(Path.of(dados), comAcento);
        var ficheiro = pasta.resolve("servidor.properties");
        var valor = comAcento.toString().replace("\\", "\\\\");
        for (var linha : List.of("GESTPRO_DADOS=" + valor, "GESTPRO_DADOS=" + valor.replace("ç", "\\u00e7").replace("ã", "\\u00e3"))) {
            Files.write(ficheiro, linha.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
            var noServidor = new org.springframework.boot.env.PropertiesPropertySourceLoader().load("x", new org.springframework.core.io.FileSystemResource(ficheiro)).getFirst().getProperty("GESTPRO_DADOS");
            assertThat(noServidor).hasToString(comAcento.toString());
            assertThat(ferramenta(List.of("destino", destino.toString(), "--configuracao=" + ficheiro), Map.of(), "", System.out, relogio)).as(linha).isZero();
        }
    }
}
