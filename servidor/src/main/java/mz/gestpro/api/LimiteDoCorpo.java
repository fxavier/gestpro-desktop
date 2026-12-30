package mz.gestpro.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Antes de tudo o resto, porque basta um filtro ler o corpo para uma máquina da rede, sem sessão, encher a memória.
 * O limite chega para um ficheiro de licença ou de taxas; só as faturas e as notas, com 200 linhas de texto longo, precisam de mais.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class LimiteDoCorpo extends OncePerRequestFilter {
    static final int MAXIMO = 64 * 1024;
    static final int MAXIMO_DE_UM_DOCUMENTO = 1024 * 1024;
    private static final Set<String> DOCUMENTOS = Set.of("/api/v1/faturas", "/api/v1/notas-credito", "/api/v1/notas-debito");
    private final HandlerExceptionResolver erros;

    LimiteDoCorpo(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver erros) {
        this.erros = erros;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest pedido, HttpServletResponse resposta, FilterChain resto) throws ServletException, IOException {
        // Aos bocados não se sabe o tamanho à partida; o Posto envia-o sempre.
        var maximo = DOCUMENTOS.contains(pedido.getRequestURI()) ? MAXIMO_DE_UM_DOCUMENTO : MAXIMO;
        if (pedido.getContentLengthLong() > maximo || pedido.getHeader(HttpHeaders.TRANSFER_ENCODING) != null)
            erros.resolveException(pedido, resposta, null, new Recusa(CodigoErro.PEDIDO_INVALIDO));
        else resto.doFilter(pedido, resposta);
    }
}
