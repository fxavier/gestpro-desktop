import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { StrictMode } from 'react';
import { expect, it, vi } from 'vitest';
import { Aplicacao } from './Aplicacao';
import { MENSAGENS_ERRO, type Esquemas, MENSAGENS_LIGACAO } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, JOSE, LICENCA_EM_LEITURA, IMPRESSORA } from './testes/dados';
import { ADMIN, adiada, modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = ['pos:operar', 'vendas:ver', 'caixa:leitura', 'clientes:ver'];
const T1: Esquemas['TerminalPos'] = { id: 't1', codigo: 'T1', nome: 'Caixa 1', activo: true, destePosto: true, posto: 'p1', caixaAberto: 's1' };
const SESSAO: Esquemas['SessaoPos'] = {
  id: 'sp1',
  sessaoCaixa: 's1',
  terminal: 't1',
  operador: ADMIN.id,
  abertaEm: '2026-12-31T06:00:00.000Z',
};
const COD_CIMENTO = '5601234567890';
const COD_AGUA = '6009876543210';
const COD_SEM_TAXA = '111222333';
const CIMENTO: Esquemas['ProdutoPos'] = {
  id: 'pr1',
  sku: 'CIM50',
  nome: 'Cimento 50 kg',
  unidadeMedida: 'saco',
  precoVenda: '485.50',
  taxaIva: '0.16',
  codigoBarras: COD_CIMENTO,
  disponivel: '10.0000',
};
const AGUA: Esquemas['ProdutoPos'] = {
  id: 'pr2',
  sku: 'AGUA',
  nome: 'Água 1 l',
  unidadeMedida: 'un',
  precoVenda: '50.00',
  taxaIva: '0.16',
  codigoBarras: COD_AGUA,
};
const SEM_TAXA: Esquemas['ProdutoPos'] = { id: 'pr3', sku: 'LIV', nome: 'Livro', unidadeMedida: 'un', precoVenda: '10.00', codigoBarras: COD_SEM_TAXA };

const VENDA: Esquemas['Venda'] = {
  id: 'v1',
  numero: 'VND/2026/000001',
  fatura: 'f1',
  faturaNumero: 'FR/2026/000001',
  faturaTipo: 'FATURA_RECIBO',
  sessaoPos: 'sp1',
  operador: ADMIN.id,
  vendidaEm: '2026-12-31T07:00:00.000Z',
  clienteNome: 'Consumidor Final',
  subtotal: '971.00',
  ivaTotal: '155.36',
  total: '1126.36',
  anulada: false,
  linhas: [
    {
      produto: 'pr1',
      descricao: 'Cimento 50 kg',
      quantidade: '2.0000',
      precoUnitario: '485.50',
      desconto: '0.00',
      taxaIva: '0.16',
      subtotal: '971.00',
      iva: '155.36',
      total: '1126.36',
    },
  ],
  pagamentos: [{ meio: 'DINHEIRO', valor: '1126.36', troco: '73.64' }],
  devolucoes: [],
};

function loja(permissoes = TUDO) {
  const simulador = new Simulador();
  comSessao(simulador, comPermissoes(permissoes));
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ CAIXA: 'ACTIVO', VENDAS_POS: 'ACTIVO' }));
  simulador.rotas['GET /terminais-pos'] = () => resposta(200, { itens: [T1] });
  simulador.rotas['POST /pos/sessoes'] = () => resposta(201, SESSAO);
  simulador.rotas['GET /pos/produtos'] = (pedido) => {
    const pesquisa = (new URLSearchParams(pedido.caminho.split('?')[1]).get('pesquisa') ?? '').toLowerCase();
    const itens = [CIMENTO, AGUA, SEM_TAXA].filter(
      (p) => p.codigoBarras === pesquisa || p.sku.toLowerCase() === pesquisa || p.nome.toLowerCase().includes(pesquisa),
    );
    return resposta(200, { itens });
  };
  simulador.rotas['POST /pos/vendas'] = () => resposta(201, VENDA);
  return simulador;
}

/** O leitor: um teclado sem pausas que acaba em Enter. */
async function ler(codigo: string) {
  // A hora das teclas é fingida: com a máquina carregada, o jsdom punha pausas que um leitor não faz.
  const campo = document.activeElement;
  let hora = Date.now() + 100;
  const relogio = vi.spyOn(Event.prototype, 'timeStamp', 'get').mockImplementation(() => (hora += 0.01));
  try {
    await userEvent.setup({ delay: null }).keyboard(`${codigo}{Enter}`);
  } finally {
    relogio.mockRestore();
  }
  // O programa limpa o campo pelo setter nativo, e o user-event guarda à parte o que escreveu: sem isto, quem
  // escrevesse a seguir continuava o código lido.
  if (campo instanceof HTMLInputElement) {
    const { value } = campo;
    campo.value = value;
  }
}
/** Uma pessoa a escrever, com pausas que um leitor não faz. */
const pessoa = () => userEvent.setup({ delay: 70 });

const total = () => screen.getByRole('status', { name: 'Total a pagar' });
const linha = (nome: string) => screen.getByRole('row', { name: new RegExp(nome) });
const quantidade = (nome: string) => screen.getByLabelText(`Quantidade de ${nome}`);
const concluir = () => screen.getByRole('button', { name: 'Concluir a venda (F9)' });
const vendas = (simulador: Simulador) =>
  simulador.pedidos.filter((p) => p.metodo === 'POST' && p.caminho === '/pos/vendas').map((p) => p.corpo as Esquemas['NovaVenda']);

async function abrirPos(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Abrir sessão POS' }));
  await screen.findByLabelText('Código ou nome do produto (F2)');
  return utilizador;
}

it('vende só com o teclado e o leitor: dois códigos, dinheiro, troco e Enter', async () => {
  const simulador = loja();
  await abrirPos(simulador);
  (document.activeElement as HTMLElement).blur();
  await ler(COD_CIMENTO);
  expect(await screen.findByRole('row', { name: /Cimento/ })).toBeVisible();
  expect(total()).toHaveTextContent('563,18 MT');
  await ler(COD_CIMENTO);
  await screen.findByDisplayValue('2');
  expect(total()).toHaveTextContent('1126,36 MT');

  const caixa = pessoa();
  await caixa.keyboard('{F4}');
  expect(screen.getByLabelText('Dinheiro entregue (F4)')).toHaveFocus();
  await caixa.keyboard('1200');
  expect(screen.getByText('Troco: 73,64 MT')).toBeVisible();
  await caixa.keyboard('{Enter}');
  expect(await screen.findByRole('heading', { name: 'Venda concluída' })).toHaveFocus();
  expect(screen.getByText('VND/2026/000001')).toBeVisible();
  expect(screen.getByText('Troco (MT)').parentElement).toHaveTextContent('73,64');
  expect(vendas(simulador)).toEqual([
    {
      id: expect.any(String),
      sessaoPos: 'sp1',
      linhas: [{ produto: 'pr1', quantidade: '2' }],
      pagamentos: [{ meio: 'DINHEIRO', valor: '1126.36', recebido: '1200.00' }],
    },
  ]);

  // O código seguinte começa outra venda, com outro id.
  await ler(COD_AGUA);
  expect(await screen.findByRole('row', { name: /Água/ })).toBeVisible();
  expect(screen.queryByRole('row', { name: /Cimento/ })).not.toBeInTheDocument();
  await caixa.keyboard('{F8}{F9}');
  await screen.findByRole('heading', { name: 'Venda concluída' });
  const [a, b] = vendas(simulador);
  expect(b?.id).not.toBe(a?.id);
  expect(b?.pagamentos).toEqual([{ meio: 'DINHEIRO', valor: '58.00' }]);
});

it('o código lido com o foco num campo de valor entra no carrinho e não fica no campo', async () => {
  const simulador = loja();
  const utilizador = await abrirPos(simulador);
  await ler(COD_CIMENTO);
  await screen.findByRole('row', { name: /Cimento/ });
  await utilizador.click(quantidade(CIMENTO.nome));
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  expect(quantidade(CIMENTO.nome)).toHaveValue('1');

  const dinheiro = screen.getByLabelText('Dinheiro entregue (F4)');
  await pessoa().type(dinheiro, '700');
  await ler(COD_AGUA);
  await screen.findByDisplayValue('2');
  expect(dinheiro).toHaveValue('700');
  expect(vendas(simulador)).toEqual([]);

  // Com o foco num botão, o Enter do leitor não carrega nele.
  screen.getByRole('button', { name: `Retirar ${CIMENTO.nome}` }).focus();
  await ler(COD_AGUA);
  await screen.findByDisplayValue('3');
  expect(linha(CIMENTO.nome)).toBeVisible();
});

it('um código desconhecido avisa e a venda continua', async () => {
  await abrirPos(loja());
  await ler(COD_CIMENTO);
  await ler('999000999');
  expect(await screen.findByRole('alert')).toHaveTextContent('Código desconhecido: 999000999');
  expect(linha(CIMENTO.nome)).toBeVisible();
  await ler(COD_AGUA);
  expect(await screen.findByRole('row', { name: /Água/ })).toBeVisible();
  expect(screen.queryByText(/Código desconhecido/)).not.toBeInTheDocument();
});

it('procura por nome e escolhe com o teclado', async () => {
  await abrirPos(loja());
  const caixa = pessoa();
  await caixa.type(screen.getByLabelText('Código ou nome do produto (F2)'), 'cimen{Enter}');
  await caixa.click(await screen.findByRole('button', { name: `Acrescentar ${CIMENTO.nome}` }));
  expect(linha(CIMENTO.nome)).toBeVisible();
  expect(screen.getByLabelText('Código ou nome do produto (F2)')).toHaveFocus();
});

