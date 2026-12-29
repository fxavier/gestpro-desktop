package mz.gestpro.identidade;

import static mz.gestprobd.Tables.CODIGO_RECUPERACAO;
import static mz.gestprobd.Tables.UTILIZADOR;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.identidade.RegistoAcesso.Accao;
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
    private final Falhas falhas;
    private final RegistoAcesso registo;
    private final TransactionTemplate propria;

    Acesso(DSLContext bd, Clock relogio, Contas contas, Sessoes sessoes, PalavrasPasse palavrasPasse, CodigoDeArranque codigoDeArranque,
            Falhas falhas, RegistoAcesso registo, PlatformTransactionManager transaccoes) {
        this.bd = bd;
        this.relogio = relogio;
        this.contas = contas;
        this.sessoes = sessoes;
        this.palavrasPasse = palavrasPasse;
        this.codigoDeArranque = codigoDeArranque;
        this.falhas = falhas;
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
        var conta = tentar(Contas.normalizarNome(nomeUtilizador), palavraPasse);
        var sessao = propria.execute(t -> {
            if (confirmar(conta)) {
                registo.acrescentar(Accao.ENTRADA, conta.id(), conta.id());
                return sessoes.abrir(conta.id());
            }
            registarFalha(Accao.ENTRADA_FALHADA, conta, null);
            return null;
        });
        if (sessao == null) throw new Recusa(CodigoErro.CREDENCIAIS_INVALIDAS);
        return sessao;
    }

    /** Termina as outras sessões e mantém esta. Uma palavra-passe actual errada conta para o bloqueio. */
    public void mudarPalavraPasse(String testemunho, String actual, String nova) {
        var quem = sessoes.porTestemunho(testemunho).orElseThrow(() -> new Recusa(CodigoErro.SESSAO_INVALIDA));
        var id = quem.id();
        PalavrasPasse.exigirValida(nova);
        var conta = tentar(quem.nomeUtilizador(), actual);
        var resumo = conta.certa() ? palavrasPasse.cifrar(nova) : null;
        var mudada = propria.execute(t -> {
            if (resumo == null || !confirmar(conta)) {
                registarFalha(Accao.MUDANCA_FALHADA, conta, id);
                return false;
            }
            bd.update(UTILIZADOR).set(UTILIZADOR.PALAVRA_PASSE, resumo).where(UTILIZADOR.ID.eq(id)).execute();
            sessoes.terminarOutras(id, testemunho);
            registo.acrescentar(Accao.PALAVRA_PASSE_MUDADA, id, id);
            return true;
        });
        if (!mudada) throw new Recusa(CodigoErro.CREDENCIAIS_INVALIDAS);
    }

    /**
     * Só repõe o acesso de um administrador activo: reactivar outro contornaria o limite da Licença. Sem
     * bloqueio por tentativas, porque o código tem 120 bits e bloqueá-lo deixaria qualquer um trancar a
     * última saída do cliente.
     *
     * @return o Código de recuperação novo, que não volta a ser mostrado
     */
    public String recuperarAdministrador(String codigoRecuperacao, String nomeUtilizador, String palavraPasse) {
        PalavrasPasse.exigirValida(palavraPasse);
        var guardado = resumoDoCodigoDeRecuperacao();
        var certo = palavrasPasse.confere(Codigo.normalizar(codigoRecuperacao), guardado);
        var novo = Codigo.gerar(6);
        var resumoNovo = certo ? palavrasPasse.cifrar(Codigo.normalizar(novo)) : null;
        var resumo = certo ? palavrasPasse.cifrar(palavraPasse) : null;
        var motivo = propria.execute(t -> {
            contas.trancar();
            var alvo = contas.porNome(Contas.normalizarNome(nomeUtilizador));
            // Relê-se com a tranca: outro pedido pode ter gasto o código durante a comparação.
            var recusa = !certo || !guardado.equals(resumoDoCodigoDeRecuperacao()) ? CodigoErro.CODIGO_RECUPERACAO_INVALIDO
                : alvo == null || !alvo.getActivo() || !contas.papeis(alvo.getId()).contains(Contas.ADMIN) ? CodigoErro.NAO_ENCONTRADO
                : null;
            if (recusa != null) {
                registo.acrescentar(Accao.RECUPERACAO_FALHADA, alvo == null ? null : alvo.getId(), null);
                return recusa;
            }
            bd.update(CODIGO_RECUPERACAO)
                .set(CODIGO_RECUPERACAO.CODIGO, resumoNovo)
                .set(CODIGO_RECUPERACAO.CRIADO_EM, relogio.instant())
                .execute();
            bd.update(UTILIZADOR).set(UTILIZADOR.PALAVRA_PASSE, resumo).where(UTILIZADOR.ID.eq(alvo.getId())).execute();
            falhas.apagar(alvo.getNomeUtilizador());
            sessoes.terminarTodas(alvo.getId());
            registo.acrescentar(Accao.ACESSO_RECUPERADO, alvo.getId(), null);
            return null;
        });
        if (motivo != null) throw new Recusa(motivo);
        return novo;
    }

    /** Nulo antes de haver administrador. */
    private String resumoDoCodigoDeRecuperacao() {
        return bd.select(CODIGO_RECUPERACAO.CODIGO).from(CODIGO_RECUPERACAO).fetchOne(CODIGO_RECUPERACAO.CODIGO);
    }

    /** Junta-se à transacção de quem chama. Sair duas vezes não é erro. */
    @Transactional
    public void sair(String testemunho) {
        sessoes.terminar(testemunho).ifPresent(id -> registo.acrescentar(Accao.SAIDA, id, id));
    }

    /** Uma tentativa já contada e comparada. Sem {@code id} se não há conta com este nome. */
    private record Tentativa(UUID id, String nome, String resumo, boolean bloqueou, boolean certa) {}

    /**
     * Conta a tentativa como falhada ANTES de comparar a palavra-passe, e acertar apaga a contagem. Assim, de
     * muitas tentativas simultâneas só chegam a ser comparadas as que o limite permite, sem prender uma
     * ligação à base enquanto se faz o Argon2id. Quem não consegue lugar para comparar não gasta tentativa.
     */
    private Tentativa tentar(String nome, String palavraPasse) {
        return palavrasPasse.comLugar(() -> {
            var contada = propria.execute(t -> {
                var bloqueou = falhas.contar(nome);
                var conta = contas.porNome(nome);
                return conta == null ? new Tentativa(null, nome, null, bloqueou, false)
                    : new Tentativa(conta.getId(), nome, conta.getPalavraPasse(), bloqueou, false);
            });
            var certa = palavrasPasse.igual(palavraPasse, contada.resumo());
            return new Tentativa(contada.id(), nome, contada.resumo(), contada.bloqueou(), certa);
        });
    }

    private void registarFalha(Accao accao, Tentativa tentativa, UUID autor) {
        registo.acrescentar(accao, tentativa.id(), autor);
        if (tentativa.bloqueou()) registo.acrescentar(Accao.CONTA_BLOQUEADA, tentativa.id(), autor);
    }

    /**
     * Se a palavra-passe estava certa, apaga a contagem e tranca a conta até ao fim da transacção. Falso também
     * se entretanto a conta foi desactivada ou mudou de palavra-passe.
     */
    private boolean confirmar(Tentativa tentativa) {
        var valida = tentativa.certa() && bd.select(UTILIZADOR.ID).from(UTILIZADOR)
            .where(UTILIZADOR.ID.eq(tentativa.id()), UTILIZADOR.ACTIVO.isTrue(), UTILIZADOR.PALAVRA_PASSE.eq(tentativa.resumo()))
            .forNoKeyUpdate().fetchOne() != null;
        if (valida) falhas.apagar(tentativa.nome());
        return valida;
    }
}
