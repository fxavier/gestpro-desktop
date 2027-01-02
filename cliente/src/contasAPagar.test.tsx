import { screen, waitFor, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import { diaMais } from './maputo';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, abrirArea, clicar, comSessao, corpos, entrar, escolher, perdida, preencher, procurar } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA, MOCAL, TAXAS } from './testes/dados';
import { modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = [
  'fornecedores:ver',
  'compras:conta-pagar:criar',
  'compras:conta-pagar:cancelar',
  'compras:pagamento:registar',
  'caixa:operar',
  'caixa:leitura',
  'financas:banca:escrita',
  'financas:banca:contas:leitura',
];

const conta = (outros: Partial<Esquemas['ContaAPagar']> = {}): Esquemas['ContaAPagar'] => ({
  id: 'c1',
  numero: 'CP/2026/000001',
  fornecedor: MOCAL.id,
  fornecedorNome: MOCAL.nome,
  fornecedorNuit: MOCAL.nuit,
  descricao: 'Limpeza de Dezembro',
  contaDebito: '632',
  valor: '2210.00',
  base: '2050.00',
  iva: '160.00',
  emitidaEm: '2026-12-09T22:00:00.000Z',
  venceEm: '2026-12-24T22:00:00.000Z',
  documento: { numero: 'FT 77', data: '2026-12-09T22:00:00.000Z' },
  tipoAquisicao: 'OUTROS_BENS_SERVICOS',
  ivaPorTaxa: [
    { taxa: '0.05', base: '1000.00', iva: '50.00' },
    { taxa: '0.16', base: '1000.00', iva: '160.00' },
  ],
  lancamento: 'l1',
  lancadaEm: '2026-12-09T22:00:00.000Z',
  pago: '0.00',
  emFalta: '2210.00',
  situacao: 'ABERTA',
  pagamentos: [],
  ...outros,
});
const PAGAMENTO: Esquemas['PagamentoAoFornecedor'] = {
  id: 'p1',
  numero: 'PAG/2026/000001',
  valor: '1000.00',
  pagoEm: '2026-12-12T10:00:00.000Z',
  meio: 'TRANSFERENCIA',
  contaBancaria: 'b1',
  referencia: 'TRF 9',
  lancamento: 'l2',
  autor: 'u1',
  porNome: 'Rui Tesoureiro',
};
const resumo = (c: Esquemas['ContaAPagar']): Esquemas['ResumoDaContaAPagar'] => ({ ...c, documento: c.documento?.numero });

function servidor({ permissoes = TUDO, c = conta() } = {}) {
  const s = new Simulador();
  // Sem o módulo Compras: o que se deve paga-se na mesma.
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ CAIXA: 'ACTIVO' }));
  s.rotas['GET /contas-a-pagar'] = () =>
    resposta(200, { itens: [resumo(c)], total: 1, indicadores: { total: 9, emDivida: '12500.50', vencidas: 2, liquidadas: 4 } });
  // Primeiro as de caminho fixo: o simulador fica com a primeira que servir.
  s.rotas['GET /contas-a-pagar/contas-a-debitar'] = () => resposta(200, [{ codigo: '632', nome: 'Serviços de terceiros' }]);
  s.rotas['GET /contas-a-pagar/antiguidade'] = () =>
    resposta(200, [
      { fornecedor: MOCAL.id, nome: MOCAL.nome, corrente: '1.00', de1a30: '20.00', de31a60: '0.00', de61a90: '0.00', mais90: '300.50', total: '321.50' },
    ]);
  s.rotas['GET /contas-a-pagar/{id}'] = () => resposta(200, c);
  s.rotas['POST /contas-a-pagar'] = () => resposta(201, c);
  s.rotas['GET /fornecedores'] = () => resposta(200, { itens: [MOCAL, { ...MOCAL, id: 'f2', nome: 'Antigo', activo: false }], total: 2 });
  s.rotas['GET /taxas'] = () => resposta(200, TAXAS);
  s.rotas['GET /contas-bancarias'] = () => resposta(200, { itens: [{ id: 'b1', activa: true, nome: 'BIM', tipo: 'BANCO', conta: '121' }] });
  s.rotas['GET /terminais-pos'] = () =>
    resposta(200, { itens: [{ id: 't1', codigo: 'T1', nome: 'Balcão', activo: true, caixaAberto: 's1', destePosto: true }] });
  comSessao(s, comPermissoes(permissoes));
  return s;
}

