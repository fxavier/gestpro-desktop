package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.CLIENTE;
import static mz.gestprobd.Tables.FORNECEDOR;
import static mz.gestprobd.Tables.PRODUTO;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.nucleo.Importacoes;
import mz.gestpro.nucleo.Importacoes.Coluna;
import mz.gestpro.nucleo.Importacoes.Linha;
import mz.gestpro.nucleo.Importacoes.Pedido;
import mz.gestpro.nucleo.Importacoes.Resultado;
import mz.gestpro.nucleo.cadastros.OperacoesDeCategorias.DadosDaCategoria;
import mz.gestpro.nucleo.cadastros.OperacoesDeClientes.DadosDoCliente;
import mz.gestpro.nucleo.cadastros.OperacoesDeFornecedores.DadosDoFornecedor;
import mz.gestpro.nucleo.cadastros.OperacoesDeProdutos.DadosDoProduto;
import org.jooq.DSLContext;
import org.jooq.TableField;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cada linha vira o pedido de quem cria à mão, e grava-se pelo mesmo serviço. */
@Service
@Transactional
class ImportacaoDeCadastros {
    private static final String DIAS = "dias de pagamento";
    private static final String LIMITE = "limite de credito";
    private static final Map<String, String> COLUNA_DO_CAMPO = Map.of("diasPagamento", DIAS, "limiteCredito", LIMITE);
    private static final BigDecimal DIAS_POR_OMISSAO = BigDecimal.valueOf(30);
    private static final List<Coluna> DE_CLIENTES = List.of(new Coluna("nome", true), new Coluna("tipo", true), new Coluna("nuit", true), new Coluna("email", false),
        new Coluna("telefone", false), new Coluna("endereco", false), new Coluna("cidade", false), new Coluna(DIAS, false), new Coluna(LIMITE, false));
    private static final List<Coluna> DE_FORNECEDORES = List.of(new Coluna("codigo", true), new Coluna("nome", true), new Coluna("tipo", true), new Coluna("nuit", true),
        new Coluna("email", false), new Coluna("telefone", false), new Coluna("endereco", false), new Coluna("cidade", false), new Coluna(DIAS, false));

    private static final String BARRAS = "codigo de barras";
    private static final String MINIMO = "stock minimo";
    private static final String CONTROLA = "controla stock";
    private static final Map<String, String> COLUNA_DO_PRODUTO = Map.of("sku", "codigo", "unidadeMedida", "unidade", "precoVenda", "preco", "categoriaIva", "iva",
        "codigoBarras", BARRAS, "stockMinimo", MINIMO);
    private static final List<Coluna> DE_PRODUTOS = List.of(new Coluna("codigo", true), new Coluna("nome", true), new Coluna("unidade", true), new Coluna("preco", true),
        new Coluna("iva", true), new Coluna("categoria", false), new Coluna(BARRAS, false), new Coluna(MINIMO, false), new Coluna(CONTROLA, false));
    private static final Pattern TAXA = Pattern.compile("([0-9]{1,3}(?:[.,][0-9]{1,6})?) ?(%)?");
    private static final Pattern CIENTIFICA = Pattern.compile("[0-9](?:[.,][0-9]{1,20})?[Ee]\\+[0-9]{1,3}");

    private final DSLContext bd;
    private final Importacoes importacoes;
    private final ClientesNaBase clientes;
    private final FornecedoresNaBase fornecedores;
    private final ProdutosNaBase produtos;
    private final CategoriasNaBase categorias;
    private final TaxasDeIvaNaBase taxas;

    ImportacaoDeCadastros(DSLContext bd, Importacoes importacoes, ClientesNaBase clientes, FornecedoresNaBase fornecedores, ProdutosNaBase produtos,
        CategoriasNaBase categorias, TaxasDeIvaNaBase taxas) {
        this.bd = bd;
        this.importacoes = importacoes;
        this.clientes = clientes;
        this.fornecedores = fornecedores;
        this.produtos = produtos;
        this.categorias = categorias;
        this.taxas = taxas;
    }

    Resultado produtos(Pedido pedido, UUID autor) {
        return importacoes.importar(Importacoes.Tipo.PRODUTOS, pedido, autor, DE_PRODUTOS, linhas -> {
            var deHoje = taxas.porCategoria();
            var dados = linhas.stream().map(l -> produto(l, deHoje)).toList();
            Importacoes.semRepetir(linhas, "codigo");
            Importacoes.semRepetir(linhas, BARRAS);
            recusarExistentes(linhas, "codigo", PRODUTO.SKU, CodigoErro.SKU_EM_USO);
            recusarExistentes(linhas, BARRAS, PRODUTO.CODIGO_BARRAS, CodigoErro.CODIGO_BARRAS_EM_USO);
            return importacao -> {
                // Conta primeiro o nome tal e qual; sem ele, maiúsculas à parte: «Bebidas» e «bebidas» no mesmo ficheiro são uma só.
                var exactas = new HashMap<String, UUID>();
                var existentes = new HashMap<String, UUID>();
                for (var c : categorias.listar().itens()) {
                    exactas.put(c.nome(), c.id());
                    existentes.putIfAbsent(c.nome().toLowerCase(Locale.ROOT), c.id());
                }
                produtos.criar(IntStream.range(0, linhas.size()).mapToObj(i -> {
                    var nome = linhas.get(i).texto("categoria");
                    if (nome == null) return dados.get(i);
                    var exacta = exactas.get(nome);
                    return dados.get(i).na(exacta != null ? exacta : existentes.computeIfAbsent(nome.toLowerCase(Locale.ROOT), n -> categorias.criar(new DadosDaCategoria(nome, null), autor).id()));
                }).toList(), autor);
            };
        });
    }

