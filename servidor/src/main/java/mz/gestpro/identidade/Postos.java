package mz.gestpro.identidade;

import static mz.gestprobd.Tables.CODIGO_EMPARELHAMENTO;
import static mz.gestprobd.Tables.POSTO;
import static mz.gestprobd.Tables.SESSAO;
import static mz.gestprobd.Tables.UTILIZADOR;
import static org.jooq.impl.DSL.select;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.IntStream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.Recusa;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Os computadores emparelhados. Cada um tem um segredo que só ele guarda; aqui fica o seu SHA-256. Junta-se à
 * transacção de quem chama. O limite da Licença verifica-se aqui, e não no ponto único como o dos utilizadores,
 * porque a recuperação do administrador também emparelha e é dona da sua transacção.
 */
@Service
@Transactional
public class Postos {
    static final Duration VALIDADE_DO_CODIGO = Duration.ofMinutes(10);
    private static final Duration ENTRE_AVISOS = Duration.ofMinutes(1);
    private static final Logger REGISTO = LoggerFactory.getLogger(Postos.class);

    public record Posto(UUID id, String nome, Instant emparelhadoEm, Instant ultimoUsoEm, boolean activo) {}

    public record CodigoEmitido(String codigo, Instant expiraEm) {
        /** Sem o código, para nunca chegar aos registos por engano. */
        @Override
        public String toString() {
            return "CodigoEmitido[expiraEm=" + expiraEm + "]";
        }
    }

    /** O segredo só existe aqui, até o Posto o receber. */
    public record Emparelhado(Posto posto, String segredo) {
        @Override
        public String toString() {
            return "Emparelhado[posto=" + posto.id() + "]";
        }
    }

    private final DSLContext bd;
    private final Clock relogio;
    private final DireitoAosModulos direito;
    private int recusados;
    private Instant ultimoAviso = Instant.MIN;

    Postos(DSLContext bd, Clock relogio, DireitoAosModulos direito) {
        this.bd = bd;
        this.relogio = relogio;
        this.direito = direito;
    }

    /** O Posto activo com este segredo. */
    public Optional<UUID> porSegredo(String segredo) {
        if (segredo == null) return Optional.empty();
        var agora = agora();
        var posto = bd.selectFrom(POSTO).where(POSTO.SEGREDO_SHA256.eq(Sha256.de(segredo)), POSTO.DESACTIVADO_EM.isNull()).fetchOne();
        if (posto == null) return Optional.empty();
        var ultimo = posto.getUltimoUsoEm();
        // Ao minuto, como na sessão; mas o primeiro uso grava-se logo, para se distinguir dos que nunca se usaram.
        if (ultimo.isBefore(agora.minus(1, ChronoUnit.MINUTES)) || ultimo.equals(posto.getEmparelhadoEm()) && ultimo.isBefore(agora))
            bd.update(POSTO).set(POSTO.ULTIMO_USO_EM, agora).where(POSTO.ID.eq(posto.getId())).execute();
        return Optional.of(posto.getId());
    }

    /** Um código por administrador: o anterior deixa de servir. */
    public CodigoEmitido gerarCodigo(UUID autor) {
        var codigo = Codigo.gerar(4);
        var agora = agora();
        bd.deleteFrom(CODIGO_EMPARELHAMENTO).where(CODIGO_EMPARELHAMENTO.CRIADO_POR.eq(autor).or(CODIGO_EMPARELHAMENTO.EXPIRA_EM.le(agora))).execute();
        bd.insertInto(CODIGO_EMPARELHAMENTO)
            .set(CODIGO_EMPARELHAMENTO.CODIGO_SHA256, Sha256.de(Codigo.normalizar(codigo)))
            .set(CODIGO_EMPARELHAMENTO.CRIADO_POR, autor)
            .set(CODIGO_EMPARELHAMENTO.EXPIRA_EM, agora.plus(VALIDADE_DO_CODIGO))
            .execute();
        return new CodigoEmitido(codigo, agora.plus(VALIDADE_DO_CODIGO));
    }

    /** Gasta o código. Qualquer recusa desfaz a transacção, e com ela o gasto. */
    public Emparelhado emparelhar(String codigo, String nome) {
        var limpo = Contas.nomeValido(nome, 60);
        // DELETE: de dois pedidos com o mesmo código, só um recebe a linha.
        var autor = bd.deleteFrom(CODIGO_EMPARELHAMENTO)
            .where(CODIGO_EMPARELHAMENTO.CODIGO_SHA256.eq(Sha256.de(Codigo.normalizar(codigo))), CODIGO_EMPARELHAMENTO.EXPIRA_EM.gt(agora()),
                // Quem saiu da empresa não deixa um código por gastar.
                CODIGO_EMPARELHAMENTO.CRIADO_POR.in(select(UTILIZADOR.ID).from(UTILIZADOR).where(UTILIZADOR.ACTIVO.isTrue())))
            .returningResult(CODIGO_EMPARELHAMENTO.CRIADO_POR).fetchOne(CODIGO_EMPARELHAMENTO.CRIADO_POR);
        if (autor == null) {
            contarRecusa();
            throw new Recusa(CodigoErro.CODIGO_EMPARELHAMENTO_INVALIDO);
        }
        trancarLimite();
        if (cheio()) throw new Recusa(CodigoErro.LIMITE_DE_POSTOS);
        return inserir(limpo, autor);
    }

