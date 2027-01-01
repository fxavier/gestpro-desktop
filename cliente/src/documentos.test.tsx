import { screen, within, act } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { CONSUMIDOR_FINAL, MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, FACTURA, JOSE, LICENCA_EM_LEITURA, TAXAS, IMPRESSORA } from './testes/dados';
import { modulos, recusa, resposta, Simulador, adiada } from './testes/simulador';

const VER = ['faturacao:ver', 'faturacao:leitura', 'clientes:ver'];
const TUDO = [
  ...VER,
  'faturacao:exportar',
  'faturacao:fatura:pagar',
  'faturacao:fatura:gerir',
  'faturacao:nc:emitir',
  'faturacao:nc:liquidar',
  'faturacao:nc:cancelar',
  'faturacao:nd:emitir',
  'faturacao:nd:liquidar',
  'faturacao:nd:cancelar',
  'caixa:operar',
  'caixa:leitura',
  'financas:banca:escrita',
  'financas:banca:contas:leitura',
];

const F: Esquemas['Fatura'] = { ...FACTURA, emAberto: '6381.80' };
const LINHA: Esquemas['LinhaDeFatura'] = {
  descricao: 'Cimento 50 kg',
  quantidade: '1.0000',
  precoUnitario: '485.50',
  desconto: '0.00',
  taxaIva: '0.16',
  subtotal: '485.50',
  iva: '77.68',
  total: '563.18',
};
const SESSAO: Esquemas['SessaoDeCaixa'] = {
  id: 's1',
  numero: 'CX/2026/000001',
  terminal: 't1',
  responsavel: 'u1',
  estado: 'ABERTA',
  abertaEm: '2026-03-10T07:00:00.000Z',
  fundoInicial: '100.00',
  totalEntradas: '0.00',
  totalSaidas: '0.00',
  esperado: '100.00',
};
const RECEBIMENTO: Esquemas['Recebimento'] = {
  id: 'r1',
  valor: '100.00',
  recebidoEm: '2026-03-12T10:00:00.000Z',
  meio: 'DINHEIRO',
  sessaoCaixa: 's1',
  lancamento: 'l1',
  autor: 'u1',
  anulado: false,
};
const NC: Esquemas['NotaDeCredito'] = {
  id: 'n1',
  numero: 'NC/2026/000001',
  fatura: F.id,
  faturaNumero: F.numero,
  clienteNome: JOSE.nome,
  cliente: JOSE.id,
  clienteNuit: JOSE.nuit,
  dataEmissao: '2026-03-12T10:00:00.000Z',
  motivo: 'Devolução de sacos',
  subtotal: '485.50',
  ivaTotal: '77.68',
  total: '563.18',
  estado: 'EMITIDA',
  hash: 'abc',
  lancamento: 'l2',
  linhas: [LINHA],
  liquidacoes: [],
};
const ND: Esquemas['NotaDeDebito'] = {
  id: 'd1',
  numero: 'ND/2026/000001',
  clienteNome: JOSE.nome,
  cliente: JOSE.id,
  clienteNuit: JOSE.nuit,
  dataEmissao: '2026-03-12T10:00:00.000Z',
  motivo: 'Juros de Fevereiro',
  natureza: 'JUROS_MORA',
  contaCredito: '781',
  subtotal: '100.00',
  ivaTotal: '16.00',
  total: '116.00',
  estado: 'EMITIDA',
  hash: 'def',
  lancamento: 'l3',
  linhas: [LINHA],
};

