import { screen, waitFor, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, FACTURA, IMPRESSORA, JOSE, LICENCA_EM_LEITURA, TAXAS } from './testes/dados';
import { LICENCA_VALIDA, modulos, recusa, resposta, Simulador } from './testes/simulador';

const CONSUMIDOR_FINAL = '00000000-0000-4000-8000-000000000999';
const TUDO = [
  'faturacao:ver',
  'faturacao:contingencia:registar',
  'faturacao:fatura:pagar',
  'clientes:ver',
  'caixa:operar',
  'caixa:leitura',
];
const REGISTAR = 'Registar factura de contingência';

function servidor(permissoes = TUDO) {
  const simulador = new Simulador();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO', CAIXA: 'ACTIVO' }));
  simulador.rotas['GET /faturas'] = () => resposta(200, { itens: [FACTURA], total: 1 });
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE], total: 1 });
  simulador.rotas['GET /taxas'] = () => resposta(200, TAXAS);
  simulador.rotas['GET /terminais-pos'] = () =>
    resposta(200, { itens: [{ id: 't1', codigo: 'T1', nome: 'Caixa 1', activo: true, destePosto: true, caixaAberto: 's1' }] });
  simulador.rotas['POST /faturas/contingencia'] = (pedido) =>
    resposta(201, {
      ...FACTURA,
      id: (pedido.corpo as Esquemas['PedidoDeContingencia']).id,
      numero: 'A 123',
      contingencia: true,
    });
  comSessao(simulador, comPermissoes(permissoes));
  return simulador;
}

async function abrirFacturas(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Facturas' }));
  await screen.findByRole('rowheader', { name: FACTURA.numero });
  return utilizador;
}

async function abrirEcra(simulador: Simulador) {
  const utilizador = await abrirFacturas(simulador);
  await utilizador.click(screen.getByRole('button', { name: REGISTAR }));
  await screen.findByRole('heading', { level: 1, name: REGISTAR });
  return utilizador;
}

const pedidos = (simulador: Simulador) =>
  simulador.pedidos
    .filter((p) => p.caminho === '/faturas/contingencia')
    .map((p) => p.corpo as Esquemas['PedidoDeContingencia']);

async function copiarPapel(utilizador: UserEvent) {
  await preencher(utilizador, {
    'Número do papel': 'A 123',
    'Data do papel': '2026-03-10',
    Descrição: 'Areia',
    Quantidade: '2',
    'Preço unitário (MT)': '50',
    'Total do papel, com IVA (MT)': '116',
  });
}

async function escolherJose(utilizador: UserEvent) {
  await utilizador.type(screen.getByLabelText('Pesquisar cliente'), 'Jos');
  await utilizador.click(await screen.findByRole('button', { name: `Escolher ${JOSE.nome}` }));
}

const conferir = (utilizador: UserEvent) => utilizador.click(screen.getByRole('button', { name: 'Conferir' }));
const confirmar = (utilizador: UserEvent) =>
  utilizador.click(screen.getByRole('button', { name: 'Confirmar e registar' }));

it('sem a permissão não há como lá chegar', async () => {
  await abrirFacturas(servidor(['faturacao:ver']));
  expect(screen.queryByRole('button', { name: REGISTAR })).not.toBeInTheDocument();
});

it('em Leitura não se regista, e o relógio atrasado não impede', async () => {
  const simulador = servidor();
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await abrirFacturas(simulador);
  expect(screen.getByRole('button', { name: REGISTAR })).toBeDisabled();
});

it('com o relógio atrasado regista-se na mesma', async () => {
  const simulador = servidor();
  simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, relogioRecuado: true });
  await abrirFacturas(simulador);
  expect(screen.getByRole('button', { name: REGISTAR })).toBeEnabled();
});

it('copia a factura de um cliente, confere e regista; «Registar outra» mantém a data', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  expect(screen.getByText(/O stock não baixa/)).toBeVisible();
  await escolherJose(utilizador);
  await copiarPapel(utilizador);
  await conferir(utilizador);
  const caixa = screen.getByRole('alertdialog');
  expect(caixa).toHaveTextContent(/A 123/);
  expect(caixa).toHaveTextContent(/10\/03\/2026/);
  expect(caixa).toHaveTextContent(JOSE.nome);
  expect(caixa).toHaveTextContent(/116,00 MT/);
  expect(caixa).toHaveTextContent(/nota de crédito/);
  expect(pedidos(simulador)).toEqual([]);
  await confirmar(utilizador);
  expect(await screen.findByText('Factura A 123 registada.')).toBeVisible();
  expect(pedidos(simulador)).toEqual([
    {
      id: expect.stringMatching(/^[0-9a-f-]{36}$/),
      numero: 'A 123',
      cliente: JOSE.id,
      dataEmissao: '2026-03-10',
      dataVencimento: '2026-04-09',
      total: '116',
      linhas: [{ descricao: 'Areia', quantidade: '2', precoUnitario: '50', taxaIva: '0.16' }],
    },
  ]);
  await utilizador.click(screen.getByRole('button', { name: 'Registar outra' }));
  expect(screen.getByLabelText('Data do papel')).toHaveValue('2026-03-10');
  expect(screen.getByLabelText('Número do papel')).toHaveValue('');
  expect(screen.getByLabelText('Pesquisar cliente')).toHaveFocus();
  expect(screen.getByLabelText('Descrição')).toHaveValue('');
});

