import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { aviso, BotaoDeGravar, Campo, Dados, Erro, Escolha, Espera, Formulario, Titulo, useAccao } from './comum';
import { Cabecalhos, ComMotivo, diasDe, Indicadores, naoFutura, obrigatorio, Opcoes, useMudar } from './compras';
import { useIndisponivel, useOferece, useTaxas } from './consultas';
import { usePedir, useSessao } from './contexto';
import { Aprovacao } from './Decisoes';
import { emDinheiro, emPercentagem, emQuantidade } from './dinheiro';
import { EscolhaDaTaxa, EscolhaDeFornecedor } from './Escolhas';
import { ESTADOS_DE_PEDIDO } from './estadosDeCompra';
import { FormularioDeDocumento } from './FormularioDeDocumento';
import { opcionais, recusaDoCampo } from './formularios';
import { taxaNoDia, taxasNoDia } from './iva';
import { Linhas, opcionalDaLinha, totalEstimado, useLinhas } from './LinhasDeCompra';
import { dia, diaCivil, diaMais, inicioDoDia } from './maputo';
import { decimalDe, useOperacao } from './operacao';
import { comFiltros, Paginas } from './Paginas';
import { Receber, Recepcoes } from './Recepcoes';
import { MENSAGENS_ERRO, Recusa, type Esquemas } from './servidor';

type Pedido = Esquemas['PedidoDeCompra'];

