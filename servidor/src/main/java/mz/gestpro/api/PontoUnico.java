package mz.gestpro.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import mz.gestpro.contratos.Autenticacao;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Operacao.Classe;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.licenciamento.ModulosDaInstalacao;
import mz.gestpro.licenciamento.RelogioDaInstalacao;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Decide se um pedido passa, antes de se ler o corpo: sessão, estado do módulo, permissão. A transacção, o quarto
 * passo, é aberta por {@link Transaccoes}. O que não declara {@link Operacao} não existe para quem está de fora.
 */
@Component
class PontoUnico implements HandlerInterceptor {
    static final String UTILIZADOR = "gestpro.utilizador";
    static final String TESTEMUNHO = "gestpro.testemunho";
    /** Chega para o maior corpo do contrato, um ficheiro de licença, e impede encher a memória sem sessão. */
    private static final int MAIOR_CORPO = 64 * 1024;

    private final Autenticacao autenticacao;
    private final DireitoAosModulos direito;
    private final ModulosDaInstalacao modulos;
    private final RelogioDaInstalacao relogio;

    PontoUnico(Autenticacao autenticacao, DireitoAosModulos direito, ModulosDaInstalacao modulos, RelogioDaInstalacao relogio) {
        this.autenticacao = autenticacao;
        this.direito = direito;
        this.modulos = modulos;
        this.relogio = relogio;
    }

    @Override
    public boolean preHandle(HttpServletRequest pedido, HttpServletResponse resposta, Object destino) {
        var operacao = operacao(destino).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        if (pedido.getContentLengthLong() > MAIOR_CORPO || pedido.getHeader(HttpHeaders.TRANSFER_ENCODING) != null)
            throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        if (operacao.publica()) return true;

        var testemunho = testemunho(pedido);
        var utilizador = autenticacao.porTestemunho(testemunho).orElseThrow(() -> new Recusa(CodigoErro.SESSAO_INVALIDA));
        exigirModulo(operacao);
        if (!operacao.permissao().isEmpty() && !utilizador.permissoes().contains(operacao.permissao()))
            throw new Recusa(CodigoErro.SEM_PERMISSAO);

        pedido.setAttribute(UTILIZADOR, utilizador);
        pedido.setAttribute(TESTEMUNHO, testemunho);
        return true;
    }

    static Optional<Operacao> operacao(Object destino) {
        return destino instanceof HandlerMethod m ? Optional.ofNullable(m.getMethodAnnotation(Operacao.class)) : Optional.empty();
    }

    private void exigirModulo(Operacao operacao) {
        var classe = operacao.classe();
        // Sempre, mesmo no Núcleo: é aqui que o servidor vai vendo as horas.
        if (direito.actual().situacao() == Situacao.LEITURA && !classe.passaEmLeitura()) throw new Recusa(CodigoErro.INSTALACAO_EM_LEITURA);
        if (operacao.modulo() != Modulo.NUCLEO)
            switch (modulos.estados().get(operacao.modulo())) {
                case ACTIVO -> {}
                case DESLIGADO -> throw new Recusa(CodigoErro.MODULO_DESLIGADO);
                case INDISPONIVEL -> throw new Recusa(CodigoErro.MODULO_INDISPONIVEL);
                case LEITURA -> { if (!classe.passaEmLeitura()) throw new Recusa(CodigoErro.MODULO_EM_LEITURA); }
            }
        if (classe == Classe.EMISSAO) relogio.exigirCertoParaEmitir();
    }

    private static String testemunho(HttpServletRequest pedido) {
        var cabecalho = pedido.getHeader(HttpHeaders.AUTHORIZATION);
        if (cabecalho == null || !cabecalho.startsWith("Bearer ")) throw new Recusa(CodigoErro.SESSAO_INVALIDA);
        return cabecalho.substring("Bearer ".length());
    }
}
