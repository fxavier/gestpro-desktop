import { screen, waitFor, within } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { diaMais } from './maputo';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, abrirArea, clicar, comSessao, corpos, entrar, escolher, perdida, preencher, procurar } from './testes/apoio';
import { CIMENTO, comPermissoes, NIVEIS } from './testes/dados';
import { ADMIN, modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = [
  'compras:ver',
  'compras:requisicao:criar',
  'compras:requisicao:editar',
  'compras:requisicao:submeter',
  'compras:requisicao:cancelar',
  'compras:aprovacao:decidir',
  'produtos:ver',
];

const requisicao = (outros: Partial<Esquemas['Requisicao']> = {}): Esquemas['Requisicao'] => ({
  id: 'r1',
  numero: 'REQ/2026/000001',
  data: '2026-12-09T22:00:00.000Z',
  solicitante: 'u1',
  solicitanteNome: 'Ana Admin',
  departamento: 'Obras',
  prioridade: 'ALTA',
  justificacao: 'Cimento para a obra da Beira',
  total: '4855.00',
  estado: 'RASCUNHO',
  criadaEm: '2026-12-10T08:00:00.000Z',
  linhas: [
    { ordem: 1, produto: CIMENTO.id, descricao: CIMENTO.nome, unidadeMedida: 'saco', quantidade: '10.0000', precoEstimado: '485.50', subtotal: '4855.00' },
  ],
  niveis: [],
  ...outros,
});

function servidor({ permissoes = TUDO, r = requisicao(), compras = 'ACTIVO' as 'ACTIVO' | 'LEITURA' } = {}) {
  const s = new Simulador();
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ COMPRAS: compras, INVENTARIO: 'ACTIVO' }));
  s.rotas['GET /compras/requisicoes'] = () =>
    resposta(200, {
      itens: [{ ...r, solicitante: r.solicitanteNome }],
      total: 1,
      indicadores: { total: 7, pendentes: 3, aprovadas: 2, valor: '98765.40' },
    });
  s.rotas['GET /compras/requisicoes/{id}'] = () => resposta(200, r);
  s.rotas['POST /compras/requisicoes'] = () => resposta(201, r);
  s.rotas['GET /compras/cotacoes'] = () =>
    resposta(200, { itens: [], total: 0, indicadores: { total: 0, emAberto: 0, comResposta: 0, adjudicadas: 0 } });
  s.rotas['GET /produtos'] = () => resposta(200, { itens: [CIMENTO], total: 1 });
  comSessao(s, comPermissoes(permissoes));
  return s;
}

/** A partir de agora o servidor tem a requisição assim. */
const passaA = (s: Simulador, r: Esquemas['Requisicao']) => void (s.rotas['GET /compras/requisicoes/{id}'] = () => resposta(200, r));

async function abrirRequisicao(s: Simulador) {
  const u = await abrirArea(s, 'Requisições de compra');
  await u.click(await screen.findByRole('link', { name: 'REQ/2026/000001' }));
  await screen.findByRole('heading', { level: 1, name: 'Requisição REQ/2026/000001' });
  return u;
}

it('lista as requisições com os indicadores, e filtra por estado e prioridade', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Requisições de compra');
  const linha = (await screen.findByRole('link', { name: 'REQ/2026/000001' })).closest('tr') as HTMLElement;
  expect(linha).toHaveTextContent(/10\/12\/2026.*Ana Admin.*Obras.*Alta.*4855,00.*Rascunho/);
  expect(screen.getByRole('region', { name: 'Todas as requisições' })).toHaveTextContent(/Em aprovação.*3.*98\s?765,40 MT/);
  await escolher(u, 'Estado', 'Em aprovação');
  await escolher(u, 'Prioridade', 'Urgente');
  await waitFor(() => expect(s.pedidos.at(-1)?.caminho).toBe('/compras/requisicoes?estado=EM_APROVACAO&prioridade=URGENTE'));
});

