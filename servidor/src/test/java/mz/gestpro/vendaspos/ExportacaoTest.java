package mz.gestpro.vendaspos;

import static mz.gestpro.contratos.CodigoErro.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import mz.gestpro.PostosDeTeste;
import mz.gestpro.arranque.ClienteFixado;
import mz.gestpro.contratos.DadosExportaveis;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "teste.contexto=exportacao")
class ExportacaoTest extends CenarioDaExportacao {
    @Autowired List<DadosExportaveis> modulos;

    @Test
    void levaCadaTabelaComTantasLinhasComoABase() throws Exception {
        var b = balcao("GESTOR", "1000"); // quem pode devolver
        var venda = vendida(b, venda(b, comStock("5")));
        feito(201, devolver(b.quem(), venda.texto("id"), devolucao(por("DINHEIRO", "116"))));
        feito(201, pedir("POST", "/fornecedores", admin, Map.of("codigo", "F" + unico(), "nome", "Cimentos do Índico", "tipo", "JURIDICA", "nuit", unico(), "diasPagamento", 30)));
        var pdf = pedirBytes("/faturas/" + venda.texto("fatura") + "/pdf", admin);
        assertThat(pdf.estado()).isEqualTo(200);

        var pacote = exportar();
        var leiame = texto(pacote.get("LEIA-ME.txt"));
        var ficheiros = modulos.stream().flatMap(m -> m.ficheiros().stream()).toList();
        assertThat(ficheiros).hasSizeGreaterThan(40).allSatisfy(f -> {
            var linhas = valor(int.class, "SELECT count(*) FROM " + f.tabela().getName());
            assertThat(linhas(pacote, f.nome())).as(f.nome()).hasSize(linhas);
            assertThat(leiame).contains("dados/" + f.nome() + ".csv — " + f.descricao()).containsPattern(Pattern.quote("dados/" + f.nome() + ".csv") + "[^\r]*\r\n  Linhas: " + linhas + "\r\n");
        });
        assertThat(linhas(pacote, "vendas")).isNotEmpty();
        assertThat(linhas(pacote, "pos-devolucoes")).isNotEmpty();

        // As chaves juntam os ficheiros.
        var fatura = linhas(pacote, "facturas").stream().filter(f -> f.get("id").equals(venda.texto("fatura"))).findFirst().orElseThrow();
        assertThat(fatura).containsEntry("total", "116,00").containsEntry("data_emissao", "2027-01-15T11:00:00+02:00").containsEntry("cliente_nome", "Consumidor Final");
        assertThat(linhas(pacote, "lancamentos")).anyMatch(l -> l.get("id").equals(fatura.get("lancamento")));
        assertThat(linhas(pacote, "facturas-linhas")).anyMatch(l -> l.get("fatura").equals(fatura.get("id")) && l.get("taxa_iva").equals("0,160000"));
        assertThat(leiame).contains("fatura → dados/facturas.csv (id)").contains("Versão do GestPro: ");

        // O PDF é o que está guardado, pelo número do documento.
        var guardado = Files.readAllBytes(Path.of(dados, "faturas", venda.texto("fatura") + ".pdf"));
        assertThat(pacote.get("documentos/facturas/" + fatura.get("numero").replace('/', '-') + ".pdf")).isEqualTo(guardado);

        // O manifesto lê-se com «shasum -c» e tem todos os outros.
        var manifesto = texto(pacote.remove("manifesto.sha256")).lines().toList();
        assertThat(manifesto).containsExactlyInAnyOrderElementsOf(pacote.entrySet().stream().map(f -> sha256(f.getValue()) + "  " + f.getKey()).toList());
    }

