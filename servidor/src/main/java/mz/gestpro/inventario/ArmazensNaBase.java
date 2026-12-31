package mz.gestpro.inventario;

import java.util.Map;
import java.util.Objects;
import mz.gestpro.contratos.Auditoria;
import static mz.gestprobd.Tables.ARMAZEM;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.ArmazensActivos;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UsoDoModulo;
import mz.gestprobd.tables.records.ArmazemRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ArmazensNaBase implements Armazens, ArmazensActivos, UsoDoModulo {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Armazem(UUID id, String codigo, String nome, String endereco, boolean activo) {}

    record Lista(List<Armazem> itens) {}

    private final DSLContext bd;
    private final Clock clock;
    private final DireitoAosModulos direito;

    private final Auditoria auditoria;

    ArmazensNaBase(DSLContext bd, Clock clock, DireitoAosModulos direito, Auditoria auditoria) {
        this.bd = bd;
        this.clock = clock;
        this.direito = direito;
        this.auditoria = auditoria;
    }

    @Override
    public void exigirActivo(UUID armazem) {
        if (!registo(armazem).getActivo()) throw new Recusa(CodigoErro.ARMAZEM_INACTIVO);
    }

    void exigir(UUID armazem) {
        registo(armazem);
    }

    @Override
    public int contar() {
        return bd.fetchCount(ARMAZEM, ARMAZEM.ACTIVO.isTrue());
    }

    @Override
    public Modulo modulo() {
        return Modulo.INVENTARIO;
    }

    /** Sem armazém não há saldos, movimentos nem contagens. */
    @Override
    public boolean jaUsado() {
        return bd.fetchExists(ARMAZEM);
    }

    Lista listar() {
        return new Lista(bd.selectFrom(ARMAZEM).orderBy(ARMAZEM.CODIGO).fetch(ArmazensNaBase::armazem));
    }

    Armazem criar(OperacoesDeArmazens.DadosDoArmazem d, UUID autor) {
        trancarLimite();
        var a = bd.newRecord(ARMAZEM);
        a.setId(UUID.randomUUID());
        a.setCodigo(d.codigo());
        a.setNome(d.nome());
        a.setEndereco(d.endereco());
        a.setActivo(true);
        a.setCriadoEm(clock.instant());
        if (bd.insertInto(ARMAZEM).set(a).onConflictDoNothing().execute() == 0) throw new Recusa(CodigoErro.ARMAZEM_EM_USO);
        exigirDentroDoLimite();
        auditoria.registar("armazem", a.getId().toString(), "CRIAR", Map.of(), Map.of("codigo", a.getCodigo(), "nome", a.getNome(), "endereco", Objects.toString(a.getEndereco(), "")), autor);
        return armazem(a);
    }

    Armazem alterar(UUID id, OperacoesDeArmazens.DadosDoArmazem d, UUID autor) {
        var a = registo(id);
        if (!a.getCodigo().equals(d.codigo())) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var antes = Map.of("nome", a.getNome(), "endereco", Objects.toString(a.getEndereco(), ""));
        a.setNome(d.nome());
        a.setEndereco(d.endereco());
        a.update();
        var depois = Map.of("nome", a.getNome(), "endereco", Objects.toString(a.getEndereco(), ""));
        if (!depois.equals(antes)) auditoria.registar("armazem", id.toString(), "ALTERAR", antes, depois, autor);
        return armazem(a);
    }

    /** Quem já está activo não conta outra vez: passa mesmo numa Instalação Excedida. */
    void activar(UUID id, UUID autor) {
        trancarLimite();
        exigir(id);
        if (bd.update(ARMAZEM).set(ARMAZEM.ACTIVO, true).where(ARMAZEM.ID.eq(id), ARMAZEM.ACTIVO.isFalse()).execute() == 0) return;
        exigirDentroDoLimite();
        auditoria.registar("armazem", id.toString(), "ACTIVAR", Map.of("activo", false), Map.of("activo", true), autor);
    }

    void desactivar(UUID id, UUID autor) {
        exigir(id);
        if (bd.update(ARMAZEM).set(ARMAZEM.ACTIVO, false).where(ARMAZEM.ID.eq(id), ARMAZEM.ACTIVO.isTrue()).execute() == 1)
            auditoria.registar("armazem", id.toString(), "DESACTIVAR", Map.of("activo", true), Map.of("activo", false), autor);
    }

    /** Sem isto, dois pedidos simultâneos contavam ambos antes de o outro gravar e passavam os dois. */
    private void trancarLimite() {
        bd.execute("SELECT pg_advisory_xact_lock(hashtext('inventario:limite-de-armazens'))");
    }

    /** Conta depois de acrescentar: a recusa desfaz a transacção. */
    private void exigirDentroDoLimite() {
        var limite = direito.actual().armazens();
        if (limite.isPresent() && contar() > limite.getAsInt()) throw new Recusa(CodigoErro.LIMITE_DE_ARMAZENS);
    }

    private ArmazemRecord registo(UUID id) {
        return bd.selectFrom(ARMAZEM).where(ARMAZEM.ID.eq(id)).fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private static Armazem armazem(ArmazemRecord a) {
        return new Armazem(a.getId(), a.getCodigo(), a.getNome(), a.getEndereco(), a.getActivo());
    }
}