export function PedidosDeCompra() {
  const oferece = useOferece('COMPRAS');
  const { pode } = useSessao();
  const razao = useIndisponivel('emitir', 'COMPRAS');
  const [aCriar, setACriar] = useState(false);
  const [estado, setEstado] = useState('');
  const [fornecedor, setFornecedor] = useState<Esquemas['Fornecedor']>();
  const caminho = comFiltros('/compras/pedidos', { estado, fornecedor: fornecedor?.id });
  return (
    <>
      <Titulo>Pedidos de compra</Titulo>
      {oferece('compras:pedido:criar') && (
        <>
          {razao && <p className="aviso">{razao}</p>}
          <BotaoDeGravar razao={razao} onClick={() => setACriar(true)}>
            Novo pedido
          </BotaoDeGravar>
        </>
      )}
      {aCriar && <NovoPedido fechar={() => setACriar(false)} />}
      <section aria-label="Filtros">
        <Escolha rotulo="Estado" value={estado} onChange={(e) => setEstado(e.target.value)}>
          <option value="">Todos</option>
          <Opcoes nomes={ESTADOS_DE_PEDIDO} />
        </Escolha>
        {pode('fornecedores:ver') && (
          <EscolhaDeFornecedor rotulo="Pesquisar fornecedor" fornecedor={fornecedor} escolher={setFornecedor} desactivados />
        )}
      </section>
      <Paginas<Esquemas['ResumoDoPedidoDeCompra'], Esquemas['PaginaPedidosDeCompra']>
        key={caminho}
        caminho={caminho}
        resumo={({ indicadores: i }) => (
          <Indicadores
            titulo="Todos os pedidos"
            linhas={[
              ['Pedidos', i.total],
              ['Em andamento', i.emAndamento],
              ['Recebidos', i.recebidos],
              ['Valor', `${emDinheiro(i.valor)} MT`],
            ]}
          />
        )}
        tabela={(pedidos) => (
          <table aria-label="Pedidos de compra">
            <Cabecalhos nomes={['Número', 'Data', 'Fornecedor', 'Entrega prevista', 'Total (MT)', 'Estado']} />
            <tbody>
              {pedidos.map((p) => (
                <tr key={p.id}>
                  <th scope="row">
                    <Link to="/compras/pedidos/$id" params={{ id: p.id }}>
                      {p.numero}
                    </Link>
                  </th>
                  <td>{dia(p.data)}</td>
                  <td>{p.fornecedorNome}</td>
                  <td>{diaCivil(p.entregaPrevista)}</td>
                  <td className="numero">{emDinheiro(p.total)}</td>
                  <td>{ESTADOS_DE_PEDIDO[p.estado]}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

/** O que se combina com o fornecedor: é tudo o que se pode mudar num rascunho. */
function CamposDoCabecalho({ p, data }: { p?: Pedido; data?: string }) {
  const [prazo, setPrazo] = useState(String(p?.prazoEntregaDias ?? ''));
  // null enquanto ninguém lhe mexer: num pedido novo, a data mais o prazo.
  const [entrega, setEntrega] = useState<string | null>(p?.entregaPrevista ?? null);
  const prevista = data && /^\d{1,3}$/.test(prazo) ? diaMais(inicioDoDia(data), Number(prazo)) : '';
  return (
    <>
      <Campo rotulo="Condições de pagamento" name="condicoesPagamento" maxLength={200} defaultValue={p?.condicoesPagamento} ajuda="Por exemplo, 30 dias." />
      <Campo
        rotulo="Prazo de entrega (dias)"
        name="prazoEntregaDias"
        inputMode="numeric"
        value={prazo}
        onChange={(e) => setPrazo(e.target.value.trim())}
        ajuda="De 1 a 365."
      />
      <Campo rotulo="Entrega prevista" name="entregaPrevista" type="date" value={entrega ?? prevista} onChange={(e) => setEntrega(e.target.value)} />
      <Campo rotulo="Endereço de entrega" name="enderecoEntrega" maxLength={500} defaultValue={p?.enderecoEntrega} />
      <Campo rotulo="Observações" name="observacoes" maxLength={2000} defaultValue={p?.observacoes} />
    </>
  );
}

const lerCabecalho = (dados: (nome: string) => string): Esquemas['DadosDoPedidoDeCompra'] => ({
  condicoesPagamento: obrigatorio(dados, 'condicoesPagamento', 'Indique as condições.'),
  prazoEntregaDias: diasDe(dados, 'prazoEntregaDias'),
  entregaPrevista: obrigatorio(dados, 'entregaPrevista', 'Indique a data.'),
  enderecoEntrega: obrigatorio(dados, 'enderecoEntrega', 'Indique o endereço.'),
  ...opcionais(dados, 'observacoes'),
});

function NovoPedido({ fechar }: { fechar: () => void }) {
  const navegar = useNavigate();
  const mudar = useMudar('pedido-de-compra');
  const operacao = useOperacao('pedido de compra');
  const razao = useIndisponivel('emitir', 'COMPRAS');
  const { taxas, erro, repetir } = useTaxas();
  const linhas = useLinhas();
  const [fornecedor, setFornecedor] = useState<Esquemas['Fornecedor']>();
  const [data, setData] = useState(() => diaMais(new Date().toISOString(), 0));
  const tabela = taxas?.iva ?? [];
  const normal = taxaNoDia(tabela, 'NORMAL', data);
  return (
    <section aria-label="Novo pedido">
      <h2>Novo pedido</h2>
      <p>
        Um serviço não se encomenda aqui: registe a factura dele em «Contas a pagar», com a conta de gasto certa. O que se recebe
        de um pedido lança-se sempre em mercadorias.
      </p>
      {erro && <Espera erro={erro} repetir={repetir} />}
      <FormularioDeDocumento<Esquemas['NovoPedidoDeCompra']>
        botao="Rever o pedido"
        pergunta="Criar este pedido de compra?"
        confirmar="Confirmar e criar"
        duvida="Não se sabe se o pedido ficou criado. Pode confirmar outra vez sem risco: o servidor não cria dois."
        razao={razao}
        operacao={operacao}
        fechar={fechar}
        montar={(dados) => {
          if (!fornecedor) throw recusaDoCampo('fornecedor', 'Escolha um fornecedor.');
          const quando = inicioDoDia(dados('data'));
          if (!quando) throw recusaDoCampo('data', 'Indique a data.');
          naoFutura('data', quando);
          return {
            id: operacao.id(),
            fornecedor: fornecedor.id,
            data: quando,
            ...lerCabecalho(dados),
            linhas: linhas.ler(dados, (de, comProduto) => {
              const precoUnitario = decimalDe(dados, de('precoUnitario'));
              if (!precoUnitario) throw recusaDoCampo(de('precoUnitario'), 'Indique o preço.');
              const desconto = decimalDe(dados, de('desconto'));
              return {
                precoUnitario,
                ...(desconto && { desconto }),
                // Com produto, a taxa é a dele, e o servidor recusa que se lhe diga outra.
                ...(!comProduto && { taxaIva: obrigatorio(dados, de('taxaIva'), MENSAGENS_ERRO.TAXA_IVA_SEM_VIGENCIA) }),
                ...opcionalDaLinha(dados, de, 'observacoes'),
              };
            }),
          };
        }}
        resumo={(pedido) => {
          const total = totalEstimado(pedido.linhas, 'a soma');
          return (
            <>
              <p>
                Pedido a {fornecedor?.nome}, com {pedido.linhas.length} {pedido.linhas.length === 1 ? 'linha' : 'linhas'}
                {total && ` e uma estimativa de ${total}, sem IVA`}. Fica em rascunho até o enviar. Depois de criado, só as condições
                de entrega e de pagamento se alteram; as linhas não.
              </p>
              <ul>
                {pedido.linhas.map((l, i) => (
                  <li key={i}>
                    {l.descricao}: {l.taxaIva ? `IVA a ${emPercentagem(l.taxaIva)}` : 'IVA à taxa do produto'}
                  </li>
                ))}
              </ul>
            </>
          );
        }}
        enviar={async (pedido) => {
          const p = await operacao.fazer(() => mudar<Pedido>('POST', '/compras/pedidos', pedido));
          await navegar({ to: '/compras/pedidos/$id', params: { id: p.id } });
        }}
      >
        <EscolhaDeFornecedor fornecedor={fornecedor} escolher={setFornecedor} />
        <Campo rotulo="Data" name="data" type="date" value={data} onChange={(e) => setData(e.target.value)} ajuda="Não pode ser futura." />
        <CamposDoCabecalho data={data} />
        <Linhas
          estado={linhas}
          campos={(nome, comProduto) => (
            <>
              <Campo rotulo="Preço unitário, sem IVA (MT)" name={nome('precoUnitario')} inputMode="decimal" />
              <Campo rotulo="Desconto da linha (MT)" name={nome('desconto')} inputMode="decimal" ajuda="No valor da linha inteira." />
              {comProduto ? (
                <p>A taxa de IVA é a do produto.</p>
              ) : (
                <EscolhaDaTaxa rotulo="Taxa de IVA" name={nome('taxaIva')} taxas={taxasNoDia(tabela, data)} normal={normal} />
              )}
              <Campo rotulo="Observações da linha" name={nome('observacoes')} maxLength={2000} />
            </>
          )}
        />
      </FormularioDeDocumento>
    </section>
  );
}

const CANCELAVEL: Pedido['estado'][] = ['RASCUNHO', 'ENVIADO', 'CONFIRMADO'];

export function PedidoDeCompra() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const mudar = useMudar('pedido-de-compra');
  const oferece = useOferece('COMPRAS');
  const razao = useIndisponivel('gravar', 'COMPRAS');
  const paraReceber = useIndisponivel('emitir', 'COMPRAS');
  const { aDecorrer, erro, executar } = useAccao();
  const [acto, setActo] = useState<'alterar' | 'cancelar' | 'fechar' | 'receber'>();
  const [feito, setFeito] = useState('');
  const { data: p, error, refetch } = useQuery({
    queryKey: ['pedido-de-compra', id],
    queryFn: () => pedir<Pedido>('GET', `/compras/pedidos/${id}`),
  });
  if (!p) return <Espera erro={error} repetir={refetch} />;
  const caminho = `/compras/pedidos/${p.id}`;
  const rascunho = p.estado === 'RASCUNHO';
  const parcial = p.estado === 'RECEBIDO_PARCIAL';
  const envia = oferece('compras:pedido:enviar');
  const fechar = () => setActo(undefined);
  const abrir = (qual: typeof acto) => {
    setFeito('');
    setActo(qual);
  };
  const terminar = (mensagem: string) => {
    setActo(undefined);
    setFeito(mensagem);
  };
  const passar = (passo: string, mensagem: string) => {
    abrir(undefined);
    void executar(async () => {
      try {
        await mudar<Pedido>('POST', `${caminho}/${passo}`);
      } catch (falha) {
        // Aqui não há campo onde o escolher outra vez: diz-se qual é e o que se pode fazer.
        if (!(falha instanceof Recusa) || falha.codigo !== 'FORNECEDOR_INACTIVO') throw falha;
        throw aviso(
          `O fornecedor ${p.fornecedorNome} está desactivado, e o pedido não se envia. Active-o em «Fornecedores», ou cancele este pedido e faça outro.`,
        );
      }
      setFeito(mensagem);
    });
  };
  const accoes = [
    rascunho && envia && (
      <BotaoDeGravar key="enviar" razao={razao} disabled={aDecorrer} onClick={() => passar('envio', 'Pedido enviado.')}>
        Enviar
      </BotaoDeGravar>
    ),
    p.estado === 'ENVIADO' && envia && (
      <BotaoDeGravar
        key="confirmar"
        razao={razao ?? (p.niveis.some((n) => n.corrente) ? MENSAGENS_ERRO.PEDIDO_EM_APROVACAO : undefined)}
        disabled={aDecorrer}
        onClick={() => passar('confirmacao', 'Pedido confirmado.')}
      >
        Confirmar pedido
      </BotaoDeGravar>
    ),
    p.estado === 'CONFIRMADO' && envia && (
      <BotaoDeGravar key="transito" razao={razao} disabled={aDecorrer} onClick={() => passar('transito', 'Pedido a caminho.')}>
        Pôr em trânsito
      </BotaoDeGravar>
    ),
    (p.estado === 'EM_TRANSITO' || parcial) && oferece('compras:recebimento:registar') && (
      <BotaoDeGravar key="receber" razao={paraReceber} onClick={() => abrir('receber')}>
        Receber mercadoria
      </BotaoDeGravar>
    ),
    rascunho && oferece('compras:pedido:editar') && (
      <BotaoDeGravar key="alterar" className="secundario" razao={razao} onClick={() => abrir('alterar')}>
        Alterar
      </BotaoDeGravar>
    ),
    parcial && oferece('compras:pedido:cancelar') && (
      <BotaoDeGravar key="fechar" className="secundario" razao={razao} onClick={() => abrir('fechar')}>
        Fechar em falta
      </BotaoDeGravar>
    ),
    CANCELAVEL.includes(p.estado) && oferece('compras:pedido:cancelar') && (
      <BotaoDeGravar key="cancelar" className="secundario" razao={razao} onClick={() => abrir('cancelar')}>
        Cancelar pedido
      </BotaoDeGravar>
    ),
  ].filter(Boolean);
  return (
    <>
      <Titulo key={p.id}>Pedido de compra {p.numero}</Titulo>
      {feito && <p role="status">{feito}</p>}
      <Erro erro={erro} />
      <Dados
        linhas={[
          ['Estado', ESTADOS_DE_PEDIDO[p.estado]],
          ['Motivo', p.motivoFim],
          ['Fornecedor', p.fornecedorNome],
          [
            'Requisição',
            p.requisicao && (
              <Link to="/compras/requisicoes/$id" params={{ id: p.requisicao.id }}>
                {p.requisicao.numero}
              </Link>
            ),
          ],
          [
            'Cotação',
            p.cotacao && (
              <Link to="/compras/cotacoes/$id" params={{ id: p.cotacao.id }}>
                {p.cotacao.numero}
              </Link>
            ),
          ],
          ['Data', dia(p.data)],
          ['Condições de pagamento', p.condicoesPagamento],
          ['Prazo de entrega', `${p.prazoEntregaDias} dias`],
          ['Entrega prevista', diaCivil(p.entregaPrevista)],
          ['Endereço de entrega', p.enderecoEntrega],
          ['Observações', p.observacoes],
        ]}
      />
      <div className="tabela">
        <table aria-label="Linhas">
          <Cabecalhos
            nomes={['Descrição', 'Quantidade', 'Unidade', 'Preço (MT)', 'Desconto', 'IVA', 'Total (MT)', 'Observações', 'Recebida', 'Em falta']}
          />
          <tbody>
            {p.linhas.map((l) => (
              <tr key={l.ordem}>
                <th scope="row">{l.descricao}</th>
                <td className="numero">{emQuantidade(l.quantidade)}</td>
                <td>{l.unidadeMedida}</td>
                <td className="numero">{emDinheiro(l.precoUnitario)}</td>
                <td className="numero">{emDinheiro(l.desconto)}</td>
                <td className="numero">{emPercentagem(l.taxaIva)}</td>
                <td className="numero">{emDinheiro(l.total)}</td>
                <td>{l.observacoes}</td>
                <td className="numero">{emQuantidade(l.recebida)}</td>
                <td className="numero">{emQuantidade(l.emFalta)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <Dados
        linhas={[
          ['Subtotal', `${emDinheiro(p.subtotal)} MT`],
          ['Desconto', `${emDinheiro(p.desconto)} MT`],
          ['IVA', `${emDinheiro(p.iva)} MT`],
          ['Total', `${emDinheiro(p.total)} MT`],
        ]}
      />
      {accoes.length > 0 && (
        <>
          {(razao ?? paraReceber) && <p className="aviso">{razao ?? paraReceber}</p>}
          <div className="accoes">{accoes}</div>
        </>
      )}
      {/* Abertos, ficam até se fecharem: se outro Posto mudou o documento primeiro, é aqui que se lê a recusa. */}
      {acto === 'alterar' && (
        <section aria-label="Alterar o pedido">
          <h2>Alterar o pedido</h2>
          <Formulario
            botao="Gravar alterações"
            indisponivel={razao}
            desistir={{ botao: 'Fechar', aoDesistir: fechar }}
            enviar={async (dados) => {
              await mudar<Pedido>('PUT', caminho, lerCabecalho(dados));
              terminar('Pedido alterado.');
            }}
          >
            <CamposDoCabecalho p={p} />
          </Formulario>
        </section>
      )}
      {acto === 'receber' && <Receber pedido={p} fechar={fechar} feito={terminar} />}
      {acto === 'cancelar' && (
        <ComMotivo
          key="cancelar"
          rotulo="Motivo do cancelamento"
          botao="Confirmar cancelamento"
          razao={razao}
          nota={p.requisicao && <p>A requisição {p.requisicao.numero} continua convertida: não dá outro pedido.</p>}
          fechar={fechar}
          enviar={async (motivo) => {
            await mudar<Pedido>('POST', `${caminho}/cancelamento`, { motivo });
            terminar('Pedido cancelado.');
          }}
        />
      )}
      {acto === 'fechar' && (
        <ComMotivo
          key="fechar"
          rotulo="Motivo do fecho"
          botao="Confirmar fecho"
          razao={razao}
          nota={<p>O que falta já não vem: depois de fechado, não se recebe mais nada deste pedido.</p>}
          fechar={fechar}
          enviar={async (motivo) => {
            await mudar<Pedido>('POST', `${caminho}/fecho-em-falta`, { motivo });
            terminar('Pedido fechado em falta.');
          }}
        />
      )}
      <Aprovacao
        niveis={p.niveis}
        decidir={async (decisao) => {
          await mudar<Pedido>('POST', `${caminho}/decisao`, decisao);
          setFeito('Decisão registada.');
        }}
      />
      <Recepcoes pedido={p} />
    </>
  );
}