it('um Enter repetido não vende duas vezes, e o leitor não mexe no carrinho a caminho', async () => {
  const simulador = loja();
  const lenta = adiada();
  simulador.rotas['POST /pos/vendas'] = () => lenta.promessa;
  await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  const caixa = pessoa();
  await caixa.keyboard('{F8}{Enter}{Enter}{F9}');
  await ler(COD_CIMENTO);
  expect(screen.getByRole('alert')).toHaveTextContent('não foi acrescentado');
  expect(screen.queryByRole('row', { name: /Cimento/ })).not.toBeInTheDocument();
  await act(async () => lenta.entregar(resposta(201, VENDA)));
  await screen.findByRole('heading', { name: 'Venda concluída' });
  expect(vendas(simulador)).toHaveLength(1);
});

it('não se conclui enquanto um código lido ainda se procura', async () => {
  const simulador = loja();
  await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  const lenta = adiada();
  simulador.rotas['GET /pos/produtos'] = () => lenta.promessa;
  await ler(COD_CIMENTO);
  const caixa = pessoa();
  await caixa.keyboard('{F8}{F9}');
  expect(vendas(simulador)).toEqual([]);
  expect(concluir()).toBeDisabled();
  await act(async () => lenta.entregar(resposta(200, { itens: [CIMENTO] })));
  // O que se tinha contado já não chega: o produto entrou.
  expect(screen.getByText('Falta: 563,18 MT')).toBeVisible();
  await caixa.keyboard('{F8}');
  expect(concluir()).toBeEnabled();
});

it.each([
  ['sem resposta', () => recusa('ERRO_INTERNO', 500)],
  [
    'sem servidor',
    () => {
      throw { codigo: 'RESPOSTA_INVALIDA' };
    },
  ],
])('depois de uma falha (%s), um só botão repete o mesmo pedido', async (_caso, falha) => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = falha;
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  const repetir = await screen.findByRole('button', { name: 'Repetir a venda' });
  expect(screen.getByText(/Repetir não vende duas vezes/)).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Concluir a venda (F9)' })).not.toBeInTheDocument();

  // Sair do ecrã e voltar não perde o pedido.
  await utilizador.click(screen.getByRole('link', { name: 'Início' }));
  await utilizador.click(screen.getByRole('link', { name: 'POS' }));
  // Numa repetição, um PEDIDO_INVALIDO não diz se o anterior ficou feito.
  simulador.rotas['POST /pos/vendas'] = () => recusa('PEDIDO_INVALIDO', 400);
  await utilizador.click(await screen.findByRole('button', { name: 'Repetir a venda' }));
  await screen.findByRole('alert');
  simulador.rotas['POST /pos/vendas'] = () => resposta(201, VENDA);
  await utilizador.click(screen.getByRole('button', { name: 'Repetir a venda' }));
  await screen.findByRole('heading', { name: 'Venda concluída' });
  const [a, b, c] = vendas(simulador);
  expect([b, c]).toEqual([a, a]);
  expect(repetir).not.toBeInTheDocument();
});

it('uma sessão que expira a meio deixa o carrinho só para o mesmo operador', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () => recusa('SESSAO_INVALIDA', 401);
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  await screen.findByRole('heading', { name: 'Entrar' });

  simulador.rotas['POST /sessao'] = () =>
    resposta(201, { testemunho: 'outro', expiraEm: '2030-01-01T00:00:00Z', utilizador: { ...comPermissoes(TUDO), id: 'x', nomeUtilizador: 'rui' } });
  simulador.rotas['GET /sessao'] = () => resposta(200, { ...comPermissoes(TUDO), id: 'x', nomeUtilizador: 'rui' });
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  expect(await screen.findByRole('button', { name: 'Abrir sessão POS' })).toBeVisible();
  expect(screen.queryByRole('row', { name: /Água/ })).not.toBeInTheDocument();

  await utilizador.click(screen.getByRole('button', { name: 'Sair' }));
  comSessao(simulador, comPermissoes(TUDO));
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  expect(await screen.findByRole('row', { name: /Água/ })).toBeVisible();
});

it('cobra o total que o servidor diz e não o estimado', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () => ({
    ...recusa('PAGAMENTOS_NAO_BATEM_TOTAL', 422),
    corpo: { ...recusa('PAGAMENTOS_NAO_BATEM_TOTAL', 422).corpo, detalhes: { total: '60.00' } },
  });
  await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  const caixa = pessoa();
  await caixa.keyboard('{F8}{F9}');
  expect(await screen.findByRole('alert')).toHaveTextContent('O servidor cobra 60,00 MT');
  expect(total()).toHaveTextContent('60,00 MT');
  simulador.rotas['POST /pos/vendas'] = () => resposta(201, VENDA);
  await caixa.keyboard('{F8}{F9}');
  await screen.findByRole('heading', { name: 'Venda concluída' });
  expect(vendas(simulador)[1]?.pagamentos).toEqual([{ meio: 'DINHEIRO', valor: '60.00' }]);
});

it('explica na linha a falta de stock e o produto sem taxa hoje, que não se vende', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () => ({
    estado: 409,
    corpo: { ...recusa('STOCK_INSUFICIENTE', 409).corpo, detalhes: { produto: 'pr1', nome: CIMENTO.nome, disponivel: '3.0000', pedido: '12.0000' } },
  });
  const utilizador = await abrirPos(simulador);
  await ler(COD_CIMENTO);
  await screen.findByRole('row', { name: /Cimento/ });
  await utilizador.clear(quantidade(CIMENTO.nome));
  await utilizador.type(quantidade(CIMENTO.nome), '12');
  expect(linha(CIMENTO.nome)).toHaveTextContent('Só há 10 disponíveis.');
  await pessoa().keyboard('{F8}{F9}');
  await screen.findByRole('alert');
  expect(linha(CIMENTO.nome)).toHaveTextContent('Só há 3 disponíveis.');

  await ler(COD_SEM_TAXA);
  await screen.findByRole('row', { name: /Livro/ });
  expect(linha('Livro')).toHaveTextContent('Sem taxa de IVA em vigor hoje: não se vende.');
  expect(concluir()).toBeDisabled();
  await utilizador.click(screen.getByRole('button', { name: 'Retirar Livro' }));
  expect(concluir()).toBeEnabled();
});

it('um produto entretanto desactivado fica marcado na linha', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () => recusa('PRODUTO_INACTIVO', 409);
  await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  simulador.rotas['GET /pos/produtos'] = () => resposta(200, { itens: [] });
  await pessoa().keyboard('{F8}{F9}');
  expect(await screen.findByText('Produto desactivado: retire-o da venda.')).toBeVisible();
  expect(concluir()).toBeDisabled();
});

it('paga com vários meios, só o dinheiro dá troco e o crédito pede cliente', async () => {
  const simulador = loja();
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE], total: 1 });
  const utilizador = await abrirPos(simulador);
  await ler(COD_CIMENTO);
  await screen.findByRole('row', { name: /Cimento/ });
  expect(screen.queryByLabelText('A crédito')).not.toBeInTheDocument();

  const caixa = pessoa();
  await caixa.type(screen.getByLabelText('Cartão'), '600');
  expect(screen.getByText(/Só o dinheiro dá troco/)).toBeVisible();
  expect(concluir()).toBeDisabled();
  await utilizador.clear(screen.getByLabelText('Cartão'));
  await caixa.type(screen.getByLabelText('Cartão'), '100');
  expect(screen.getByText('Falta: 463,18 MT')).toBeVisible();
  await utilizador.type(screen.getByLabelText('Referência — Cartão'), 'TRX-1');

  await utilizador.type(screen.getByLabelText('Pesquisar cliente'), 'Jos');
  await utilizador.click(await screen.findByRole('button', { name: `Escolher ${JOSE.nome}` }));
  await caixa.type(screen.getByLabelText('A crédito'), '200');
  await caixa.type(screen.getByLabelText('Dinheiro entregue (F4)'), '300{Enter}');
  await screen.findByRole('heading', { name: 'Venda concluída' });
  expect(vendas(simulador)[0]).toMatchObject({
    cliente: JOSE.id,
    pagamentos: [
      { meio: 'DINHEIRO', valor: '263.18', recebido: '300.00' },
      { meio: 'CARTAO', valor: '100.00', referencia: 'TRX-1' },
      { meio: 'CREDITO', valor: '200.00' },
    ],
  });
});

it('sem sessão de caixa aberta manda abrir o caixa', async () => {
  const simulador = loja();
  simulador.rotas['GET /terminais-pos'] = () => resposta(200, { itens: [{ ...T1, caixaAberto: undefined }] });
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  expect(await screen.findByRole('link', { name: 'Abrir o caixa' })).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Abrir sessão POS' })).not.toBeInTheDocument();
});

it('em Leitura não vende e diz porquê', async () => {
  const simulador = loja(['vendas:ver', 'caixa:leitura']);
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ CAIXA: 'LEITURA', VENDAS_POS: 'LEITURA' }));
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  expect(await screen.findByText(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA)).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Abrir sessão POS' })).not.toBeInTheDocument();
});