async function abrirConta(s: Simulador) {
  const u = await abrirArea(s, 'Contas a pagar');
  await u.click(await screen.findByRole('link', { name: 'CP/2026/000001' }));
  await screen.findByRole('heading', { level: 1, name: 'Conta a pagar CP/2026/000001' });
  return u;
}

it('lista as contas com os indicadores de todas, e filtra por situação, fornecedor e vencimento', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Contas a pagar');
  const linha = (await screen.findByRole('link', { name: 'CP/2026/000001' })).closest('tr') as HTMLElement;
  expect(linha).toHaveTextContent(/Moçal, Lda\..*FT 77.*25\/12\/2026.*2210,00.*2210,00.*Por pagar/);
  const indicadores = screen.getByRole('region', { name: 'Todas as contas' });
  expect(indicadores).toHaveTextContent(/Em dívida.*12\s?500,50 MT/);
  expect(indicadores).toHaveTextContent(/Vencidas.*2/);
  await escolher(u, 'Situação', 'Vencida');
  await procurar(u, 'Pesquisar fornecedor', MOCAL.nome);
  await preencher(u, { 'Vence desde': '2026-12-01', 'Vence até': '2026-12-31' });
  await waitFor(() =>
    expect(s.pedidos.at(-1)?.caminho).toBe(
      `/contas-a-pagar?situacao=VENCIDA&fornecedor=${MOCAL.id}&venceDesde=2026-12-01&venceAte=2026-12-31`,
    ),
  );
});

it('só as vê quem pode ver fornecedores', async () => {
  const u = abrir(servidor({ permissoes: ['clientes:ver'] }));
  await entrar(u);
  await screen.findByRole('link', { name: 'Clientes' });
  expect(screen.queryByRole('link', { name: 'Contas a pagar' })).not.toBeInTheDocument();
});

