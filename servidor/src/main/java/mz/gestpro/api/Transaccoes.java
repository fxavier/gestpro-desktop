package mz.gestpro.api;

import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.RegistoExterno;
import org.springframework.stereotype.Component;
import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.ServletInvocableHandlerMethod;

/**
 * Abre a transacção à volta de cada operação, já com o pedido lido e validado, e fecha-a antes de escrever a resposta:
 * um pedido lento não prende uma ligação à base, e uma falha no COMMIT ainda chega ao cliente como erro.
 */
@Component
class Transaccoes implements WebMvcRegistrations {
    private final TransactionTemplate transaccao;

    private final RegistoExterno registo;

    Transaccoes(PlatformTransactionManager gestor, RegistoExterno registo) {
        this.transaccao = new TransactionTemplate(gestor);
        this.registo = registo;
    }

    @Override
    public RequestMappingHandlerAdapter getRequestMappingHandlerAdapter() {
        return new RequestMappingHandlerAdapter() {
            @Override
            protected ServletInvocableHandlerMethod createInvocableHandlerMethod(HandlerMethod metodo) {
                var semTransaccao = PontoUnico.operacao(metodo).filter(o -> o.transaccaoPropria()).isPresent();
                return semTransaccao ? super.createInvocableHandlerMethod(metodo) : new EmTransaccao(metodo);
            }
        };
    }

    private class EmTransaccao extends ServletInvocableHandlerMethod {
        private final boolean emite;

        EmTransaccao(HandlerMethod metodo) {
            super(metodo);
            this.emite = PontoUnico.operacao(metodo).filter(o -> o.classe() == Operacao.Classe.EMISSAO).isPresent();
        }

        @Override
        protected Object doInvoke(Object... argumentos) {
            registo.iniciar();
            return transaccao.execute(t -> {
                if (emite) registo.confirmarNoFim();
                try {
                    return super.doInvoke(argumentos);
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
        }
    }
}
