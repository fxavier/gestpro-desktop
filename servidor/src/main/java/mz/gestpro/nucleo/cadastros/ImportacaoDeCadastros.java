package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Tables.CLIENTE;
import static mz.gestprobd.Tables.FORNECEDOR;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.nucleo.Importacoes;
import mz.gestpro.nucleo.Importacoes.Coluna;
import mz.gestpro.nucleo.Importacoes.Linha;
import mz.gestpro.nucleo.Importacoes.Pedido;
import mz.gestpro.nucleo.Importacoes.Resultado;
import mz.gestpro.nucleo.cadastros.OperacoesDeClientes.DadosDoCliente;
import mz.gestpro.nucleo.cadastros.OperacoesDeFornecedores.DadosDoFornecedor;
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

    private final DSLContext bd;
    private final Importacoes importacoes;
    private final ClientesNaBase clientes;
    private final FornecedoresNaBase fornecedores;

    ImportacaoDeCadastros(DSLContext bd, Importacoes importacoes, ClientesNaBase clientes, FornecedoresNaBase fornecedores) {
        this.bd = bd;
        this.importacoes = importacoes;
        this.clientes = clientes;
        this.fornecedores = fornecedores;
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
