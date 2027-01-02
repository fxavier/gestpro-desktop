package mz.gestpro.copias;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.contratos.Aviso;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.FonteDeAvisos;
import mz.gestpro.licenciamento.Renovacao;
import mz.gestpro.nucleo.ChavesDeTaxas;
import mz.gestpro.nucleo.EmissorDeTaxas;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import tools.jackson.databind.JsonNode;

/** Cada aviso de avisos.md aparece e desaparece pelo caminho de produção, e só a quem o deve ver. */
class AvisosTest extends CenarioDeCopias {
    private static final Duration DIA = Duration.ofDays(1);
    private static final String PIN = "739158";
    private static final List<String> OUTROS = List.of("GESTOR", "FINANCEIRO", "OPERADOR", "LEITURA");

    private final EmissorDeTaxas emissorDeTaxas = new EmissorDeTaxas();
    private boolean falhaUma, haRenovacao, semLicenca;
    private int revisao = 10;
    /** Por papel: quem é e de onde entra. */
    private final Map<String, Pessoa> pessoas = new HashMap<>();

    private record Pessoa(String nome, String id, String segredo) {}

    @Override
    protected boolean comLicenca() {
        return !semLicenca;
    }

    @Override
    protected void pecas(GenericApplicationContext servidor) {
        super.pecas(servidor);
        servidor.registerBean("taxasDeTeste", ChavesDeTaxas.class, emissorDeTaxas::chaves, d -> d.setPrimary(true));
        if (haRenovacao) servidor.registerBean("renovacaoDeTeste", Renovacao.class, () -> new Renovacao(servidor.getBean(DSLContext.class)) {
            @Override
            protected boolean disponivel() {
                return true;
            }
        }, d -> d.setPrimary(true));
        if (falhaUma) servidor.registerBean("fonteQueFalha", FonteDeAvisos.class, () -> new FonteDeAvisos() {
            @Override
            public String nome() {
                return "ARRANQUE";
            }

            @Override
            public List<Aviso> avisos() {
                throw new IllegalStateException("não sai");
            }
        });
    }

    private List<JsonNode> avisos(String quem) {
        var r = pedir("GET", "/avisos", quem, null);
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        return r.corpo().get("itens").valueStream().toList();
    }

    private List<String> codigos(String quem) {
        return avisos(quem).stream().map(a -> a.get("codigo").asString()).toList();
    }

    /** «GRAVIDADE {dados}» do administrador, ou nulo se não o vê. */
    private String aviso(String codigo) {
        var iguais = avisos(admin).stream().filter(a -> a.get("codigo").asString().equals(codigo)).map(a -> a.get("gravidade").asString() + " " + a.get("dados")).toList();
        assertThat(iguais).hasSizeLessThanOrEqualTo(1);
        return iguais.isEmpty() ? null : iguais.getFirst();
    }

    private void passar(Duration quanto) {
        ir(relogio.agora.plus(quanto));
    }

    /** Com a sessão renovada: a de antes já caducou. */
    private void ir(Instant quando) {
        relogio.agora = quando;
        admin = entrar("admin");
    }

    private void comPessoas() {
        for (var papel : OUTROS) {
            var nome = "u" + unico();
            var id = pedir("POST", "/utilizadores", admin, Map.of("nomeUtilizador", nome, "nome", "Uma Pessoa", "palavraPasse", PALAVRA_PASSE, "papeis", List.of(papel))).texto("id");
            pessoas.put(papel, new Pessoa(nome, id, emparelhar()));
        }
        var operador = pessoas.get("OPERADOR");
        assertThat(pedir("PUT", "/sessao/pin", entrar(operador.nome(), operador.segredo()), Map.of("palavraPasse", PALAVRA_PASSE, "pin", PIN)).estado()).isEqualTo(204);
    }

    private String como(String papel) {
        return entrar(pessoas.get(papel).nome(), pessoas.get(papel).segredo());
    }

    private String operadorPorPin() {
        var p = pessoas.get("OPERADOR");
        var r = pedirDe(p.segredo(), "POST", "/sessao/pin", null, Map.of("utilizador", p.id(), "pin", PIN));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        PostosDeTeste.abriu(r.texto("testemunho"), p.segredo());
        return r.texto("testemunho");
    }

