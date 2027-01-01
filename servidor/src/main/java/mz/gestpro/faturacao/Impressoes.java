package mz.gestpro.faturacao;

import static mz.gestprobd.Tables.IMPRESSAO;
import static mz.gestprobd.Tables.IMPRESSAO_RESULTADO;
import static org.jooq.impl.DSL.notExists;
import static org.jooq.impl.DSL.selectOne;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.nucleo.Gaveta;
import mz.gestpro.nucleo.Talao.Impressora;
import mz.gestprobd.tables.records.ImpressaoRecord;
import mz.gestprobd.tables.records.ImpressaoResultadoRecord;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * O que saiu em papel, ou em ficheiro, de cada documento fiscal. É «2.ª via» se já houve alguma impressão dele que não se saiba ter
 * falhado: na dúvida marca-se, porque o contrário deixava circular dois originais.
 */
@Service
@Transactional
class Impressoes {
    static final int POR_PAGINA = 50;

    enum Formato { TALAO, A4 }

    enum Resultado { IMPRESSA, SEM_CONFIRMACAO, FALHOU }

    record Pedida(UUID id, boolean segundaVia, byte[] conteudo) {}

    /** @param resultado sem {@code impressao} se ainda não se sabe */
    record Registada(ImpressaoRecord pedido, ImpressaoResultadoRecord resultado) {}

