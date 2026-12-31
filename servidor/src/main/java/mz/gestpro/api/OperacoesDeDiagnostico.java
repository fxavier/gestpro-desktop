package mz.gestpro.api;

import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.SeccaoDoDiagnostico;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** O pacote para o suporte, que não tem acesso remoto. Cada secção tem a sua transacção: uma que falhe não estraga as outras. */
@RestController
class OperacoesDeDiagnostico {
    private static final Logger REGISTO = LoggerFactory.getLogger(OperacoesDeDiagnostico.class);
    private static final DateTimeFormatter NOME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private final List<SeccaoDoDiagnostico> seccoes;
    private final JsonMapper json;
    private final Clock clock;

    OperacoesDeDiagnostico(List<SeccaoDoDiagnostico> seccoes, JsonMapper json, Clock clock) {
        this.seccoes = seccoes;
        this.json = json;
        this.clock = clock;
    }

    @GetMapping("/api/v1/diagnostico")
    @Operacao(classe = CONSULTA, modulo = Modulo.NUCLEO, permissao = "core_tenancy:configurar", transaccaoPropria = true)
    ResponseEntity<byte[]> descarregarDiagnostico() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var seccao : seccoes.stream().sorted(Comparator.comparing(SeccaoDoDiagnostico::ficheiro)).toList()) {
                zip.putNextEntry(new ZipEntry(seccao.ficheiro()));
                zip.write(escrita(seccao));
                zip.closeEntry();
            }
        }
        var nome = "gestpro-diagnostico-" + NOME.format(clock.instant().atZone(clock.getZone())) + ".zip";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + nome + "\"").body(bytes.toByteArray());
    }

    /** Da falha vai só o tipo: a mensagem pode trazer dados. */
    private byte[] escrita(SeccaoDoDiagnostico seccao) {
        try {
            return json.writeValueAsBytes(seccao.conteudo());
        } catch (RuntimeException e) {
            REGISTO.warn("Uma secção do diagnóstico falhou", e);
            return json.writeValueAsBytes(Map.of("erro", e instanceof Recusa r ? r.codigo().name() : e.getClass().getName()));
        }
    }
}