    private void importar(Duration validade, Object... limites) {
        var ficheiro = emissor.licenca(instalacao, ++revisao, relogio.agora, relogio.agora.plus(validade), c -> {
            alterarLicenca(c);
            if (limites.length > 0) c.put("limites", com(Map.of(), limites));
        });
        assertThat(pedir("PUT", "/licenca", admin, Map.of("ficheiro", ficheiro)).estado()).isEqualTo(200);
    }

    /** Quem mexa na base por fora, com os triggers desligados. */
    private void adulterar(String sql) {
        naBase(b -> {
            b.transaction(t -> {
                t.dsl().execute("SET LOCAL session_replication_role = replica");
                assertThat(t.dsl().execute(sql)).isPositive();
            });
            return null;
        });
    }

    @Test
    void asCopiasPorConfigurarEAtrasadas() throws Exception {
        assertThat(aviso("COPIAS_POR_CONFIGURAR")).isEqualTo("FORTE {\"falta\":\"SEM_ESCOLHA\"}");
        assertThat(aviso("COPIA_ATRASADA")).as("ainda não se podem fazer").isNull();
        activarCopias();
        assertThat(aviso("COPIAS_POR_CONFIGURAR")).isNull();
        assertThat(aviso("COPIA_ATRASADA")).as("nunca houve nenhuma").isEqualTo("FORTE {}");
        copia();
        assertThat(codigos(admin)).isEmpty();

        var feita = relogio.agora;
        passar(DIA.minusSeconds(1));
        assertThat(aviso("COPIA_ATRASADA")).isNull();
        aoDespejar = Process::destroyForcibly;
        passar(Duration.ofSeconds(1));
        assertThat(pedirCopia().has("erro")).isTrue();
        assertThat(aviso("COPIA_ATRASADA")).contains("\"ultimaEm\":\"" + feita + "\"", "\"erro\":\"PG_DUMP_FALHOU\"").startsWith("FORTE");
        assertThat(avisos(admin).getFirst().get("desde").asString()).isEqualTo(feita.plus(DIA).toString());
        aoDespejar = p -> {};
        copia();
        assertThat(codigos(admin)).isEmpty();

        parar();
        semDestino = true;
        arrancar();
        assertThat(aviso("COPIAS_POR_CONFIGURAR")).isEqualTo("FORTE {\"falta\":\"SEM_DESTINO\"}");
    }

    @Test
    void oRestauroPorTestar() {
        activarCopias();
        copia();
        passar(DIA.multipliedBy(14));
        assertThat(aviso("RESTAURO_POR_TESTAR")).isNull();
        passar(Duration.ofSeconds(1));
        assertThat(aviso("RESTAURO_POR_TESTAR")).as("há cópias há catorze dias e nunca se experimentou nenhuma").isEqualTo("AVISO {}");

        peca(Vigia.class).verificar();
        assertThat(aviso("RESTAURO_POR_TESTAR")).startsWith("FORTE").contains("\"erro\":\"TESTE_SEM_BASE_DE_PROVA\"", "\"ultimoEm\":\"" + relogio.agora + "\"");
        comoAdministrador("CREATE DATABASE " + base + "_prova OWNER " + CONTA);
        passar(Duration.ofHours(25));
        peca(Vigia.class).verificar();
        assertThat(codigos(admin)).isEmpty();

        var testado = relogio.agora;
        passar(DIA.multipliedBy(14).plusSeconds(1));
        assertThat(aviso("RESTAURO_POR_TESTAR")).isEqualTo("AVISO {\"ultimoEm\":\"" + testado + "\"}");
        peca(Vigia.class).verificar();
        assertThat(codigos(admin)).isEmpty();
    }