function servidor(permissoes = TUDO) {
  const simulador = new Simulador();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO', CAIXA: 'ACTIVO' }));
  simulador.rotas['GET /faturas'] = () => resposta(200, { itens: [F], total: 1 });
  simulador.rotas['GET /faturas/{id}'] = () => resposta(200, F);
  simulador.rotas['GET /faturas/{id}/recebimentos'] = () => resposta(200, { itens: [RECEBIMENTO] });
  simulador.rotas['POST /faturas/{id}/recebimentos'] = () => resposta(201, RECEBIMENTO);
  simulador.rotas['POST /recebimentos/{id}/anulacao'] = () => resposta(200, { ...RECEBIMENTO, anulado: true });
  simulador.rotas['GET /terminais-pos'] = () =>
    resposta(200, {
      itens: [
        { id: 't1', codigo: 'T1', nome: 'Balcão', activo: true, caixaAberto: SESSAO.id, destePosto: true },
        { id: 't2', codigo: 'T2', nome: 'De outro Posto', activo: true, caixaAberto: 's2', destePosto: false },
        { id: 't3', codigo: 'T3', nome: 'Fechado', activo: true, destePosto: true },
      ],
    });
  simulador.rotas['GET /contas-bancarias'] = () =>
    resposta(200, {
      itens: [
        { id: 'b1', activa: true, nome: 'BIM', tipo: 'BANCO', conta: '121' },
        { id: 'b2', activa: true, nome: 'M-Pesa', tipo: 'CARTEIRA_MOVEL', conta: '122' },
      ],
    });
  simulador.rotas['GET /taxas'] = () => resposta(200, TAXAS);
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE], total: 1 });
  simulador.rotas['GET /notas-credito'] = () => resposta(200, { itens: [NC], total: 1 });
  simulador.rotas['POST /notas-credito'] = () => resposta(201, NC);
  simulador.rotas['GET /notas-credito/{id}'] = () => resposta(200, NC);
  simulador.rotas['GET /notas-credito/{id}/pdf'] = () => resposta(200);
  simulador.rotas['POST /notas-credito/{id}/liquidacao'] = () => resposta(200, { ...NC, estado: 'LIQUIDADA' });
  simulador.rotas['POST /notas-credito/{id}/cancelamento'] = () => resposta(200, { ...NC, estado: 'CANCELADA' });
  simulador.rotas['GET /notas-debito'] = () => resposta(200, { itens: [ND], total: 1 });
  simulador.rotas['POST /notas-debito'] = () => resposta(201, ND);
  simulador.rotas['GET /notas-debito/{id}'] = () => resposta(200, ND);
  simulador.rotas['GET /notas-debito/{id}/pdf'] = () => resposta(200);
  simulador.rotas['POST /notas-debito/{id}/recebimentos'] = () => resposta(201, RECEBIMENTO);
  simulador.rotas['POST /notas-debito/{id}/cancelamento'] = () => resposta(200, { ...ND, estado: 'CANCELADA' });
  simulador.rotas['GET /faturacao/documentos-do-mes'] = () =>
    resposta(200, {
      itens: [
        {
          id: NC.id,
          tipo: 'NOTA_CREDITO',
          numero: NC.numero,
          refere: F.numero,
          dataEmissao: NC.dataEmissao,
          clienteNome: JOSE.nome,
          clienteNuit: JOSE.nuit,
          subtotal: '485.50',
          ivaTotal: '77.68',
          total: '563.18',
          hash: 'abc',
          cancelado: true,
          contingencia: true,
          canceladoEm: '2026-04-02T10:00:00.000Z',
          bases: [{ taxaIva: '0.16', base: '485.50', iva: '77.68' }],
        },
      ],
      total: 1,
    });
  comSessao(simulador, comPermissoes(permissoes));
  return simulador;
}

async function abrirEm(simulador: Simulador, area: string) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: area }));
  expect(await screen.findByRole('heading', { level: 1, name: area })).toHaveFocus();
  return utilizador;
}

async function abrirFactura(simulador: Simulador) {
  const utilizador = await abrirEm(simulador, 'Facturas');
  await utilizador.click(await screen.findByRole('link', { name: F.numero }));
  await screen.findByRole('heading', { level: 1, name: `Factura ${F.numero}` });
  return utilizador;
}

const enviados = (simulador: Simulador, caminho: string) =>
  simulador.pedidos.filter((p) => p.metodo === 'POST' && p.caminho === caminho).map((p) => p.corpo as Record<string, unknown>);

const cair = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
const clicar = async (utilizador: UserEvent, nome: string) => utilizador.click(await screen.findByRole('button', { name: nome }));
const escolher = async (utilizador: UserEvent, rotulo: string, valor: string) =>
  utilizador.selectOptions(await screen.findByLabelText(rotulo), valor);

