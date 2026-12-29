package mz.gestpro.identidade;

import static mz.gestprobd.Tables.CODIGO_RECUPERACAO;

import java.time.Clock;
import java.util.Set;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.identidade.RegistoAcesso.Accao;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * As operações com {@code x-transaccao: propria}: o que gravam de uma tentativa falhada fica gravado mesmo
 * quando recusam. Por isso a recusa sai sempre depois de a transacção terminar.
 */
@Service
public class Acesso {
    private final DSLContext bd;
    private final Clock relogio;
    private final Contas contas;
    private final PalavrasPasse palavrasPasse;
    private final CodigoDeArranque codigoDeArranque;
    private final RegistoAcesso registo;
    private final TransactionTemplate propria;

    Acesso(DSLContext bd, Clock relogio, Contas contas, PalavrasPasse palavrasPasse, CodigoDeArranque codigoDeArranque,
            RegistoAcesso registo, PlatformTransactionManager transaccoes) {
        this.bd = bd;
        this.relogio = relogio;
        this.contas = contas;
        this.palavrasPasse = palavrasPasse;
        this.codigoDeArranque = codigoDeArranque;
        this.registo = registo;
        this.propria = new TransactionTemplate(transaccoes);
        this.propria.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public boolean faltaAdministrador() {
        return !contas.existeAlguma();
    }

    /** @return o Código de recuperação, que não volta a ser mostrado */
    public String criarPrimeiroAdministrador(String codigoArranque, String nomeUtilizador, String nome, String palavraPasse) {
        // Por esta ordem: quem cria o administrador só apaga o ficheiro depois de o gravar.
        var certo = codigoDeArranque.confere(codigoArranque);
        if (!faltaAdministrador()) throw new Recusa(CodigoErro.ARRANQUE_JA_FEITO);
        if (!certo) {
            propria.executeWithoutResult(t -> registo.acrescentar(Accao.ARRANQUE_RECUSADO, null, null));
            throw new Recusa(CodigoErro.CODIGO_ARRANQUE_INVALIDO);
        }
        var resumo = palavrasPasse.cifrar(palavraPasse);
        var recuperacao = Codigo.gerar(6);
        var resumoRecuperacao = palavrasPasse.cifrar(Codigo.normalizar(recuperacao));
        propria.executeWithoutResult(t -> {
            contas.trancar();
            if (!faltaAdministrador()) throw new Recusa(CodigoErro.ARRANQUE_JA_FEITO);
            var id = contas.inserir(nomeUtilizador, nome, resumo, Set.of(Contas.ADMIN));
            bd.insertInto(CODIGO_RECUPERACAO)
                .set(CODIGO_RECUPERACAO.CODIGO, resumoRecuperacao)
                .set(CODIGO_RECUPERACAO.CRIADO_EM, relogio.instant())
                .execute();
            registo.acrescentar(Accao.ADMINISTRADOR_CRIADO, id, null);
        });
        codigoDeArranque.apagar();
        return recuperacao;
    }
}