    Resultado clientes(Pedido pedido, UUID autor) {
        return importacoes.importar(Importacoes.Tipo.CLIENTES, pedido, autor, DE_CLIENTES, linhas -> {
            var dados = linhas.stream().map(ImportacaoDeCadastros::cliente).toList();
            Importacoes.semRepetir(linhas, "nuit");
            recusarExistentes(linhas, "nuit", CLIENTE.NUIT, CodigoErro.NUIT_EM_USO);
            return importacao -> clientes.criar(dados, autor);
        });
    }

    Resultado fornecedores(Pedido pedido, UUID autor) {
        return importacoes.importar(Importacoes.Tipo.FORNECEDORES, pedido, autor, DE_FORNECEDORES, linhas -> {
            var dados = linhas.stream().map(ImportacaoDeCadastros::fornecedor).toList();
            Importacoes.semRepetir(linhas, "codigo");
            Importacoes.semRepetir(linhas, "nuit");
            recusarExistentes(linhas, "codigo", FORNECEDOR.CODIGO, CodigoErro.FORNECEDOR_EM_USO);
            recusarExistentes(linhas, "nuit", FORNECEDOR.NUIT, CodigoErro.FORNECEDOR_EM_USO);
            return importacao -> fornecedores.criar(dados, autor);
        });
    }

    private static DadosDoCliente cliente(Linha l) {
        var d = new DadosDoCliente(l.texto("nome"), l.escolha("tipo", Map.of("singular", "FISICA", "empresa", "JURIDICA", "revendedor", "REVENDEDOR")), l.texto("nuit"),
            l.texto("email"), l.texto("telefone"), l.texto("endereco"), l.texto("cidade"), dias(l), l.decimal(LIMITE));
        l.validar(d, COLUNA_DO_CAMPO);
        return d;
    }

    private static DadosDoFornecedor fornecedor(Linha l) {
        var d = new DadosDoFornecedor(l.texto("codigo"), l.texto("nome"), l.escolha("tipo", Map.of("singular", "FISICA", "empresa", "JURIDICA")), l.texto("nuit"),
            l.texto("email"), l.texto("telefone"), l.texto("endereco"), l.texto("cidade"), dias(l));
        l.validar(d, COLUNA_DO_CAMPO);
        return d;
    }

    private static DadosDoProduto produto(Linha l, Map<String, BigDecimal> taxas) {
        var d = new DadosDoProduto(l.texto("codigo"), l.texto("nome"), l.texto("unidade"), l.decimal("preco"), iva(l, taxas), null, l.texto(BARRAS), l.decimal(MINIMO), l.simOuNao(CONTROLA));
        l.validar(d, COLUNA_DO_PRODUTO);
        for (var coluna : List.of("codigo", BARRAS))
            if (l.texto(coluna) != null && CIENTIFICA.matcher(l.texto(coluna)).matches())
                l.recusar(coluna, "O Excel encurtou este número. Ponha a coluna em formato Texto e escreva-o por inteiro.");
        if (l.texto("categoria") != null) l.validar(new DadosDaCategoria(l.texto("categoria"), null), Map.of("nome", "categoria"));
        return d;
    }

    /** Pelo nome ou pela taxa de hoje. No Excel, uma célula com 16% guarda 0,16: sem o sinal valem as duas escritas. */
    private static String iva(Linha l, Map<String, BigDecimal> taxas) {
        var texto = l.texto("iva");
        var m = texto == null ? null : TAXA.matcher(texto);
        if (m == null || !m.matches()) return l.escolha("iva", Map.of("normal", "NORMAL", "reduzida", "REDUZIDA", "isenta", "ISENTA"));
        var numero = new BigDecimal(m.group(1).replace(',', '.'));
        var categorias = taxas.entrySet().stream().filter(t -> m.group(2) == null && t.getValue().compareTo(numero) == 0 || t.getValue().movePointRight(2).compareTo(numero) == 0).map(Map.Entry::getKey).toList();
        if (categorias.size() == 1) return categorias.getFirst();
        l.recusar("iva", "Não há uma só categoria com essa taxa hoje. Escreva normal, reduzida ou isenta.");
        return null;
    }

    private static BigDecimal dias(Linha l) {
        var dias = l.decimal(DIAS);
        return dias == null ? DIAS_POR_OMISSAO : new BigDecimal(dias);
    }

    /** Aqui só se avisa, linha a linha. Quem decide continua a ser a restrição da base, ao gravar. */
    private void recusarExistentes(List<Linha> linhas, String coluna, TableField<?, String> campo, CodigoErro codigo) {
        // Sem repetir: um texto enorme citado em todas as linhas não cabia na memória.
        var chaves = linhas.stream().map(l -> l.texto(coluna)).filter(Objects::nonNull).distinct().toArray(String[]::new);
        var existentes = bd.select(campo).from(campo.getTable()).where(campo.eq(DSL.any(chaves))).fetchSet(campo);
        for (var l : linhas) if (existentes.contains(l.texto(coluna))) l.recusar(coluna, codigo.mensagem());
    }
}