it('o Consumidor Final regista-se com o pagamento, que abre a gaveta', async () => {
  const simulador = servidor();
  simulador.impressora = IMPRESSORA;
  const registar = simulador.rotas['POST /faturas/contingencia'];
  simulador.rotas['POST /faturas/contingencia'] = async (pedido, id) => {
    const feita = await registar?.(pedido, id);
    return { estado: 201, corpo: { ...(feita?.corpo as Esquemas['Fatura']), abrirGaveta: 'G0A=' } };
  };
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Consumidor Final' }));
  await copiarPapel(utilizador);
  await screen.findByLabelText('Sessão de caixa');
  await conferir(utilizador);
  await confirmar(utilizador);
  await screen.findByText('Factura A 123 registada.');
  const [pedido] = pedidos(simulador);
  expect(pedido).toMatchObject({ cliente: CONSUMIDOR_FINAL, dataVencimento: '2026-03-10' });
  expect(pedido?.recebimentos).toEqual([
    {
      id: expect.stringMatching(/^[0-9a-f-]{36}$/),
      valor: '116',
      recebidoEm: expect.stringMatching(/Z$/),
      meio: 'DINHEIRO',
      sessaoCaixa: 's1',
    },
  ]);
  expect(Date.now() - Date.parse(pedido?.recebimentos?.[0]?.recebidoEm ?? '')).toBeLessThan(60_000);
  await waitFor(() => expect(simulador.impressos).toEqual(['G0A=']));
});

it('dois pagamentos seguem os dois, cada um com o seu valor', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Consumidor Final' }));
  await copiarPapel(utilizador);
  await utilizador.click(screen.getByRole('button', { name: 'Juntar pagamento' }));
  const [um, dois] = screen.getAllByRole('group', { name: /^Pagamento/ });
  await within(um as HTMLElement).findByLabelText('Sessão de caixa');
  await utilizador.type(within(um as HTMLElement).getByLabelText('Valor (MT)'), '100');
  await utilizador.type(within(dois as HTMLElement).getByLabelText('Valor (MT)'), '16');
  await conferir(utilizador);
  await confirmar(utilizador);
  await screen.findByText('Factura A 123 registada.');
  expect(pedidos(simulador)[0]?.recebimentos?.map((r) => r.valor)).toEqual(['100', '16']);
});

it('sem poder receber não há pagamentos, e o Consumidor Final não se regista', async () => {
  const simulador = servidor(TUDO.filter((p) => p !== 'faturacao:fatura:pagar'));
  const utilizador = await abrirEcra(simulador);
  expect(screen.queryByRole('button', { name: 'Juntar pagamento' })).not.toBeInTheDocument();
  await utilizador.click(screen.getByRole('button', { name: 'Consumidor Final' }));
  await copiarPapel(utilizador);
  await conferir(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent('não pode registar pagamentos');
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
});

it('sem resposta, repetir manda o mesmo pedido, também depois de sair do ecrã', async () => {
  const simulador = servidor();
  const registar = simulador.rotas['POST /faturas/contingencia'];
  simulador.rotas['POST /faturas/contingencia'] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  const utilizador = await abrirEcra(simulador);
  await escolherJose(utilizador);
  await copiarPapel(utilizador);
  await conferir(utilizador);
  await confirmar(utilizador);
  await screen.findByRole('alert');
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('button', { name: REGISTAR }));
  simulador.rotas['POST /faturas/contingencia'] = registar;
  await utilizador.click(await screen.findByRole('button', { name: 'Repetir' }));
  await screen.findByText('Factura A 123 registada.');
  const [primeiro, repetido] = pedidos(simulador);
  expect(repetido).toEqual(primeiro);
});

