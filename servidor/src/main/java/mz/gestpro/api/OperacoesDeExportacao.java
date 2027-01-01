package mz.gestpro.api;

import static mz.gestpro.contratos.Operacao.Classe.MANUTENCAO;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Descarga;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OperacoesDeExportacao {
    private static final DateTimeFormatter NOME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private final Exportacao exportacao;
    private final Auditoria auditoria;
    private final TransactionTemplate transaccao;
    private final Clock clock;
    /** Cada uma prende uma ligação à base, uma fotografia e um processador, enquanto a loja vende. */
    private final Semaphore vez = new Semaphore(1);

    OperacoesDeExportacao(Exportacao exportacao, Auditoria auditoria, PlatformTransactionManager gestor, Clock clock) {
        this.exportacao = exportacao;
        this.auditoria = auditoria;
        this.transaccao = new TransactionTemplate(gestor);
        this.clock = clock;
    }

    /** Regista-se antes de sair o primeiro octeto: quem ficou só com parte também levou dados. */
    @GetMapping("/api/v1/exportacao")
    @Operacao(classe = MANUTENCAO, modulo = Modulo.NUCLEO, permissao = "core_tenancy:configurar", transaccaoPropria = true)
    void exportarTudo(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, HttpServletResponse resposta) throws IOException {
        if (!vez.tryAcquire()) throw new Recusa(CodigoErro.EXPORTACAO_EM_CURSO);
        try {
            transaccao.executeWithoutResult(t -> auditoria.registar("exportacao", UUID.randomUUID().toString(), "EXPORTAR", Map.of(), Map.of(), autor.id()));
            var nome = "gestpro-exportacao-" + NOME.format(clock.instant().atZone(clock.getZone())) + ".zip";
            Descarga.enviar(resposta, "application/zip", nome, exportacao::escrever);
        } finally {
            vez.release();
        }
    }
}