it('mostra a antiguidade do que se deve, por fornecedor', async () => {
  const u = await abrirArea(servidor(), 'Contas a pagar');
  await u.click(screen.getByRole('link', { name: 'Ver por antiguidade' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Antiguidade das contas a pagar' })).toHaveFocus();
  const linha = (await screen.findByRole('rowheader', { name: MOCAL.nome })).closest('tr') as HTMLElement;
  expect(within(linha).getAllByRole('cell').map((c) => c.textContent)).toEqual(['1,00', '20,00', '0,00', '0,00', '300,50', '321,50']);
});

it('o documento mostra o IVA por taxa, o que falta e os pagamentos', async () => {
  const s = servidor({ c: conta({ pago: '1000.00', emFalta: '1210.00', situacao: 'VENCIDA', pagamentos: [PAGAMENTO] }) });
  await abrirConta(s);
  expect(screen.getByText('FT 77, de 10/12/2026')).toBeVisible();
  expect(within(screen.getByRole('table', { name: 'IVA por taxa' })).getAllByRole('row')[2]).toHaveTextContent('16%1000,00160,00');
  expect(within(screen.getByRole('table', { name: 'Pagamentos' })).getAllByRole('row')[1]).toHaveTextContent(/PAG\/2026\/000001.*Transferência.*Rui Tesoureiro.*TRF 9.*1000,00/);
  expect(screen.getByText('1210,00 MT')).toBeVisible();
  // Com pagamentos já não se cancela.
  expect(screen.queryByRole('button', { name: 'Cancelar conta' })).not.toBeInTheDocument();
  expect(screen.queryByText(/já não aceitava lançamentos/)).not.toBeInTheDocument();
});

it('diz quando a factura foi lançada noutro mês', async () => {
  await abrirConta(servidor({ c: conta({ lancadaEm: '2027-01-02T08:00:00.000Z' }) }));
  expect(screen.getByText(/Lançada em 02\/01\/2027.*o mês do documento já não aceitava lançamentos/)).toBeVisible();
});

const preencherConta = async (u: Awaited<ReturnType<typeof abrirArea>>) => {
  await clicar(u, 'Nova conta a pagar');
  await procurar(u, 'Fornecedor', MOCAL.nome);
  await preencher(u, { Descrição: 'Limpeza de Dezembro', 'Valor total, com IVA (MT)': '2210', 'Data da factura': '2026-12-10', 'Número da factura': 'FT 77' });
  await escolher(u, 'Conta a debitar', '632 — Serviços de terceiros');
};

it('regista uma conta à mão com o IVA por taxa; repetir manda o mesmo pedido', async () => {
  const s = servidor();
  s.rotas['POST /contas-a-pagar'] = perdida;
  const u = await abrirArea(s, 'Contas a pagar');
  await preencherConta(u);
  expect(screen.getByText(/Os serviços registam-se aqui/)).toBeVisible();
  // Os dias de pagamento são os do fornecedor.
  expect(screen.getByLabelText('Vence em')).toHaveValue('2026-12-25');
  await u.click(screen.getByLabelText('Separar o IVA da factura'));
  await escolher(u, 'Tipo de aquisição', 'Outros bens e serviços');
  await clicar(u, 'Juntar taxa');
  const [um, dois] = screen.getAllByRole('group', { name: /^IVA, linha/ }) as [HTMLElement, HTMLElement];
  for (const [grupo, taxa, iva] of [[um, '16%', '160'], [dois, '5%', '50']] as const) {
    await u.selectOptions(within(grupo).getByLabelText('Taxa'), taxa);
    await u.type(within(grupo).getByLabelText('Base (MT)'), '1000');
    await u.type(within(grupo).getByLabelText('IVA (MT)'), iva);
  }
  await clicar(u, 'Rever a conta');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent(/Moçal, Lda\., de 2210,00 MT/);
  await clicar(u, 'Confirmar e registar');
  await screen.findByText(/Não se sabe se/);
  s.rotas['POST /contas-a-pagar'] = () => resposta(201, conta());
  await clicar(u, 'Confirmar e registar');
  await screen.findByRole('heading', { level: 1, name: 'Conta a pagar CP/2026/000001' });
  const [primeiro, repetido] = corpos(s, '/contas-a-pagar');
  expect(repetido).toEqual(primeiro);
  expect(primeiro).toEqual({
    id: expect.any(String),
    fornecedor: MOCAL.id,
    descricao: 'Limpeza de Dezembro',
    valor: '2210',
    contaDebito: '632',
    emitidaEm: '2026-12-09T22:00:00.000Z',
    venceEm: '2026-12-24T22:00:00.000Z',
    documento: { numero: 'FT 77', data: '2026-12-09T22:00:00.000Z' },
    iva: {
      tipoAquisicao: 'OUTROS_BENS_SERVICOS',
      linhas: [
        { taxa: '0.16', base: '1000', iva: '160' },
        { taxa: '0.05', base: '1000', iva: '50' },
      ],
    },
  });
});

it('uma factura repetida fica assinalada no número, e nada se perde do que se escreveu', async () => {
  const s = servidor();
  s.rotas['POST /contas-a-pagar'] = () => recusa('DOCUMENTO_DO_FORNECEDOR_REPETIDO', 409);
  const u = await abrirArea(s, 'Contas a pagar');
  await preencherConta(u);
  await clicar(u, 'Rever a conta');
  await clicar(u, 'Confirmar e registar');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.DOCUMENTO_DO_FORNECEDOR_REPETIDO);
  await clicar(u, 'Voltar');
  expect(screen.getByLabelText('Número da factura')).toHaveAccessibleDescription(new RegExp(MENSAGENS_ERRO.DOCUMENTO_DO_FORNECEDOR_REPETIDO));
  expect(screen.getByLabelText('Descrição')).toHaveValue('Limpeza de Dezembro');
});

it('o IVA sem o número da factura, ou com a mesma taxa duas vezes, não chega a seguir', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Contas a pagar');
  await preencherConta(u);
  await u.clear(screen.getByLabelText('Número da factura'));
  await u.click(screen.getByLabelText('Separar o IVA da factura'));
  await clicar(u, 'Rever a conta');
  expect(await screen.findByRole('alert')).toHaveTextContent('Número da factura: Para separar o IVA, indique o número da factura.');
  await preencher(u, { 'Número da factura': 'FT 77' });
  await preencher(u, { 'Base (MT)': '1000' });
  await clicar(u, 'Juntar taxa');
  await clicar(u, 'Rever a conta');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('IVA, linha 2, Taxa: Esta taxa já está noutra linha.'));
  expect(corpos(s, '/contas-a-pagar')).toEqual([]);
});

it('um fornecedor desactivado ainda recebe contas', async () => {
  const u = await abrirArea(servidor(), 'Contas a pagar');
  await clicar(u, 'Nova conta a pagar');
  await procurar(u, 'Fornecedor', 'Antigo');
  expect(screen.getByText(/Fornecedor: Antigo/)).toBeVisible();
});