    record Pagina(List<Registada> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Documentos documentos;
    private final ObjectProvider<Gaveta> gaveta;
    private final ObjectProvider<PagamentosDaVenda> pagamentos;
    private final boolean deTeste;

    Impressoes(DSLContext bd, Clock clock, Documentos documentos, ObjectProvider<Gaveta> gaveta, ObjectProvider<PagamentosDaVenda> pagamentos, BuildProperties build) {
        this.bd = bd;
        this.clock = clock;
        this.documentos = documentos;
        this.gaveta = gaveta;
        this.pagamentos = pagamentos;
        this.deTeste = "true".equals(build.get("teste"));
    }

    /** O talão, com o registo gravado na mesma transacção: se ela falhar, não há octetos nem registo. */
    Pedida imprimir(Especie especie, UUID documento, UUID id, Impressora impressora, UtilizadorAutenticado autor) {
        documentos.exigirNoRegisto(especie.tabela, documento);
        var d = documentos.obterIntacto(especie.tabela, documento);
        var i = nova(id, especie, documento, Formato.TALAO, autor);
        i.setColunas(impressora.colunas());
        i.setPaginaDeCodigo(impressora.paginaDeCodigo().nome());
        i.setNumeroDaPagina(impressora.paginaDeCodigo().numero());
        var segundaVia = registar(i);
        var pagos = especie != Especie.FATURA ? List.<PagamentosDaVenda.Pago>of() : pagamentos.stream().flatMap(p -> p.daFatura(documento).stream()).toList();
        return new Pedida(id, segundaVia, TalaoFiscal.compor(d, deTeste, segundaVia, !segundaVia && trouxeDinheiro(especie, documento, autor.posto()), pagos, impressora));
    }

    /**
     * Quem tem o PDF imprime-o quando quiser, e não o sabemos: conta a entrega.
     *
     * @return se tem de ir marcado
     */
    boolean entregarPdf(Especie especie, UUID documento, UtilizadorAutenticado autor) {
        return registar(nova(UUID.randomUUID(), especie, documento, Formato.A4, autor));
    }

    void concluir(UUID id, Resultado resultado, String motivo, UtilizadorAutenticado autor) {
        // Só no Posto que a pediu: é lá que está a impressora, e quem viu o que saiu.
        var i = bd.fetchOptional(IMPRESSAO, IMPRESSAO.ID.eq(id), IMPRESSAO.POSTO.eq(autor.posto())).orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        // Um PDF entregue já o tem quem o recebeu: a seguinte tem de ir marcada.
        if (resultado == Resultado.FALHOU && i.getFormato().equals(Formato.A4.name())) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
        var r = bd.newRecord(IMPRESSAO_RESULTADO);
        r.setImpressao(id);
        r.setResultado(resultado.name());
        r.setMotivo(motivo);
        r.setRegistadoPor(autor.id());
        r.setRegistadoEm(clock.instant());
        if (bd.insertInto(IMPRESSAO_RESULTADO).set(r).onConflictDoNothing().execute() == 1) return;
        var gravado = bd.fetchSingle(IMPRESSAO_RESULTADO, IMPRESSAO_RESULTADO.IMPRESSAO.eq(id));
        if (!gravado.getResultado().equals(resultado.name()) || !Objects.equals(gravado.getMotivo(), motivo)) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
    }

    @Transactional(readOnly = true)
    Pagina listar(Especie especie, UUID documento, int pagina) {
        if (documentos.existentes(especie.tabela, List.of(documento)).isEmpty()) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        var filtro = IMPRESSAO.DOCUMENTO_TIPO.eq(especie.name()).and(IMPRESSAO.DOCUMENTO_ID.eq(documento));
        return new Pagina(bd.select(IMPRESSAO, IMPRESSAO_RESULTADO).from(IMPRESSAO).leftJoin(IMPRESSAO_RESULTADO).on(IMPRESSAO_RESULTADO.IMPRESSAO.eq(IMPRESSAO.ID)).where(filtro)
            .orderBy(IMPRESSAO.PEDIDA_EM, IMPRESSAO.SEGUNDA_VIA, IMPRESSAO.ID).limit(POR_PAGINA).offset((long) pagina * POR_PAGINA).fetch(r -> new Registada(r.value1(), r.value2())),
            bd.fetchCount(IMPRESSAO, filtro));
    }

    private ImpressaoRecord nova(UUID id, Especie especie, UUID documento, Formato formato, UtilizadorAutenticado autor) {
        var i = bd.newRecord(IMPRESSAO);
        i.setId(id);
        i.setDocumentoTipo(especie.name());
        i.setDocumentoId(documento);
        i.setFormato(formato.name());
        i.setPedidaPor(autor.id());
        i.setPosto(autor.posto());
        return i;
    }

    /**
     * Decide a marca com o documento trancado: de duas ao mesmo tempo, a segunda já vê a primeira.
     *
     * @return a marca, que num pedido repetido é a da primeira vez
     */
    private boolean registar(ImpressaoRecord i) {
        documentos.trancar("impressao", i.getDocumentoId());
        var feita = bd.fetchOptional(IMPRESSAO, IMPRESSAO.ID.eq(i.getId()));
        if (feita.isEmpty()) {
            i.setSegundaVia(bd.fetchExists(IMPRESSAO, IMPRESSAO.DOCUMENTO_TIPO.eq(i.getDocumentoTipo()), IMPRESSAO.DOCUMENTO_ID.eq(i.getDocumentoId()),
                notExists(selectOne().from(IMPRESSAO_RESULTADO).where(IMPRESSAO_RESULTADO.IMPRESSAO.eq(IMPRESSAO.ID), IMPRESSAO_RESULTADO.RESULTADO.eq(Resultado.FALHOU.name())))));
            i.setPedidaEm(clock.instant());
            if (bd.insertInto(IMPRESSAO).set(i).onConflictDoNothing().execute() == 1) return i.getSegundaVia();
            throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA); // o mesmo id, neste momento, noutro documento
        }
        // Depois de se dizer que falhou, a seguinte sai sem marca: repetir esta dava um segundo original.
        if (!mesmo(feita.get(), i) || bd.fetchExists(IMPRESSAO_RESULTADO, IMPRESSAO_RESULTADO.IMPRESSAO.eq(i.getId()))) throw new Recusa(CodigoErro.OPERACAO_JA_REGISTADA);
        return feita.get().getSegundaVia();
    }

    private static boolean mesmo(ImpressaoRecord a, ImpressaoRecord b) {
        return List.of(IMPRESSAO.DOCUMENTO_TIPO, IMPRESSAO.DOCUMENTO_ID, IMPRESSAO.FORMATO, IMPRESSAO.COLUNAS, IMPRESSAO.PAGINA_DE_CODIGO, IMPRESSAO.NUMERO_DA_PAGINA, IMPRESSAO.PEDIDA_POR, IMPRESSAO.POSTO)
            .stream().allMatch(campo -> Objects.equals(a.get(campo), b.get(campo)));
    }

    /** A Faturação vende-se sem o Caixa: sem ele, nenhum documento traz numerário. */
    private boolean trouxeDinheiro(Especie especie, UUID documento, UUID posto) {
        var g = gaveta.getIfAvailable();
        return especie == Especie.FATURA && g != null && g.recebeuNaVenda(documento, posto);
    }
}
