package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Sequences.CLIENTE_CODIGO;
import static mz.gestprobd.Tables.CLIENTE;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Clientes;
import mz.gestpro.nucleo.DividaDeClientes;
import mz.gestprobd.tables.records.ClienteRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ClientesNaBase implements Clientes {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Cliente(UUID id, String codigo, boolean activo, String nome, String tipo, String nuit, String email, String telefone,
        String endereco, String cidade, int diasPagamento, String limiteCredito) {}

    record Pagina(List<Cliente> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Historico historico;
    private final ObjectProvider<DividaDeClientes> dividas; // quem a implementa precisa de Clientes: só se resolve ao usar

    ClientesNaBase(DSLContext bd, Clock clock, Historico historico, ObjectProvider<DividaDeClientes> dividas) {
        this.bd = bd;
        this.clock = clock;
        this.historico = historico;
        this.dividas = dividas;
    }

    @Override
    public Adquirente obter(UUID cliente) {
        return adquirente(registo(cliente));
    }

    @Override
    public Adquirente paraCredito(UUID cliente) {
        if (cliente.equals(CONSUMIDOR_FINAL)) throw new Recusa(CodigoErro.CLIENTE_TECNICO);
        // Quem o desactivar entretanto espera por esta venda, e depois já vê a dívida.
        var c = bd.selectFrom(CLIENTE).where(CLIENTE.ID.eq(cliente)).forShare().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
        if (!c.getActivo()) throw new Recusa(CodigoErro.CLIENTE_NAO_ATIVO);
        return adquirente(c);
    }

    private static Adquirente adquirente(ClienteRecord c) {
        var morada = Stream.of(c.getEndereco(), c.getCidade()).filter(Objects::nonNull).collect(Collectors.joining(", "));
        return new Adquirente(c.getId(), c.getNome(), c.getNuit(), morada.isEmpty() ? null : morada, c.getDiasPagamento(), c.getLimiteCredito());
    }

    Cliente consultar(UUID id) {
        return cliente(registo(id));
    }

    Cliente criar(OperacoesDeClientes.DadosDoCliente d, UUID autor) {
        return consultar(criar(List.of(d), autor).getFirst());
    }

    /** Ou todos ou nenhum. */
    List<UUID> criar(List<OperacoesDeClientes.DadosDoCliente> dados, UUID autor) {
        var codigos = bd.nextvals(CLIENTE_CODIGO, dados.size()).iterator();
        var agora = clock.instant();
        var novos = dados.stream().map(d -> {
            var c = bd.newRecord(CLIENTE);
            c.setId(UUID.randomUUID());
            c.setCodigo("CLI-%04d".formatted(codigos.next()));
            c.setCriadoEm(agora);
            c.setLimiteCredito(BigDecimal.ZERO);
            preencher(c, d);
            return c;
        }).toList();
        Campos.semRepetir(CodigoErro.NUIT_EM_USO, () -> bd.batchInsert(novos).execute());
        historico.criar(novos, autor);
        return novos.stream().map(ClienteRecord::getId).toList();
    }

    Cliente alterar(UUID id, OperacoesDeClientes.DadosDoCliente d, UUID autor) {
        var c = trancar(id);
        preencher(c, d);
        historico.alterar(c, autor);
        Campos.semRepetir(CodigoErro.NUIT_EM_USO, c::update);
        return consultar(id);
    }

    void activar(UUID id, boolean activo, String motivo, UUID autor) {
        var c = trancar(id);
        // Depois de o trancar: já se vê o que estava a ser emitido.
        if (!activo && dividas.stream().anyMatch(d -> d.temPorPagar(id))) throw new Recusa(CodigoErro.CLIENTE_COM_DIVIDA);
        c.setActivo(activo);
        historico.activar(c, activo, motivo, autor);
        c.update();
    }

    /** O {@code contains} do jOOQ trata {@code %} e {@code _} como texto. */
    Pagina listar(String pesquisa, int pagina) {
        var filtro = pesquisa == null ? DSL.noCondition()
            : DSL.or(CLIENTE.NOME.containsIgnoreCase(pesquisa), CLIENTE.CODIGO.containsIgnoreCase(pesquisa), CLIENTE.NUIT.eq(pesquisa));
        var itens = bd.selectFrom(CLIENTE).where(filtro).orderBy(CLIENTE.NOME, CLIENTE.ID).limit(50).offset(pagina * 50L).fetch(ClientesNaBase::cliente);
        return new Pagina(itens, bd.fetchCount(CLIENTE, filtro));
    }

    private ClienteRecord registo(UUID id) {
        return bd.selectFrom(CLIENTE).where(CLIENTE.ID.eq(id)).fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    /** Para o mudar. O Consumidor Final é nosso: as vendas do POS contam com ele como a migração o criou. */
    private ClienteRecord trancar(UUID id) {
        if (id.equals(CONSUMIDOR_FINAL)) throw new Recusa(CodigoErro.CLIENTE_TECNICO);
        return bd.selectFrom(CLIENTE).where(CLIENTE.ID.eq(id)).forNoKeyUpdate().fetchOptional().orElseThrow(() -> new Recusa(CodigoErro.NAO_ENCONTRADO));
    }

    private static void preencher(ClienteRecord c, OperacoesDeClientes.DadosDoCliente d) {
        c.setNome(d.nome());
        c.setTipo(d.tipo());
        c.setNuit(d.nuit());
        c.setEmail(d.email());
        c.setTelefone(d.telefone());
        c.setEndereco(d.endereco());
        c.setCidade(d.cidade());
        c.setDiasPagamento(d.diasPagamento().intValueExact());
        // Ausente fica como está: quem não o vê não o pode apagar.
        if (d.limiteCredito() != null) c.setLimiteCredito(new BigDecimal(d.limiteCredito()));
    }

    private static Cliente cliente(ClienteRecord c) {
        return new Cliente(c.getId(), c.getCodigo(), c.getActivo(), c.getNome(), c.getTipo(), c.getNuit(), c.getEmail(), c.getTelefone(),
            c.getEndereco(), c.getCidade(), c.getDiasPagamento(), c.getLimiteCredito().signum() == 0 ? null : c.getLimiteCredito().toPlainString());
    }
}
