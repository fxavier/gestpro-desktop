import { screen, waitFor, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { diaMais } from './maputo';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrirArea, clicar, comSessao, corpos, escolher, perdida, preencher, procurar } from './testes/apoio';
import { CIMENTO, comPermissoes, MOCAL, NIVEIS, TAXAS } from './testes/dados';
import { LICENCA_VALIDA, modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = [
  'compras:ver',
  'compras:pedido:criar',
  'compras:pedido:editar',
  'compras:pedido:enviar',
  'compras:pedido:cancelar',
  'compras:aprovacao:decidir',
  'compras:recebimento:registar',
  'fornecedores:ver',
  'produtos:ver',
  'inventario:ver',
];

type Pedido = Esquemas['PedidoDeCompra'];

const RECEPCAO: Esquemas['RecepcaoDeCompra'] = {
  id: 'e1',
  data: '2026-12-15T08:00:00.000Z',
  armazem: 'a1',
  guia: 'GR 5',
  responsavel: 'u1',
  responsavelNome: 'Ana Admin',
  registadaEm: '2026-12-15T08:05:00.000Z',
  comDivergencia: true,
  linhas: [{ ordem: 1, pedidoLinha: 1, recebida: '4.0000', aceite: '3.0000', rejeitada: '1.0000', motivoRejeicao: 'Saco roto' }],
  conta: { id: 'c1', numero: 'CP/2026/000009', valor: '1689.54', emFalta: '1689.54', venceEm: '2026-12-30T08:00:00.000Z' },
};

const pedido = (outros: Partial<Pedido> = {}): Pedido => ({
  id: 'p1',
  numero: 'PC/2026/000001',
  data: '2026-12-09T22:00:00.000Z',
  fornecedor: MOCAL.id,
  fornecedorNome: MOCAL.nome,
  subtotal: '5105.00',
  desconto: '5.00',
  iva: '816.00',
  total: '5916.00',
  condicoesPagamento: '30 dias',
  prazoEntregaDias: 7,
  entregaPrevista: '2026-12-17',
  enderecoEntrega: 'Rua da Sé, 12',
  estado: 'RASCUNHO',
  criadoEm: '2026-12-10T08:00:00.000Z',
  linhas: [
    { ordem: 1, produto: CIMENTO.id, descricao: CIMENTO.nome, unidadeMedida: 'saco', quantidade: '10.0000', precoUnitario: '485.50', desconto: '5.00', taxaIva: '0.16', total: '5626.00', recebida: '0.0000', emFalta: '10.0000', controlaStock: true },
    { ordem: 2, descricao: 'Lona', unidadeMedida: 'm2', quantidade: '2.5000', precoUnitario: '100.00', desconto: '0.00', taxaIva: '0.16', total: '290.00', recebida: '0.0000', emFalta: '2.5000', controlaStock: false },
  ],
  niveis: [],
  recepcoes: [],
  ...outros,
});
const PARCIAL = pedido({
  estado: 'RECEBIDO_PARCIAL',
  recepcoes: [RECEPCAO],
  linhas: pedido().linhas.map((l) => (l.ordem === 1 ? { ...l, recebida: '3.0000', emFalta: '7.0000' } : { ...l, recebida: '2.5000', emFalta: '0.0000' })),
});

function servidor({ permissoes = TUDO, p = pedido(), compras = 'ACTIVO' as 'ACTIVO' | 'LEITURA' } = {}) {
  const s = new Simulador();
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ COMPRAS: compras, INVENTARIO: 'ACTIVO' }));
  s.rotas['GET /compras/pedidos'] = () =>
    resposta(200, { itens: [p], total: 1, indicadores: { total: 6, emAndamento: 4, recebidos: 1, valor: '123456.70' } });
  s.rotas['GET /compras/pedidos/{id}'] = () => resposta(200, p);
  s.rotas['POST /compras/pedidos'] = () => resposta(201, p);
  s.rotas['GET /fornecedores'] = () => resposta(200, { itens: [MOCAL], total: 1 });
  s.rotas['GET /produtos'] = () => resposta(200, { itens: [CIMENTO], total: 1 });
  s.rotas['GET /taxas'] = () => resposta(200, TAXAS);
  s.rotas['GET /armazens'] = () => resposta(200, { itens: [{ id: 'a1', codigo: 'S', nome: 'Sede', activo: true }, { id: 'a2', codigo: 'P', nome: 'Porto', activo: true }] });
  comSessao(s, comPermissoes(permissoes));
  return s;
}

const passaA = (s: Simulador, p: Pedido) => void (s.rotas['GET /compras/pedidos/{id}'] = () => resposta(200, p));
/** O servidor faz o que se pede: responde com o pedido assim, e é assim que ele fica. */
const fica = (s: Simulador, p: Pedido, estado = 200) => () => (passaA(s, p), resposta<Pedido>(estado, p));

async function abrirPedido(s: Simulador) {
  const u = await abrirArea(s, 'Pedidos de compra');
  await u.click(await screen.findByRole('link', { name: 'PC/2026/000001' }));
  await screen.findByRole('heading', { level: 1, name: 'Pedido de compra PC/2026/000001' });
  return u;
}