    @Test
    void oDiscoQuaseCheio() {
        comPessoas();
        var operador = operadorPorPin();
        disco.livre = 2L << 30;
        assertThat(aviso("DISCO_CHEIO")).isNull();
        disco.livre--;
        assertThat(aviso("DISCO_CHEIO")).isEqualTo("AVISO {\"livres\":2147483647}");
        assertThat(codigos(operador)).as("ainda se vende").isEmpty();
        disco.livre = 500L << 20;
        assertThat(aviso("DISCO_CHEIO")).startsWith("AVISO");
        disco.livre--;
        assertThat(aviso("DISCO_CHEIO")).isEqualTo("URGENTE {\"livres\":524287999}");
        assertThat(codigos(operador)).containsExactly("DISCO_CHEIO");
        disco.livre = Long.MAX_VALUE;
        assertThat(aviso("DISCO_CHEIO")).isNull();
    }

    @Test
    void aLicencaAAcabarEDepoisALeitura() {
        comPessoas();
        var fim = INICIO.plus(DIA.multipliedBy(200));
        ir(fim.minus(DIA.multipliedBy(30)).minusSeconds(1));
        assertThat(aviso("LICENCA_A_ACABAR")).as("31 dias").isNull();
        for (var passo : Map.of(30, "AVISO", 15, "FORTE", 7, "URGENTE").entrySet().stream().sorted(Map.Entry.<Integer, String>comparingByKey().reversed()).toList()) {
            ir(fim.minus(DIA.multipliedBy(passo.getKey())));
            assertThat(aviso("LICENCA_A_ACABAR")).startsWith(passo.getValue()).contains("\"dias\":" + passo.getKey(), "\"validaAte\":\"" + fim + "\"");
        }
        assertThat(codigos(operadorPorPin())).isEmpty();
        ir(fim.plusSeconds(1));
        assertThat(aviso("LICENCA_A_ACABAR")).isNull();
        assertThat(aviso("LICENCA_EM_TOLERANCIA")).startsWith("URGENTE").contains("\"dias\":15", "\"validaAte\":\"" + fim + "\"");
        assertThat(codigos(operadorPorPin())).isEmpty();

        ir(fim.plus(DIA.multipliedBy(15)).plusSeconds(1));
        assertThat(aviso("LICENCA_EM_TOLERANCIA")).isNull();
        assertThat(aviso("INSTALACAO_EM_LEITURA")).isEqualTo("URGENTE {\"motivo\":\"LICENCA_TERMINADA\"}");
        assertThat(codigos(operadorPorPin())).containsExactly("INSTALACAO_EM_LEITURA");
        importar(DIA.multipliedBy(200));
        assertThat(codigos(admin)).doesNotContain("INSTALACAO_EM_LEITURA", "LICENCA_A_ACABAR", "LICENCA_EM_TOLERANCIA");
        assertThat(codigos(operadorPorPin())).isEmpty();
    }

    /** O ponto 8: as permissões que o ecrã mostra mudam com os módulos; as que escolhem os avisos não. */
    @Test
    void semLicencaESemRelogioOAdministradorContinuaAReceberOsDele() {
        semLicenca = true;
        nascer();
        assertThat(aviso("INSTALACAO_EM_LEITURA")).isEqualTo("URGENTE {\"motivo\":\"SEM_FICHEIRO\"}");
        assertThat(codigos(admin)).as("sem Licença").contains("COPIAS_POR_CONFIGURAR");
        ficheiros.gravar("licenca/licenca.lic", "estragado".getBytes(StandardCharsets.US_ASCII));
        assertThat(aviso("INSTALACAO_EM_LEITURA")).isEqualTo("URGENTE {\"motivo\":\"FICHEIRO_RECUSADO\"}");
        assertThat(codigos(admin)).as("em Leitura").contains("COPIAS_POR_CONFIGURAR");

        importar(DIA.multipliedBy(200));
        ir(INICIO.plusSeconds(3600));
        avisos(admin); // o servidor vê as horas
        ir(INICIO);
        assertThat(aviso("RELOGIO_RECUADO")).isEqualTo("URGENTE {}");
        assertThat(codigos(admin)).as("com o relógio recuado").contains("COPIAS_POR_CONFIGURAR").doesNotContain("INSTALACAO_EM_LEITURA");
        ir(INICIO.plusSeconds(3600));
        assertThat(aviso("RELOGIO_RECUADO")).isNull();
    }