    @Test
    void naoLevaSegredos() throws Exception {
        var supervisor = comPin("GESTOR");
        codigoDeEmparelhamento(admin);
        var segredos = new ArrayList<>(List.of("$argon2", PALAVRA_PASSE, codigoDeRecuperacao(), supervisor, admin, PostosDeTeste.principal(dados), PostosDeTeste.da(supervisor, dados)));
        // O que está na base, tal como se guarda e em hexadecimal ou base64.
        for (var sql : List.of("SELECT convert_to(palavra_passe, 'UTF8') FROM utilizador", "SELECT convert_to(pin, 'UTF8') FROM pin", "SELECT convert_to(codigo, 'UTF8') FROM codigo_recuperacao", "SELECT testemunho_sha256 FROM sessao",
                "SELECT segredo_sha256 FROM posto", "SELECT codigo_sha256 FROM codigo_emparelhamento", "SELECT privada_cifrada FROM chave_das_copias", "SELECT publica FROM chave_das_copias")) {
            var valores = bd.fetch(sql).getValues(0, byte[].class);
            assertThat(valores).as(sql).isNotEmpty();
            for (var v : valores) {
                segredos.add(new String(v, StandardCharsets.ISO_8859_1));
                segredos.add(HexFormat.of().formatHex(v));
                segredos.add(Base64.getEncoder().encodeToString(v));
            }
        }
        // E todos os ficheiros da pasta de dados que não sejam PDF: a licença, as chaves, o certificado.
        try (var pasta = Files.walk(Path.of(dados))) {
            for (var f : pasta.filter(Files::isRegularFile).filter(f -> !f.toString().endsWith(".pdf")).toList()) {
                var conteudo = Files.readAllBytes(f);
                if (conteudo.length >= 16) segredos.add(new String(conteudo, StandardCharsets.ISO_8859_1).strip());
            }
        }
        assertThat(segredos).hasSizeGreaterThan(20);
        exportar().forEach((nome, conteudo) -> {
            var tudo = new String(conteudo, StandardCharsets.ISO_8859_1);
            assertThat(segredos).as(nome).noneMatch(tudo::contains);
        });
    }

    @Test
    void soQuemAdministraENuncaPorPin() throws Exception {
        var antes = exportacoesNaAuditoria();
        for (var papel : List.of("GESTOR", "FINANCEIRO", "OPERADOR", "LEITURA")) assertThat(pedirBytes("/exportacao", entrarComo(papel)).codigo()).as(papel).isEqualTo(SEM_PERMISSAO);
        var segredo = PostosDeTeste.principal(dados);
        var entrou = admin;
        feito(204, pedir("PUT", "/sessao/pin", admin, Map.of("palavraPasse", PALAVRA_PASSE, "pin", PIN)));
        var porPin = feito(201, pedir("POST", "/sessao/pin", admin, Map.of("utilizador", idDe(admin), "pin", PIN))).texto("testemunho");
        PostosDeTeste.abriu(porPin, segredo);
        assertThat(pedirBytes("/exportacao", porPin).codigo()).isEqualTo(EXIGE_PALAVRA_PASSE);
        assertThat(pedirBytes("/exportacao", entrou).codigo()).isEqualTo(SESSAO_INVALIDA);
        admin = entrar("admin");
        assertThat(enviar(segredo, "HEAD", "/exportacao", admin, null).statusCode()).isEqualTo(404);
        assertThat(exportacoesNaAuditoria()).isEqualTo(antes);
    }

    private int exportacoesNaAuditoria() {
        return valor(int.class, "SELECT count(*) FROM registo_auditoria WHERE entidade = 'exportacao'");
    }

    @Test
    void ficaNaAuditoriaEAtePropriaExportacaoOConta() throws Exception {
        var antes = exportacoesNaAuditoria();
        var pacote = exportar();
        assertThat(exportacoesNaAuditoria()).isEqualTo(antes + 1);
        assertThat(linhas(pacote, "auditoria").getLast()).containsEntry("entidade", "exportacao").containsEntry("operacao", "EXPORTAR").containsEntry("autor", idDe(admin));
        bd.execute("SELECT 1"); // a base não ficou presa em nenhuma transacção
        assertThat(valor(int.class, "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND state LIKE 'idle in transaction%'")).isZero();
    }