it('lista os pedidos com os indicadores, e filtra por estado e fornecedor', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Pedidos de compra');
  const linha = (await screen.findByRole('link', { name: 'PC/2026/000001' })).closest('tr') as HTMLElement;
  expect(linha).toHaveTextContent(/10\/12\/2026.*Moçal, Lda\..*17\/12\/2026.*5916,00.*Rascunho/);
  expect(screen.getByRole('region', { name: 'Todos os pedidos' })).toHaveTextContent(/Em andamento.*4.*123\s?456,70 MT/);
  await escolher(u, 'Estado', 'Em trânsito');
  await procurar(u, 'Pesquisar fornecedor', MOCAL.nome);
  await waitFor(() => expect(s.pedidos.at(-1)?.caminho).toBe(`/compras/pedidos?estado=EM_TRANSITO&fornecedor=${MOCAL.id}`));
});

it('cria um pedido: a taxa só se diz sem produto, e os serviços vão para as contas a pagar; repetir manda o mesmo', async () => {
  const s = servidor();
  s.rotas['POST /compras/pedidos'] = perdida;
  const u = await abrirArea(s, 'Pedidos de compra');
  await clicar(u, 'Novo pedido');
  expect(screen.getByText(/Um serviço não se encomenda aqui/)).toBeVisible();
  await procurar(u, 'Fornecedor', MOCAL.nome);
  await preencher(u, { Data: '2026-12-10', 'Condições de pagamento': '30 dias', 'Prazo de entrega (dias)': '7', 'Endereço de entrega': 'Rua da Sé, 12' });
  expect(screen.getByLabelText('Entrega prevista')).toHaveValue('2026-12-17');
  await clicar(u, 'Juntar linha');
  const [um, dois] = screen.getAllByRole('group', { name: /^Linha/ }) as [HTMLElement, HTMLElement];
  await u.type(within(um).getByLabelText('Pesquisar produto'), 'CIM');
  await clicar(u, `Escolher ${CIMENTO.nome}`);
  expect(within(um).queryByLabelText('Taxa de IVA')).not.toBeInTheDocument();
  await u.type(within(um).getByLabelText('Quantidade'), '10');
  await u.type(within(um).getByLabelText('Preço unitário, sem IVA (MT)'), '485,50');
  await u.type(within(um).getByLabelText('Desconto da linha (MT)'), '5');
  await u.type(within(dois).getByLabelText('Descrição'), 'Lona');
  await u.type(within(dois).getByLabelText('Unidade'), 'm2');
  await u.type(within(dois).getByLabelText('Quantidade'), '2,5');
  await u.type(within(dois).getByLabelText('Preço unitário, sem IVA (MT)'), '100');
  expect(within(dois).getByLabelText('Taxa de IVA')).toHaveValue('0.16');
  await u.selectOptions(within(dois).getByLabelText('Taxa de IVA'), '5%');
  await clicar(u, 'Rever o pedido');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent(/Moçal, Lda\..*estimativa de 5100,00 MT, sem IVA/);
  await clicar(u, 'Confirmar e criar');
  await screen.findByText(/Não se sabe se/);
  s.rotas['POST /compras/pedidos'] = () => resposta(201, pedido());
  await clicar(u, 'Confirmar e criar');
  await screen.findByRole('heading', { level: 1, name: 'Pedido de compra PC/2026/000001' });
  const [primeiro, repetido] = corpos(s, '/compras/pedidos');
  expect(repetido).toEqual(primeiro);
  expect(primeiro).toEqual({
    id: expect.any(String),
    fornecedor: MOCAL.id,
    data: '2026-12-09T22:00:00.000Z',
    condicoesPagamento: '30 dias',
    prazoEntregaDias: 7,
    entregaPrevista: '2026-12-17',
    enderecoEntrega: 'Rua da Sé, 12',
    linhas: [
      { produto: CIMENTO.id, descricao: CIMENTO.nome, unidadeMedida: 'saco', quantidade: '10', precoUnitario: '485.50', desconto: '5' },
      { descricao: 'Lona', unidadeMedida: 'm2', quantidade: '2.5', precoUnitario: '100', taxaIva: '0.05' },
    ],
  });
});

it('um fornecedor desactivado entretanto fica assinalado', async () => {
  const s = servidor();
  s.rotas['POST /compras/pedidos'] = () => recusa('FORNECEDOR_INACTIVO', 409);
  const u = await abrirArea(s, 'Pedidos de compra');
  await clicar(u, 'Novo pedido');
  await procurar(u, 'Fornecedor', MOCAL.nome);
  await preencher(u, { 'Condições de pagamento': '30 dias', 'Prazo de entrega (dias)': '7', 'Endereço de entrega': 'x', Descrição: 'Lona', Unidade: 'm2', Quantidade: '1', 'Preço unitário, sem IVA (MT)': '1' });
  await clicar(u, 'Rever o pedido');
  await clicar(u, 'Confirmar e criar');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.FORNECEDOR_INACTIVO);
});

it('altera o cabeçalho de um rascunho', async () => {
  const s = servidor();
  s.rotas['PUT /compras/pedidos/{id}'] = fica(s, pedido({ enderecoEntrega: 'Porto' }));
  const u = await abrirPedido(s);
  await clicar(u, 'Alterar');
  await preencher(u, { 'Endereço de entrega': 'Porto' });
  await clicar(u, 'Gravar alterações');
  expect(await screen.findByText('Pedido alterado.')).toBeVisible();
  expect(corpos(s, '/compras/pedidos/p1')).toEqual([
    { condicoesPagamento: '30 dias', prazoEntregaDias: 7, entregaPrevista: '2026-12-17', enderecoEntrega: 'Porto' },
  ]);
});