    @Test
    void oPeriodoProvisorio() {
        activarCopias();
        var copia = copia();
        var codigo = codigoDeRecuperacao();
        computadorNovo();
        assertThat(ferramenta(codigo + "\n", "repor", copia.toString()).codigo()).isZero();
        arrancar();
        admin = entrar("admin");
        assertThat(aviso("SERIES_POR_CONFIRMAR")).isNotNull();
        assertThat(aviso("INSTALACAO_EM_LEITURA")).as("por iniciar").isEqualTo("URGENTE {\"motivo\":\"SEM_FICHEIRO\"}");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(aviso("SERIES_POR_CONFIRMAR")).isNull();

        var inicio = relogio.agora;
        assertThat(pedir("POST", "/licenca/periodo-provisorio", admin, null).estado()).isEqualTo(201);
        assertThat(aviso("PERIODO_PROVISORIO")).startsWith("URGENTE").contains("\"dias\":7", "\"ate\":\"" + inicio.plus(DIA.multipliedBy(7)) + "\"");
        assertThat(aviso("INSTALACAO_EM_LEITURA")).isNull();

        ir(inicio.minus(DIA));
        assertThat(pedir("PUT", "/licenca/desbloqueio", admin, Map.of("ficheiro", emissor.desbloqueio(instalacao, relogio.agora))).estado()).isEqualTo(204);
        assertThat(aviso("INSTALACAO_EM_LEITURA")).isEqualTo("URGENTE {\"motivo\":\"PROVISORIO_PARADO\"}");
        ir(inicio.plus(DIA.multipliedBy(7)).plusSeconds(1));
        assertThat(aviso("PERIODO_PROVISORIO")).isNull();
        assertThat(aviso("INSTALACAO_EM_LEITURA")).isEqualTo("URGENTE {\"motivo\":\"PROVISORIO_TERMINADO\"}");
        importar(DIA.multipliedBy(200));
        assertThat(codigos(admin)).doesNotContain("INSTALACAO_EM_LEITURA", "PERIODO_PROVISORIO");
    }

    @Test
    void umAvisoPorCadaLimiteExcedido() {
        comPessoas();
        for (var a : List.of("A1", "A2")) assertThat(pedir("POST", "/armazens", admin, Map.of("codigo", a, "nome", a)).estado()).isEqualTo(201);
        var postos = pedir("GET", "/postos", admin, null).corpo().get("itens").valueStream().filter(p -> p.get("activo").asBoolean()).count();
        var armazens = naBase(b -> b.fetchSingle("SELECT count(*) FROM armazem WHERE activo").get(0, Integer.class));
        importar(DIA.multipliedBy(200), "utilizadores", 4, "postos", 1, "armazens", 1);
        assertThat(avisos(admin).stream().filter(a -> a.get("codigo").asString().equals("LIMITE_EXCEDIDO")).map(a -> {
            var d = a.get("dados");
            return a.get("gravidade").asString() + " " + d.get("limite").asString() + " " + d.get("tem") + "/" + d.get("permite");
        })).containsExactlyInAnyOrder("FORTE UTILIZADORES 5/4", "FORTE POSTOS " + postos + "/1", "FORTE ARMAZENS " + armazens + "/1");
        assertThat(codigos(operadorPorPin())).isEmpty();
        importar(DIA.multipliedBy(200), "utilizadores", 5, "postos", null, "armazens", null);
        assertThat(codigos(admin)).doesNotContain("LIMITE_EXCEDIDO");
    }