async function abrirVenda(simulador: Simulador, venda = VENDA) {
  simulador.rotas['GET /pos/vendas'] = () =>
    resposta(200, {
      itens: [{ id: venda.id, numero: venda.numero, faturaNumero: venda.faturaNumero, vendidaEm: venda.vendidaEm, total: venda.total, anulada: false }],
      total: 1,
    });
  simulador.rotas['GET /pos/vendas/{id}'] = () => resposta(200, venda);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Vendas do POS' }));
  await utilizador.click(await screen.findByRole('link', { name: venda.numero }));
  await screen.findByRole('heading', { name: `Venda ${venda.numero}` });
  return utilizador;
}

/** O que o servidor responde a quem não pode: com o valor da nota, para quem aprova o ver. */
const faltaAprovar = (total = '1126.36', codigo: Esquemas['CodigoErro'] = 'APROVACAO_NECESSARIA') => ({
  estado: 403,
  corpo: { ...recusa(codigo, 403).corpo, detalhes: { total } },
});

it('anula uma venda com a aprovação do supervisor, devolvendo pelos meios originais', async () => {
  const simulador = loja(['pos:operar', 'vendas:ver']);
  simulador.rotas['GET /sessao/operadores'] = () => resposta<Esquemas['Operadores']>(200, { itens: [{ id: 'sup', nome: 'Sara' }] });
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = (pedido) =>
    pedido.aprovacao ? resposta(201, { ...VENDA, anulada: true }) : faltaAprovar();
  const utilizador = await abrirVenda(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Anular a venda' }));
  await utilizador.type(screen.getByLabelText('Motivo'), 'Engano no artigo');
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a anulação' }));
  await utilizador.type(await screen.findByLabelText('PIN do supervisor'), '2580{Enter}');
  expect(await screen.findByText('Venda anulada.')).toBeVisible();
  const [primeiro, segundo] = simulador.pedidos.filter((p) => p.caminho === '/pos/vendas/v1/devolucoes');
  expect(primeiro?.corpo).toEqual({ id: expect.any(String), motivo: 'Engano no artigo', devolucao: [{ meio: 'DINHEIRO', valor: '1126.36' }] });
  expect(segundo?.corpo).toEqual({ ...(primeiro?.corpo as object), totalAprovado: '1126.36' });
  expect(segundo?.aprovacao).toEqual({ utilizador: 'sup', pin: '2580' });
});

/** Como o servidor: `devolucao` é obrigatória, sem zeros, e tem de somar o que há a devolver. */
function comoOServidor(simulador: Simulador, aDevolver: string, pedeAprovacao = false) {
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = (pedido) => {
    const { devolucao } = pedido.corpo as Partial<Esquemas['NovaDevolucao']>;
    if (!devolucao || devolucao.some((d) => !/[1-9]/.test(d.valor))) return recusa('PEDIDO_INVALIDO', 400);
    if (devolucao.reduce((soma, d) => soma + Number(d.valor), 0) !== Number(aDevolver)) {
      return { estado: 422, corpo: { ...recusa('PAGAMENTOS_NAO_BATEM_TOTAL', 422).corpo, detalhes: { aDevolver } } };
    }
    if (pedeAprovacao && !pedido.aprovacao) return faltaAprovar(aDevolver);
    return resposta(201, VENDA);
  };
}

const devolucoes = (simulador: Simulador) => simulador.pedidos.filter((p) => p.caminho === '/pos/vendas/v1/devolucoes');

async function devolverUm(utilizador: ReturnType<typeof userEvent.setup>) {
  await utilizador.click(screen.getByRole('button', { name: 'Devolver artigos' }));
  await preencher(utilizador, { Motivo: 'Saco rasgado', 'Devolver de Cimento 50 kg': '1' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a devolução' }));
}

async function anular(utilizador: ReturnType<typeof userEvent.setup>) {
  await utilizador.click(screen.getByRole('button', { name: 'Anular a venda' }));
  await utilizador.type(screen.getByLabelText('Motivo'), 'Engano no artigo');
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a anulação' }));
}

it('devolve parte e usa o valor a devolver que o servidor diz', async () => {
  const simulador = loja();
  comoOServidor(simulador, '563.18');
  const utilizador = await abrirVenda(simulador);
  await devolverUm(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent('A devolver: 563,18 MT');
  expect(screen.getByLabelText('Devolver em Dinheiro (MT)')).toHaveValue('563,18');
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a devolução' }));
  expect(await screen.findByText('Devolução registada.')).toBeVisible();
  const linhas = [{ ordem: 0, quantidade: '1' }];
  expect(devolucoes(simulador).map((p) => p.corpo)).toEqual([
    { id: expect.any(String), motivo: 'Saco rasgado', linhas, devolucao: [] },
    { id: expect.any(String), motivo: 'Saco rasgado', linhas, devolucao: [{ meio: 'DINHEIRO', valor: '563.18' }] },
  ]);
});

const A_CREDITO: Esquemas['Venda'] = {
  ...VENDA,
  faturaTipo: 'FATURA',
  pagamentos: [{ meio: 'CREDITO', valor: '1126.36', troco: '0.00' }],
};

it('anula uma venda toda a crédito, sem dinheiro a devolver', async () => {
  const simulador = loja();
  comoOServidor(simulador, '0.00');
  await anular(await abrirVenda(simulador, A_CREDITO));
  expect(await screen.findByText('Venda anulada.')).toBeVisible();
});

it('com nada a devolver, o zero proposto e o que se escreveu a zero não seguem', async () => {
  const simulador = loja();
  comoOServidor(simulador, '0.00');
  const utilizador = await abrirVenda(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Devolver artigos' }));
  await preencher(utilizador, { Motivo: 'Saco rasgado', 'Devolver de Cimento 50 kg': '1', 'Devolver em Dinheiro (MT)': '5' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a devolução' }));
  await screen.findByText(/A devolver: 0,00/);
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a devolução' }));
  expect(await screen.findByText('Devolução registada.')).toBeVisible();
});

it('devolver sem quantidades não segue: sem linhas o servidor anulava tudo', async () => {
  const simulador = loja();
  const utilizador = await abrirVenda(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Devolver artigos' }));
  await preencher(utilizador, { Motivo: 'Saco rasgado' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a devolução' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Indique a quantidade a devolver');
  expect(devolucoes(simulador)).toEqual([]);
});

it('anular depois de uma devolução não propõe os pagamentos da venda inteira', async () => {
  const simulador = loja();
  comoOServidor(simulador, '563.18');
  const utilizador = await abrirVenda(simulador, {
    ...VENDA,
    devolucoes: [
      { id: 'd1', anulacao: false, notaCredito: 'NC/2026/000001', motivo: 'Saco rasgado', autor: ADMIN.id, feitaEm: VENDA.vendidaEm, total: '563.18' },
    ],
  });
  await utilizador.click(screen.getByRole('button', { name: 'Anular a venda' }));
  expect(screen.getByLabelText('Devolver em Dinheiro (MT)')).toHaveValue('');
  await utilizador.type(screen.getByLabelText('Motivo'), 'Engano no artigo');
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a anulação' }));
  await screen.findByRole('alert');
  expect(screen.getByLabelText('Devolver em Dinheiro (MT)')).toHaveValue('563,18');
});

it('uma devolução com a resposta perdida mantém o id depois de sair e voltar', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await abrirVenda(simulador);
  await devolverUm(utilizador);
  await screen.findByText(/Não se sabe/);
  await utilizador.click(screen.getByRole('link', { name: 'Vendas do POS' }));
  await utilizador.click(await screen.findByRole('link', { name: VENDA.numero }));
  await screen.findByRole('heading', { name: `Venda ${VENDA.numero}` });
  await utilizador.click(screen.getByRole('button', { name: 'Repetir o pedido' }));
  await screen.findByRole('alert');
  const [a, b] = devolucoes(simulador).map((p) => p.corpo);
  expect(b).toEqual(a);
});

it('sem sessão POS própria, devolver dinheiro manda abrir uma no POS', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = () => recusa('SESSAO_POS_FECHADA', 409);
  await anular(await abrirVenda(simulador));
  expect(await screen.findByRole('alert')).toHaveTextContent('Abra-a no ecrã «POS»');
});

const SARA = () => resposta<Esquemas['Operadores']>(200, { itens: [{ id: 'sup', nome: 'Sara' }] });

it('um meio sem permissão também pede o supervisor', async () => {
  const simulador = loja(['pos:operar', 'vendas:ver']);
  simulador.rotas['GET /sessao/operadores'] = SARA;
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = (pedido) =>
    pedido.aprovacao ? resposta(201, { ...VENDA, anulada: true }) : faltaAprovar('1126.36', 'MEIO_PAGAMENTO_SEM_PERMISSAO');
  const utilizador = await abrirVenda(simulador);
  await anular(utilizador);
  await utilizador.type(await screen.findByLabelText('PIN do supervisor'), '2580{Enter}');
  expect(await screen.findByText('Venda anulada.')).toBeVisible();
});

it('devolver parte pede uma só aprovação, já com o valor à vista', async () => {
  const simulador = loja(['pos:operar', 'vendas:ver']);
  simulador.rotas['GET /sessao/operadores'] = SARA;
  comoOServidor(simulador, '563.00', true);
  const utilizador = await abrirVenda(simulador);
  await devolverUm(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent('A devolver: 563,00 MT');
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  // Sem cêntimos, como se escreve à mão.
  await utilizador.clear(screen.getByLabelText('Devolver em Dinheiro (MT)'));
  await preencher(utilizador, { 'Devolver em Dinheiro (MT)': '500', 'Devolver em M-Pesa (MT)': '63' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a devolução' }));
  expect(await screen.findByRole('dialog')).toHaveAccessibleDescription(
    `Devolução na venda ${VENDA.numero}: nota de crédito de 563,00 MT. A devolver: 500,00 MT em Dinheiro, 63,00 MT em M-Pesa.`,
  );
  await utilizador.type(await screen.findByLabelText('PIN do supervisor'), '2580{Enter}');
  expect(await screen.findByText('Devolução registada.')).toBeVisible();
  expect(devolucoes(simulador).filter((p) => p.aprovacao)).toHaveLength(1);
});

it('sem dinheiro a devolver também se vê o que se aprova; se o valor mudar, o PIN pede-se outra vez', async () => {
  const simulador = loja(['pos:operar', 'vendas:ver']);
  simulador.rotas['GET /sessao/operadores'] = SARA;
  // Como o servidor: o valor aprovado tem de ser o de agora, e um PIN errado não diz valor nenhum.
  let agora = '1126.36';
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = (pedido) => {
    if (pedido.aprovacao?.pin === '1111') return recusa('PIN_ERRADO', 401);
    const { totalAprovado } = pedido.corpo as Esquemas['NovaDevolucao'];
    return pedido.aprovacao && totalAprovado === agora ? resposta(201, { ...A_CREDITO, anulada: true }) : faltaAprovar(agora);
  };
  const utilizador = await abrirVenda(simulador, A_CREDITO);
  await anular(utilizador);
  const dialogo = await screen.findByRole('dialog');
  expect(dialogo).toHaveAccessibleDescription(`Anulação da venda ${VENDA.numero}: nota de crédito de 1126,36 MT. Não há dinheiro a devolver.`);
  agora = '563.18';
  await utilizador.type(await screen.findByLabelText('PIN do supervisor'), '2580{Enter}');
  expect(await screen.findByRole('alert')).toHaveTextContent('O valor mudou entretanto');
  expect(dialogo).toHaveAccessibleDescription(/nota de crédito de 563,18 MT/);
  expect(screen.getByLabelText('PIN do supervisor')).toHaveValue('');
  await utilizador.type(screen.getByLabelText('PIN do supervisor'), '1111{Enter}');
  await screen.findByText(MENSAGENS_ERRO.PIN_ERRADO);
  await utilizador.type(screen.getByLabelText('PIN do supervisor'), '9753{Enter}');
  expect(await screen.findByText('Venda anulada.')).toBeVisible();
  expect(devolucoes(simulador).map((p) => (p.corpo as Esquemas['NovaDevolucao']).totalAprovado)).toEqual([undefined, '1126.36', '563.18', '563.18']);
});

it('sair do ecrã com a aprovação a caminho não dá a operação por recusada', async () => {
  const simulador = loja(['pos:operar', 'vendas:ver']);
  simulador.rotas['GET /sessao/operadores'] = SARA;
  const lenta = adiada();
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = (pedido) =>
    pedido.aprovacao ? lenta.promessa : faltaAprovar();
  const utilizador = await abrirVenda(simulador);
  await anular(utilizador);
  await utilizador.type(await screen.findByLabelText('PIN do supervisor'), '2580{Enter}');
  await utilizador.click(screen.getByRole('link', { name: 'Vendas do POS' }));
  await act(async () => lenta.entregar(recusa('ERRO_INTERNO', 500)));
  await utilizador.click(await screen.findByRole('link', { name: VENDA.numero }));
  await screen.findByRole('heading', { name: `Venda ${VENDA.numero}` });
  await utilizador.click(screen.getByRole('button', { name: 'Repetir o pedido' }));
  await screen.findByRole('dialog');
  const ids = devolucoes(simulador).map((p) => (p.corpo as { id: string }).id);
  expect(new Set(ids).size).toBe(1);
});

it('em StrictMode a aprovação não se dá por recusada antes do tempo', async () => {
  const simulador = loja(['pos:operar', 'vendas:ver']);
  simulador.rotas['GET /sessao/operadores'] = SARA;
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = (pedido) =>
    pedido.aprovacao ? resposta(201, { ...VENDA, anulada: true }) : faltaAprovar();
  simulador.rotas['GET /pos/vendas'] = () =>
    resposta(200, {
      itens: [{ id: VENDA.id, numero: VENDA.numero, faturaNumero: VENDA.faturaNumero, vendidaEm: VENDA.vendidaEm, total: VENDA.total, anulada: false }],
      total: 1,
    });
  simulador.rotas['GET /pos/vendas/{id}'] = () => resposta(200, VENDA);
  const utilizador = userEvent.setup();
  render(
    <StrictMode>
      <Aplicacao ligacao={simulador} />
    </StrictMode>,
  );
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Vendas do POS' }));
  await utilizador.click(await screen.findByRole('link', { name: VENDA.numero }));
  await screen.findByRole('heading', { name: `Venda ${VENDA.numero}` });
  await anular(utilizador);
  await utilizador.type(await screen.findByLabelText('PIN do supervisor'), '2580{Enter}');
  expect(await screen.findByText('Venda anulada.')).toBeVisible();
  expect(screen.queryByText(MENSAGENS_ERRO.APROVACAO_NECESSARIA)).not.toBeInTheDocument();
});

it('com a sessão POS fechada a meio, diz porquê, abre outra e o carrinho continua', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () => recusa('SESSAO_POS_FECHADA', 409);
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SESSAO_POS_FECHADA);
  await utilizador.click(screen.getByRole('button', { name: 'Abrir sessão POS' }));
  expect(await screen.findByRole('row', { name: /Água/ })).toBeVisible();
});

it('com a venda em dúvida, o Enter do leitor não carrega no botão de repetir', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () => recusa('ERRO_INTERNO', 500);
  await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  const repetir = await screen.findByRole('button', { name: 'Repetir a venda' });
  repetir.focus();
  await ler(COD_CIMENTO);
  expect(screen.getByText(`O código ${COD_CIMENTO} não foi acrescentado.`, { exact: false })).toBeVisible();
  expect(vendas(simulador)).toHaveLength(1);
});

it('um código lido enquanto se relê o carrinho depois de uma recusa não se perde', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () => ({
    estado: 422,
    corpo: { ...recusa('PAGAMENTOS_NAO_BATEM_TOTAL', 422).corpo, detalhes: { total: '60.00' } },
  });
  await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  const lenta = adiada();
  const antes = simulador.rotas['GET /pos/produtos'] ?? (() => Promise.reject(new Error()));
  simulador.rotas['GET /pos/produtos'] = (pedido, p) =>
    pedido.caminho.includes('pesquisa=AGUA') ? lenta.promessa : antes(pedido, p);
  await pessoa().keyboard('{F8}{F9}');
  await ler(COD_CIMENTO);
  await screen.findByRole('row', { name: /Cimento/ });
  expect(concluir()).toBeDisabled();
  await act(async () => lenta.entregar(resposta(200, { itens: [AGUA] })));
  expect(linha('Cimento')).toBeVisible();
  // Com o carrinho mudado, o total que o servidor disse já não vale.
  expect(total()).toHaveTextContent('621,18 MT');
});

/** Teclas a 5 ms umas das outras, com a janela ocupada 80 ms a meio: só o relógio de quem ouve se atrasa. */
function lerComPausa(campo: HTMLInputElement, codigo: string, corte: number) {
  let tecla = 10_000;
  let relogio = 10_000;
  const agora = vi.spyOn(performance, 'now').mockImplementation(() => relogio);
  for (const [i, key] of [...codigo, 'Enter'].entries()) {
    tecla += 5;
    relogio = Math.max(relogio + 1, tecla) + (i === corte ? 80 : 0);
    const evento = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true });
    Object.defineProperty(evento, 'timeStamp', { value: tecla });
    act(() => void campo.dispatchEvent(evento));
    if (evento.defaultPrevented) continue;
    if (key.length === 1) fireEvent.input(campo, { target: { value: campo.value + key } });
    else if (campo.form) fireEvent.submit(campo.form);
  }
  agora.mockRestore();
}

it.each([4, 8, 9])('uma leitura com a janela ocupada antes da tecla %i não passa por dinheiro', async (corte) => {
  const simulador = loja();
  await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  const dinheiro = screen.getByLabelText<HTMLInputElement>('Dinheiro entregue (F4)');
  dinheiro.focus();
  lerComPausa(dinheiro, COD_SEM_TAXA, corte);
  expect(await screen.findByRole('row', { name: /Livro/ })).toBeVisible();
  expect(dinheiro).toHaveValue('');
  expect(vendas(simulador)).toEqual([]);
});

async function escolherCliente(utilizador: ReturnType<typeof userEvent.setup>) {
  await utilizador.type(screen.getByLabelText('Pesquisar cliente'), 'Jos');
  await utilizador.click(await screen.findByRole('button', { name: `Escolher ${JOSE.nome}` }));
}

it('por PIN o cliente já escolhido vê-se e tira-se, mas não se vende a crédito nem se escolhe outro', async () => {
  const simulador = loja();
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE], total: 1 });
  simulador.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [{ id: ADMIN.id, nome: 'Ana Admin' }] });
  simulador.rotas['POST /sessao/pin'] = () =>
    resposta(201, { testemunho: 'por-pin', expiraEm: '2030-01-01T00:00:00Z', utilizador: comPermissoes(TUDO) });
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await escolherCliente(utilizador);
  // O crédito escrito antes de trocar de operador não segue.
  await pessoa().type(screen.getByLabelText('A crédito'), '20');
  await utilizador.click(screen.getByRole('button', { name: 'Sair' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Entrar com PIN: Ana Admin' }));
  await utilizador.type(screen.getByLabelText('PIN'), '2580{Enter}');
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  await screen.findByRole('row', { name: /Água/ });
  expect(screen.getByText(`Cliente: ${JOSE.nome}`, { exact: false })).toBeVisible();
  expect(screen.queryByLabelText('A crédito')).not.toBeInTheDocument();
  await pessoa().keyboard('{F8}{F9}');
  await screen.findByRole('heading', { name: 'Venda concluída' });
  expect(vendas(simulador)[0]).toMatchObject({ cliente: JOSE.id, pagamentos: [{ meio: 'DINHEIRO', valor: '58.00' }] });

  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  expect(screen.queryByLabelText('Pesquisar cliente')).not.toBeInTheDocument();
});

it('tirar o cliente limpa o que se tinha posto a crédito', async () => {
  const simulador = loja();
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE], total: 1 });
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await escolherCliente(utilizador);
  await pessoa().type(screen.getByLabelText('A crédito'), '20');
  await utilizador.click(screen.getByRole('button', { name: 'Sem cliente' }));
  await escolherCliente(utilizador);
  expect(screen.getByLabelText('A crédito')).toHaveValue('');
});