it('sem circuito: envia, confirma e põe em trânsito', async () => {
  const s = servidor();
  s.rotas['POST /compras/pedidos/{id}/envio'] = fica(s, pedido({ estado: 'ENVIADO' }));
  s.rotas['POST /compras/pedidos/{id}/confirmacao'] = fica(s, pedido({ estado: 'CONFIRMADO' }));
  s.rotas['POST /compras/pedidos/{id}/transito'] = fica(s, pedido({ estado: 'EM_TRANSITO' }));
  const u = await abrirPedido(s);
  await clicar(u, 'Enviar');
  await clicar(u, 'Confirmar pedido');
  await clicar(u, 'Pôr em trânsito');
  expect(await screen.findByText('Em trânsito')).toBeVisible();
  expect(screen.getByRole('button', { name: 'Receber mercadoria' })).toBeEnabled();
  // O que já vem a caminho não se cancela.
  expect(screen.queryByRole('button', { name: 'Cancelar pedido' })).not.toBeInTheDocument();
});

it('com o fornecedor desactivado o envio é recusado, e diz qual é e o que fazer', async () => {
  const s = servidor();
  s.rotas['POST /compras/pedidos/{id}/envio'] = () => recusa('FORNECEDOR_INACTIVO', 409);
  const u = await abrirPedido(s);
  await clicar(u, 'Enviar');
  expect(await screen.findByRole('alert')).toHaveTextContent(/O fornecedor Moçal, Lda\. está desactivado.*Active-o em «Fornecedores», ou cancele este pedido/);
  expect(screen.getByRole('button', { name: 'Enviar' })).toBeEnabled();
});

it('com aprovações por decidir não se confirma à mão; quem é aprovador decide', async () => {
  const s = servidor({ p: pedido({ estado: 'ENVIADO', niveis: NIVEIS }) });
  s.rotas['POST /compras/pedidos/{id}/decisao'] = fica(s, pedido({ estado: 'CONFIRMADO' }));
  const u = await abrirPedido(s);
  expect(screen.getByRole('button', { name: 'Confirmar pedido' })).toBeDisabled();
  expect(screen.getByRole('button', { name: 'Confirmar pedido' })).toHaveAccessibleDescription(MENSAGENS_ERRO.PEDIDO_EM_APROVACAO);
  await escolher(u, 'Decisão', 'Aprovar');
  await clicar(u, 'Registar decisão');
  expect(await screen.findByText('Confirmado')).toBeVisible();
  expect(corpos(s, '/compras/pedidos/p1/decisao')).toEqual([{ nivel: 2, aprovada: true }]);
});

const linhaDe = (nome: string) => within(screen.getByRole('group', { name: nome }));
async function escrever(u: UserEvent, grupo: ReturnType<typeof within>, campos: Record<string, string>) {
  for (const [rotulo, valor] of Object.entries(campos)) {
    await u.clear(grupo.getByLabelText(rotulo));
    await u.type(grupo.getByLabelText(rotulo), valor);
  }
}

it('recebe parte, com rejeitados; repetir manda a mesma recepção', async () => {
  const s = servidor({ p: pedido({ estado: 'EM_TRANSITO' }) });
  s.rotas['POST /compras/pedidos/{id}/recepcoes'] = perdida;
  const u = await abrirPedido(s);
  await clicar(u, 'Receber mercadoria');
  expect(screen.queryByLabelText('Armazém')).not.toBeInTheDocument();
  await preencher(u, { 'Guia de remessa': 'GR 5' });
  const cimento = linhaDe(`1. ${CIMENTO.nome}`);
  await escrever(u, cimento, { Recebida: '4', Aceite: '3', Rejeitada: '0' });
  await escolher(u, 'Armazém', 'Porto');
  await clicar(u, 'Rever a recepção');
  expect(await screen.findByRole('alert')).toHaveTextContent('Linha 1, Recebida: O aceite mais o rejeitado tem de dar o recebido.');
  await escrever(u, cimento, { Rejeitada: '1', 'Motivo da rejeição': 'Saco roto' });
  await clicar(u, 'Rever a recepção');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent(/Cimento 50 kg: recebidos 4, aceites 3, rejeitados 1.*não se corrige/);
  await clicar(u, 'Confirmar e receber');
  await screen.findByText(/Não se sabe se/);
  s.rotas['POST /compras/pedidos/{id}/recepcoes'] = (p) => {
    const depois = { ...PARCIAL, recepcoes: [{ ...RECEPCAO, id: (p.corpo as { id: string }).id }] };
    passaA(s, depois);
    return resposta(201, depois);
  };
  await clicar(u, 'Confirmar e receber');
  expect(await screen.findByText('Recepção registada. Nasceu a conta a pagar CP/2026/000009.')).toBeVisible();
  const [primeira, repetida] = corpos(s, '/compras/pedidos/p1/recepcoes');
  expect(repetida).toEqual(primeira);
  expect(primeira).toEqual({
    id: expect.any(String),
    data: expect.stringMatching(/^\d{4}-.*Z$/),
    armazem: 'a2',
    guia: 'GR 5',
    linhas: [{ pedidoLinha: 1, recebida: '4', aceite: '3', rejeitada: '1', motivoRejeicao: 'Saco roto' }],
  });
});

