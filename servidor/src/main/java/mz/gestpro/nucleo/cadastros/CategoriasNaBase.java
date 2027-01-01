package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.CATEGORIA_PRODUTO;
import static mz.gestprobd.Tables.CONTA_PGC;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestprobd.tables.records.CategoriaProdutoRecord;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class CategoriasNaBase {
    /** @param contaVendas falta quando a família vai à 711 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Categoria(UUID id, String nome, String descricao, boolean activa, String contaVendas) {}

    record Lista(List<Categoria> itens) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Historico historico;

    CategoriasNaBase(DSLContext bd, Clock clock, Historico historico) {
        this.bd = bd;
        this.clock = clock;
        this.historico = historico;
    }

    Lista listar() {
        return new Lista(bd.selectFrom(CATEGORIA_PRODUTO).orderBy(CATEGORIA_PRODUTO.NOME).fetch(CategoriasNaBase::categoria));
    }

    Categoria criar(OperacoesDeCategorias.DadosDaCategoria d, UUID autor) {
        var c = bd.newRecord(CATEGORIA_PRODUTO);
        c.setId(UUID.randomUUID());
        c.setActiva(true);
        c.setCriadoEm(clock.instant());
        preencher(c, d);
        Campos.semRepetir(CodigoErro.CATEGORIA_EM_USO, c::insert);
        historico.criar(c, autor);
        return categoria(c);
    }

    Categoria alterar(UUID id, OperacoesDeCategorias.DadosDaCategoria d, UUID autor) {
        var c = trancar(id);
        preencher(c, d);
        historico.alterar(c, autor);
        Campos.semRepetir(CodigoErro.CATEGORIA_EM_USO, c::update);
        return categoria(c);
    }

    void activar(UUID id, boolean activa, UUID autor) {
        var c = trancar(id);
        c.setActiva(activa);
        historico.activar(c, activa, autor);
        c.update();
    }

    /** {@code null}: a família volta à 711. */
    Categoria definirConta(UUID id, String conta, UUID autor) {
        var c = trancar(id);
        if (conta != null && !(conta.startsWith("71") && bd.fetchExists(CONTA_PGC, CONTA_PGC.CODIGO.eq(conta), CONTA_PGC.ACEITA_LANCAMENTO.isTrue())))
            throw new Recusa(CodigoErro.CONTA_VENDAS_INVALIDA);
        c.setContaVendas(conta);
        historico.alterar(c, autor);
        c.update();
        return categoria(c);
    }

    void exigir(UUID id) {
        if (!bd.fetchExists(CATEGORIA_PRODUTO, CATEGORIA_PRODUTO.ID.eq(id))) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
    }

    private CategoriaProdutoRecord trancar(UUID id) {
        return bd.selectFrom(CATEGORIA_PRODUTO).where(CATEGORIA_PRODUTO.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private static void preencher(CategoriaProdutoRecord c, OperacoesDeCategorias.DadosDaCategoria d) {
        c.setNome(d.nome());
        c.setDescricao(d.descricao());
    }

    private static Categoria categoria(CategoriaProdutoRecord c) {
        return new Categoria(c.getId(), c.getNome(), c.getDescricao(), c.getActiva(), c.getContaVendas());
    }
}
