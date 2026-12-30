package mz.gestpro.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import mz.gestpro.contratos.Autenticacao;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Operacao.Classe;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.contratos.UtilizadorAutenticado.Aprovador;
import mz.gestpro.contratos.UtilizadorAutenticado.Origem;
import mz.gestpro.identidade.Acesso;
import mz.gestpro.identidade.Postos;
import mz.gestpro.licenciamento.ModulosDaInstalacao;
import mz.gestpro.licenciamento.RelogioDaInstalacao;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Decide se um pedido passa, antes de se ler o corpo: sessão (com o seu Posto), estado do módulo, permissão, com a
 * aprovação de um supervisor se vier. A transacção, o quarto passo, é aberta por {@link Transaccoes}. O que não declara {@link Operacao} não existe para quem está de fora.
 */
@Component
class PontoUnico implements HandlerInterceptor {
    static final String TESTEMUNHO = "gestpro.testemunho";
    /** Atributo com o id do Posto, em todas as operações que o exigem. */
    static final String POSTO = "gestpro.posto";
    static final String SEGREDO_DO_POSTO = "X-GestPro-Posto";
    private static final String APROVADOR = "X-GestPro-Aprovador";
    private static final String PIN_DO_APROVADOR = "X-GestPro-Aprovacao";

    private final Autenticacao autenticacao;
    private final Postos postos;
    private final Acesso acesso;
    private final DireitoAosModulos direito;
    private final ModulosDaInstalacao modulos;
    private final RelogioDaInstalacao relogio;

    PontoUnico(Autenticacao autenticacao, Postos postos, Acesso acesso, DireitoAosModulos direito, ModulosDaInstalacao modulos,
            RelogioDaInstalacao relogio) {
        this.autenticacao = autenticacao;
        this.postos = postos;
        this.acesso = acesso;
        this.direito = direito;
        this.modulos = modulos;
        this.relogio = relogio;
    }

    @Override
    public boolean preHandle(HttpServletRequest pedido, HttpServletResponse resposta, Object destino) {
        var operacao = operacao(destino).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        UUID posto = null;
        if (!operacao.semPosto()) {
            posto = postos.porSegredo(pedido.getHeader(SEGREDO_DO_POSTO)).orElseThrow(() -> new Recusa(CodigoErro.POSTO_NAO_EMPARELHADO));
            pedido.setAttribute(POSTO, posto);
        }
        var comAprovacao = pedido.getHeader(APROVADOR) != null || pedido.getHeader(PIN_DO_APROVADOR) != null;
        if (comAprovacao && !operacao.aprovavel()) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        if (operacao.publica()) return true;

        var testemunho = testemunho(pedido);
        var utilizador = autenticacao.porTestemunho(testemunho, posto).orElseThrow(() -> new Recusa(CodigoErro.SESSAO_INVALIDA));
        if (utilizador.origem() == Origem.PIN && !operacao.porPin()) throw new Recusa(CodigoErro.EXIGE_PALAVRA_PASSE);
        exigirModulo(operacao);
        if (!operacao.permissao().isEmpty() && !utilizador.permissoes().contains(operacao.permissao()))
            throw new Recusa(CodigoErro.SEM_PERMISSAO);
        if (comAprovacao) utilizador = utilizador.aprovadoPor(aprovador(utilizador.id(), pedido));

        pedido.setAttribute(UtilizadorAutenticado.ATRIBUTO, utilizador);
        pedido.setAttribute(TESTEMUNHO, testemunho);
        return true;
    }

    static Optional<Operacao> operacao(Object destino) {
        return destino instanceof HandlerMethod m ? Optional.ofNullable(m.getMethodAnnotation(Operacao.class)) : Optional.empty();
    }

    private Aprovador aprovador(UUID operador, HttpServletRequest pedido) {
        var pin = pedido.getHeader(PIN_DO_APROVADOR);
        UUID supervisor;
        try {
            supervisor = UUID.fromString(Objects.requireNonNullElse(pedido.getHeader(APROVADOR), ""));
        } catch (IllegalArgumentException e) {
            throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        }
        if (pin == null) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        return acesso.aprovar(operador, supervisor, pin);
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