it('«chegou tudo» preenche só o que falta', async () => {
  const s = servidor({ p: PARCIAL });
  s.rotas['POST /compras/pedidos/{id}/recepcoes'] = () => recusa('QUANTIDADE_EXCEDIDA', 409);
  const u = await abrirPedido(s);
  await clicar(u, 'Receber mercadoria');
  // A linha que já está completa não se volta a receber.
  expect(screen.queryByRole('group', { name: '2. Lona' })).not.toBeInTheDocument();
  await clicar(u, 'Rever a recepção');
  expect(await screen.findByRole('alert')).toHaveTextContent('Indique o que chegou em pelo menos uma linha.');
  await clicar(u, 'Chegou tudo o que falta');
  await screen.findByRole('option', { name: 'Sede' });
  expect(linhaDe(`1. ${CIMENTO.nome}`).getByLabelText('Aceite')).toHaveValue('7');
  await clicar(u, 'Rever a recepção');
  await clicar(u, 'Confirmar e receber');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.QUANTIDADE_EXCEDIDA));
  expect(corpos(s, '/compras/pedidos/p1/recepcoes')[0]).toMatchObject({ armazem: 'a1', linhas: [{ pedidoLinha: 1, recebida: '7', aceite: '7', rejeitada: '0' }] });
});

it('o armazém só se pede com stock aceite, e é o servidor que diz se falta', async () => {
  const s = servidor({ p: pedido({ estado: 'EM_TRANSITO' }), permissoes: TUDO.filter((p) => p !== 'inventario:ver') });
  s.rotas['POST /compras/pedidos/{id}/recepcoes'] = () => recusa('PEDIDO_INVALIDO', 400);
  const u = await abrirPedido(s);
  await clicar(u, 'Receber mercadoria');
  // Nem o que não controla stock, nem o que se rejeitou por inteiro.
  await escrever(u, linhaDe('2. Lona'), { Recebida: '1', Aceite: '1' });
  await escrever(u, linhaDe(`1. ${CIMENTO.nome}`), { Recebida: '4', Aceite: '0', Rejeitada: '4' });
  expect(screen.queryByText(/consultar armazéns/)).not.toBeInTheDocument();
  await escrever(u, linhaDe(`1. ${CIMENTO.nome}`), { Aceite: '4', Rejeitada: '0' });
  expect(screen.getByText('Não tem permissão para consultar armazéns.')).toBeVisible();
  expect(screen.queryByLabelText('Armazém')).not.toBeInTheDocument();
  await clicar(u, 'Rever a recepção');
  await clicar(u, 'Confirmar e receber');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PEDIDO_INVALIDO);
  expect(corpos(s, '/compras/pedidos/p1/recepcoes')[0]).not.toHaveProperty('armazem');
});

it('sem permissão para consultar produtos, o novo pedido di-lo', async () => {
  const s = servidor({ permissoes: TUDO.filter((p) => p !== 'produtos:ver') });
  const u = await abrirArea(s, 'Pedidos de compra');
  await clicar(u, 'Novo pedido');
  expect(screen.getByText(/Não tem permissão para consultar produtos/)).toBeVisible();
  expect(screen.queryByLabelText('Pesquisar produto')).not.toBeInTheDocument();
});

it('mostra cada recepção com a divergência e a dívida, e fecha em falta', async () => {
  const s = servidor({ p: PARCIAL });
  s.rotas['POST /compras/pedidos/{id}/fecho-em-falta'] = fica(s, { ...PARCIAL, estado: 'FECHADO_EM_FALTA', motivoFim: 'Esgotado' });
  const u = await abrirPedido(s);
  const recepcao = screen.getByRole('region', { name: /^Recepção de 15\/12\/26/ });
  expect(recepcao).toHaveTextContent(/Ana Admin.*GR 5/);
  await waitFor(() => expect(recepcao).toHaveTextContent('Sede'));
  expect(recepcao).toHaveTextContent('Com divergência');
  expect(within(recepcao).getByRole('rowheader', { name: CIMENTO.nome }).closest('tr')).toHaveTextContent(/431Saco roto/);
  expect(within(recepcao).getByRole('link', { name: 'CP/2026/000009' })).toBeVisible();
  const linhas = within(screen.getByRole('table', { name: 'Linhas' }));
  expect(linhas.getByRole('rowheader', { name: CIMENTO.nome }).closest('tr')).toHaveTextContent(/37$/);
  await clicar(u, 'Fechar em falta');
  await clicar(u, 'Confirmar fecho');
  expect(await screen.findByRole('alert')).toHaveTextContent('Motivo: Indique o motivo.');
  await preencher(u, { 'Motivo do fecho': 'Esgotado' });
  await clicar(u, 'Confirmar fecho');
  expect(await screen.findByText('Pedido fechado em falta.')).toBeVisible();
  expect(corpos(s, '/compras/pedidos/p1/fecho-em-falta')).toEqual([{ motivo: 'Esgotado' }]);
});

it('ao cancelar avisa que a requisição não volta atrás', async () => {
  const s = servidor({ p: pedido({ estado: 'CONFIRMADO', requisicao: { id: 'r1', numero: 'REQ/2026/000001' } }) });
  s.rotas['POST /compras/pedidos/{id}/cancelamento'] = fica(s, pedido({ estado: 'CANCELADO', motivoFim: 'Desistência' }));
  const u = await abrirPedido(s);
  await clicar(u, 'Cancelar pedido');
  expect(screen.getByText(/A requisição REQ\/2026\/000001 continua convertida/)).toBeVisible();
  await preencher(u, { 'Motivo do cancelamento': 'Desistência' });
  await clicar(u, 'Confirmar cancelamento');
  expect(await screen.findByText('Pedido cancelado.')).toBeVisible();
  expect(corpos(s, '/compras/pedidos/p1/cancelamento')).toEqual([{ motivo: 'Desistência' }]);
});