it.each([
  ['PAPEL_JA_REGISTADO', { fatura: FACTURA.id }, /Ver essa factura/],
  ['TOTAL_DIFERENTE_DO_PAPEL', { calculado: '117.00' }, /As linhas somam 117,00 MT/],
  ['PAGAMENTOS_NAO_BATEM_TOTAL', { total: '116.00' }, /O total é 116,00 MT/],
] as const)('a recusa %s diz o que fazer', async (codigo, detalhes, texto) => {
  const simulador = servidor();
  simulador.rotas['POST /faturas/contingencia'] = () =>
    resposta(409, { type: 'about:blank', title: codigo, status: 409, codigo, detalhes });
  const utilizador = await abrirEcra(simulador);
  await escolherJose(utilizador);
  await copiarPapel(utilizador);
  await conferir(utilizador);
  await confirmar(utilizador);
  const alerta = await screen.findByRole('alert');
  expect(alerta).toHaveTextContent(MENSAGENS_ERRO[codigo]);
  expect(alerta).toHaveTextContent(texto);
});

it('uma data futura não segue', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  await escolherJose(utilizador);
  await copiarPapel(utilizador);
  await preencher(utilizador, { 'Data do papel': '2999-01-01' });
  await conferir(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent('não pode ser futura');
});

it('na lista e no detalhe a factura do papel vem marcada, sem PDF nem talão', async () => {
  const simulador = servidor();
  simulador.rotas['GET /faturas'] = () => resposta(200, { itens: [{ ...FACTURA, contingencia: true }], total: 1 });
  simulador.rotas['GET /faturas/{id}'] = () => resposta(200, { ...FACTURA, contingencia: true });
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Facturas' }));
  const linha = await screen.findByRole('rowheader', { name: new RegExp(FACTURA.numero) });
  expect(linha).toHaveTextContent('Contingência');
  await utilizador.click(within(linha).getByRole('link'));
  expect(await screen.findByText(/o documento é o papel/)).toHaveTextContent('Contingência');
  expect(screen.queryByRole('button', { name: 'Abrir PDF' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: /Imprimir talão/ })).not.toBeInTheDocument();
});

it.each([
  ['do Consumidor Final', CONSUMIDOR_FINAL, 0],
  ['de um cliente', JOSE.id, 1],
])('numa factura %s, só se oferece o que o servidor aceita', async (_, cliente, quantos) => {
  const simulador = servidor([...TUDO, 'faturacao:leitura', 'faturacao:fatura:gerir', 'faturacao:nc:emitir', 'faturacao:nd:emitir']);
  simulador.rotas['GET /faturas/{id}'] = () => resposta(200, { ...FACTURA, cliente });
  simulador.rotas['GET /notas-credito'] = () => resposta(200, { itens: [], total: 0 });
  simulador.rotas['GET /faturas/{id}/recebimentos'] = () =>
    resposta(200, {
      itens: [{ id: 'r1', valor: '10.00', meio: 'MPESA', recebidoEm: '2026-03-10T10:00:00Z', lancamento: 'l1', autor: 'u1', anulado: false }],
    });
  const utilizador = await abrirFacturas(simulador);
  await utilizador.click(screen.getByRole('link', { name: FACTURA.numero }));
  expect(await screen.findByRole('button', { name: 'Emitir nota de crédito' })).toBeVisible();
  expect(screen.queryAllByRole('button', { name: 'Emitir nota de débito' })).toHaveLength(quantos);
  expect(screen.queryAllByRole('button', { name: /^Anular recebimento/ })).toHaveLength(quantos);
});

it('se o id já tem factura, há ligação para ela e começa-se outra com outro id', async () => {
  const simulador = servidor();
  const registar = simulador.rotas['POST /faturas/contingencia'];
  simulador.rotas['POST /faturas/contingencia'] = () => recusa('FATURA_JA_EMITIDA', 409);
  const utilizador = await abrirEcra(simulador);
  await escolherJose(utilizador);
  await copiarPapel(utilizador);
  await conferir(utilizador);
  await confirmar(utilizador);
  expect(await screen.findByRole('link', { name: 'Ver a factura já registada' })).toBeVisible();
  simulador.rotas['POST /faturas/contingencia'] = registar;
  await utilizador.click(screen.getByRole('button', { name: 'Registar como outra' }));
  await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
  await conferir(utilizador);
  await confirmar(utilizador);
  await screen.findByText('Factura A 123 registada.');
  const [primeiro, segundo] = pedidos(simulador);
  expect(segundo?.id).not.toBe(primeiro?.id);
});