    /** Uma venda feita a meio não espera pela exportação e não aparece em nenhum dos ficheiros que ainda faltavam. */
    @Test
    void eTudoDaMesmaFotografiaSemPararAsVendas() throws Exception {
        var b = balcao();
        var produto = comStock("5");
        vendida(b, venda(b, produto));
        var antes = Map.of("vendas", contar("venda"), "facturas", contar("fatura"), "lancamentos-partidas", contar("partida"), "stock-movimentos", contar("movimento_stock"), "caixa-movimentos", contar("movimento_caixa"));
        var aMeio = new CompletableFuture<R>();
        leituras.antesDeLer("armazem", () -> {
            try {
                aMeio.complete(CompletableFuture.supplyAsync(() -> vender(b, venda(b, produto))).get(20, TimeUnit.SECONDS));
            } catch (Exception e) {
                aMeio.completeExceptionally(e);
            }
        });
        var pacote = exportar();
        var nova = feito(201, aMeio.get(1, TimeUnit.SECONDS)).texto("id");
        antes.forEach((ficheiro, quantas) -> assertThat(linhas(pacote, ficheiro)).as(ficheiro).hasSize(quantas));
        pacote.forEach((nome, conteudo) -> assertThat(texto(conteudo)).as(nome).doesNotContain(nova));
        assertThat(contar("venda")).isEqualTo(antes.get("vendas") + 1);
    }

    /** As taxas lêem-se antes dos documentos: uma factura que entrasse no meio podia ter uma taxa sem coluna. */
    @Test
    void oMesEmCsvTambemEDaMesmaFotografia() throws Exception {
        var b = balcao();
        var produto = comStock("5");
        vendida(b, venda(b, produto));
        var aMeio = new CompletableFuture<R>();
        leituras.antesDe(sql -> sql.contains("order by \"data_emissao\""), () -> aMeio.complete(CompletableFuture.supplyAsync(() -> vender(b, venda(b, produto))).join()));
        var csv = texto(pedirBytes("/faturacao/documentos-do-mes/csv?mes=2027-01", admin).corpo());
        var nova = feito(201, aMeio.get(1, TimeUnit.SECONDS)).texto("fatura");
        var numero = '"' + valor(String.class, "SELECT numero FROM fatura WHERE id = '" + UUID.fromString(nova) + "'") + '"';
        assertThat(csv).doesNotContain(numero);
        assertThat(texto(pedirBytes("/faturacao/documentos-do-mes/csv?mes=2027-01", admin).corpo())).contains(numero);
    }

    private int contar(String tabela) {
        return valor(int.class, "SELECT count(*) FROM " + tabela);
    }