it('recebe em dinheiro na sessão de caixa aberta; repetir manda o mesmo pedido', async () => {
  const simulador = servidor();
  const utilizador = await abrirFactura(simulador);
  await clicar(utilizador, 'Receber');
  expect(screen.getByLabelText('Valor (MT)')).toHaveValue('6381,80');
  await escolher(utilizador, 'Meio de pagamento', 'DINHEIRO');
  const caixas = within(await screen.findByLabelText('Sessão de caixa'));
  expect(caixas.getAllByRole('option').map((o) => o.textContent)).toEqual(['Balcão']);
  simulador.rotas['POST /faturas/{id}/recebimentos'] = cair;
  await clicar(utilizador, 'Registar recebimento');
  await screen.findByRole('alert');
  simulador.rotas['POST /faturas/{id}/recebimentos'] = () => resposta(201, RECEBIMENTO);
  await clicar(utilizador, 'Registar recebimento');
  expect(await screen.findByRole('status')).toHaveTextContent('Recebimento registado.');
  const [primeiro, repetido] = enviados(simulador, `/faturas/${F.id}/recebimentos`);
  expect(repetido).toEqual(primeiro);
  expect(primeiro).toEqual({
    id: expect.any(String),
    valor: '6381.80',
    recebidoEm: expect.stringMatching(/^\d{4}-.*Z$/),
    meio: 'DINHEIRO',
    sessaoCaixa: 's1',
  });
});

it('recebe por carteira móvel: só as carteiras, e a recusa fica no campo', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas/{id}/recebimentos'] = () => recusa('PAGAMENTO_EXCEDE_SALDO', 409);
  simulador.rotas['GET /notas-credito'] = () => resposta(200, { itens: [], total: 0 });
  const utilizador = await abrirFactura(simulador);
  await clicar(utilizador, 'Receber');
  await escolher(utilizador, 'Meio de pagamento', 'MPESA');
  expect(within(await screen.findByLabelText('Conta bancária')).getAllByRole('option').map((o) => o.textContent)).toEqual(['M-Pesa']);
  await clicar(utilizador, 'Registar recebimento');
  await screen.findByRole('alert');
  expect(screen.getByLabelText('Valor (MT)')).toHaveAccessibleDescription(MENSAGENS_ERRO.PAGAMENTO_EXCEDE_SALDO);
  expect(enviados(simulador, `/faturas/${F.id}/recebimentos`)[0]).toMatchObject({ contaBancaria: 'b2' });
});

it('sem o Caixa não se oferece dinheiro', async () => {
  const simulador = servidor(TUDO.filter((p) => !p.startsWith('caixa:')));
  const utilizador = await abrirFactura(simulador);
  await clicar(utilizador, 'Receber');
  expect(within(screen.getByLabelText('Meio de pagamento')).queryByRole('option', { name: 'Dinheiro' })).not.toBeInTheDocument();
});

it('anula um recebimento em dinheiro, a sair da sessão indicada', async () => {
  const simulador = servidor();
  const utilizador = await abrirFactura(simulador);
  await utilizador.click(await screen.findByRole('button', { name: /^Anular recebimento/ }));
  await preencher(utilizador, { 'Motivo da anulação': 'Engano no valor' });
  await screen.findByRole('option', { name: 'Balcão' });
  await clicar(utilizador, 'Confirmar anulação');
  expect(await screen.findByRole('status')).toHaveTextContent('Recebimento anulado.');
  expect(enviados(simulador, '/recebimentos/r1/anulacao')[0]).toEqual({ motivo: 'Engano no valor', sessaoCaixa: 's1' });
});

const NAO_COBRADO = 'O dinheiro nunca chegou a entrar';

async function abrirAnulacao(meio: Esquemas['Recebimento']['meio']) {
  const simulador = servidor();
  simulador.rotas['GET /faturas/{id}'] = () => resposta(200, { ...F, emAberto: '58.00' });
  simulador.rotas['GET /faturas/{id}/recebimentos'] = () => resposta(200, { itens: [{ ...RECEBIMENTO, meio, sessaoCaixa: undefined }] });
  const utilizador = await abrirFactura(simulador);
  await utilizador.click(await screen.findByRole('button', { name: /^Anular recebimento/ }));
  return { simulador, utilizador };
}