it('uma repetição recusada de vez deixa voltar ao formulário', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas/contingencia'] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  const utilizador = await abrirEcra(simulador);
  await escolherJose(utilizador);
  await copiarPapel(utilizador);
  await conferir(utilizador);
  await confirmar(utilizador);
  await screen.findByRole('alert');
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('button', { name: REGISTAR }));
  simulador.rotas['POST /faturas/contingencia'] = () => recusa('PAPEL_JA_REGISTADO', 409);
  await utilizador.click(await screen.findByRole('button', { name: 'Repetir' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Voltar ao formulário' }));
  expect(screen.getByLabelText('Número do papel')).toBeVisible();
});

const INVALIDOS = ['116 MT', '1.234,56', '12,345'];
const DINHEIRO = 'Até 12 algarismos e 2 casas decimais.';

it.each(INVALIDOS)('o total «%s» assinala-se no campo, sem conferência', async (total) => {
  const utilizador = await abrirEcra(servidor());
  await escolherJose(utilizador);
  await copiarPapel(utilizador);
  await preencher(utilizador, { 'Total do papel, com IVA (MT)': total });
  await conferir(utilizador);
  await waitFor(() => expect(screen.getByLabelText('Total do papel, com IVA (MT)')).toHaveAccessibleDescription(DINHEIRO));
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
});

it.each(INVALIDOS)('o pagamento «%s» assinala-se no campo, sem conferência', async (valor) => {
  const utilizador = await abrirEcra(servidor());
  await utilizador.click(screen.getByRole('button', { name: 'Consumidor Final' }));
  await copiarPapel(utilizador);
  await screen.findByLabelText('Sessão de caixa');
  await utilizador.type(screen.getByLabelText('Valor (MT)'), valor);
  await conferir(utilizador);
  await waitFor(() => expect(screen.getByLabelText('Valor (MT)')).toHaveAccessibleDescription(new RegExp(DINHEIRO)));
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
});

it('a conferência diz quando vence e, sem pagamento, que fica por receber', async () => {
  const utilizador = await abrirEcra(servidor());
  await escolherJose(utilizador);
  await copiarPapel(utilizador);
  await conferir(utilizador);
  const caixa = screen.getByRole('alertdialog');
  expect(caixa).toHaveTextContent('Vence a 09/04/2026');
  expect(caixa).toHaveTextContent('Sem pagamento: fica por receber 116,00 MT.');
  await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
  await utilizador.click(screen.getByRole('button', { name: 'Mudar de cliente' }));
  await utilizador.click(screen.getByRole('button', { name: 'Consumidor Final' }));
  await conferir(utilizador);
  expect(screen.getByRole('alertdialog')).toHaveTextContent('Vence a 10/03/2026');
  expect(screen.getByRole('alertdialog')).toHaveTextContent('Recebido agora: 116,00 MT');
});

it('na dúvida, voltar e conferir outra vez manda os mesmos pagamentos', async () => {
  const simulador = servidor();
  const registar = simulador.rotas['POST /faturas/contingencia'];
  simulador.rotas['POST /faturas/contingencia'] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Consumidor Final' }));
  await copiarPapel(utilizador);
  await screen.findByLabelText('Sessão de caixa');
  await conferir(utilizador);
  await confirmar(utilizador);
  await screen.findByRole('alert');
  await new Promise((resolver) => setTimeout(resolver, 5));
  simulador.rotas['POST /faturas/contingencia'] = registar;
  await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
  await conferir(utilizador);
  await confirmar(utilizador);
  await screen.findByText('Factura A 123 registada.');
  const [primeiro, segundo] = pedidos(simulador);
  expect(segundo).toEqual(primeiro);
});

it('«Juntar linha» leva o foco à linha nova', async () => {
  const utilizador = await abrirEcra(servidor());
  await utilizador.click(screen.getByRole('button', { name: 'Juntar linha' }));
  const nova = screen.getByRole('group', { name: 'Linha 2' });
  expect(nova.contains(document.activeElement)).toBe(true);
  expect(document.activeElement?.tagName).toBe('INPUT');
});

it('só o pagamento em branco é assinalado; com um só, diz-se que vale o total', async () => {
  const utilizador = await abrirEcra(servidor());
  await utilizador.click(screen.getByRole('button', { name: 'Consumidor Final' }));
  await copiarPapel(utilizador);
  expect(screen.getByLabelText('Valor (MT)')).toHaveAccessibleDescription('Em branco, vale o total do papel.');
  await utilizador.click(screen.getByRole('button', { name: 'Juntar pagamento' }));
  const [um, dois] = screen.getAllByRole('group', { name: /^Pagamento/ }) as [HTMLElement, HTMLElement];
  await within(um).findByLabelText('Sessão de caixa');
  await utilizador.type(within(um).getByLabelText('Valor (MT)'), '100');
  expect(screen.queryByText('Em branco, vale o total do papel.')).not.toBeInTheDocument();
  await conferir(utilizador);
  await waitFor(() => expect(within(dois).getByLabelText('Valor (MT)')).toHaveAttribute('aria-invalid', 'true'));
  expect(within(um).getByLabelText('Valor (MT)')).not.toHaveAttribute('aria-invalid');
  expect(screen.getByRole('alert')).toHaveTextContent('Pagamento 2, Valor: Indique o valor deste pagamento.');
});