    /** O contacto ainda não tem quem o grave: é da renovação. Aqui prova-se o que já se decide. */
    @Test
    void aRenovacaoSemContactoSoComServico() {
        // A migração põe a hora da base de dados, que é a verdadeira.
        var criada = naBase(b -> b.fetchSingle("SELECT mudada_em FROM renovacao").get(0, java.time.OffsetDateTime.class)).toInstant();
        var catorze = criada.plus(DIA.multipliedBy(14));
        ir(catorze.minusMillis(1));
        importar(DIA.multipliedBy(20));
        assertThat(codigos(admin)).contains("LICENCA_A_ACABAR").doesNotContain("RENOVACAO_SEM_CONTACTO");

        parar();
        haRenovacao = true;
        arrancar();
        admin = entrar("admin");
        assertThat(codigos(admin)).as("um instante antes dos 14 dias").contains("LICENCA_A_ACABAR").doesNotContain("RENOVACAO_SEM_CONTACTO");
        ir(catorze);
        assertThat(aviso("RENOVACAO_SEM_CONTACTO")).isEqualTo("AVISO {\"dias\":20}");
        // Ainda não há operação que a desligue.
        naBase(b -> b.execute("UPDATE renovacao SET ligada = false"));
        assertThat(aviso("RENOVACAO_SEM_CONTACTO")).as("desligada").isNull();
        naBase(b -> b.execute("UPDATE renovacao SET ligada = true"));
        assertThat(aviso("RENOVACAO_SEM_CONTACTO")).isNotNull();
        importar(DIA.multipliedBy(31));
        assertThat(aviso("RENOVACAO_SEM_CONTACTO")).as("a mais de 30 dias do fim").isNull();
    }

    @Test
    void asTaxasAntigas() {
        var pacote0 = Instant.parse("2026-12-30T00:00:00Z");
        ir(pacote0.plus(DIA.multipliedBy(180)));
        assertThat(aviso("TAXAS_ANTIGAS")).isNull();
        passar(DIA);
        assertThat(aviso("TAXAS_ANTIGAS")).isEqualTo("AVISO {\"dias\":181}");
        var conteudo = EmissorDeTaxas.conteudo(1, EmissorDeTaxas.tabela(null));
        conteudo.put("emitidoEm", relogio.agora.toString());
        var r = pedir("PUT", "/taxas", admin, Map.of("ficheiro", emissorDeTaxas.assinar(EmissorDeTaxas.TIPO, conteudo)));
        assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(200);
        assertThat(aviso("TAXAS_ANTIGAS")).isNull();
    }

    @Test
    void asSeriesPorConfirmar() throws Exception {
        comPessoas();
        emitir(1);
        assertThat(aviso("SERIES_POR_CONFIRMAR")).isNull();
        var guardado = pasta.resolve("registo-guardado");
        Files.move(ficheiroDoRegisto(), guardado);
        assertThat(aviso("SERIES_POR_CONFIRMAR")).as("com o servidor a andar").isEqualTo("URGENTE {\"motivo\":\"REGISTO_EM_FALTA\"}");
        Files.move(guardado, ficheiroDoRegisto());
        assertThat(aviso("SERIES_POR_CONFIRMAR")).isNull();

        parar();
        Files.move(ficheiroDoRegisto(), guardado);
        arrancar();
        admin = entrar("admin");
        assertThat(aviso("SERIES_POR_CONFIRMAR")).isEqualTo("URGENTE {\"motivo\":\"" + situacao().get("motivo").asString() + "\"}");
        assertThat(codigos(operadorPorPin())).containsExactly("SERIES_POR_CONFIRMAR");
        assertThat(decidir("ENCERRAR").estado()).isEqualTo(204);
        assertThat(aviso("SERIES_POR_CONFIRMAR")).isNull();
        assertThat(codigos(operadorPorPin())).isEmpty();
    }

    @Test
    void aIntegridadeFalhada() {
        emitir(2);
        integridade();
        assertThat(aviso("INTEGRIDADE_FALHADA")).isNull();
        adulterar("UPDATE fatura SET subtotal = subtotal + 1, total = total + 1 WHERE numero = 'FAT/2027/000001'");
        assertThat(aviso("INTEGRIDADE_FALHADA")).as("só o que se verificou").isNull();
        assertThat(integridade().get("falhas").size()).as("mais de um motivo no mesmo documento").isGreaterThan(1);
        assertThat(aviso("INTEGRIDADE_FALHADA")).startsWith("URGENTE").contains("\"falhas\":1", "\"verificadaEm\":\"" + relogio.agora + "\"");
        adulterar("UPDATE fatura SET subtotal = subtotal - 1, total = total - 1 WHERE numero = 'FAT/2027/000001'");
        assertThat(integridade().get("falhas")).isEmpty();
        assertThat(aviso("INTEGRIDADE_FALHADA")).isNull();
    }

