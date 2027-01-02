package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.FORNECEDOR;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Fornecedores;
import mz.gestprobd.tables.records.FornecedorRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class FornecedoresNaBase implements Fornecedores {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Fornecedor(UUID id, String codigo, boolean activo, String nome, String tipo, String nuit, String email, String telefone,
        String endereco, String cidade, int diasPagamento) {}

    record Pagina(List<Fornecedor> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Historico historico;

    FornecedoresNaBase(DSLContext bd, Clock clock, Historico historico) {
        this.bd = bd;
        this.clock = clock;
        this.historico = historico;
    }

    Fornecedor consultar(UUID id) {
        return bd.selectFrom(FORNECEDOR).where(FORNECEDOR.ID.eq(id)).fetchOptional(FornecedoresNaBase::fornecedor).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Fornecedores.Fornecedor> obter(Set<UUID> ids) {
        var encontrados = bd.selectFrom(FORNECEDOR).where(FORNECEDOR.ID.in(ids))
            .fetchMap(FORNECEDOR.ID, f -> new Fornecedores.Fornecedor(f.getId(), f.getCodigo(), f.getNome(), f.getNuit(), f.getDiasPagamento(), f.getActivo()));
        if (encontrados.size() != ids.size()) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        return encontrados;
    }

    Fornecedor criar(OperacoesDeFornecedores.DadosDoFornecedor d, UUID autor) {
        return consultar(criar(List.of(d), autor).getFirst());
    }

    /** Ou todos ou nenhum. */
    List<UUID> criar(List<OperacoesDeFornecedores.DadosDoFornecedor> dados, UUID autor) {
        var agora = clock.instant();
        var novos = dados.stream().map(d -> {
            var f = bd.newRecord(FORNECEDOR);
            f.setId(UUID.randomUUID());
            f.setCriadoEm(agora);
            preencher(f, d);
            return f;
        }).toList();
        Campos.semRepetir(CodigoErro.FORNECEDOR_EM_USO, () -> bd.batchInsert(novos).execute());
        historico.criar(novos, autor);
        return novos.stream().map(FornecedorRecord::getId).toList();
    }

    Fornecedor alterar(UUID id, OperacoesDeFornecedores.DadosDoFornecedor d, UUID autor) {
        var f = trancar(id);
        preencher(f, d);
        historico.alterar(f, autor);
        Campos.semRepetir(CodigoErro.FORNECEDOR_EM_USO, f::update);
        return fornecedor(f);
    }

    void activar(UUID id, boolean activo, String motivo, UUID autor) {
        var f = trancar(id);
        f.setActivo(activo);
        historico.activar(f, activo, motivo, autor);
        f.update();
    }

    Pagina listar(String pesquisa, int pagina) {
        var filtro = pesquisa == null ? DSL.noCondition()
            : DSL.or(FORNECEDOR.NOME.containsIgnoreCase(pesquisa), FORNECEDOR.CODIGO.containsIgnoreCase(pesquisa), FORNECEDOR.NUIT.eq(pesquisa));
        var itens = bd.selectFrom(FORNECEDOR).where(filtro).orderBy(FORNECEDOR.NOME, FORNECEDOR.ID).limit(50).offset(pagina * 50L).fetch(FornecedoresNaBase::fornecedor);
        return new Pagina(itens, bd.fetchCount(FORNECEDOR, filtro));
    }

    private FornecedorRecord trancar(UUID id) {
        return bd.selectFrom(FORNECEDOR).where(FORNECEDOR.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private static void preencher(FornecedorRecord f, OperacoesDeFornecedores.DadosDoFornecedor d) {
        f.setCodigo(d.codigo());
        f.setNome(d.nome());
        f.setTipo(d.tipo());
        f.setNuit(d.nuit());
        f.setEmail(d.email());
        f.setTelefone(d.telefone());
        f.setEndereco(d.endereco());
        f.setCidade(d.cidade());
        f.setDiasPagamento(d.diasPagamento().intValueExact());
    }

    private static Fornecedor fornecedor(FornecedorRecord f) {
        return new Fornecedor(f.getId(), f.getCodigo(), f.getActivo(), f.getNome(), f.getTipo(), f.getNuit(), f.getEmail(), f.getTelefone(),
            f.getEndereco(), f.getCidade(), f.getDiasPagamento());
    }
}
