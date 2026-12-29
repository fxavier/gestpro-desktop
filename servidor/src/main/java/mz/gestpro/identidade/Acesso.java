package mz.gestpro.identidade;

import static mz.gestprobd.Tables.CODIGO_RECUPERACAO;
import static mz.gestprobd.Tables.UTILIZADOR;

import java.time.Clock;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.identidade.RegistoAcesso.Accao;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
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
    private final Sessoes sessoes;
    private final PalavrasPasse palavrasPasse;
    private final CodigoDeArranque codigoDeArranque;
    private final RegistoAcesso registo;
    private final TransactionTemplate propria;
    private final NomesInexistentes inexistentes = new NomesInexistentes();

    Acesso(DSLContext bd, Clock relogio, Contas contas, Sessoes sessoes, PalavrasPasse palavrasPasse, CodigoDeArranque codigoDeArranque,
            RegistoAcesso registo, PlatformTransactionManager transaccoes) {
        this.bd = bd;
        this.relogio = relogio;
        this.contas = contas;
        this.sessoes = sessoes;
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

    public SessaoAberta entrar(String nomeUtilizador, String palavraPasse) {
        var nome = nomeUtilizador == null ? "" : nomeUtilizador.strip().toLowerCase(Locale.ROOT);
        var conta = Contas.NOME_UTILIZADOR.matcher(nome).matches() ? contarTentativaPorNome(nome) : null;
        var certa = palavrasPasse.confere(palavraPasse, conta == null ? null : conta.resumo());
        var sessao = propria.execute(t -> {
            if (certa && confirmar(conta)) {
                registo.acrescentar(Accao.ENTRADA, conta.id(), conta.id());
                return sessoes.abrir(conta.id());
            }
            registarFalha(Accao.ENTRADA_FALHADA, conta, null);
            return null;
        });
        if (sessao == null) throw new Recusa(CodigoErro.CREDENCIAIS_INVALIDAS);
        return sessao;
    }

    /** Junta-se à transacção de quem chama. Sair duas vezes não é erro. */
    @Transactional
    public void sair(String testemunho) {
        sessoes.terminar(testemunho).ifPresent(id -> registo.acrescentar(Accao.SAIDA, id, id));
    }

    /** Uma tentativa já contada, à espera de se saber se a palavra-passe está certa. */
    private record Tentativa(UUID id, String resumo, boolean ultima) {}

    /** Nulo se não há conta com este nome. */
    private Tentativa contarTentativaPorNome(String nome) {
        var tentativa = contarTentativa(UTILIZADOR.NOME_UTILIZADOR.eq(nome));
        if (tentativa == null && !inexistentes.contarTentativa(nome, relogio.instant())) throw new Recusa(CodigoErro.CONTA_BLOQUEADA);
        return tentativa;
    }

    /**
     * Conta a tentativa como falhada ANTES de comparar a palavra-passe, e acertar apaga a contagem. Assim, de
     * muitas tentativas simultâneas só chegam a ser comparadas as que o limite permite, sem prender uma
     * ligação à base enquanto se faz o Argon2id.
     */
    private Tentativa contarTentativa(Condition qual) {
        var agora = relogio.instant();
        return propria.execute(t -> {
            var conta = bd.selectFrom(UTILIZADOR).where(qual).forNoKeyUpdate().fetchOne();
            if (conta == null) return null;
            var falhas = new Falhas(conta.getTentativasFalhadas(), conta.getBloqueadoAte());
            if (falhas.bloqueiam(agora)) throw new Recusa(CodigoErro.CONTA_BLOQUEADA);
            var depois = falhas.comMaisUma(agora);
            gravarFalhas(conta.getId(), depois);
            return new Tentativa(conta.getId(), conta.getPalavraPasse(), depois.bloqueiam(agora));
        });
    }

    private void gravarFalhas(UUID id, Falhas falhas) {
        bd.update(UTILIZADOR)
            .set(UTILIZADOR.TENTATIVAS_FALHADAS, falhas.tentativas())
            .set(UTILIZADOR.BLOQUEADO_ATE, falhas.bloqueadoAte())
            .where(UTILIZADOR.ID.eq(id)).execute();
    }

    private void registarFalha(Accao accao, Tentativa tentativa, UUID autor) {
        registo.acrescentar(accao, tentativa == null ? null : tentativa.id(), autor);
        if (tentativa != null && tentativa.ultima()) registo.acrescentar(Accao.CONTA_BLOQUEADA, tentativa.id(), autor);
    }

    /**
     * A palavra-passe estava certa: apaga a contagem e tranca a conta até ao fim da transacção. Falso se
     * entretanto a conta foi desactivada ou mudou de palavra-passe.
     */
    private boolean confirmar(Tentativa tentativa) {
        var valida = bd.select(UTILIZADOR.ID).from(UTILIZADOR)
            .where(UTILIZADOR.ID.eq(tentativa.id()), UTILIZADOR.ACTIVO.isTrue(), UTILIZADOR.PALAVRA_PASSE.eq(tentativa.resumo()))
            .forNoKeyUpdate().fetchOne() != null;
        if (valida) gravarFalhas(tentativa.id(), Falhas.NENHUMA);
        return valida;
    }
}