it('quem só vê não cria, não envia nem recebe', async () => {
  const s = servidor({ permissoes: ['compras:ver'], p: pedido({ estado: 'EM_TRANSITO' }) });
  const u = await abrirArea(s, 'Pedidos de compra');
  await screen.findByRole('link', { name: 'PC/2026/000001' });
  expect(screen.queryByRole('button', { name: 'Novo pedido' })).not.toBeInTheDocument();
  await u.click(screen.getByRole('link', { name: 'PC/2026/000001' }));
  await screen.findByRole('table', { name: 'Linhas' });
  expect(screen.queryByRole('button', { name: /Enviar|Receber|Cancelar|Fechar/ })).not.toBeInTheDocument();
});

it('com o módulo em Leitura consulta-se, e não se cria nem se recebe', async () => {
  const s = servidor({ permissoes: ['compras:ver'], compras: 'LEITURA', p: pedido({ estado: 'EM_TRANSITO' }) });
  const u = await abrirArea(s, 'Pedidos de compra');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Novo pedido' })).toBeDisabled());
  await u.click(await screen.findByRole('link', { name: 'PC/2026/000001' }));
  expect(await screen.findByRole('button', { name: 'Receber mercadoria' })).toBeDisabled();
});

// A conversão faz-se na página da cotação.
const COTACAO: Esquemas['Cotacao'] = {
  id: 'q1',
  numero: 'RFQ/2026/000001',
  data: '2026-12-10T08:00:00.000Z',
  requisicao: { id: 'r1', numero: 'REQ/2026/000001' },
  validaAte: '2026-12-31',
  estado: 'ADJUDICADA',
  vencida: false,
  vencedor: MOCAL.id,
  criadaEm: '2026-12-10T08:00:00.000Z',
  linhas: [{ ordem: 1, descricao: 'Lona', unidadeMedida: 'm2', quantidade: '2.5000' }],
  convidados: [{ fornecedor: MOCAL.id, nome: MOCAL.nome, respondidaEm: '2026-12-12T08:00:00.000Z', total: '250.00', prazoEntregaDias: 7, linhas: [{ ordem: 1, precoUnitario: '100.00', subtotal: '250.00', prazoEntregaDias: 7 }] }],
};

async function abrirAdjudicada(s: Simulador, c = COTACAO) {
  s.rotas['GET /compras/cotacoes'] = () =>
    resposta(200, { itens: [{ ...c, convidados: 1, respostas: 1 }], total: 1, indicadores: { total: 1, emAberto: 0, comResposta: 0, adjudicadas: 1 } });
  s.rotas['GET /compras/cotacoes/{id}'] = () => resposta(200, c);
  const u = await abrirArea(s, 'Cotações');
  await u.click(await screen.findByRole('link', { name: c.numero }));
  await screen.findByRole('heading', { level: 1, name: `Cotação ${c.numero}` });
  return u;
}

it('converte a cotação adjudicada em pedido; repetir manda a mesma conversão', async () => {
  const s = servidor();
  s.rotas['POST /compras/pedidos/conversao'] = perdida;
  const u = await abrirAdjudicada(s);
  await clicar(u, 'Converter em pedido');
  await screen.findByText(/Não se sabe se/);
  s.rotas['POST /compras/pedidos/conversao'] = () => resposta(201, pedido());
  await clicar(u, 'Converter em pedido');
  await screen.findByRole('heading', { level: 1, name: 'Pedido de compra PC/2026/000001' });
  const [primeira, repetida] = corpos(s, '/compras/pedidos/conversao');
  expect(repetida).toEqual(primeira);
  expect(primeira).toEqual({ id: expect.any(String), requisicao: 'r1', cotacao: 'q1' });
});

it('uma cotação sem requisição converte-se com uma aprovada, e a recusa diz qual dos documentos o impede', async () => {
  const s = servidor();
  s.rotas['GET /compras/requisicoes'] = () =>
    resposta(200, {
      itens: [{ id: 'r2', numero: 'REQ/2026/000002', data: '2026-12-09T22:00:00.000Z', solicitante: 'Ana', departamento: 'Obras', prioridade: 'ALTA', estado: 'APROVADA', total: '1.00' }],
      total: 1,
      indicadores: { total: 1, pendentes: 0, aprovadas: 1, valor: '1.00' },
    });
  s.rotas['POST /compras/pedidos/conversao'] = () => {
    const r = recusa('DOCUMENTO_NOUTRO_ESTADO', 409);
    return { ...r, corpo: { ...(r.corpo as Esquemas['Erro']), detalhes: { documento: 'REQUISICAO_COMPRA', numero: 'REQ/2026/000002', estado: 'CANCELADA' } } };
  };
  const u = await abrirAdjudicada(s, { ...COTACAO, requisicao: undefined });
  await clicar(u, 'Converter em pedido');
  expect(await screen.findByRole('alert')).toHaveTextContent('Requisição: Escolha a requisição aprovada.');
  await procurar(u, 'Pesquisar requisição aprovada', 'REQ/2026/000002');
  expect(s.pedidos.at(-1)?.caminho).toBe('/compras/requisicoes?estado=APROVADA&pesquisa=REQ');
  await clicar(u, 'Converter em pedido');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Requisição REQ/2026/000002: Cancelada.'));
  expect(corpos(s, '/compras/pedidos/conversao')[0]).toMatchObject({ requisicao: 'r2', cotacao: 'q1' });
});