it('uma venda respondida depois de a sessão acabar repete-se ao voltar, igual', async () => {
  const simulador = loja();
  const lenta = adiada();
  simulador.rotas['POST /pos/vendas'] = () => lenta.promessa;
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  await utilizador.click(screen.getByRole('button', { name: 'Sair' }));
  await act(async () => lenta.entregar(resposta(201, VENDA)));
  simulador.rotas['POST /pos/vendas'] = () => resposta(201, VENDA);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Repetir a venda' }));
  await screen.findByRole('heading', { name: 'Venda concluída' });
  const [a, b] = vendas(simulador);
  expect(b).toEqual(a);
});

it('«Registar como nova venda» muda o id e mantém o carrinho', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () => recusa('OPERACAO_JA_REGISTADA', 409);
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  await utilizador.click(await screen.findByRole('button', { name: 'Registar como nova venda' }));
  expect(linha('Água')).toBeVisible();
  simulador.rotas['POST /pos/vendas'] = () => resposta(201, VENDA);
  await utilizador.click(concluir());
  await screen.findByRole('heading', { name: 'Venda concluída' });
  const [a, b] = vendas(simulador);
  expect(b).toEqual({ ...a, id: expect.any(String) });
  expect(b?.id).not.toBe(a?.id);
});

it('a venda por confirmar mostra o total e os artigos, e começar outra pede confirmação', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  const porConfirmar = await screen.findByRole('region', { name: 'Venda por confirmar' });
  expect(porConfirmar).toHaveTextContent('Total: 58,00 MT');
  expect(porConfirmar).toHaveTextContent('1 un de Água 1 l');
  const outra = screen.getByRole('button', { name: 'começar outra venda' });
  await utilizador.click(outra);
  await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
  expect(screen.getByRole('button', { name: 'começar outra venda' })).toHaveFocus();
  await utilizador.click(screen.getByRole('button', { name: 'começar outra venda' }));
  await utilizador.click(screen.getByRole('button', { name: 'Apagar e começar outra' }));
  expect(await screen.findByText(/Carrinho vazio/)).toBeVisible();
});

