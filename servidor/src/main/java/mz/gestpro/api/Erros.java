package mz.gestpro.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletResponse;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.util.Map;
import java.util.TreeMap;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Toda a falha sai como o esquema {@code Erro} do contrato, sem repetir valores recebidos. */
@RestControllerAdvice
class Erros {
    private static final Logger REGISTO = LoggerFactory.getLogger(Erros.class);

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Erro(String type, String title, int status, CodigoErro codigo, Map<String, String> campos, Map<String, String> detalhes) {}

    @ExceptionHandler
    ResponseEntity<Erro> recusa(Recusa e) {
        return responder(e.codigo(), null, e.detalhes().isEmpty() ? null : e.detalhes());
    }

    @ExceptionHandler
    ResponseEntity<Erro> invalido(MethodArgumentNotValidException e) {
        var campos = new TreeMap<String, String>();
        e.getFieldErrors().forEach(f -> campos.putIfAbsent(f.getField(), f.getDefaultMessage()));
        return responder(CodigoErro.PEDIDO_INVALIDO, campos);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Erro> ilegivel() {
        return responder(CodigoErro.PEDIDO_INVALIDO, null);
    }

    @ExceptionHandler
    ResponseEntity<Erro> inesperado(Exception e, HttpServletResponse resposta) throws Exception {
        // Já saiu parte de um ficheiro. Responder aqui fechava a resposta como se estivesse inteira; assim o Tomcat corta a ligação.
        if (resposta.isCommitted()) throw e;
        if (e instanceof ErrorResponse r && r.getStatusCode().is4xxClientError()) return responder(CodigoErro.PEDIDO_INVALIDO, null);
        if (semBaseDeDados(e)) {
            REGISTO.warn("Base de dados indisponível: {}", NestedExceptionUtils.getMostSpecificCause(e).toString());
            return responder(CodigoErro.BASE_DADOS_INDISPONIVEL, null);
        }
        REGISTO.error("Erro inesperado", e);
        return responder(CodigoErro.ERRO_INTERNO, null);
    }

    private static ResponseEntity<Erro> responder(CodigoErro codigo, Map<String, String> campos) {
        return responder(codigo, campos, null);
    }

    private static ResponseEntity<Erro> responder(CodigoErro codigo, Map<String, String> campos, Map<String, String> detalhes) {
        return ResponseEntity.status(codigo.estadoHttp()).contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(new Erro("about:blank", codigo.mensagem(), codigo.estadoHttp(), codigo, campos, detalhes));
    }

    /** Classe 08: ligação. 57P: o PostgreSQL está a parar ou a arrancar. */
    private static boolean semBaseDeDados(Throwable e) {
        for (var causa = e; causa != null; causa = causa.getCause()) {
            if (causa instanceof SQLTransientConnectionException || causa instanceof SQLNonTransientConnectionException) return true;
            if (causa instanceof SQLException s && s.getSQLState() != null && (s.getSQLState().startsWith("08") || s.getSQLState().startsWith("57P"))) return true;
            // Sem ligação o «rollback» também falha, e a causa verdadeira fica guardada à parte.
            if (causa instanceof TransactionSystemException t && t.getApplicationException() != null && semBaseDeDados(t.getApplicationException())) return true;
        }
        return false;
    }
}