it('uma cotação que já deu um pedido não se converte outra vez', async () => {
  await abrirAdjudicada(servidor(), { ...COTACAO, pedido: { id: 'p1', numero: 'PC/2026/000001' } });
  expect(screen.getByRole('link', { name: 'PC/2026/000001' })).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Converter em pedido' })).not.toBeInTheDocument();
});

const amanha = () => diaMais(new Date().toISOString(), 1);

/** Um pedido novo com o cabeçalho feito e a primeira linha por palavras. */
async function novoPedido(s: Simulador) {
  const u = await abrirArea(s, 'Pedidos de compra');
  await clicar(u, 'Novo pedido');
  await procurar(u, 'Fornecedor', MOCAL.nome);
  await preencher(u, { 'Condições de pagamento': '30 dias', 'Prazo de entrega (dias)': '7', 'Endereço de entrega': 'x', Descrição: 'Lona', Unidade: 'm2', Quantidade: '1', 'Preço unitário, sem IVA (MT)': '100' });
  return u;
}

it('retirar uma linha não muda a taxa que se escolheu na seguinte, e a revisão mostra-a', async () => {
  const s = servidor();
  const u = await novoPedido(s);
  await clicar(u, 'Juntar linha');
  const dois = within(screen.getByRole('group', { name: 'Linha 2' }));
  await escrever(u, dois, { Descrição: 'Livro', Unidade: 'un', Quantidade: '1', 'Preço unitário, sem IVA (MT)': '100' });
  await u.selectOptions(dois.getByLabelText('Taxa de IVA'), '5%');
  await clicar(u, 'Retirar linha 1');
  await clicar(u, 'Rever o pedido');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent('Livro: IVA a 5%');
  await clicar(u, 'Confirmar e criar');
  await waitFor(() => expect(corpos(s, '/compras/pedidos')[0]).toMatchObject({ linhas: [{ descricao: 'Livro', taxaIva: '0.05' }] }));
});

it('a taxa de quem não a escolheu acompanha a data', async () => {
  const s = servidor();
  const u = await novoPedido(s);
  expect(await screen.findByLabelText('Taxa de IVA')).toHaveValue('0.16');
  // Esta nasce já com as taxas: também acompanha.
  await clicar(u, 'Juntar linha');
  await preencher(u, { Data: '2022-12-31' });
  for (const taxa of screen.getAllByLabelText('Taxa de IVA')) expect(taxa).toHaveValue('0.17');
  expect(screen.getAllByLabelText('Taxa de IVA')).toHaveLength(2);
});

it('a estimativa do pedido arredonda a soma, como o servidor, e não cada linha', async () => {
  const s = servidor();
  const u = await novoPedido(s);
  await preencher(u, { Quantidade: '0,5', 'Preço unitário, sem IVA (MT)': '0,01' });
  await clicar(u, 'Juntar linha');
  await escrever(u, within(screen.getByRole('group', { name: 'Linha 2' })), { Descrição: 'Fio', Unidade: 'm', Quantidade: '0,5', 'Preço unitário, sem IVA (MT)': '0,01' });
  await clicar(u, 'Rever o pedido');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent('estimativa de 0,01 MT, sem IVA');
});

const FUTURA = /Pelo relógio deste computador, esta data é futura/;


it('um pedido com data futura pelo relógio do Posto segue com um aviso, e a recusa é a do servidor', async () => {
  const s = servidor();
  s.rotas['POST /compras/pedidos'] = () => recusa('PEDIDO_INVALIDO', 400);
  const u = await novoPedido(s);
  const data = screen.getByLabelText('Data');
  expect(data).not.toHaveAccessibleDescription(FUTURA);
  await preencher(u, { Data: amanha() });
  await clicar(u, 'Rever o pedido');
  await clicar(u, 'Confirmar e criar');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PEDIDO_INVALIDO);
  expect(corpos(s, '/compras/pedidos')).toHaveLength(1);
  expect(data).toHaveAccessibleDescription(FUTURA);
  expect(data).toBeValid();
});

it('o fornecedor desactivado fica assinalado junto dele', async () => {
  const s = servidor();
  s.rotas['POST /compras/pedidos'] = () => recusa('FORNECEDOR_INACTIVO', 409);
  const u = await novoPedido(s);
  await clicar(u, 'Rever o pedido');
  await clicar(u, 'Confirmar e criar');
  await screen.findByRole('alert');
  await clicar(u, 'Voltar');
  const mudar = screen.getByRole('button', { name: 'Mudar de fornecedor' });
  expect(mudar).toHaveAccessibleDescription(MENSAGENS_ERRO.FORNECEDOR_INACTIVO);
  await u.click(mudar);
  expect(screen.getByLabelText('Fornecedor')).toHaveFocus();
});