    /**
     * Emparelha a janela que provou o acesso ao servidor com o código de arranque ou o de recuperação. Com o limite
     * cheio substitui o Posto usado há mais tempo: de outro modo, cada recuperação somava um acima da Licença.
     */
    Emparelhado emparelharSemCodigo() {
        trancarLimite();
        if (cheio()) {
            var antigo = bd.select(POSTO.ID).from(POSTO).where(POSTO.DESACTIVADO_EM.isNull())
                .orderBy(POSTO.ULTIMO_USO_EM, POSTO.EMPARELHADO_EM, POSTO.ID).limit(1).fetchOne(POSTO.ID);
            if (antigo != null) {
                desactivar(antigo, null);
                REGISTO.warn("A recuperação do acesso substituiu o Posto {}, o que não se usava há mais tempo.", antigo);
            }
        }
        var usados = bd.select(POSTO.NOME).from(POSTO).where(POSTO.DESACTIVADO_EM.isNull()).fetchSet(r -> r.value1().toLowerCase(Locale.ROOT));
        var numero = IntStream.iterate(1, n -> n + 1).filter(n -> !usados.contains("posto " + n)).findFirst().getAsInt();
        return inserir("Posto " + numero, null);
    }

    public List<Posto> listar() {
        return bd.selectFrom(POSTO).orderBy(POSTO.DESACTIVADO_EM.isNotNull(), POSTO.NOME, POSTO.EMPARELHADO_EM)
            .fetch(p -> new Posto(p.getId(), p.getNome(), p.getEmparelhadoEm(), p.getUltimoUsoEm(), p.getDesactivadoEm() == null));
    }

    public int contar() {
        return bd.fetchCount(POSTO, POSTO.DESACTIVADO_EM.isNull());
    }

    public OptionalInt limite() {
        return direito.actual().postos();
    }

    /** Termina a sessão do Posto. Repetir não faz nada. */
    public void desactivar(UUID proprio, UUID autor, UUID id) {
        if (id.equals(proprio)) throw new Recusa(CodigoErro.POSTO_EM_USO);
        if (!bd.fetchExists(POSTO, POSTO.ID.eq(id))) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        desactivar(id, autor);
    }

    private void desactivar(UUID id, UUID autor) {
        // Por esta ordem: quem estiver a abrir uma sessão neste Posto tem a sua linha trancada.
        bd.update(POSTO).set(POSTO.DESACTIVADO_EM, agora()).set(POSTO.DESACTIVADO_POR, autor)
            .where(POSTO.ID.eq(id), POSTO.DESACTIVADO_EM.isNull()).execute();
        bd.deleteFrom(SESSAO).where(SESSAO.POSTO.eq(id)).execute();
    }

    private Emparelhado inserir(String nome, UUID autorizadoPor) {
        var segredo = Codigo.segredo();
        var agora = agora();
        var posto = new Posto(UUID.randomUUID(), nome, agora, agora, true);
        var inseridos = bd.insertInto(POSTO)
            .set(POSTO.ID, posto.id())
            .set(POSTO.NOME, nome)
            .set(POSTO.SEGREDO_SHA256, Sha256.de(segredo))
            .set(POSTO.EMPARELHADO_EM, agora)
            .set(POSTO.AUTORIZADO_POR, autorizadoPor)
            .set(POSTO.ULTIMO_USO_EM, agora)
            .onConflictDoNothing().execute();
        if (inseridos == 0) throw new Recusa(CodigoErro.NOME_DE_POSTO_EM_USO);
        return new Emparelhado(posto, segredo);
    }

    /** Dois códigos para o último lugar: o segundo espera e conta já com o primeiro. */
    private void trancarLimite() {
        bd.execute("SELECT pg_advisory_xact_lock(hashtext('api:limite-de-postos'))");
    }

    private boolean cheio() {
        var limite = limite();
        return limite.isPresent() && contar() >= limite.getAsInt();
    }

    /** Uma linha por tentativa, gravada para sempre, deixava qualquer máquina da rede encher o disco. */
    private synchronized void contarRecusa() {
        recusados++;
        var agora = relogio.instant();
        if (agora.isBefore(ultimoAviso.plus(ENTRE_AVISOS))) return;
        REGISTO.warn("Códigos de Emparelhamento recusados desde o último aviso: {}", recusados);
        recusados = 0;
        ultimoAviso = agora;
    }

    private Instant agora() {
        return relogio.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