it('cria uma requisição com um produto e uma linha livre; repetir manda o mesmo pedido', async () => {
  const s = servidor();
  s.rotas['POST /compras/requisicoes'] = perdida;
  const u = await abrirArea(s, 'Requisições de compra');
  await clicar(u, 'Nova requisição');
  const nova = within(screen.getByRole('region', { name: 'Nova requisição' }));
  await u.type(nova.getByLabelText('Departamento'), 'Obras');
  await u.selectOptions(nova.getByLabelText('Prioridade'), 'Alta');
  await u.type(nova.getByLabelText('Justificação'), 'Cimento para a obra da Beira');
  await preencher(u, { Data: '2026-12-10', 'Entrega desejada': '2026-12-20' });
  await procurar(u, 'Pesquisar produto', CIMENTO.nome);
  expect(screen.getByLabelText('Descrição')).toHaveValue(CIMENTO.nome);
  expect(screen.getByLabelText('Unidade')).toHaveValue('saco');
  await clicar(u, 'Juntar linha');
  const [um, dois] = screen.getAllByRole('group', { name: /^Linha/ }) as [HTMLElement, HTMLElement];
  await u.type(within(um).getByLabelText('Quantidade'), '10');
  await u.type(within(um).getByLabelText('Preço estimado, sem IVA (MT)'), '485,50');
  await u.type(within(dois).getByLabelText('Descrição'), 'Lona');
  await u.type(within(dois).getByLabelText('Unidade'), 'm2');
  await u.type(within(dois).getByLabelText('Quantidade'), '2,5');
  await u.type(within(dois).getByLabelText('Preço estimado, sem IVA (MT)'), '100');
  await clicar(u, 'Rever a requisição');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent(/2 linhas.*estimativa de 5105,00 MT/);
  await clicar(u, 'Confirmar e criar');
  await screen.findByText(/Não se sabe se/);
  s.rotas['POST /compras/requisicoes'] = () => resposta(201, requisicao());
  await clicar(u, 'Confirmar e criar');
  await screen.findByRole('heading', { level: 1, name: 'Requisição REQ/2026/000001' });
  const [primeiro, repetido] = corpos(s, '/compras/requisicoes');
  expect(repetido).toEqual(primeiro);
  expect(primeiro).toEqual({
    id: expect.any(String),
    data: '2026-12-09T22:00:00.000Z',
    departamento: 'Obras',
    prioridade: 'ALTA',
    justificacao: 'Cimento para a obra da Beira',
    entregaDesejada: '2026-12-20',
    linhas: [
      { produto: CIMENTO.id, descricao: CIMENTO.nome, unidadeMedida: 'saco', quantidade: '10', precoEstimado: '485.50' },
      { descricao: 'Lona', unidadeMedida: 'm2', quantidade: '2.5', precoEstimado: '100' },
    ],
  });
});

it('a recusa de um campo de uma linha aparece nessa linha', async () => {
  const s = servidor();
  s.rotas['POST /compras/requisicoes'] = () => recusa('PEDIDO_INVALIDO', 400, { 'linhas[0].precoEstimado': 'Indique um valor com até 2 casas decimais.' });
  const u = await abrirArea(s, 'Requisições de compra');
  await clicar(u, 'Nova requisição');
  await preencher(u, {
    Departamento: 'Obras',
    Justificação: 'Cimento para a obra',
    Descrição: 'Lona',
    Unidade: 'm2',
    Quantidade: '1',
    'Preço estimado, sem IVA (MT)': '1,2345',
  });
  await clicar(u, 'Rever a requisição');
  await clicar(u, 'Confirmar e criar');
  expect(await screen.findByRole('alert')).toHaveTextContent('Linha 1, Preço estimado: Indique um valor');
  await clicar(u, 'Voltar');
  expect(screen.getByLabelText('Preço estimado, sem IVA (MT)')).toBeInvalid();
});

it('sem preço estimado não segue: quem aprova depende do valor', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Requisições de compra');
  await clicar(u, 'Nova requisição');
  await preencher(u, { Departamento: 'Obras', Justificação: 'Cimento para a obra', Descrição: 'Lona', Unidade: 'm2', Quantidade: '1' });
  await clicar(u, 'Rever a requisição');
  expect(await screen.findByRole('alert')).toHaveTextContent('Linha 1, Preço estimado: Indique o preço');
  expect(screen.queryByRole('button', { name: 'Confirmar e criar' })).not.toBeInTheDocument();
});

it('altera o cabeçalho de um rascunho sem mexer na hora de uma data que ninguém mudou', async () => {
  const s = servidor({ r: requisicao({ data: '2026-12-10T09:30:00.000Z' }) });
  s.rotas['PUT /compras/requisicoes/{id}'] = () => resposta(200, requisicao({ departamento: 'Armazém' }));
  const u = await abrirRequisicao(s);
  await clicar(u, 'Alterar');
  await preencher(u, { Departamento: 'Armazém' });
  await clicar(u, 'Gravar alterações');
  expect(await screen.findByText('Requisição alterada.')).toBeVisible();
  expect(corpos(s, '/compras/requisicoes/r1')).toEqual([
    { data: '2026-12-10T09:30:00.000Z', departamento: 'Armazém', prioridade: 'ALTA', justificacao: 'Cimento para a obra da Beira' },
  ]);
});