it.each(['CHEQUE', 'TRANSFERENCIA'] as const)('%s que não foi cobrado: explica o efeito no saldo e anula-se como tal', async (meio) => {
  const { simulador, utilizador } = await abrirAnulacao(meio);
  expect(screen.getByText(/ficam em aberto 158,00 MT/)).toBeVisible();
  expect(screen.getByText(/já devolveu dinheiro.*esse valor também fica em dívida/)).toHaveTextContent('se os outros recebimentos não chegarem para o que devolveu');
  await utilizador.click(screen.getByLabelText(new RegExp(NAO_COBRADO)));
  await preencher(utilizador, { 'Motivo da anulação': 'Voltou para trás' });
  await clicar(utilizador, 'Confirmar anulação');
  expect(await screen.findByText('Recebimento anulado.')).toBeVisible();
  expect(enviados(simulador, '/recebimentos/r1/anulacao')).toEqual([{ motivo: 'Voltou para trás', naoCobrado: true }]);
});

it('um cheque anulado por engano não segue como não cobrado', async () => {
  const { simulador, utilizador } = await abrirAnulacao('CHEQUE');
  await preencher(utilizador, { 'Motivo da anulação': 'Engano no valor' });
  await clicar(utilizador, 'Confirmar anulação');
  await screen.findByText('Recebimento anulado.');
  expect(enviados(simulador, '/recebimentos/r1/anulacao')).toEqual([{ motivo: 'Engano no valor' }]);
});

it.each(['DINHEIRO', 'MPESA', 'EMOLA'] as const)('%s não tem a opção de não cobrado', async (meio) => {
  await abrirAnulacao(meio);
  expect(screen.getByLabelText('Motivo da anulação')).toBeVisible();
  expect(screen.queryByLabelText(new RegExp(NAO_COBRADO))).not.toBeInTheDocument();
});

it('do Consumidor Final não se anula, e diz-se como se corrige', async () => {
  const simulador = servidor();
  simulador.rotas['GET /faturas/{id}'] = () => resposta(200, { ...F, cliente: CONSUMIDOR_FINAL });
  await abrirFactura(simulador);
  expect(await screen.findByText(/recebimento do Consumidor Final não se anula.*nota de crédito/)).toBeVisible();
  expect(screen.queryByRole('button', { name: /^Anular recebimento/ })).not.toBeInTheDocument();
});

it('a lista distingue o que não foi cobrado', async () => {
  const simulador = servidor();
  simulador.rotas['GET /faturas/{id}/recebimentos'] = () =>
    resposta(200, { itens: [{ ...RECEBIMENTO, meio: 'CHEQUE', anulado: true, naoCobrado: true, motivoAnulacao: 'Sem cobertura' }] });
  await abrirFactura(simulador);
  expect(await screen.findByText('Anulado, não foi cobrado: Sem cobertura')).toBeVisible();
});

it('emite uma nota de crédito por linha, com confirmação, e repete com o mesmo pedido', async () => {
  const simulador = servidor();
  const utilizador = await abrirFactura(simulador);
  await clicar(utilizador, 'Emitir nota de crédito');
  await preencher(utilizador, { Motivo: 'Devolução', 'Quantidade a creditar, linha 2 (Livro escolar)': '1' });
  simulador.rotas['POST /notas-credito'] = () =>
    recusa('PEDIDO_INVALIDO', 400, { 'linhas[0].quantidade': 'Demasiado.' });
  await clicar(utilizador, 'Rever a nota de crédito');
  await clicar(utilizador, 'Confirmar e emitir');
  // A recusa do servidor conta as linhas do pedido: volta à linha da factura.
  expect(await screen.findByRole('alert')).toHaveTextContent('Linha 2, Quantidade: Demasiado.');
  simulador.rotas['POST /notas-credito'] = cair;
  await clicar(utilizador, 'Confirmar e emitir');
  expect(await screen.findByText(/Não se sabe se o documento foi emitido/)).toBeVisible();
  simulador.rotas['POST /notas-credito'] = () => resposta(201, NC);
  await clicar(utilizador, 'Confirmar e emitir');
  expect(await screen.findByRole('heading', { level: 1, name: `Nota de crédito ${NC.numero}` })).toHaveFocus();
  const pedidos = enviados(simulador, '/notas-credito');
  expect(pedidos).toHaveLength(3);
  expect(pedidos[2]).toEqual(pedidos[1]);
  expect(pedidos[2]).toEqual({
    id: pedidos[0]?.id,
    fatura: F.id,
    motivo: 'Devolução',
    dataEmissao: expect.any(String),
    linhas: [{ ordem: 1, quantidade: '1' }],
  });
});

