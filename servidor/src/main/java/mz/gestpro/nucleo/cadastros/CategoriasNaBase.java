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

    CategoriasNaBase(DSLContext bd, Clock clock) {
        this.bd = bd;
        this.clock = clock;
    }

    Lista listar() {
        return new Lista(bd.selectFrom(CATEGORIA_PRODUTO).orderBy(CATEGORIA_PRODUTO.NOME).fetch(CategoriasNaBase::categoria));
    }

    Categoria criar(OperacoesDeCategorias.DadosDaCategoria d) {
        var c = bd.newRecord(CATEGORIA_PRODUTO);
        c.setId(UUID.randomUUID());
        c.setActiva(true);
        c.setCriadoEm(clock.instant());
        preencher(c, d);
        Campos.semRepetir(CodigoErro.CATEGORIA_EM_USO, c::insert);
        return categoria(c);
    }

    Categoria alterar(UUID id, OperacoesDeCategorias.DadosDaCategoria d) {
        var c = registo(id);
        preencher(c, d);
        Campos.semRepetir(CodigoErro.CATEGORIA_EM_USO, c::update);
        return categoria(c);
    }

    void activar(UUID id, boolean activa) {
        if (bd.update(CATEGORIA_PRODUTO).set(CATEGORIA_PRODUTO.ACTIVA, activa).where(CATEGORIA_PRODUTO.ID.eq(id)).execute() == 0)
            throw new Recusa(CodigoErro.NAO_ENCONTRADO);
    }

    /** Que a conta comece por 71 já o pedido garante. {@code null}: a família volta à 711. */
    Categoria definirConta(UUID id, String conta) {
        var c = registo(id);
        if (conta != null && !bd.fetchExists(CONTA_PGC, CONTA_PGC.CODIGO.eq(conta), CONTA_PGC.ACEITA_LANCAMENTO.isTrue()))
            throw new Recusa(CodigoErro.CONTA_VENDAS_INVALIDA);
        c.setContaVendas(conta);
        c.update();
        return categoria(c);
    }

    void exigir(UUID id) {
        registo(id);
    }

    private CategoriaProdutoRecord registo(UUID id) {
        return bd.selectFrom(CATEGORIA_PRODUTO).where(CATEGORIA_PRODUTO.ID.eq(id)).fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private static void preencher(CategoriaProdutoRecord c, OperacoesDeCategorias.DadosDaCategoria d) {
        c.setNome(d.nome());
        c.setDescricao(d.descricao());
    }

    private static Categoria categoria(CategoriaProdutoRecord c) {
        return new Categoria(c.getId(), c.getNome(), c.getDescricao(), c.getActiva(), c.getContaVendas());
    }
}