it('submete, e diz quem falta decidir', async () => {
  const s = servidor();
  const depois = requisicao({ estado: 'EM_APROVACAO', niveis: NIVEIS });
  s.rotas['POST /compras/requisicoes/{id}/submissao'] = () => (passaA(s, depois), resposta(200, depois));
  const u = await abrirRequisicao(s);
  await clicar(u, 'Submeter');
  const niveis = await screen.findByRole('table', { name: 'Níveis de aprovação' });
  const [, um, dois] = within(niveis).getAllByRole('row');
  expect(um).toHaveTextContent(/1\. Chefia.*Carla aprovou em .*: De acordo/);
  expect(dois).toHaveTextContent(/Todos: Ana, Rui, Zeca.*Falta decidir: Ana, Zeca$/);
  expect(screen.getByText('Requisição submetida.')).toBeVisible();
});

it('decide no nível corrente; rejeitar exige dizer porquê', async () => {
  const s = servidor({ r: requisicao({ estado: 'EM_APROVACAO', niveis: NIVEIS }) });
  const fim = requisicao({ estado: 'REJEITADA', motivoFim: 'Há em stock' });
  s.rotas['POST /compras/requisicoes/{id}/decisao'] = () => (passaA(s, fim), resposta(200, fim));
  const u = await abrirRequisicao(s);
  await escolher(u, 'Decisão', 'Rejeitar');
  await clicar(u, 'Registar decisão');
  expect(await screen.findByRole('alert')).toHaveTextContent('Observações: Diga porque rejeita.');
  await preencher(u, { 'Observações da decisão': 'Há em stock' });
  await clicar(u, 'Registar decisão');
  expect(await screen.findByText('Rejeitada')).toBeVisible();
  expect(screen.getByText('Há em stock')).toBeVisible();
  expect(corpos(s, '/compras/requisicoes/r1/decisao')).toEqual([{ nivel: 2, aprovada: false, observacoes: 'Há em stock' }]);
});

it('se outro decidiu primeiro, lê-se a recusa e o documento como ficou', async () => {
  const s = servidor({ r: requisicao({ estado: 'EM_APROVACAO', niveis: NIVEIS }) });
  s.rotas['POST /compras/requisicoes/{id}/decisao'] = () => {
    passaA(s, requisicao({ estado: 'REJEITADA', niveis: NIVEIS.map((n) => ({ ...n, corrente: false })) }));
    return recusa('APROVACAO_ENCERRADA', 409);
  };
  const u = await abrirRequisicao(s);
  await escolher(u, 'Decisão', 'Aprovar');
  await clicar(u, 'Registar decisão');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.APROVACAO_ENCERRADA);
  expect(screen.getByText('Rejeitada')).toBeVisible();
});

it('quem não é aprovador, ou já decidiu, não vê a decisão', async () => {
  const niveis = NIVEIS.map((n) => (n.corrente ? { ...n, aprovadores: n.aprovadores.slice(1) } : n));
  await abrirRequisicao(servidor({ r: requisicao({ estado: 'EM_APROVACAO', niveis }) }));
  expect(await screen.findByText('Falta decidir: Zeca')).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Registar decisão' })).not.toBeInTheDocument();
});

it('cancela com motivo; noutro estado diz em qual está', async () => {
  const s = servidor({ r: requisicao({ estado: 'APROVADA' }) });
  s.rotas['POST /compras/requisicoes/{id}/cancelamento'] = () => {
    passaA(s, requisicao({ estado: 'CONVERTIDA', pedido: { id: 'p1', numero: 'PC/2026/000001' } }));
    const r = recusa('DOCUMENTO_NOUTRO_ESTADO', 409);
    const detalhes = { documento: 'REQUISICAO_COMPRA', numero: 'REQ/2026/000001', estado: 'CONVERTIDA' };
    return { ...r, corpo: { ...(r.corpo as Esquemas['Erro']), detalhes } };
  };
  const u = await abrirRequisicao(s);
  await clicar(u, 'Cancelar requisição');
  await preencher(u, { 'Motivo do cancelamento': 'Já não é precisa' });
  await clicar(u, 'Confirmar cancelamento');
  expect(await screen.findByRole('alert')).toHaveTextContent('Requisição REQ/2026/000001: Convertida em pedido.');
  expect(screen.getByRole('link', { name: 'PC/2026/000001' })).toBeVisible();
  expect(corpos(s, '/compras/requisicoes/r1/cancelamento')).toEqual([{ motivo: 'Já não é precisa' }]);
});