/** O documento ficou gravado; falta o servidor escrever o Registo externo de séries. */
const porRegistar = () => ({
  estado: 503,
  corpo: { ...recusa('REGISTO_DE_SERIES_INDISPONIVEL', 503).corpo, detalhes: { falha: 'gravacao', emitido: 'true' } },
});

it('uma venda emitida sem o Registo de séries gravado não é uma recusa: repete-se o mesmo pedido', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = porRegistar;
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  expect(await screen.findByText(/A venda ficou registada/)).toBeVisible();
  expect(screen.queryByText(/Não se sabe se a venda/)).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Concluir a venda (F9)' })).not.toBeInTheDocument();
  simulador.rotas['POST /pos/vendas'] = () => resposta(201, VENDA);
  await utilizador.click(screen.getByRole('button', { name: 'Repetir a venda' }));
  await screen.findByRole('heading', { name: 'Venda concluída' });
  const [a, b] = vendas(simulador);
  expect(b).toEqual(a);
});

it('uma anulação emitida sem o Registo gravado repete-se com o mesmo corpo, mesmo já anulada', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = porRegistar;
  const utilizador = await abrirVenda(simulador);
  // O servidor gravou: a venda já vem anulada.
  simulador.rotas['GET /pos/vendas/{id}'] = () => resposta(200, { ...VENDA, anulada: true });
  await anular(utilizador);
  expect(await screen.findByText(/A anulação ficou registada/)).toBeVisible();
  await utilizador.click(screen.getByRole('link', { name: 'Vendas do POS' }));
  await utilizador.click(await screen.findByRole('link', { name: VENDA.numero }));
  await screen.findByRole('heading', { name: `Venda ${VENDA.numero}` });
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = () => resposta(201, { ...VENDA, anulada: true });
  await utilizador.click(await screen.findByRole('button', { name: 'Repetir o pedido' }));
  expect(await screen.findByText('Venda anulada.')).toBeVisible();
  const [a, b] = devolucoes(simulador).map((p) => p.corpo);
  expect(b).toEqual(a);
  expect(screen.queryByRole('button', { name: 'Repetir o pedido' })).not.toBeInTheDocument();
});

it('uma venda a crédito que passa do limite avisa, sem impedir', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/vendas'] = () =>
    resposta(201, { ...VENDA, avisoDeCredito: { utilizado: '6000.00', limite: '5000.00' } });
  await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  await screen.findByRole('heading', { name: 'Venda concluída' });
  expect(screen.getByRole('alert')).toHaveTextContent('6000,00 MT de um limite de 5000,00 MT');
});

// Segunda revisão: o que acontece a um pedido em dúvida, e a tecla que acorda o computador.
const PIN_ANA = () =>
  resposta<Esquemas['SessaoAberta']>(201, { testemunho: 'por-pin', expiraEm: '2030-01-01T00:00:00Z', utilizador: comPermissoes(TUDO) });
const DEV = 'POST /pos/vendas/{id}/devolucoes' as const;
const voltar = async (u: ReturnType<typeof abrir>) => {
  await u.click(await screen.findByRole('link', { name: 'Vendas do POS' }));
  await u.click(await screen.findByRole('link', { name: VENDA.numero }));
  await screen.findByRole('heading', { name: `Venda ${VENDA.numero}` });
};

it.each([['no mesmo ecrã', false], ['depois de sair e voltar', true]])('repetição recusada diz porquê, %s', async (_n, sair) => {
  const s = loja(); s.rotas[DEV] = () => recusa('ERRO_INTERNO', 500);
  const u = await abrirVenda(s); await devolverUm(u);
  await screen.findByRole('button', { name: 'Repetir o pedido' });
  if (sair) await voltar(u);
  s.rotas[DEV] = () => recusa('SALDO_DE_CAIXA_INSUFICIENTE', 409);
  await u.click(await screen.findByRole('button', { name: 'Repetir o pedido' }));
  expect(await screen.findByText(MENSAGENS_ERRO.SALDO_DE_CAIXA_INSUFICIENTE)).toBeVisible();
});
it('o PIN não fica em nada do que se guarda', async () => {
  const s = loja(['pos:operar', 'vendas:ver']); s.rotas['GET /sessao/operadores'] = SARA;
  s.rotas[DEV] = (p) => (p.aprovacao ? recusa('ERRO_INTERNO', 500) : faltaAprovar());
  const guardados: unknown[] = []; const set = Map.prototype.set;
  const espia = vi.spyOn(Map.prototype, 'set').mockImplementation(function (this: Map<unknown, unknown>, k, v) { if (typeof k === 'string' && k.includes('devolucoes')) guardados.push(v); return set.call(this, k, v); });
  const u = await abrirVenda(s); await devolverUm(u);
  await u.type(await screen.findByLabelText('PIN do supervisor'), '2580{Enter}');
  await screen.findByRole('button', { name: 'Repetir o pedido' });
  espia.mockRestore();
  expect(guardados.some((g) => (g as { corpo?: unknown }).corpo)).toBe(true);
  expect(JSON.stringify(guardados)).not.toContain('2580');
  expect(JSON.stringify(guardados)).not.toContain('totalAprovado');
  // Repetir volta a pedir o supervisor, com os mesmos dados; só o valor aprovado é de cada aprovação.
  await u.click(screen.getByRole('button', { name: 'Repetir o pedido' }));
  s.rotas[DEV] = (p) => (p.aprovacao ? resposta(201, VENDA) : faltaAprovar());
  await u.type(await screen.findByLabelText('PIN do supervisor'), '9753{Enter}');
  await screen.findByText('Devolução registada.');
  expect(new Set(devolucoes(s).map((p) => JSON.stringify({ ...(p.corpo as object), totalAprovado: undefined }))).size).toBe(1);
});
it.each(['{F9}', 'rato'])('a acção que acorda o computador não vende: %s', async (como) => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  try {
    const s = loja();
    s.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [{ id: ADMIN.id, nome: 'Ana Admin' }] });
    s.rotas['POST /sessao/pin'] = PIN_ANA;
    const u = abrir(s);
    await u.click(await screen.findByRole('button', { name: 'Entrar com PIN: Ana Admin' }));
    await u.type(screen.getByLabelText('PIN'), '2580{Enter}');
    await u.click(await screen.findByRole('link', { name: 'POS' }));
    await u.click(await screen.findByRole('button', { name: 'Abrir sessão POS' }));
    await screen.findByLabelText('Código ou nome do produto (F2)');
    await ler(COD_AGUA); await screen.findByRole('row', { name: /Água/ });
    await u.keyboard('{F8}'); expect(concluir()).toBeEnabled();
    vi.setSystemTime(Date.now() + 11 * 60_000);
    if (como === 'rato') await u.click(concluir()); else await u.keyboard(como);
    await screen.findByRole('heading', { name: 'Entrar' });
    expect(vendas(s)).toEqual([]);
  } finally { vi.useRealTimers(); }
});
it('repetição com SERIES_POR_CONFIRMAR não desfaz a dúvida (devolução)', async () => {
  const s = loja(); s.rotas[DEV] = () => recusa('ERRO_INTERNO', 500);
  const u = await abrirVenda(s); await devolverUm(u);
  s.rotas[DEV] = () => recusa('SERIES_POR_CONFIRMAR', 409);
  await u.click(await screen.findByRole('button', { name: 'Repetir o pedido' }));
  await screen.findByRole('alert');
  await voltar(u);
  s.rotas[DEV] = () => resposta(201, VENDA);
  await u.click(screen.getByRole('button', { name: 'Repetir o pedido' }));
  await screen.findByText('Devolução registada.');
  const ids = devolucoes(s).map((p) => (p.corpo as { id: string }).id);
  expect(new Set(ids).size).toBe(1);
});
it('repetição com SERIES_POR_CONFIRMAR não desfaz a dúvida (venda)', async () => {
  const s = loja(); s.rotas['POST /pos/vendas'] = () => recusa('ERRO_INTERNO', 500);
  const u = await abrirPos(s);
  await ler(COD_AGUA); await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  s.rotas['POST /pos/vendas'] = () => recusa('SERIES_POR_CONFIRMAR', 409);
  await u.click(await screen.findByRole('button', { name: 'Repetir a venda' }));
  await screen.findByRole('alert');
  expect(screen.queryByRole('button', { name: 'Repetir a venda' })).toBeInTheDocument();
});