    @Test
    void umaDeCadaVezESoltaSeQuandoAcaba() throws Exception {
        var parada = new CountDownLatch(1);
        var continuar = new CountDownLatch(1);
        leituras.antesDeLer("armazem", () -> {
            parada.countDown();
            try {
                continuar.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        var primeira = CompletableFuture.supplyAsync(() -> {
            try {
                return exportar();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            assertThat(parada.await(20, TimeUnit.SECONDS)).isTrue();
            var antes = exportacoesNaAuditoria();
            assertThat(pedirBytes("/exportacao", admin).codigo()).isEqualTo(EXPORTACAO_EM_CURSO);
            assertThat(exportacoesNaAuditoria()).isEqualTo(antes);
        } finally {
            continuar.countDown();
        }
        assertThat(primeira.get(20, TimeUnit.SECONDS)).containsKey("manifesto.sha256");
        assertThat(exportar()).containsKey("manifesto.sha256");
    }

    /** Antes de sair o primeiro bloco ainda há resposta; depois, a ligação cai, para ninguém guardar um pacote cortado como bom. */
    @Test
    void umaFalhaNuncaPassaPorPacoteInteiro() throws Exception {
        Runnable falhar = () -> {
            throw new IllegalStateException("avaria");
        };
        leituras.antesDeLer("registo_acesso", falhar); // o primeiro ficheiro
        assertThat(pedirBytes("/exportacao", admin).codigo()).isEqualTo(ERRO_INTERNO);

        // Bastante para já ter saído alguma coisa quando se chegar às vendas.
        bd.execute("INSERT INTO registo_auditoria SELECT gen_random_uuid(), 'teste', md5(n::text), 'TESTE', NULL, NULL, gen_random_uuid(), now() FROM generate_series(1, 2000) n");
        leituras.antesDeLer("venda", falhar);
        // Lido em bruto: um zip estragado também é uma IOException, e o que aqui conta é o HTTP acabar cortado.
        try (var cliente = ClienteFixado.cliente(dados); var corpo = abrirExportacao(cliente, admin).body()) {
            assertThatThrownBy(corpo::readAllBytes).isInstanceOf(java.io.IOException.class);
        }
        assertThat(exportar()).containsKey("manifesto.sha256");
    }

    /** Quem fecha a janela a meio não deixa a exportação presa. */
    @Test
    void quemDesisteNaoImpedeASeguinte() throws Exception {
        bd.execute("INSERT INTO registo_auditoria SELECT gen_random_uuid(), 'teste', md5(n::text), 'TESTE', NULL, NULL, gen_random_uuid(), now() FROM generate_series(1, 100000) n");
        try (var cliente = ClienteFixado.cliente(dados)) {
            var r = abrirExportacao(cliente, admin);
            try (var corpo = r.body()) {
                assertThat(r.statusCode()).isEqualTo(200);
                assertThat(corpo.readNBytes(10)).hasSize(10);
            }
        }
        var limite = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (pedirBytes("/exportacao", admin).estado() == 409) assertThat(System.nanoTime()).isLessThan(limite);
    }

    @Test
    void formulasEAcentos() throws Exception {
        var nome = "=HYPERLINK(\"http://x\";\"Pão & Companhia\")";
        var c = cliente("nome", nome, "telefone", "+258 84 123 4567", "cidade", "Namaacha; «sede»");
        var linha = linhas(exportar(), "clientes").stream().filter(l -> l.get("id").equals(c)).findFirst().orElseThrow();
        assertThat(linha).containsEntry("nome", "'" + nome).containsEntry("telefone", "'+258 84 123 4567").containsEntry("cidade", "Namaacha; «sede»").containsEntry("activo", "sim").containsEntry("email", null);
    }

    /** O que falta ou mudou no disco diz-se, e o resto sai na mesma. */
    @Test
    void umPdfEmFaltaOuAlteradoDizSeNoLeiaMe() throws Exception {
        var b = balcao();
        var numeros = new ArrayList<String>();
        for (var estragar : List.of(true, false)) {
            var v = vendida(b, venda(b, comStock("1")));
            assertThat(pedirBytes("/faturas/" + v.texto("fatura") + "/pdf", admin).estado()).isEqualTo(200);
            numeros.add(valor(String.class, "SELECT replace(numero, '/', '-') FROM fatura WHERE id = '" + UUID.fromString(v.texto("fatura")) + "'"));
            var ficheiro = Path.of(dados, "faturas", v.texto("fatura") + ".pdf");
            if (estragar) Files.writeString(ficheiro, "outro");
            else Files.delete(ficheiro);
        }
        var pacote = exportar();
        assertThat(texto(pacote.get("LEIA-ME.txt"))).contains("documentos/facturas/" + numeros.get(0) + ".pdf: não é o que se gravou").contains("documentos/facturas/" + numeros.get(1) + ".pdf: falta no Servidor");
        assertThat(texto(pacote.get("documentos/facturas/" + numeros.get(0) + ".pdf"))).isEqualTo("outro");
        assertThat(pacote).doesNotContainKey("documentos/facturas/" + numeros.get(1) + ".pdf");
    }

    static String sha256(byte[] conteudo) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(conteudo));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