it('quem só vê não cria, não submete nem cancela', async () => {
  const s = servidor({ permissoes: ['compras:ver'] });
  const u = await abrirArea(s, 'Requisições de compra');
  await screen.findByRole('link', { name: 'REQ/2026/000001' });
  expect(screen.queryByRole('button', { name: 'Nova requisição' })).not.toBeInTheDocument();
  await u.click(screen.getByRole('link', { name: 'REQ/2026/000001' }));
  await screen.findByRole('heading', { level: 1, name: /^Requisição/ });
  expect(screen.queryByRole('button', { name: /Submeter|Alterar|Cancelar requisição/ })).not.toBeInTheDocument();
});

it('com o módulo em Leitura consulta-se, e não se cria nem se submete', async () => {
  const s = servidor({ permissoes: ['compras:ver'], compras: 'LEITURA' });
  const u = await abrirArea(s, 'Requisições de compra');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Nova requisição' })).toBeDisabled());
  expect(screen.getByText(MENSAGENS_ERRO.MODULO_EM_LEITURA)).toBeVisible();
  await u.click(await screen.findByRole('link', { name: 'REQ/2026/000001' }));
  expect(await screen.findByRole('button', { name: 'Submeter' })).toBeDisabled();
});

it('sem o módulo não há áreas de Compras', async () => {
  const s = servidor({ permissoes: [...TUDO, 'clientes:ver', 'compras:configurar'] });
  s.rotas['GET /modulos'] = () => resposta(200, modulos());
  const u = abrir(s);
  await entrar(u);
  await screen.findByRole('link', { name: 'Clientes' });
  expect(screen.queryByRole('link', { name: /Requisições|Cotações|Pedidos de compra|Circuitos/ })).not.toBeInTheDocument();
});

it('tirar o produto deixa o que se corrigiu à mão, e o foco acompanha', async () => {
  const u = await abrirArea(servidor(), 'Requisições de compra');
  await clicar(u, 'Nova requisição');
  await procurar(u, 'Pesquisar produto', CIMENTO.nome);
  expect(screen.getByLabelText('Descrição')).toHaveFocus();
  await preencher(u, { Descrição: 'Cimento branco', Unidade: 'kg' });
  await clicar(u, 'Tirar o produto');
  expect(screen.getByLabelText('Pesquisar produto')).toHaveFocus();
  expect(screen.getByLabelText('Descrição')).toHaveValue('Cimento branco');
  expect(screen.getByLabelText('Unidade')).toHaveValue('kg');
  // Escolher outra vez volta a pôr os do produto.
  await procurar(u, 'Pesquisar produto', CIMENTO.nome);
  expect(screen.getByLabelText('Descrição')).toHaveValue(CIMENTO.nome);
  expect(screen.getByLabelText('Unidade')).toHaveValue('saco');
});

it('a recusa do produto de uma linha fica junto dele', async () => {
  const s = servidor();
  s.rotas['POST /compras/requisicoes'] = () => recusa('PEDIDO_INVALIDO', 400, { 'linhas[0].produto': 'O produto não existe.' });
  const u = await abrirArea(s, 'Requisições de compra');
  await clicar(u, 'Nova requisição');
  await procurar(u, 'Pesquisar produto', CIMENTO.nome);
  await preencher(u, { Departamento: 'Obras', Justificação: 'Cimento para a obra', Quantidade: '1', 'Preço estimado, sem IVA (MT)': '1' });
  await clicar(u, 'Rever a requisição');
  await clicar(u, 'Confirmar e criar');
  await screen.findByRole('alert');
  await clicar(u, 'Voltar');
  expect(screen.getByRole('button', { name: 'Tirar o produto' })).toHaveAccessibleDescription('O produto não existe.');
  await clicar(u, 'Tirar o produto');
  expect(screen.getByLabelText('Pesquisar produto')).toHaveAccessibleDescription('O produto não existe.');
});

it('a estimativa da requisição soma as linhas já arredondadas, como o servidor', async () => {
  const u = await abrirArea(servidor(), 'Requisições de compra');
  await clicar(u, 'Nova requisição');
  await preencher(u, { Departamento: 'Obras', Justificação: 'Fio para a obra' });
  await clicar(u, 'Juntar linha');
  for (const grupo of screen.getAllByRole('group', { name: /^Linha/ })) {
    for (const [rotulo, valor] of Object.entries({ Descrição: 'Fio', Unidade: 'm', Quantidade: '0,5', 'Preço estimado, sem IVA (MT)': '0,01' })) {
      await u.type(within(grupo).getByLabelText(rotulo), valor);
    }
  }
  await clicar(u, 'Rever a requisição');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent('estimativa de 0,02 MT, sem IVA');
});