it('liquida uma nota de crédito: pede o meio quando há o que devolver; abre o PDF', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Notas de crédito');
  await utilizador.click(await screen.findByRole('link', { name: NC.numero }));
  await clicar(utilizador, 'Abrir PDF');
  expect(simulador.pedidos.at(-1)?.caminho).toBe('/notas-credito/n1/pdf');
  simulador.rotas['POST /notas-credito/{id}/liquidacao'] = () =>
    resposta(409, { type: 'about:blank', title: 'x', status: 409, codigo: 'DEVOLUCAO_SEM_MEIO', detalhes: { aDevolver: '63.18' } });
  await clicar(utilizador, 'Liquidar');
  await clicar(utilizador, 'Confirmar liquidação');
  expect(await screen.findByRole('alert')).toHaveTextContent('A devolver: 63,18 MT.');
  await escolher(utilizador, 'Meio de pagamento', 'TRANSFERENCIA');
  await screen.findByRole('option', { name: 'BIM' });
  simulador.rotas['POST /notas-credito/{id}/liquidacao'] = () => resposta(200, { ...NC, estado: 'LIQUIDADA' });
  await clicar(utilizador, 'Confirmar liquidação');
  await screen.findByRole('status');
  expect(enviados(simulador, '/notas-credito/n1/liquidacao')).toEqual([{}, { meio: 'TRANSFERENCIA', contaBancaria: 'b1' }]);
});

it('cancela uma nota de crédito com motivo', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Notas de crédito');
  await utilizador.click(await screen.findByRole('link', { name: NC.numero }));
  await clicar(utilizador, 'Cancelar nota');
  await preencher(utilizador, { 'Motivo do cancelamento': 'Emitida por engano' });
  await clicar(utilizador, 'Confirmar cancelamento');
  await screen.findByRole('status');
  expect(enviados(simulador, '/notas-credito/n1/cancelamento')).toEqual([{ motivo: 'Emitida por engano' }]);
});

it('emite uma nota de débito e recebe-a pelo total', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Notas de débito');
  await clicar(utilizador, 'Nova nota de débito');
  await preencher(utilizador, { 'Pesquisar cliente': 'José' });
  await clicar(utilizador, `Escolher ${JOSE.nome}`);
  await escolher(utilizador, 'Natureza', 'JUROS_MORA');
  await preencher(utilizador, { Motivo: 'Juros', Descrição: 'Juros de mora', Quantidade: '1', 'Preço unitário (MT)': '100' });
  await clicar(utilizador, 'Rever a nota de débito');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent('116,00');
  await clicar(utilizador, 'Confirmar e emitir');
  await screen.findByRole('heading', { level: 1, name: `Nota de débito ${ND.numero}` });
  expect(enviados(simulador, '/notas-debito')[0]).toEqual({
    id: expect.any(String),
    cliente: JOSE.id,
    natureza: 'JUROS_MORA',
    motivo: 'Juros',
    dataEmissao: expect.any(String),
    linhas: [{ descricao: 'Juros de mora', quantidade: '1', precoUnitario: '100', desconto: '0', taxaIva: '0.16' }],
  });

  await clicar(utilizador, 'Receber');
  expect(screen.getByLabelText('Valor (MT)')).toHaveAttribute('readonly');
  await escolher(utilizador, 'Meio de pagamento', 'CHEQUE');
  await screen.findByRole('option', { name: 'BIM' });
  await clicar(utilizador, 'Registar recebimento');
  await screen.findByRole('status');
  expect(enviados(simulador, '/notas-debito/d1/recebimentos')[0]).toMatchObject({ valor: '116.00', meio: 'CHEQUE', contaBancaria: 'b1' });
});