it('sem fornecedor escolhido, é a pesquisa dele que fica assinalada', async () => {
  const u = await abrirArea(servidor(), 'Pedidos de compra');
  await clicar(u, 'Novo pedido');
  await clicar(u, 'Rever o pedido');
  expect(await screen.findByRole('alert')).toHaveTextContent('Fornecedor: Escolha um fornecedor.');
  expect(screen.getByLabelText('Fornecedor')).toHaveAccessibleDescription('Escolha um fornecedor.');
});

async function aReceber(s: Simulador, recusada = recusa('PEDIDO_INVALIDO', 400)) {
  s.rotas['POST /compras/pedidos/{id}/recepcoes'] = () => recusada;
  const u = await abrirPedido(s);
  await clicar(u, 'Receber mercadoria');
  return u;
}

it.each([
  ['a zero', { Recebida: '0', Aceite: '0' }],
  ['meio apagada', { Recebida: '', Aceite: '' }],
])('depois de «chegou tudo», uma linha %s conta como não recebida', async (_, valores) => {
  const s = servidor({ p: pedido({ estado: 'EM_TRANSITO' }) });
  const u = await aReceber(s);
  await clicar(u, 'Chegou tudo o que falta');
  await screen.findByRole('option', { name: 'Sede' });
  for (const [rotulo, valor] of Object.entries(valores)) {
    const campo = linhaDe('2. Lona').getByLabelText(rotulo);
    await u.clear(campo);
    if (valor) await u.type(campo, valor);
  }
  await clicar(u, 'Rever a recepção');
  expect(await screen.findByRole('alertdialog')).not.toHaveTextContent('Lona');
  await clicar(u, 'Confirmar e receber');
  await waitFor(() => expect(corpos(s, '/compras/pedidos/p1/recepcoes')[0]?.linhas).toMatchObject([{ pedidoLinha: 1 }]));
});

it.each(['-,5', '-1', ',5', '1,23456'])('a quantidade «%s» é recusada no campo, e o ecrã fica', async (valor) => {
  const s = servidor({ p: pedido({ estado: 'EM_TRANSITO' }) });
  const u = await aReceber(s);
  await escrever(u, linhaDe('2. Lona'), { Recebida: '1', Aceite: valor });
  await clicar(u, 'Rever a recepção');
  expect(await screen.findByRole('alert')).toHaveTextContent('Linha 2, Aceite: Uma quantidade como 2,5, até 4 casas decimais.');
  expect(linhaDe('2. Lona').getByLabelText('Aceite')).toBeInvalid();
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
});

it('uma recepção com data futura pelo relógio do Posto segue com um aviso, e a recusa é a do servidor', async () => {
  const s = servidor({ p: pedido({ estado: 'EM_TRANSITO' }) });
  const u = await aReceber(s);
  const rotulo = 'Data da recepção (hora de Maputo)';
  const data = screen.getByLabelText(rotulo);
  await escrever(u, linhaDe('2. Lona'), { Recebida: '1', Aceite: '1' });
  // Conta o dia, como no servidor: mais tarde hoje ainda serve.
  await preencher(u, { [rotulo]: `${diaMais(new Date().toISOString(), 0)}T23:59` });
  expect(data).not.toHaveAccessibleDescription(FUTURA);
  await preencher(u, { [rotulo]: `${amanha()}T08:00` });
  await clicar(u, 'Rever a recepção');
  await clicar(u, 'Confirmar e receber');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PEDIDO_INVALIDO);
  expect(corpos(s, '/compras/pedidos/p1/recepcoes')).toHaveLength(1);
  expect(data).toHaveAccessibleDescription(FUTURA);
  expect(data).toBeValid();
});

it('sem armazém nenhum activo, o que controla stock não segue; o resto segue', async () => {
  const s = servidor({ p: pedido({ estado: 'EM_TRANSITO' }) });
  s.rotas['GET /armazens'] = () => resposta(200, { itens: [] });
  const u = await aReceber(s);
  await escrever(u, linhaDe(`1. ${CIMENTO.nome}`), { Recebida: '1', Aceite: '1' });
  await clicar(u, 'Rever a recepção');
  expect(await screen.findByRole('alert')).toHaveTextContent('Armazém: Escolha o armazém onde entra.');
  expect(screen.getByLabelText('Armazém')).toBeInvalid();
  await escrever(u, linhaDe(`1. ${CIMENTO.nome}`), { Aceite: '0', Rejeitada: '1' });
  await clicar(u, 'Rever a recepção');
  expect(await screen.findByRole('alertdialog')).toBeVisible();
});

it('recebido a mais, assinala a linha, com o que outro Posto entretanto deixou em falta', async () => {
  const s = servidor({ p: pedido({ estado: 'EM_TRANSITO' }) });
  const u = await aReceber(s);
  s.rotas['POST /compras/pedidos/{id}/recepcoes'] = () => {
    passaA(s, pedido({ estado: 'RECEBIDO_PARCIAL', linhas: pedido().linhas.map((l) => (l.ordem === 2 ? { ...l, recebida: '1.5000', emFalta: '1.0000' } : l)) }));
    return recusa('QUANTIDADE_EXCEDIDA', 409);
  };
  // O que passa é o recebido: o rejeitado também conta.
  await escrever(u, linhaDe('2. Lona'), { Recebida: '2', Aceite: '1', Rejeitada: '1' });
  await clicar(u, 'Rever a recepção');
  await clicar(u, 'Confirmar e receber');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Linha 2, Recebida: Passa do que falta: 1.'));
  expect(screen.getByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.QUANTIDADE_EXCEDIDA);
  expect(linhaDe('2. Lona').getByLabelText('Recebida')).toBeInvalid();
  expect(linhaDe(`1. ${CIMENTO.nome}`).getByLabelText('Recebida')).toBeValid();
});