it('por PIN, a recusa por séries por confirmar não leva ao ecrã «Numeração»', async () => {
  const permissoes = [...TUDO, 'core_tenancy:ver'];
  const simulador = loja(permissoes);
  simulador.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [{ id: ADMIN.id, nome: 'Ana Admin' }] });
  simulador.rotas['POST /sessao/pin'] = () =>
    resposta(201, { testemunho: 'por-pin', expiraEm: '2030-01-01T00:00:00Z', utilizador: comPermissoes(permissoes) });
  simulador.rotas['POST /pos/vendas'] = () => recusa('SERIES_POR_CONFIRMAR', 409);
  const utilizador = abrir(simulador);
  await utilizador.click(await screen.findByRole('button', { name: 'Entrar com PIN: Ana Admin' }));
  await utilizador.type(screen.getByLabelText('PIN'), '2580{Enter}');
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Abrir sessão POS' }));
  await screen.findByLabelText('Código ou nome do produto (F2)');
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SERIES_POR_CONFIRMAR);
  expect(screen.queryByRole('link', { name: 'Ir para «Numeração»' })).not.toBeInTheDocument();
});

const pedidaNoPosto = (pedido: { corpo?: unknown }) =>
  resposta<Esquemas['ImpressaoPedida']>(201, { id: (pedido.corpo as { id: string }).id, segundaVia: false, conteudo: 'dGFsw6Nv' });

function lojaComImpressora(permissoes = [...TUDO, 'faturacao:ver']) {
  const simulador = loja(permissoes);
  simulador.impressora = IMPRESSORA;
  simulador.rotas['POST /faturas/{id}/impressoes'] = pedidaNoPosto;
  simulador.rotas['POST /notas-credito/{id}/impressoes'] = pedidaNoPosto;
  simulador.rotas['PUT /impressoes/{id}/resultado'] = () => resposta(204);
  return simulador;
}

async function vender(simulador: Simulador) {
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  await screen.findByRole('heading', { name: 'Venda concluída' });
  return utilizador;
}

const caminhos = (simulador: Simulador, fim: string) => simulador.pedidos.filter((p) => p.caminho.endsWith(fim)).map((p) => p.caminho);

const talaoDaVenda = [`/faturas/${VENDA.fatura}/impressoes`];
const naoSaiu = `O talão da venda ${VENDA.numero} não saiu. A venda está feita: não a repita.`;

async function lerOSeguinte() {
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
}

it('ao concluir a venda o talão sai sozinho, e o botão fica para a 2.ª via', async () => {
  const simulador = lojaComImpressora();
  const utilizador = await vender(simulador);
  expect(await screen.findByText('Talão impresso.')).toBeVisible();
  expect(caminhos(simulador, '/impressoes')).toEqual(talaoDaVenda);
  expect(simulador.impressos).toEqual(['dGFsw6Nv']);
  expect(caminhos(simulador, '/resultado')).toHaveLength(1);
  expect(screen.getByRole('button', { name: 'Abrir PDF' })).toHaveAccessibleDescription(/2\.ª via/);
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir talão outra vez' }));
  await waitFor(() => expect(simulador.impressos).toHaveLength(2));
});

it('sair do POS e voltar não imprime outra vez, nem abrir a venda na lista', async () => {
  const simulador = lojaComImpressora();
  const utilizador = await vender(simulador);
  await screen.findByText('Talão impresso.');
  await utilizador.click(screen.getByRole('link', { name: 'Início' }));
  await utilizador.click(screen.getByRole('link', { name: 'POS' }));
  await screen.findByLabelText('Código ou nome do produto (F2)');
  expect(caminhos(simulador, '/impressoes')).toEqual(talaoDaVenda);
});

it('uma venda antiga aberta na lista não se imprime sozinha', async () => {
  const simulador = lojaComImpressora();
  await abrirVenda(simulador);
  await screen.findByRole('button', { name: 'Imprimir talão' });
  expect(caminhos(simulador, '/impressoes')).toEqual([]);
});