it('sem permissão não há acções', async () => {
  await abrirFactura(servidor(VER));
  await screen.findByRole('table', { name: 'Recebimentos' });
  for (const nome of ['Receber', 'Emitir nota de crédito', 'Emitir nota de débito']) {
    expect(screen.queryByRole('button', { name: nome })).not.toBeInTheDocument();
  }
});

it('em Leitura não se recebe nem se emite, e o ecrã diz porquê', async () => {
  const simulador = servidor(VER);
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'LEITURA' }));
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await abrirFactura(simulador);
  for (const nome of ['Receber', 'Emitir nota de crédito', 'Emitir nota de débito']) {
    expect(await screen.findByRole('button', { name: nome })).toBeDisabled();
  }
  expect(screen.getByText(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA, { selector: 'p' })).toBeVisible();
});

it('os documentos do mês pedem o mês e mostram as bases por taxa', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Documentos do mês');
  const campo = screen.getByLabelText('Mês');
  await utilizador.clear(campo);
  await utilizador.type(campo, '2026-03');
  const tabela = await screen.findByRole('table', { name: 'Documentos do mês' });
  expect(tabela).toHaveTextContent(/Nota de crédito.*NC\/2026\/000001.*Contingência.*563,18.*16%.*485,50.*Cancelado/);
  expect(simulador.pedidos.at(-1)?.caminho).toBe('/faturacao/documentos-do-mes?mes=2026-03');
});

it('o CSV do mês guarda-se e diz que não é o ficheiro da AT', async () => {
  const simulador = servidor();
  const guardado = '/home/ana/Transferências/gestpro-documentos-2026-03-nao-oficial-1.csv';
  simulador.rotas['GET /faturacao/documentos-do-mes/csv'] = () => Promise.resolve({ estado: 200, corpo: { ficheiro: guardado } });
  const utilizador = await abrirEm(simulador, 'Documentos do mês');
  const campo = screen.getByLabelText('Mês');
  await utilizador.clear(campo);
  await utilizador.type(campo, '2026-03');
  expect(screen.getByText(/Não é o ficheiro oficial da AT/)).toBeVisible();
  const muda = screen.getByText(/^O mês ainda pode mudar/);
  expect(muda).toHaveTextContent('emitir um documento com data desse mês');
  expect(muda).toHaveTextContent('registar uma factura de contingência com data desse mês');
  expect(muda).toHaveTextContent('cancelar, mesmo noutro mês, uma nota de crédito ou de débito dele, que passa a ter efeito 0');
  await clicar(utilizador, 'Guardar para o contabilista (CSV)');
  expect(await screen.findByText(guardado, { exact: false })).toHaveAttribute('role', 'status');
  expect(simulador.pedidos.at(-1)).toMatchObject({ metodo: 'GET', caminho: '/faturacao/documentos-do-mes/csv?mes=2026-03' });

  simulador.rotas['GET /faturacao/documentos-do-mes/csv'] = () => recusa('SEM_PERMISSAO', 403);
  await clicar(utilizador, 'Guardar para o contabilista (CSV)');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SEM_PERMISSAO);
  expect(screen.queryByText(guardado, { exact: false })).not.toBeInTheDocument();
});

const IMPULSO = 'aW1w';

it('receber em numerário e anular o recebimento abrem a gaveta', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas/{id}/recebimentos'] = () => resposta(201, { ...RECEBIMENTO, abrirGaveta: IMPULSO });
  simulador.rotas['POST /recebimentos/{id}/anulacao'] = () => resposta(200, { ...RECEBIMENTO, anulado: true, abrirGaveta: 'b3V0cm8=' });
  const utilizador = await abrirFactura(simulador);
  await clicar(utilizador, 'Receber');
  await escolher(utilizador, 'Meio de pagamento', 'DINHEIRO');
  await screen.findByRole('option', { name: 'Balcão' });
  await clicar(utilizador, 'Registar recebimento');
  await screen.findByText('Recebimento registado.');
  expect(simulador.impressos).toEqual([IMPULSO]);
  await utilizador.click(await screen.findByRole('button', { name: /^Anular recebimento/ }));
  await preencher(utilizador, { 'Motivo da anulação': 'Engano no valor' });
  await screen.findByRole('option', { name: 'Balcão' });
  await clicar(utilizador, 'Confirmar anulação');
  await screen.findByText('Recebimento anulado.');
  expect(simulador.impressos).toEqual([IMPULSO, 'b3V0cm8=']);
});