it('a recusa de uma linha da recepção volta à linha onde se escreveu', async () => {
  const u = await aReceber(servidor({ p: pedido({ estado: 'EM_TRANSITO' }) }), recusa('PEDIDO_INVALIDO', 400, { 'linhas[0].motivoRejeicao': 'Indique o motivo.' }));
  await escrever(u, linhaDe('2. Lona'), { Recebida: '1', Aceite: '0', Rejeitada: '1' });
  await clicar(u, 'Rever a recepção');
  await clicar(u, 'Confirmar e receber');
  expect(await screen.findByRole('alert')).toHaveTextContent('Linha 2, Motivo da rejeição: Indique o motivo.');
  expect(linhaDe('2. Lona').getByLabelText('Motivo da rejeição')).toBeInvalid();
});

it('uma recepção anterior ao pedido fica assinalada na data', async () => {
  const u = await aReceber(servidor({ p: pedido({ estado: 'EM_TRANSITO' }) }), recusa('RECEPCAO_ANTERIOR_AO_PEDIDO', 409));
  await escrever(u, linhaDe('2. Lona'), { Recebida: '1', Aceite: '1' });
  await clicar(u, 'Rever a recepção');
  await clicar(u, 'Confirmar e receber');
  await screen.findByRole('alert');
  expect(screen.getByLabelText('Data da recepção (hora de Maputo)')).toHaveAccessibleDescription(new RegExp(MENSAGENS_ERRO.RECEPCAO_ANTERIOR_AO_PEDIDO));
});

it('com o relógio do servidor recuado não se abre uma recepção', async () => {
  const s = servidor({ p: pedido({ estado: 'EM_TRANSITO' }) });
  s.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, relogioRecuado: true });
  await abrirPedido(s);
  await waitFor(() => expect(screen.getByRole('button', { name: 'Receber mercadoria' })).toBeDisabled());
  expect(screen.getByRole('button', { name: 'Receber mercadoria' })).toHaveAccessibleDescription(MENSAGENS_ERRO.RELOGIO_RECUADO);
});

it('se o relógio recuar com a recepção aberta, já não se pode confirmar', async () => {
  const s = servidor({ p: pedido({ estado: 'EM_TRANSITO' }) });
  const u = await aReceber(s);
  s.rotas['POST /compras/pedidos/{id}/recepcoes'] = () => {
    s.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, relogioRecuado: true });
    return recusa('RELOGIO_RECUADO', 409);
  };
  await escrever(u, linhaDe('2. Lona'), { Recebida: '1', Aceite: '1' });
  await clicar(u, 'Rever a recepção');
  await clicar(u, 'Confirmar e receber');
  const formulario = within(screen.getByRole('region', { name: 'Receber mercadoria' }));
  await waitFor(() => expect(formulario.getByRole('button', { name: 'Rever a recepção' })).toBeDisabled());
  expect(screen.queryByRole('button', { name: 'Confirmar e receber' })).not.toBeInTheDocument();
});

it('recusado porque outro Posto mudou o pedido, mostra-o como ficou', async () => {
  const s = servidor();
  s.rotas['POST /compras/pedidos/{id}/envio'] = () => {
    passaA(s, pedido({ estado: 'CANCELADO', motivoFim: 'Desistência' }));
    return recusa('DOCUMENTO_NOUTRO_ESTADO', 409);
  };
  const u = await abrirPedido(s);
  await clicar(u, 'Enviar');
  expect(await screen.findByText('Cancelado')).toBeVisible();
  expect(screen.getByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.DOCUMENTO_NOUTRO_ESTADO);
  expect(screen.queryByRole('button', { name: 'Enviar' })).not.toBeInTheDocument();
});

it('a falta da requisição fica assinalada na pesquisa dela, e mudá-la devolve-lhe o foco', async () => {
  const s = servidor();
  s.rotas['GET /compras/requisicoes'] = () =>
    resposta(200, {
      itens: [{ id: 'r2', numero: 'REQ/2026/000002', data: '2026-12-09T22:00:00.000Z', solicitante: 'Ana', departamento: 'Obras', prioridade: 'ALTA', estado: 'APROVADA', total: '1.00' }],
      total: 1,
      indicadores: { total: 1, pendentes: 0, aprovadas: 1, valor: '1.00' },
    });
  s.rotas['POST /compras/pedidos/conversao'] = () => recusa('PEDIDO_INVALIDO', 400, { requisicao: 'Esta não serve.' });
  const u = await abrirAdjudicada(s, { ...COTACAO, requisicao: undefined });
  await clicar(u, 'Converter em pedido');
  await screen.findByRole('alert');
  expect(screen.getByLabelText('Pesquisar requisição aprovada')).toHaveAccessibleDescription('Escolha a requisição aprovada.');
  await procurar(u, 'Pesquisar requisição aprovada', 'REQ/2026/000002');
  await clicar(u, 'Converter em pedido');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Mudar de requisição' })).toHaveAccessibleDescription('Esta não serve.'));
  await clicar(u, 'Mudar de requisição');
  expect(screen.getByLabelText('Pesquisar requisição aprovada')).toHaveFocus();
});