it('uma venda em dúvida só se imprime quando se confirma', async () => {
  const simulador = lojaComImpressora();
  simulador.rotas['POST /pos/vendas'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await abrirPos(simulador);
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  const repetir = await screen.findByRole('button', { name: 'Repetir a venda' });
  expect(caminhos(simulador, '/impressoes')).toEqual([]);
  simulador.rotas['POST /pos/vendas'] = () => resposta(201, VENDA);
  await utilizador.click(repetir);
  await screen.findByText('Talão impresso.');
  expect(caminhos(simulador, '/impressoes')).toEqual(talaoDaVenda);
});

it('sem impressora não tenta: diz o que fazer', async () => {
  const simulador = lojaComImpressora();
  simulador.impressora = null;
  await vender(simulador);
  expect(await screen.findByRole('alert')).toHaveTextContent(
    `${naoSaiu} Este Posto não tem impressora de talões.`,
  );
  expect(caminhos(simulador, '/impressoes')).toEqual([]);
});

it('em StrictMode sai um só talão', async () => {
  const simulador = lojaComImpressora();
  const utilizador = userEvent.setup();
  render(
    <StrictMode>
      <Aplicacao ligacao={simulador} />
    </StrictMode>,
  );
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Abrir sessão POS' }));
  await screen.findByLabelText('Código ou nome do produto (F2)');
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  await screen.findByText('Talão impresso.');
  expect(caminhos(simulador, '/impressoes')).toEqual(talaoDaVenda);
  expect(simulador.impressos).toHaveLength(1);
});

it('se o talão falhar, a venda está feita e não se manda repetir', async () => {
  const simulador = lojaComImpressora();
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  await vender(simulador);
  expect(await screen.findByRole('alert')).toHaveTextContent('A venda está feita: não a repita.');
  expect(screen.getByRole('heading', { name: 'Venda concluída' })).toBeVisible();
  expect(screen.queryByRole('button', { name: /Repetir/ })).not.toBeInTheDocument();
  expect(vendas(simulador)).toHaveLength(1);
});

it('sem permissão de ver facturas não há talão nem PDF', async () => {
  await vender(lojaComImpressora(TUDO));
  expect(screen.queryByRole('button', { name: /Imprimir|PDF/ })).not.toBeInTheDocument();
});

it('por PIN há talão mas não PDF', async () => {
  const permissoes = [...TUDO, 'faturacao:ver'];
  const simulador = lojaComImpressora(permissoes);
  simulador.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [{ id: ADMIN.id, nome: 'Ana Admin' }] });
  simulador.rotas['POST /sessao/pin'] = () =>
    resposta(201, { testemunho: 'por-pin', expiraEm: '2030-01-01T00:00:00Z', utilizador: comPermissoes(permissoes) });
  const utilizador = abrir(simulador);
  await utilizador.click(await screen.findByRole('button', { name: 'Entrar com PIN: Ana Admin' }));
  await utilizador.type(screen.getByLabelText('PIN'), '2580{Enter}');
  await utilizador.click(await screen.findByRole('link', { name: 'POS' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Abrir sessão POS' }));
  await screen.findByLabelText('Código ou nome do produto (F2)');
  await ler(COD_AGUA);
  await screen.findByRole('row', { name: /Água/ });
  await pessoa().keyboard('{F8}{F9}');
  await screen.findByRole('heading', { name: 'Venda concluída' });
  expect(await screen.findByText('Talão impresso.')).toBeVisible();
  expect(screen.queryByRole('button', { name: /PDF/ })).not.toBeInTheDocument();
});

const COM_DEVOLUCAO: Esquemas['Venda'] = {
  ...VENDA,
  devolucoes: [
    { id: 'dev1', anulacao: false, notaCredito: 'NC/2026/000001', motivo: 'Saco rasgado', autor: ADMIN.id, feitaEm: VENDA.vendidaEm, total: '10.00' },
  ],
};

it('na venda consultada imprime o talão da factura e o de cada nota de crédito', async () => {
  const simulador = lojaComImpressora([...TUDO, 'faturacao:ver', 'faturacao:leitura']);
  const utilizador = await abrirVenda(simulador, COM_DEVOLUCAO);
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir talão' }));
  await screen.findByText('Talão impresso.');
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir talão da nota NC/2026/000001' }));
  await waitFor(() => expect(simulador.impressos).toHaveLength(2));
  expect(caminhos(simulador, '/impressoes')).toEqual([`/faturas/${VENDA.fatura}/impressoes`, '/notas-credito/dev1/impressoes']);
});

it('devolver em numerário abre a gaveta; a falha dela não põe a devolução em dúvida', async () => {
  const simulador = lojaComImpressora();
  simulador.falhaAoImprimir = 'IMPRESSORA_INACESSIVEL';
  simulador.rotas[DEV] = () => resposta(201, { ...VENDA, abrirGaveta: 'aW1w' });
  const utilizador = await abrirVenda(simulador);
  await anular(utilizador);
  expect(await screen.findByText('Venda anulada.')).toBeVisible();
  expect(await screen.findByRole('alert')).toHaveTextContent('A gaveta não abriu.');
  expect(screen.queryByRole('button', { name: 'Repetir o pedido' })).not.toBeInTheDocument();
  await utilizador.click(screen.getByRole('button', { name: 'Fechar o aviso' }));
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});

it.each([
  ['já enviado não se reenvia', null, ['aW1w']],
  ['que não chegou a sair manda-se na repetição', 'SEM_PAPEL', ['aW1w']],
])('o impulso %s', async (_caso, falhaDaPrimeira, impressos) => {
  const simulador = lojaComImpressora();
  simulador.falhaAoImprimir = falhaDaPrimeira;
  const lenta = adiada();
  simulador.rotas[DEV] = () => lenta.promessa;
  const utilizador = await abrirVenda(simulador);
  await anular(utilizador);
  // Sai do ecrã: a resposta chega, o impulso vai, e o pedido fica por confirmar.
  await utilizador.click(screen.getByRole('link', { name: 'Vendas do POS' }));
  await act(async () => lenta.entregar(resposta(201, { ...VENDA, abrirGaveta: 'aW1w' })));
  simulador.falhaAoImprimir = null;
  simulador.rotas[DEV] = () => resposta(201, { ...VENDA, abrirGaveta: 'aW1w' });
  await utilizador.click(await screen.findByRole('link', { name: VENDA.numero }));
  await utilizador.click(await screen.findByRole('button', { name: 'Repetir o pedido' }));
  await screen.findByText('Venda anulada.');
  expect(simulador.impressos).toEqual(impressos);
});

it('sem poder ler documentos de facturação não se oferece o talão da nota', async () => {
  await abrirVenda(lojaComImpressora(), COM_DEVOLUCAO);
  expect(screen.getByRole('button', { name: 'Imprimir talão' })).toBeVisible();
  expect(screen.queryByRole('button', { name: /Imprimir talão da nota/ })).not.toBeInTheDocument();
});

it('o talão que falha depois de se ler o artigo seguinte avisa, com ligação à venda', async () => {
  const simulador = lojaComImpressora();
  let falhar: (erro: unknown) => void = () => {};
  simulador.imprimir = () => new Promise((_, nao) => (falhar = nao));
  simulador.rotas['GET /pos/vendas/{id}'] = () => resposta(200, VENDA);
  const utilizador = await vender(simulador);
  await waitFor(() => expect(caminhos(simulador, '/impressoes')).toHaveLength(1));
  await lerOSeguinte();
  await act(async () => falhar({ codigo: 'IMPRESSORA_INACESSIVEL' }));
  const aviso = await screen.findByRole('alert');
  expect(aviso).toHaveTextContent(naoSaiu);
  await utilizador.click(within(aviso).getByRole('link', { name: 'Ver a venda' }));
  expect(await screen.findByRole('heading', { name: `Venda ${VENDA.numero}` })).toBeVisible();
  // O aviso fica ao mudar de ecrã, até o fecharem.
  await utilizador.click(within(screen.getByRole('alert')).getByRole('button', { name: 'Fechar o aviso' }));
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  expect(screen.getByRole('main')).toHaveFocus();
});

it('o talão que depois sai tira o aviso', async () => {
  const simulador = lojaComImpressora();
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  const utilizador = await vender(simulador);
  expect(await screen.findByRole('alert')).toHaveTextContent(naoSaiu);
  simulador.falhaAoImprimir = null;
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir talão' }));
  await screen.findByText('Talão impresso.');
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});

it('sem impressora avisa uma vez por sessão, e não em cada venda', async () => {
  const simulador = lojaComImpressora();
  simulador.impressora = null;
  const utilizador = await vender(simulador);
  const aviso = await screen.findByRole('alert');
  await utilizador.click(within(aviso).getByRole('button', { name: 'Fechar o aviso' }));
  await lerOSeguinte();
  await pessoa().keyboard('{F8}{F9}');
  await screen.findByRole('heading', { name: 'Venda concluída' });
  await act(() => new Promise((r) => setTimeout(r, 50)));
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});

it.each([
  ['Saiu, seguir', undefined],
  ['Não saiu', 'Não tenho a certeza'],
])('depois de «%s» o foco vai para «Nova venda»: um Enter não manda outro papel', async (primeiro, segundo) => {
  const simulador = lojaComImpressora();
  if (segundo) simulador.impressora = { ...IMPRESSORA, ligacao: { tipo: 'FILA', nome: 'talões' } };
  simulador.resultadoDaImpressora = 'SEM_CONFIRMACAO';
  const utilizador = await vender(simulador);
  await utilizador.click(await screen.findByRole('button', { name: primeiro }));
  if (segundo) await utilizador.click(screen.getByRole('button', { name: segundo }));
  await waitFor(() => expect(screen.getByRole('button', { name: 'Nova venda' })).toHaveFocus());
  await utilizador.keyboard('{Enter}');
  expect(simulador.impressos).toHaveLength(1);
});

it('a pergunta não tira o foco a quem está a escrever', async () => {
  const simulador = lojaComImpressora();
  let acabar: (saida: 'SEM_CONFIRMACAO') => void = () => {};
  simulador.imprimir = () => new Promise((sim) => (acabar = sim));
  await vender(simulador);
  await waitFor(() => expect(caminhos(simulador, '/impressoes')).toHaveLength(1));
  await pessoa().keyboard('{F2}ág');
  await act(async () => acabar('SEM_CONFIRMACAO'));
  await screen.findByRole('group', { name: 'O talão saiu?' });
  await pessoa().keyboard('ua');
  expect(screen.getByLabelText('Código ou nome do produto (F2)')).toHaveValue('água');
});

it('escolher a impressora e voltar não continua a dizer que não há', async () => {
  const simulador = lojaComImpressora();
  simulador.impressora = null;
  const utilizador = await abrirVenda(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir talão' }));
  await utilizador.click(await screen.findByRole('link', { name: 'Escolher a impressora' }));
  simulador.impressora = IMPRESSORA;
  await utilizador.click(screen.getByRole('link', { name: 'Vendas do POS' }));
  await utilizador.click(await screen.findByRole('link', { name: VENDA.numero }));
  await screen.findByRole('button', { name: 'Imprimir talão' });
  expect(screen.queryByText(/não tem impressora/)).not.toBeInTheDocument();
});

it('escolhida a impressora, o aviso de que não há desaparece', async () => {
  const simulador = lojaComImpressora();
  simulador.impressora = null;
  const utilizador = await vender(simulador);
  await utilizador.click(await screen.findByRole('link', { name: 'Escolher a impressora' }));
  await preencher(utilizador, { 'Endereço da impressora': '192.168.1.50' });
  await utilizador.click(screen.getByRole('button', { name: 'Guardar a impressora' }));
  await screen.findByText('Impressora guardada.');
  expect(screen.queryByText(/não tem impressora/)).not.toBeInTheDocument();
});

it('quando não se sabe se o papel saiu, o aviso não afirma que não saiu', async () => {
  const simulador = lojaComImpressora();
  simulador.falhaAoImprimir = 'ALGO_NOVO';
  await vender(simulador);
  const aviso = await screen.findByRole('alert');
  expect(aviso).toHaveTextContent(
    `O talão da venda ${VENDA.numero} pode não ter saído: veja o papel. A venda está feita: não a repita.`,
  );
  expect(aviso).not.toHaveTextContent('não saiu');
});

it.each([
  ['fica no ecrã', false],
  ['lê o artigo seguinte', true],
])('uma reimpressão à mão que falha avisa uma só vez: quem %s', async (_, sai) => {
  const simulador = lojaComImpressora();
  const utilizador = await vender(simulador);
  await screen.findByText('Talão impresso.');
  let falhar: (erro: unknown) => void = () => {};
  simulador.imprimir = () => new Promise((_, nao) => (falhar = nao));
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir talão outra vez' }));
  await waitFor(() => expect(caminhos(simulador, '/impressoes')).toHaveLength(2));
  if (sai) await lerOSeguinte();
  await act(async () => falhar({ codigo: 'IMPRESSORA_INACESSIVEL' }));
  const aviso = await screen.findByRole('alert');
  expect(aviso).toHaveTextContent(sai ? naoSaiu : MENSAGENS_LIGACAO.IMPRESSORA_INACESSIVEL);
  if (!sai) expect(aviso).not.toHaveTextContent(naoSaiu);
});

/** O jsdom não mede posições: o que não pode descer vem antes no documento. */
const antes = (primeiro: Element, segundo: Element) =>
  expect(primeiro.compareDocumentPosition(segundo) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

it('«Nova venda» vem antes do estado do talão', async () => {
  const simulador = lojaComImpressora();
  await vender(simulador);
  const estado = await screen.findByText('Talão impresso.');
  antes(screen.getByRole('button', { name: 'Nova venda' }), estado);
  antes(screen.getByRole('button', { name: 'Imprimir talão outra vez' }), estado);
});

it('«Concluir a venda» está numa barra fixa, no fim do ecrã', async () => {
  await abrirPos(loja());
  const concluir = screen.getByRole('button', { name: 'Concluir a venda (F9)' });
  expect(concluir.closest('.barra-fixa')).not.toBeNull();
  const fechar = screen.getByRole('button', { name: 'Fechar a sessão POS' });
  expect(fechar.closest('.barra-fixa')).not.toBeNull();
  antes(concluir, fechar);
});

it('na venda consultada, anular e devolver vêm antes do talão, das linhas e do aviso', async () => {
  const simulador = lojaComImpressora([...TUDO, 'faturacao:ver']);
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await abrirVenda(simulador);
  const anular = screen.getByRole('button', { name: 'Anular a venda' });
  antes(anular, screen.getByRole('button', { name: 'Imprimir talão' }));
  antes(anular, screen.getByRole('table', { name: 'Linhas' }));
  antes(screen.getByRole('button', { name: 'Devolver artigos' }), await screen.findByText(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA, { selector: 'p' }));
});

it('os avisos que chegam depois ficam no cabeçalho, fora do conteúdo', async () => {
  const simulador = lojaComImpressora();
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  await vender(simulador);
  const aviso = await screen.findByRole('alert');
  expect(screen.getByRole('banner')).toContainElement(aviso);
  expect(screen.getByRole('banner')).toContainElement(screen.getByRole('region', { name: 'Avisos' }));
});

// O jsdom não tem `scrollIntoView`; o Chrome recente devolve uma promessa, que um efeito não pode devolver.
it('a venda concluída sobe ao aparecer, e «Nova venda» não rebenta com o que o ecrã devolve', async () => {
  const subir = vi.fn(() => Promise.resolve());
  Element.prototype.scrollIntoView = subir;
  try {
    const utilizador = await vender(lojaComImpressora());
    expect(subir).toHaveBeenCalledWith({ block: 'start' });
    await utilizador.click(screen.getByRole('button', { name: 'Nova venda' }));
    expect(await screen.findByLabelText('Código ou nome do produto (F2)')).toBeVisible();
  } finally {
    delete (Element.prototype as Partial<Element>).scrollIntoView;
  }
});

const titulo = () => screen.getByRole('heading', { name: 'Venda concluída' });

it('um código desconhecido lido com a venda concluída avisa por cima dela; os achados ficam por baixo', async () => {
  await vender(loja());
  await ler('000000000000');
  antes(await screen.findByText('Código desconhecido: 000000000000'), titulo());
  await pessoa().type(screen.getByLabelText('Código ou nome do produto (F2)'), 'cimento 50{Enter}');
  antes(screen.getByRole('button', { name: 'Nova venda' }), await screen.findByRole('button', { name: /Cimento/ }));
});

it('a falha de rede ao procurar com a venda concluída diz-se por cima dela', async () => {
  const simulador = loja();
  await vender(simulador);
  simulador.rotas['GET /pos/produtos'] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  await ler(COD_AGUA);
  antes(await screen.findByRole('alert'), titulo());
});

it('o segundo clique de um duplo clique em «Concluir a venda» não activa o que aparece', async () => {
  const simulador = lojaComImpressora();
  await vender(simulador);
  await screen.findByText('Talão impresso.');
  fireEvent.click(screen.getByRole('button', { name: 'Abrir PDF' }), { detail: 2 });
  fireEvent.click(screen.getByRole('button', { name: 'Imprimir talão outra vez' }), { detail: 2 });
  fireEvent.click(screen.getByRole('button', { name: 'Nova venda' }), { detail: 2 });
  expect(titulo()).toBeVisible();
  expect(simulador.pedidos.filter((p) => p.caminho.endsWith('/pdf'))).toEqual([]);
  expect(simulador.impressos).toHaveLength(1);
});

it('vários avisos: o mais recente primeiro, e diz-se quantos são', async () => {
  const simulador = lojaComImpressora();
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  let n = 0;
  simulador.rotas['POST /pos/vendas'] = () => {
    n++;
    return resposta(201, { ...VENDA, id: `v${n}`, fatura: `f${n}`, numero: `VND/${n}` });
  };
  await vender(simulador);
  await screen.findByRole('alert');
  expect(screen.queryByText(/avisos$/)).not.toBeInTheDocument();
  await lerOSeguinte();
  await pessoa().keyboard('{F8}{F9}');
  await waitFor(() => expect(screen.getAllByRole('alert')).toHaveLength(2));
  expect(screen.getAllByRole('alert').map((a) => /VND\/\d/.exec(a.textContent ?? '')?.[0])).toEqual(['VND/2', 'VND/1']);
  expect(within(screen.getByRole('banner')).getByText('2 avisos')).toBeVisible();
});

it('fechar a sessão POS com artigos no carrinho pede confirmação', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/sessoes/{id}/fecho'] = () => resposta(204);
  const utilizador = await abrirPos(simulador);
  const fechos = () => simulador.pedidos.filter((p) => p.caminho.endsWith('/fecho'));
  await lerOSeguinte();
  await utilizador.click(screen.getByRole('button', { name: 'Fechar a sessão POS' }));
  expect(screen.getByRole('alertdialog', { name: 'Fechar a sessão POS?' })).toHaveFocus();
  expect(fechos()).toEqual([]);
  await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
  expect(screen.getByRole('button', { name: 'Fechar a sessão POS' })).toHaveFocus();
  await utilizador.click(screen.getByRole('button', { name: 'Fechar a sessão POS' }));
  await utilizador.click(screen.getByRole('button', { name: 'Fechar a sessão' }));
  await screen.findByRole('button', { name: 'Abrir sessão POS' });
  expect(fechos()).toHaveLength(1);
});

it('com o carrinho vazio, a sessão POS fecha sem perguntar', async () => {
  const simulador = loja();
  simulador.rotas['POST /pos/sessoes/{id}/fecho'] = () => resposta(204);
  const utilizador = await abrirPos(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Fechar a sessão POS' }));
  await screen.findByRole('button', { name: 'Abrir sessão POS' });
});

const pergunta = () => screen.queryByRole('alertdialog', { name: 'Fechar a sessão POS?' });
const fecharPos = () => screen.getByRole('button', { name: 'Fechar a sessão POS' });

it('a pergunta de fechar a sessão POS não passa de uma venda para a outra', async () => {
  const utilizador = await abrirPos(loja());
  await lerOSeguinte();
  await utilizador.click(fecharPos());
  expect(pergunta()).toBeVisible();
  await pessoa().keyboard('{F8}{F9}');
  await screen.findByRole('heading', { name: 'Venda concluída' });
  await utilizador.click(screen.getByRole('button', { name: 'Nova venda' }));
  expect(pergunta()).not.toBeInTheDocument();
  await lerOSeguinte();
  expect(pergunta()).not.toBeInTheDocument();
});

it('tirados os artigos, a pergunta de fechar a sessão POS sai e não volta sozinha', async () => {
  const utilizador = await abrirPos(loja());
  await lerOSeguinte();
  await utilizador.click(fecharPos());
  await utilizador.click(screen.getByRole('button', { name: /^Retirar Água/ }));
  expect(pergunta()).not.toBeInTheDocument();
  await lerOSeguinte();
  expect(pergunta()).not.toBeInTheDocument();
});

it('o alerta do código só desloca o ecrã quando aparece, não a cada desenho', async () => {
  const subir = vi.fn();
  Element.prototype.scrollIntoView = subir;
  try {
    const utilizador = await abrirPos(loja());
    await ler('000000000000');
    await screen.findByText('Código desconhecido: 000000000000');
    expect(subir).toHaveBeenCalledTimes(1);
    await utilizador.type(screen.getByLabelText('Código ou nome do produto (F2)'), 'cim');
    expect(subir).toHaveBeenCalledTimes(1);
    await ler('999999999999');
    await screen.findByText('Código desconhecido: 999999999999');
    expect(subir).toHaveBeenCalledTimes(2);
  } finally {
    delete (Element.prototype as Partial<Element>).scrollIntoView;
  }
});

it('a impressão pedida que falha mais tarde avisa sem tirar o foco', async () => {
  const simulador = lojaComImpressora();
  const utilizador = await vender(simulador);
  await screen.findByText('Talão impresso.');
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  const imprimir = screen.getByRole('button', { name: 'Imprimir talão outra vez' });
  await utilizador.click(imprimir);
  expect(await screen.findByRole('alert')).toBeVisible();
  expect(imprimir).toHaveFocus();
});