it('liquidar uma nota de crédito que devolve numerário abre a gaveta', async () => {
  const simulador = servidor();
  simulador.rotas['POST /notas-credito/{id}/liquidacao'] = () => resposta(200, { ...NC, estado: 'LIQUIDADA', abrirGaveta: IMPULSO });
  const utilizador = await abrirEm(simulador, 'Notas de crédito');
  await utilizador.click(await screen.findByRole('link', { name: NC.numero }));
  await clicar(utilizador, 'Liquidar');
  await clicar(utilizador, 'Confirmar liquidação');
  await screen.findByText('Nota de crédito liquidada.');
  expect(simulador.impressos).toEqual([IMPULSO]);
});

it.each([
  ['Notas de crédito', NC.numero, 'POST /notas-credito/{id}/impressoes', `/notas-credito/${NC.id}/impressoes`],
  ['Notas de débito', ND.numero, 'POST /notas-debito/{id}/impressoes', `/notas-debito/${ND.id}/impressoes`],
] as const)('em «%s» imprime-se o talão da nota', async (area, numero, rota, caminho) => {
  const simulador = servidor();
  simulador.impressora = IMPRESSORA;
  simulador.rotas[rota] = () => resposta(201, { id: 'i1', segundaVia: false, conteudo: 'bm90YQ==' });
  simulador.rotas['PUT /impressoes/{id}/resultado'] = () => resposta(204);
  const utilizador = await abrirEm(simulador, area);
  await utilizador.click(await screen.findByRole('link', { name: numero }));
  await clicar(utilizador, 'Imprimir talão');
  expect(await screen.findByText('Talão impresso.')).toBeVisible();
  expect(simulador.impressos).toEqual(['bm90YQ==']);
  expect(simulador.pedidos.some((p) => p.metodo === 'POST' && p.caminho === caminho)).toBe(true);
  expect(screen.getByRole('button', { name: 'Abrir PDF' })).toHaveAccessibleDescription(/2\.ª via/);
});

/** O jsdom não mede posições: o que não pode descer vem antes no documento. */
const antes = (primeiro: Element, segundo: Element) =>
  expect(primeiro.compareDocumentPosition(segundo) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

it('na factura, o que se faz vem antes das listas que chegam depois', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['GET /faturas/{id}/recebimentos'] = () => lenta.promessa;
  await abrirFactura(simulador);
  const receber = await screen.findByRole('button', { name: 'Receber' });
  // Os botões das notas ficam por baixo dos recebimentos: só aparecem quando essa lista já não os empurra.
  expect(screen.queryByRole('button', { name: /^Emitir nota/ })).not.toBeInTheDocument();
  await act(async () => lenta.entregar(resposta(200, { itens: [RECEBIMENTO] })));
  antes(receber, await screen.findByRole('table', { name: 'Recebimentos' }));
  const emitir = await screen.findByRole('button', { name: 'Emitir nota de crédito' });
  antes(emitir, await screen.findByRole('link', { name: NC.numero }));
});

it.each(['10 un', '1.234,5'])('a quantidade «%s» da nota de crédito assinala-se no campo', async (quantidade) => {
  const utilizador = await abrirFactura(servidor());
  await clicar(utilizador, 'Emitir nota de crédito');
  const rotulo = 'Quantidade a creditar, linha 2 (Livro escolar)';
  await preencher(utilizador, { Motivo: 'Devolução', [rotulo]: quantidade });
  await clicar(utilizador, 'Rever a nota de crédito');
  expect(screen.getByLabelText(rotulo)).toHaveAccessibleDescription(/Escreva um número/);
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
});