it('paga em parte por transferência; repetir manda o mesmo pagamento', async () => {
  const s = servidor();
  s.rotas['POST /contas-a-pagar/{id}/pagamentos'] = perdida;
  const u = await abrirConta(s);
  await clicar(u, 'Pagar');
  expect(screen.getByLabelText('Valor (MT)')).toHaveValue('2210,00');
  await preencher(u, { 'Valor (MT)': '1000', Referência: 'TRF 9' });
  await escolher(u, 'Meio de pagamento', 'Transferência');
  await screen.findByRole('option', { name: 'BIM' });
  await clicar(u, 'Rever o pagamento');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent(/1000,00 MT.*Transferência.*não se pode anular/);
  await clicar(u, 'Confirmar e pagar');
  await screen.findByText(/Não se sabe se/);
  const paga = conta({ pago: '1000.00', emFalta: '1210.00', situacao: 'PARCIALMENTE_PAGA', pagamentos: [PAGAMENTO] });
  s.rotas['POST /contas-a-pagar/{id}/pagamentos'] = () => resposta(201, { pagamento: PAGAMENTO, conta: paga });
  s.rotas['GET /contas-a-pagar/{id}'] = () => resposta(200, paga);
  await clicar(u, 'Confirmar e pagar');
  expect(await screen.findByRole('status')).toHaveTextContent('Pagamento PAG/2026/000001 registado.');
  expect(screen.getByText('Paga em parte')).toBeVisible();
  const [primeiro, repetido] = corpos(s, '/contas-a-pagar/c1/pagamentos');
  expect(repetido).toEqual(primeiro);
  expect(primeiro).toEqual({
    id: expect.any(String),
    valor: '1000',
    pagoEm: expect.stringMatching(/^\d{4}-.*Z$/),
    meio: 'TRANSFERENCIA',
    contaBancaria: 'b1',
    referencia: 'TRF 9',
  });
});

it('paga em dinheiro do caixa deste Posto e abre a gaveta', async () => {
  const s = servidor();
  s.rotas['POST /contas-a-pagar/{id}/pagamentos'] = () =>
    resposta(201, { pagamento: { ...PAGAMENTO, meio: 'DINHEIRO' }, conta: conta(), abrirGaveta: 'G3AAGfo=' });
  const u = await abrirConta(s);
  await clicar(u, 'Pagar');
  await screen.findByRole('option', { name: 'Balcão' });
  await clicar(u, 'Rever o pagamento');
  await clicar(u, 'Confirmar e pagar');
  await screen.findByRole('status');
  expect(s.impressos).toEqual(['G3AAGfo=']);
  expect(corpos(s, '/contas-a-pagar/c1/pagamentos')[0]).toMatchObject({ valor: '2210.00', meio: 'DINHEIRO', sessaoCaixa: 's1' });
});

it('pagar mais do que falta fica assinalado no valor', async () => {
  const s = servidor();
  s.rotas['POST /contas-a-pagar/{id}/pagamentos'] = () => recusa('PAGAMENTO_EXCEDE_SALDO', 409);
  const u = await abrirConta(s);
  await clicar(u, 'Pagar');
  await screen.findByRole('option', { name: 'Balcão' });
  await clicar(u, 'Rever o pagamento');
  await clicar(u, 'Confirmar e pagar');
  await screen.findByRole('alert');
  await clicar(u, 'Voltar');
  expect(screen.getByLabelText('Valor (MT)')).toHaveAccessibleDescription(MENSAGENS_ERRO.PAGAMENTO_EXCEDE_SALDO);
});

it('cancela com motivo, e a recusa aparece', async () => {
  const s = servidor();
  s.rotas['POST /contas-a-pagar/{id}/cancelamento'] = () => recusa('CONTA_COM_PAGAMENTOS', 409);
  const u = await abrirConta(s);
  await clicar(u, 'Cancelar conta');
  await preencher(u, { 'Motivo do cancelamento': 'Factura errada' });
  await clicar(u, 'Confirmar cancelamento');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.CONTA_COM_PAGAMENTOS);
  const fim = conta({ situacao: 'CANCELADA', cancelamento: { motivo: 'Factura errada', por: 'u1', porNome: 'Ana Admin', em: '2026-12-20T10:00:00.000Z' } });
  s.rotas['POST /contas-a-pagar/{id}/cancelamento'] = () => resposta(200, fim);
  s.rotas['GET /contas-a-pagar/{id}'] = () => resposta(200, fim);
  await clicar(u, 'Confirmar cancelamento');
  expect(await screen.findByText('Conta cancelada.')).toBeVisible();
  expect(screen.getByText(/20\/12\/26, 12:00, por Ana Admin: Factura errada/)).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Pagar' })).not.toBeInTheDocument();
  expect(corpos(s, '/contas-a-pagar/c1/cancelamento')[1]).toEqual({ motivo: 'Factura errada' });
});

