package mz.gestpro.identidade;

import static mz.gestprobd.Tables.CODIGO_RECUPERACAO;
import static mz.gestprobd.Tables.UTILIZADOR;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.contratos.UtilizadorAutenticado.Aprovador;
import mz.gestpro.contratos.UtilizadorAutenticado.Origem;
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
    private final Postos postos;
    private final Pins pins;
    private final RegistoAcesso registo;
    private final AoMudarCodigoDeRecuperacao aoMudarCodigo;
    private final TransactionTemplate propria;

    Acesso(DSLContext bd, Clock relogio, Contas contas, Sessoes sessoes, PalavrasPasse palavrasPasse, CodigoDeArranque codigoDeArranque,
            Falhas falhas, Postos postos, Pins pins, RegistoAcesso registo, AoMudarCodigoDeRecuperacao aoMudarCodigo, PlatformTransactionManager transaccoes) {
        this.bd = bd;
        this.relogio = relogio;
        this.contas = contas;
        this.sessoes = sessoes;
        this.palavrasPasse = palavrasPasse;
        this.codigoDeArranque = codigoDeArranque;
        this.falhas = falhas;
        this.postos = postos;
        this.pins = pins;
        this.registo = registo;
        this.aoMudarCodigo = aoMudarCodigo;
        this.propria = new TransactionTemplate(transaccoes);
        this.propria.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public boolean faltaAdministrador() {
        return !contas.existeAlguma();
    }

    /** Emparelha também a janela que o pede: sem Posto ninguém entra, e ainda não há quem autorize um. */
    public String criarPrimeiroAdministrador(String segredo, String codigoArranque, String nomeUtilizador, String nome, String palavraPasse) {
        Postos.exigirSegredo(segredo);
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
            aoMudarCodigo.mudou(Optional.empty(), Codigo.normalizar(recuperacao));
            registo.acrescentar(Accao.ADMINISTRADOR_CRIADO, id, null);
            postos.emparelharSemCodigo(segredo, id);
        });
        codigoDeArranque.apagar();
        return recuperacao;
    }

    /** Termina a sessão que houvesse no Posto e desbloqueia o PIN de quem entra. */
    public SessaoAberta entrar(UUID posto, String nomeUtilizador, String palavraPasse) {
        var conta = tentar(Contas.normalizarNome(nomeUtilizador), palavraPasse);
        var sessao = propria.execute(t -> {
            if (confirmar(conta)) {
                registo.acrescentar(Accao.ENTRADA, conta.id(), conta.id());
                pins.desbloquear(conta.id());
                return sessoes.abrir(conta.id(), posto, Origem.PALAVRA_PASSE);
            }
            registarFalha(Accao.ENTRADA_FALHADA, conta, null);
            return null;
        });
        if (sessao == null) throw new Recusa(CodigoErro.CREDENCIAIS_INVALIDAS);
        return sessao;
    }

    /** Termina as outras sessões e mantém esta. Uma palavra-passe actual errada conta para o bloqueio. */
    public void mudarPalavraPasse(UUID posto, String testemunho, String actual, String nova) {
        var quem = sessoes.porTestemunho(testemunho, posto).orElseThrow(() -> new Recusa(CodigoErro.SESSAO_INVALIDA));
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

    /** Quem pode entrar por PIN. */
    @Transactional(readOnly = true)
    public List<Operador> operadores() {
        return pins.operadores();
    }

    /** O próprio, com a palavra-passe actual. Um PIN fraco não gasta tentativas. */
    public void definirPin(UtilizadorAutenticado quem, String palavraPasse, String pin) {
        Pins.exigirForte(pin);
        var conta = tentar(quem.nomeUtilizador(), palavraPasse);
        var resumo = conta.certa() ? palavrasPasse.cifrarPin(pin) : null;
        var definido = propria.execute(t -> {
            if (resumo == null || !confirmar(conta)) {
                registarFalha(Accao.MUDANCA_FALHADA, conta, quem.id());
                return false;
            }
            pins.gravar(quem.id(), resumo);
            sessoes.terminarPorPin(quem.id()); // esta não: o ponto único não deixa cá chegar uma sessão por PIN
            registo.acrescentar(Accao.PIN_DEFINIDO, quem.id(), quem.id());
            return true;
        });
        if (!definido) throw new Recusa(CodigoErro.CREDENCIAIS_INVALIDAS);
    }

    /** Termina a sessão que houvesse no Posto. A que abre só passa onde a operação o permitir. */
    public SessaoAberta entrarComPin(UUID posto, UUID utilizador, String pin) {
        // Antes de contar: são os mesmos que a lista de operadores já mostra, por isso não diz nada de novo.
        if (!pins.podeOperar(utilizador)) throw new Recusa(CodigoErro.SEM_PERMISSAO);
        var tentativa = tentarPin(utilizador, pin);
        var sessao = propria.execute(t -> {
            if (!confirmarPin(tentativa, null, posto)) return null;
            registo.acrescentar(Accao.ENTRADA_POR_PIN, utilizador, utilizador);
            return sessoes.abrir(utilizador, posto, Origem.PIN);
        });
        if (sessao == null) throw new Recusa(CodigoErro.PIN_ERRADO);
        return sessao;
    }

    /** Um supervisor autoriza, com o seu PIN, o pedido de outra pessoa. Não fica nada que se possa usar outra vez. */
    public Aprovador aprovar(UUID operador, UUID posto, UUID supervisor, String pin) {
        if (supervisor.equals(operador)) throw new Recusa(CodigoErro.APROVACAO_NECESSARIA);
        var tentativa = tentarPin(supervisor, pin);
        var aprovador = propria.execute(t -> confirmarPin(tentativa, operador, posto) ? new Aprovador(supervisor, contas.permissoes(supervisor)) : null);
        if (aprovador == null) throw new Recusa(CodigoErro.PIN_ERRADO);
        return aprovador;
    }

    /** Como {@link Tentativa}. Sem {@code resumo} se a pessoa não tem PIN. */
    private record TentativaDePin(UUID utilizador, String resumo, boolean bloqueou, boolean certa) {}

    private TentativaDePin tentarPin(UUID utilizador, String pin) {
        return palavrasPasse.comLugar(() -> {
            var contada = propria.execute(t -> pins.contar(utilizador));
            return new TentativaDePin(utilizador, contada.resumo(), contada.bloqueou(), palavrasPasse.igual(pin, contada.resumo()));
        });
    }

    private boolean confirmarPin(TentativaDePin tentativa, UUID autor, UUID posto) {
        if (tentativa.certa() && pins.confirmar(tentativa.utilizador(), tentativa.resumo())) return true;
        // Sem PIN não há contagem que trave quem insiste, e o trilho não se pode apagar.
        if (tentativa.resumo() != null) registo.acrescentar(Accao.PIN_FALHADO, tentativa.utilizador(), autor, posto);
        if (tentativa.bloqueou()) registo.acrescentar(Accao.PIN_BLOQUEADO, tentativa.utilizador(), autor, posto);
        return false;
    }

    /**
     * Só repõe o acesso de um administrador activo: reactivar outro contornaria o limite da Licença. Sem
     * bloqueio por tentativas, porque o código tem 120 bits e bloqueá-lo deixaria qualquer um trancar a
     * última saída do cliente. Emparelha também a janela que o pede, se ela ainda não o estiver: é a saída de quem
     * perdeu o único Posto.
     *
     * @param segredo o do Posto que faz o pedido, já emparelhado ou não
     */
    public AcessoDado recuperarAdministrador(String segredo, String codigoRecuperacao, String nomeUtilizador, String palavraPasse) {
        Postos.exigirSegredo(segredo);
        PalavrasPasse.exigirValida(palavraPasse);
        var guardado = resumoDoCodigoDeRecuperacao();
        var certo = palavrasPasse.confere(Codigo.normalizar(codigoRecuperacao), guardado);
        var novo = Codigo.gerar(6);
        var resumoNovo = certo ? palavrasPasse.cifrar(Codigo.normalizar(novo)) : null;
        var resumo = certo ? palavrasPasse.cifrar(palavraPasse) : null;
        var substituido = new AtomicReference<Optional<String>>();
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
            aoMudarCodigo.mudou(Optional.of(Codigo.normalizar(codigoRecuperacao)), Codigo.normalizar(novo));
            bd.update(UTILIZADOR).set(UTILIZADOR.PALAVRA_PASSE, resumo).where(UTILIZADOR.ID.eq(alvo.getId())).execute();
            falhas.apagar(alvo.getNomeUtilizador());
            // Primeiro o Posto e só depois as sessões, como quem entra: ao contrário, um esperava pelo outro.
            substituido.set(postos.emparelharSemCodigo(segredo, alvo.getId()));
            sessoes.terminarTodas(alvo.getId());
            registo.acrescentar(Accao.ACESSO_RECUPERADO, alvo.getId(), null);
            return null;
        });
        if (motivo != null) throw new Recusa(motivo);
        return new AcessoDado(novo, substituido.get());
    }

    /**
     * Para quem perdeu o Código de recuperação, nunca o viu ou o quer trocar. Uma palavra-passe errada conta para o bloqueio.
     *
     * @param actual nulo se não se souber: as cópias já feitas continuam a abrir só com ele
     */
    public String gerarCodigoDeRecuperacao(UtilizadorAutenticado quem, String palavraPasse, String actual) {
        var conta = tentar(quem.nomeUtilizador(), palavraPasse);
        var novo = Codigo.gerar(6);
        var resumo = conta.certa() ? palavrasPasse.cifrar(Codigo.normalizar(novo)) : null;
        var guardado = resumoDoCodigoDeRecuperacao();
        var anterior = Optional.ofNullable(actual).map(Codigo::normalizar);
        var anteriorCerto = resumo == null || anterior.isEmpty() || palavrasPasse.confere(anterior.get(), guardado);
        var recusa = propria.execute(t -> {
            contas.trancar(); // antes da conta, como a recuperação, que muda os dois
            if (resumo == null || !confirmar(conta)) {
                registarFalha(Accao.MUDANCA_FALHADA, conta, quem.id());
                return CodigoErro.CREDENCIAIS_INVALIDAS;
            }
            // Relê-se com a tranca, como na recuperação.
            if (!anteriorCerto || anterior.isPresent() && !guardado.equals(resumoDoCodigoDeRecuperacao())) return CodigoErro.CODIGO_RECUPERACAO_INVALIDO;
            bd.update(CODIGO_RECUPERACAO).set(CODIGO_RECUPERACAO.CODIGO, resumo).set(CODIGO_RECUPERACAO.CRIADO_EM, relogio.instant()).execute();
            aoMudarCodigo.mudou(anterior, Codigo.normalizar(novo));
            registo.acrescentar(Accao.CODIGO_RECUPERACAO_GERADO, quem.id(), quem.id());
            return null;
        });
        if (recusa != null) throw new Recusa(recusa);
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