const FUTURA = /Pelo relógio deste computador, esta data é futura/;


it('uma requisição com data futura pelo relógio do Posto segue com um aviso, e a recusa é a do servidor', async () => {
  const s = servidor();
  s.rotas['POST /compras/requisicoes'] = () => recusa('PEDIDO_INVALIDO', 400);
  const u = await abrirArea(s, 'Requisições de compra');
  await clicar(u, 'Nova requisição');
  const data = screen.getByLabelText('Data');
  expect(data).not.toHaveAccessibleDescription(FUTURA);
  await preencher(u, {
    Data: diaMais(new Date().toISOString(), 1),
    Departamento: 'Obras',
    Justificação: 'Cimento para a obra',
    Descrição: 'Lona',
    Unidade: 'm2',
    Quantidade: '1',
    'Preço estimado, sem IVA (MT)': '1',
  });
  await clicar(u, 'Rever a requisição');
  await clicar(u, 'Confirmar e criar');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PEDIDO_INVALIDO);
  expect(corpos(s, '/compras/requisicoes')).toHaveLength(1);
  expect(data).toHaveAccessibleDescription(FUTURA);
  expect(data).toBeValid();
});

it('uma requisição que já tem número não muda de ano', async () => {
  const s = servidor();
  const u = await abrirRequisicao(s);
  await clicar(u, 'Alterar');
  await preencher(u, { Data: '2025-12-31' });
  await clicar(u, 'Gravar alterações');
  expect(await screen.findByRole('alert')).toHaveTextContent('Data: O ano não pode mudar: o número da requisição é desse ano.');
  expect(screen.getByLabelText('Data')).toBeInvalid();
  expect(corpos(s, '/compras/requisicoes/r1')).toEqual([]);
});

it('a maioria diz-se como se conta: pelo menos metade', async () => {
  await abrirRequisicao(servidor({ r: requisicao({ estado: 'EM_APROVACAO', niveis: NIVEIS.map((n) => ({ ...n, quorum: 'MAIORIA' as const })) }) }));
  const niveis = screen.getByRole('table', { name: 'Níveis de aprovação' });
  expect(niveis).toHaveTextContent(/Pelo menos metade: Ana, Rui, Zeca/);
  expect(niveis).toHaveTextContent(/Tem de aprovar pelo menos metade\. Ainda não decidiram: Ana, Zeca/);
  expect(niveis).not.toHaveTextContent(/maioria/i);
});

it('a recusa fica à vista quando o documento passa ao nível seguinte, e a decisão recomeça em branco', async () => {
  const s = servidor({ r: requisicao({ estado: 'EM_APROVACAO', niveis: NIVEIS }) });
  const terceiro = { nivel: 3, nome: 'Administração', quorum: 'QUALQUER_UM' as const, corrente: true, aprovadores: [{ id: ADMIN.id, nome: 'Ana' }], decisoes: [] };
  s.rotas['POST /compras/requisicoes/{id}/decisao'] = () => {
    passaA(s, requisicao({ estado: 'EM_APROVACAO', niveis: [...NIVEIS.map((n) => ({ ...n, corrente: false })), terceiro] }));
    return recusa('APROVACAO_ENCERRADA', 409);
  };
  const u = await abrirRequisicao(s);
  await escolher(u, 'Decisão', 'Aprovar');
  await preencher(u, { 'Observações da decisão': 'De acordo' });
  await clicar(u, 'Registar decisão');
  await screen.findByText('Falta decidir um destes: Ana');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.APROVACAO_ENCERRADA);
  // O que se escolheu era para o nível anterior.
  expect(screen.getByLabelText('Decisão')).toHaveValue('');
  expect(screen.getByLabelText('Observações da decisão')).toHaveValue('');
});

it('com o Posto um dia atrasado altera-se uma requisição de hoje, com o aviso à vista', async () => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2026-12-09T10:00:00Z') });
  try {
    const r = requisicao({ data: '2026-12-10T08:00:00.000Z' });
    const s = servidor({ r });
    s.rotas['PUT /compras/requisicoes/{id}'] = () => resposta(200, r);
    const u = await abrirRequisicao(s);
    await clicar(u, 'Alterar');
    expect(screen.getByLabelText('Data')).toHaveAccessibleDescription(FUTURA);
    await preencher(u, { Departamento: 'Armazém' });
    await clicar(u, 'Gravar alterações');
    await waitFor(() => expect(corpos(s, '/compras/requisicoes/r1')).toMatchObject([{ data: '2026-12-10T08:00:00.000Z', departamento: 'Armazém' }]));
  } finally {
    vi.useRealTimers();
  }
});