it('a que nasceu de uma recepção paga-se, e não se cancela', async () => {
  await abrirConta(servidor({ c: conta({ recepcao: 'r1', documento: undefined }) }));
  expect(screen.getByText(/Nasceu de uma recepção/)).toBeVisible();
  expect(screen.getByRole('button', { name: 'Pagar' })).toBeEnabled();
  expect(screen.queryByRole('button', { name: 'Cancelar conta' })).not.toBeInTheDocument();
});

const DE_RECEPCAO = conta({ recepcao: 'r1', documento: undefined, pedido: { id: 'p9', numero: 'PC/2026/000009' } });

it('a que nasceu de uma recepção leva ao pedido', async () => {
  const s = servidor({ permissoes: [...TUDO, 'compras:ver'], c: DE_RECEPCAO });
  const u = await abrirConta(s);
  await u.click(screen.getByRole('link', { name: 'PC/2026/000009' }));
  await waitFor(() => expect(s.pedidos.map((p) => p.caminho)).toContain('/compras/pedidos/p9'));
});

it('quem não pode abrir pedidos vê o número, sem ligação', async () => {
  await abrirConta(servidor({ c: DE_RECEPCAO }));
  expect(screen.getByText('PC/2026/000009')).toBeVisible();
  expect(screen.queryByRole('link', { name: 'PC/2026/000009' })).not.toBeInTheDocument();
});

it('uma conta à mão não fala de pedido nenhum', async () => {
  await abrirConta(servidor({ permissoes: [...TUDO, 'compras:ver'] }));
  expect(screen.queryByText('Pedido de compra')).not.toBeInTheDocument();
});

it('uma linha de IVA toda a zero não chega a seguir', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Contas a pagar');
  await preencherConta(u);
  await u.click(screen.getByLabelText('Separar o IVA da factura'));
  await clicar(u, 'Rever a conta');
  expect(await screen.findByRole('alert')).toHaveTextContent('IVA, linha 1, Base: Indique a base, ou retire a linha.');
  expect(corpos(s, '/contas-a-pagar')).toEqual([]);
});

it('quem só vê não cria, não paga nem cancela', async () => {
  const s = servidor({ permissoes: ['fornecedores:ver'] });
  const u = await abrirArea(s, 'Contas a pagar');
  await screen.findByRole('link', { name: 'CP/2026/000001' });
  expect(screen.queryByRole('button', { name: 'Nova conta a pagar' })).not.toBeInTheDocument();
  await u.click(screen.getByRole('link', { name: 'CP/2026/000001' }));
  await screen.findByRole('heading', { level: 1, name: /^Conta a pagar/ });
  expect(screen.queryByRole('button', { name: /Pagar|Cancelar conta/ })).not.toBeInTheDocument();
});

it('com Compras em Leitura paga-se na mesma; com a Instalação em Leitura só se consulta', async () => {
  const s = servidor();
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ COMPRAS: 'LEITURA', INVENTARIO: 'LEITURA' }));
  const u = await abrirConta(s);
  expect(screen.getByRole('button', { name: 'Pagar' })).toBeEnabled();
  s.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await u.click(screen.getByRole('link', { name: 'Contas a pagar' }));
  await waitFor(() => expect(screen.getByRole('button', { name: 'Nova conta a pagar' })).toBeDisabled());
  await u.click(await screen.findByRole('link', { name: 'CP/2026/000001' }));
  await waitFor(() => expect(screen.getByRole('button', { name: 'Pagar' })).toBeDisabled());
  expect(screen.getByText(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA)).toBeVisible();
});

it('retirar uma linha do IVA não muda a taxa que se escolheu na seguinte', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Contas a pagar');
  await preencherConta(u);
  await u.click(screen.getByLabelText('Separar o IVA da factura'));
  await clicar(u, 'Juntar taxa');
  const dois = within(screen.getByRole('group', { name: 'IVA, linha 2' }));
  await u.selectOptions(dois.getByLabelText('Taxa'), '5%');
  await u.type(dois.getByLabelText('Base (MT)'), '1000');
  await clicar(u, 'Retirar a linha 1 do IVA');
  await clicar(u, 'Rever a conta');
  await clicar(u, 'Confirmar e registar');
  await waitFor(() => expect(corpos(s, '/contas-a-pagar')[0]).toMatchObject({ iva: { linhas: [{ taxa: '0.05', base: '1000' }] } }));
});

