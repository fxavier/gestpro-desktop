import { act, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, JOSE, LICENCA_EM_LEITURA } from './testes/dados';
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
const ler = (codigo: string) => userEvent.setup({ delay: null }).keyboard(`${codigo}{Enter}`);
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

it('anula uma venda com a aprovação do supervisor, devolvendo pelos meios originais', async () => {
  const simulador = loja(['pos:operar', 'vendas:ver']);
  simulador.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [{ id: 'sup', nome: 'Sara' }] });
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = (pedido) =>
    pedido.aprovacao ? resposta(201, { ...VENDA, anulada: true }) : recusa('APROVACAO_NECESSARIA', 403);
  const utilizador = await abrirVenda(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Anular a venda' }));
  await utilizador.type(screen.getByLabelText('Motivo'), 'Engano no artigo');
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a anulação' }));
  await utilizador.type(await screen.findByLabelText('PIN do supervisor'), '2580{Enter}');
  expect(await screen.findByText('Venda anulada.')).toBeVisible();
  const [primeiro, segundo] = simulador.pedidos.filter((p) => p.caminho === '/pos/vendas/v1/devolucoes');
  expect(segundo?.corpo).toEqual(primeiro?.corpo);
  expect(segundo?.corpo).toEqual({ id: expect.any(String), motivo: 'Engano no artigo', devolucao: [{ meio: 'DINHEIRO', valor: '1126.36' }] });
  expect(segundo?.aprovacao).toEqual({ utilizador: 'sup', pin: '2580' });
});

it('devolve parte e usa o valor a devolver que o servidor diz', async () => {
  const simulador = loja();
  let tentativas = 0;
  simulador.rotas['POST /pos/vendas/{id}/devolucoes'] = () =>
    ++tentativas === 1
      ? { estado: 422, corpo: { ...recusa('PAGAMENTOS_NAO_BATEM_TOTAL', 422).corpo, detalhes: { aDevolver: '563.18' } } }
      : resposta(201, VENDA);
  const utilizador = await abrirVenda(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Devolver artigos' }));
  await preencher(utilizador, { Motivo: 'Saco rasgado', 'Devolver de Cimento 50 kg': '1' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a devolução' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('A devolver: 563,18 MT');
  expect(screen.getByLabelText('Devolver em Dinheiro (MT)')).toHaveValue('563,18');
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar a devolução' }));
  expect(await screen.findByText('Devolução registada.')).toBeVisible();
  const pedidos = simulador.pedidos.filter((p) => p.caminho === '/pos/vendas/v1/devolucoes').map((p) => p.corpo);
  expect(pedidos).toEqual([
    { id: expect.any(String), motivo: 'Saco rasgado', linhas: [{ ordem: 0, quantidade: '1' }] },
    { id: expect.any(String), motivo: 'Saco rasgado', linhas: [{ ordem: 0, quantidade: '1' }], devolucao: [{ meio: 'DINHEIRO', valor: '563.18' }] },
  ]);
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