    @Test
    void oMesPorFecharDepoisDoDiaDez() {
        comPessoas();
        emitir(1);
        ir(em("2027-02-10T21:59:59Z")); // ainda dia 10 em Maputo
        assertThat(aviso("MES_POR_FECHAR")).isNull();
        ir(em("2027-02-10T22:00:00Z"));
        assertThat(aviso("MES_POR_FECHAR")).startsWith("AVISO").contains("\"mes\":\"2027-01\"", "\"quantos\":1");
        assertThat(codigos(como("FINANCEIRO"))).containsExactly("MES_POR_FECHAR");
        for (var papel : List.of("GESTOR", "OPERADOR", "LEITURA")) assertThat(codigos(como(papel))).as(papel).isEmpty();
        emitir(1);
        ir(em("2027-03-05T08:00:00Z"));
        assertThat(aviso("MES_POR_FECHAR")).as("o de Janeiro não se cala em Março, e o de Fevereiro ainda tem prazo").contains("\"mes\":\"2027-01\"", "\"quantos\":1");
        ir(em("2027-03-11T08:00:00Z"));
        assertThat(aviso("MES_POR_FECHAR")).contains("\"mes\":\"2027-01\"", "\"quantos\":2");

        for (var mes : List.of("2027-01", "2027-02")) {
            integridade();
            assertThat(pedir("POST", "/contabilidade/periodos/" + mes + "/iva", admin, null).estado()).isEqualTo(201);
            var r = pedir("POST", "/contabilidade/periodos/" + mes + "/fecho", admin, Map.of("id", UUID.randomUUID()));
            assertThat(r.estado()).as("%s", r.corpo()).isEqualTo(201);
        }
        assertThat(aviso("MES_POR_FECHAR")).isNull();
    }

    /** Os que podem existir ao mesmo tempo. Os outros (a acabar, em Tolerância, provisório, limites) provam-se acima com a mesma pessoa. */
    @Test
    void comTodosEUmaFonteAFalharCadaUmRecebeSoOsSeus() throws Exception {
        comPessoas();
        emitir(1);
        adulterar("UPDATE fatura SET cliente_nome = 'Outro' WHERE numero = 'FAT/2027/000001'");
        integridade();
        parar();
        falhaUma = true;
        Files.delete(ficheiroDoRegisto());
        arrancar();
        ir(INICIO.plus(DIA.multipliedBy(220)));
        avisos(admin);
        ir(INICIO.plus(DIA.multipliedBy(220)).minusSeconds(3600));
        disco.livre = 100L << 20;

        var paramAVenda = List.of("DISCO_CHEIO", "INSTALACAO_EM_LEITURA", "RELOGIO_RECUADO", "SERIES_POR_CONFIRMAR");
        var vistos = codigos(admin);
        assertThat(vistos).containsExactlyInAnyOrder("DISCO_CHEIO", "INSTALACAO_EM_LEITURA", "RELOGIO_RECUADO", "SERIES_POR_CONFIRMAR", "INTEGRIDADE_FALHADA",
            "COPIAS_POR_CONFIGURAR", "TAXAS_ANTIGAS", "MES_POR_FECHAR", "AVISO_INDISPONIVEL");
        assertThat(vistos.subList(0, 4)).as("primeiro o que pára a venda").containsExactlyInAnyOrderElementsOf(paramAVenda);
        assertThat(avisos(admin).stream().map(a -> a.get("gravidade").asString()).distinct()).containsExactly("URGENTE", "FORTE", "AVISO");
        assertThat(aviso("AVISO_INDISPONIVEL")).isEqualTo("AVISO {\"fonte\":\"ARRANQUE\"}");

        assertThat(codigos(operadorPorPin())).containsExactlyInAnyOrderElementsOf(paramAVenda);
        for (var papel : List.of("GESTOR", "OPERADOR", "LEITURA")) assertThat(codigos(como(papel))).as(papel).containsExactlyInAnyOrderElementsOf(paramAVenda);
        assertThat(codigos(como("FINANCEIRO"))).hasSize(5).containsAll(paramAVenda).contains("MES_POR_FECHAR");
        assertThat(pedir("GET", "/avisos", null, null).codigo()).isEqualTo(CodigoErro.SESSAO_INVALIDA);
    }
}
