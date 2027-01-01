package mz.gestpro.nucleo.cadastros;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import mz.gestpro.contratos.Auditoria;
import org.jooq.Record;
import static mz.gestprobd.Tables.EMPRESA;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.TitularDaInstalacao;
import mz.gestpro.contratos.TitularDaInstalacao.Titular;
import mz.gestpro.nucleo.Empresas;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class EmpresasNaBase implements Empresas {
    /** O que faltar fica de fora. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Empresa(String nome, String nuit, String endereco, String cidade, String provincia, String telefone, String email, String regimeIva) {}

    private final DSLContext bd;
    private final TitularDaInstalacao titular;
    private final Auditoria auditoria;

    EmpresasNaBase(DSLContext bd, TitularDaInstalacao titular, Auditoria auditoria) {
        this.bd = bd;
        this.titular = titular;
        this.auditoria = auditoria;
    }

    @Override
    public Emitente emitente() {
        var e = consultar();
        if (e.nome() == null || e.endereco() == null) throw new Recusa(CodigoErro.EMPRESA_POR_PREENCHER);
        var contacto = Stream.of(e.telefone(), e.email()).filter(Objects::nonNull).collect(Collectors.joining(" · "));
        return new Emitente(e.nome(), e.nuit(), String.join(", ", e.endereco(), e.cidade(), e.provincia()),
            contacto.isEmpty() ? null : contacto, e.regimeIva());
    }

    Empresa consultar() {
        var t = titular.titular();
        var nome = t.map(Titular::nome).orElse(null);
        var nuit = t.map(Titular::nuit).orElse(null);
        return bd.selectFrom(EMPRESA).fetchOptional()
            .map(e -> new Empresa(nome, nuit, e.getEndereco(), e.getCidade(), e.getProvincia(), e.getTelefone(), e.getEmail(), e.getRegimeIva()))
            .orElseGet(() -> new Empresa(nome, nuit, null, null, null, null, null, null));
    }

    Empresa preencher(OperacoesDaEmpresa.DadosDaEmpresa d, UUID autor) {
        var antes = bd.selectFrom(EMPRESA).fetchOptional().map(EmpresasNaBase::valores).orElseGet(LinkedHashMap::new);
        var e = bd.newRecord(EMPRESA);
        e.setUnica(true);
        e.setEndereco(d.endereco());
        e.setCidade(d.cidade());
        e.setProvincia(d.provincia());
        e.setTelefone(d.telefone());
        e.setEmail(d.email());
        e.setRegimeIva(d.regimeIva());
        bd.insertInto(EMPRESA).set(e).onConflict(EMPRESA.UNICA).doUpdate().set(e).execute();
        var depois = valores(e);
        // O que ficou igual não se regista.
        depois.entrySet().removeIf(v -> Objects.equals(v.getValue(), antes.get(v.getKey())));
        antes.keySet().retainAll(depois.keySet());
        if (!depois.isEmpty()) auditoria.registar("empresa", "empresa", "ALTERAR", antes, depois, autor);
        return consultar();
    }

    private static Map<String, Object> valores(Record empresa) {
        var valores = new LinkedHashMap<String, Object>(empresa.intoMap());
        valores.remove("unica");
        return valores;
    }
}
