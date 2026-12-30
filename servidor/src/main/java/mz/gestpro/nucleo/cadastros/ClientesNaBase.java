package mz.gestpro.nucleo.cadastros;

import static mz.gestprobd.Sequences.CLIENTE_CODIGO;
import static mz.gestprobd.Tables.CLIENTE;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.nucleo.Clientes;
import mz.gestprobd.tables.records.ClienteRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ClientesNaBase implements Clientes {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Cliente(UUID id, String codigo, boolean activo, String nome, String tipo, String nuit, String email, String telefone,
        String endereco, String cidade, int diasPagamento) {}

    record Pagina(List<Cliente> itens, int total) {}

    private final DSLContext bd;
    private final Clock clock;
    private final Historico historico;

    ClientesNaBase(DSLContext bd, Clock clock, Historico historico) {
        this.bd = bd;
        this.clock = clock;
        this.historico = historico;
    }

    @Override
    public Adquirente paraCredito(UUID cliente) {
        var c = registo(cliente);
        if (!c.getActivo()) throw new Recusa(CodigoErro.CLIENTE_NAO_ATIVO);
        var morada = Stream.of(c.getEndereco(), c.getCidade()).filter(Objects::nonNull).collect(Collectors.joining(", "));
        return new Adquirente(c.getId(), c.getNome(), c.getNuit(), morada.isEmpty() ? null : morada);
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

    void activar(UUID id, boolean activo, UUID autor) {
        var c = trancar(id);
        c.setActivo(activo);
        historico.activar(c, activo, autor);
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

    private ClienteRecord trancar(UUID id) {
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
    }

    private static Cliente cliente(ClienteRecord c) {
        return new Cliente(c.getId(), c.getCodigo(), c.getActivo(), c.getNome(), c.getTipo(), c.getNuit(), c.getEmail(), c.getTelefone(),
            c.getEndereco(), c.getCidade(), c.getDiasPagamento());
    }
}