const FUTURA = /Pelo relógio deste computador, esta data é futura/;


it('uma factura com data futura pelo relógio do Posto segue com um aviso, e a recusa é a do servidor', async () => {
  const s = servidor();
  s.rotas['POST /contas-a-pagar'] = () => recusa('PEDIDO_INVALIDO', 400);
  const u = await abrirArea(s, 'Contas a pagar');
  await preencherConta(u);
  const data = screen.getByLabelText('Data da factura');
  expect(data).not.toHaveAccessibleDescription(FUTURA);
  await preencher(u, { 'Data da factura': diaMais(new Date().toISOString(), 1) });
  expect(data).toHaveAccessibleDescription(FUTURA);
  await clicar(u, 'Rever a conta');
  await clicar(u, 'Confirmar e registar');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PEDIDO_INVALIDO);
  expect(corpos(s, '/contas-a-pagar')).toHaveLength(1);
  expect(data).toHaveAccessibleDescription(FUTURA);
  expect(data).toBeValid();
});

it('um pagamento com data futura pelo relógio do Posto segue com um aviso, e a recusa é a do servidor', async () => {
  const s = servidor();
  s.rotas['POST /contas-a-pagar/{id}/pagamentos'] = () => recusa('PEDIDO_INVALIDO', 400);
  const u = await abrirConta(s);
  await clicar(u, 'Pagar');
  await screen.findByRole('option', { name: 'Balcão' });
  const data = screen.getByLabelText('Data do pagamento (hora de Maputo)');
  expect(data).not.toHaveAccessibleDescription(FUTURA);
  await preencher(u, { 'Data do pagamento (hora de Maputo)': `${diaMais(new Date().toISOString(), 1)}T08:00` });
  await clicar(u, 'Rever o pagamento');
  await clicar(u, 'Confirmar e pagar');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PEDIDO_INVALIDO);
  expect(corpos(s, '/contas-a-pagar/c1/pagamentos')).toHaveLength(1);
  expect(data).toHaveAccessibleDescription(FUTURA);
  expect(data).toBeValid();
});

it('o mês que conta é o da factura, e não o da emissão da conta', async () => {
  const c = conta({ documento: { numero: 'FT 77', data: '2026-11-19T22:00:00.000Z' } });
  await abrirConta(servidor({ c }));
  expect(screen.getByText(/o mês do documento já não aceitava lançamentos/)).toBeVisible();
});

it('recusado o pagamento porque outro Posto pagou primeiro, mostra a conta como ficou', async () => {
  const s = servidor();
  const u = await abrirConta(s);
  await clicar(u, 'Pagar');
  await screen.findByRole('option', { name: 'Balcão' });
  s.rotas['POST /contas-a-pagar/{id}/pagamentos'] = () => {
    s.rotas['GET /contas-a-pagar/{id}'] = () => resposta(200, conta({ pago: '2210.00', emFalta: '0.00', situacao: 'PAGA', pagamentos: [PAGAMENTO] }));
    return recusa('PAGAMENTO_EXCEDE_SALDO', 409);
  };
  await clicar(u, 'Rever o pagamento');
  await clicar(u, 'Confirmar e pagar');
  expect(await screen.findByText('Paga')).toBeVisible();
  expect(screen.getByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PAGAMENTO_EXCEDE_SALDO);
});

it('recusado o cancelamento porque outro Posto pagou primeiro, mostra a conta como ficou', async () => {
  const s = servidor();
  const u = await abrirConta(s);
  await clicar(u, 'Cancelar conta');
  await preencher(u, { 'Motivo do cancelamento': 'Factura errada' });
  s.rotas['POST /contas-a-pagar/{id}/cancelamento'] = () => {
    s.rotas['GET /contas-a-pagar/{id}'] = () => resposta(200, conta({ pago: '1000.00', emFalta: '1210.00', situacao: 'PARCIALMENTE_PAGA', pagamentos: [PAGAMENTO] }));
    return recusa('CONTA_COM_PAGAMENTOS', 409);
  };
  await clicar(u, 'Confirmar cancelamento');
  expect(await screen.findByText('Paga em parte')).toBeVisible();
  expect(screen.getByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.CONTA_COM_PAGAMENTOS);
});
