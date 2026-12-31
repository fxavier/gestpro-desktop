import { screen, waitFor, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, JOSE, LICENCA_EM_LEITURA } from './testes/dados';
import { ADMIN, modulos, recusa, resposta, Simulador } from './testes/simulador';

const VER = ['clientes:ver', 'fornecedores:ver', 'financas:banca:contas:leitura', 'faturacao:leitura'];
const TUDO = [
  ...VER,
  'clientes:criar',
  'clientes:editar',
  'clientes:desativar',
  'fornecedores:criar',
  'fornecedores:editar',
  'fornecedores:arquivar',
  'financas:banca:contas:escrita',
];

const FORNECEDOR: Esquemas['Fornecedor'] = {
  id: 'f1',
  activo: true,
  codigo: 'FOR-1',
  nome: 'Cimentos do Dondo',
  tipo: 'JURIDICA',
  nuit: '400999888',
  diasPagamento: 15,
};
const BANCO: Esquemas['ContaBancaria'] = { id: 'b1', activa: true, nome: 'BIM', tipo: 'BANCO', conta: '121' };
const CONTA: Esquemas['ContaCorrente'] = {
  emAberto: '12000.00',
  vencido: '2000.00',
  creditoUtilizado: '12000.00',
  limiteCredito: '10000',
  itens: [
    { documento: 'cccccccc-0000-0000-0000-000000000001', tipo: 'FATURA', numero: 'FAT/2026/000001', data: '2026-03-10T22:30:00.000Z', debito: '12000.00', credito: '0.00' },
    { documento: 'r1', tipo: 'RECEBIMENTO', numero: 'REC/1', data: '2026-03-12T10:00:00.000Z', debito: '0.00', credito: '500.00' },
  ],
  total: 2,
};

function servidor(permissoes = TUDO) {
  const simulador = new Simulador();
  let clientes: Esquemas['Cliente'][] = [{ ...JOSE, limiteCredito: '5000.00' }];
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO' }));
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: clientes, total: clientes.length });
  simulador.rotas['GET /clientes/{id}'] = () => resposta(200, { ...JOSE });
  simulador.rotas['PUT /clientes/{id}'] = (pedido) => {
    const dados = pedido.corpo as Esquemas['DadosDoCliente'];
    // Como o servidor: o que não vai no pedido fica como está.
    const alterado = { ...clientes[0], ...JOSE, limiteCredito: clientes[0]?.limiteCredito, ...dados };
    clientes = [alterado];
    return resposta(200, alterado);
  };
  simulador.rotas['POST /clientes'] = () => recusa('NUIT_EM_USO', 409);
  simulador.rotas['GET /clientes/{id}/conta-corrente'] = () => resposta(200, CONTA);
  simulador.rotas['GET /fornecedores'] = () => resposta(200, { itens: [FORNECEDOR], total: 1 });
  simulador.rotas['POST /fornecedores'] = () => recusa('FORNECEDOR_EM_USO', 409);
  simulador.rotas['PUT /fornecedores/{id}'] = () => resposta(200, FORNECEDOR);
  simulador.rotas['DELETE /fornecedores/{id}/activacao'] = () => resposta(204);
  simulador.rotas['GET /contas-bancarias'] = () => resposta(200, { itens: [BANCO] });
  simulador.rotas['POST /contas-bancarias'] = () => recusa('CONTA_BANCARIA_INVALIDA', 409);
  simulador.rotas['DELETE /contas-bancarias/{id}/activacao'] = () => resposta(204);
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

const enviados = (simulador: Simulador, metodo: string) =>
  simulador.pedidos.filter((p) => p.metodo === metodo && p.caminho !== '/sessao').map((p) => p.corpo as Record<string, unknown>);

it('o limite de crédito vê-se, só segue se mudar, e apagá-lo manda 0', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Clientes');
  expect((await screen.findByRole('rowheader', { name: JOSE.nome })).parentElement).toHaveTextContent(/5\s?000,00/);
  await utilizador.click(screen.getByRole('button', { name: `Alterar ${JOSE.nome}` }));
  expect(screen.getByLabelText('Limite de crédito (MT)')).toHaveValue('5000,00');
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  await screen.findByRole('heading', { name: 'Novo cliente' });
  expect(enviados(simulador, 'PUT')[0]).not.toHaveProperty('limiteCredito');

  await utilizador.click(await screen.findByRole('button', { name: `Alterar ${JOSE.nome}` }));
  await utilizador.clear(screen.getByLabelText('Limite de crédito (MT)'));
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  await screen.findByRole('heading', { name: 'Novo cliente' });
  expect(enviados(simulador, 'PUT')[1]).toMatchObject({ limiteCredito: '0' });
});

it('abre a conta-corrente do cliente, com o aviso de limite ultrapassado', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Clientes');
  await utilizador.click(await screen.findByRole('link', { name: `Conta-corrente de ${JOSE.nome}` }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Conta-corrente' })).toHaveFocus();
  expect(await screen.findByText(/ultrapassa o limite de crédito/)).toBeVisible();
  const tabela = screen.getByRole('table', { name: 'Movimentos da conta' });
  expect(tabela).toHaveTextContent(/Factura.*FAT\/2026\/000001.*12\s?000,00/);
  expect(tabela).toHaveTextContent(/Recebimento.*REC\/1.*500,00/);
});

it('cria e altera fornecedores e mostra a recusa de código ou NUIT repetido', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Fornecedores');
  await screen.findByRole('rowheader', { name: FORNECEDOR.nome });
  await preencher(utilizador, { Código: 'FOR-2', Nome: 'Areias', NUIT: '400111222' });
  await utilizador.click(screen.getByRole('button', { name: 'Criar fornecedor' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.FORNECEDOR_EM_USO);
  expect(enviados(simulador, 'POST')[0]).toEqual({ codigo: 'FOR-2', nome: 'Areias', tipo: 'JURIDICA', nuit: '400111222', diasPagamento: 30 });
  await utilizador.click(screen.getByRole('button', { name: `Alterar ${FORNECEDOR.nome}` }));
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  await screen.findByRole('heading', { name: 'Novo fornecedor' });
  await utilizador.click(await screen.findByRole('button', { name: `Desactivar ${FORNECEDOR.nome}` }));
  await utilizador.click(screen.getByRole('button', { name: 'Desactivar' }));
  await screen.findByRole('rowheader', { name: FORNECEDOR.nome });
  expect(simulador.pedidos.some((p) => p.metodo === 'DELETE' && p.caminho === '/fornecedores/f1/activacao')).toBe(true);
});

it('cria contas bancárias; a conta do plano errada fica no campo', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Contas bancárias');
  await screen.findByRole('rowheader', { name: 'BIM' });
  expect(screen.queryByLabelText('Pesquisar')).not.toBeInTheDocument();
  await preencher(utilizador, { Nome: 'M-Pesa', 'Conta do plano': '11' });
  await utilizador.selectOptions(screen.getByLabelText('Tipo'), 'CARTEIRA_MOVEL');
  await utilizador.click(screen.getByRole('button', { name: 'Criar conta bancária' }));
  await screen.findByRole('alert');
  expect(screen.getByLabelText('Conta do plano')).toHaveAccessibleDescription(new RegExp(MENSAGENS_ERRO.CONTA_BANCARIA_INVALIDA));
  expect(enviados(simulador, 'POST')[0]).toEqual({ nome: 'M-Pesa', tipo: 'CARTEIRA_MOVEL', conta: '11' });
});

it('sem permissão só se consulta', async () => {
  await abrirEm(servidor(VER), 'Fornecedores');
  await screen.findByRole('rowheader', { name: FORNECEDOR.nome });
  expect(screen.queryByRole('button', { name: 'Criar fornecedor' })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: `Alterar ${FORNECEDOR.nome}` })).not.toBeInTheDocument();
});

it('em Leitura os fornecedores não se gravam e o ecrã diz porquê', async () => {
  const simulador = servidor();
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await abrirEm(simulador, 'Fornecedores');
  expect(await screen.findByRole('button', { name: 'Criar fornecedor' })).toBeDisabled();
  expect(screen.getAllByText(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA, { selector: 'p' })[0]).toBeVisible();
});

const desactivacoes = (simulador: Simulador) => simulador.pedidos.filter((p) => p.metodo === 'DELETE' && p.caminho.endsWith('/activacao'));

it.each([
  ['Clientes', JOSE.nome],
  ['Fornecedores', FORNECEDOR.nome],
])('%s: desactivar pergunta o motivo, que segue se se escreveu um', async (area, nome) => {
  const simulador = servidor();
  simulador.rotas['DELETE /clientes/{id}/activacao'] = () => resposta(204);
  const utilizador = await abrirEm(simulador, area);
  const botao = () => screen.getByRole('button', { name: `Desactivar ${nome}` });
  await utilizador.click(await screen.findByRole('button', { name: `Desactivar ${nome}` }));
  expect(screen.getByRole('alertdialog', { name: `Desactivar ${nome}?` })).toHaveFocus();
  await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
  expect(botao()).toHaveFocus();
  expect(desactivacoes(simulador)).toEqual([]);

  await utilizador.click(botao());
  await utilizador.type(screen.getByLabelText('Motivo (opcional)'), '  Fechou a obra  ');
  await utilizador.click(screen.getByRole('button', { name: 'Desactivar' }));
  await waitFor(() => expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument());
  // O foco fica no botão da linha, que este servidor continua a dar como activa.
  await waitFor(() => expect(botao()).toHaveFocus());
  await utilizador.click(botao());
  await utilizador.click(screen.getByRole('button', { name: 'Desactivar' }));
  await waitFor(() => expect(desactivacoes(simulador)).toHaveLength(2));
  expect(desactivacoes(simulador).map((p) => p.corpo)).toEqual([{ motivo: 'Fechou a obra' }, undefined]);
});

const HISTORICO: Esquemas['HistoricoDoCliente'] = {
  total: 4,
  itens: [
    { id: 'a1', tipo: 'DESACTIVACAO', data: '2026-03-20T10:00:00.000Z', motivo: 'Fechou a obra', autor: ADMIN.id },
    { id: 'n1', tipo: 'COMPENSACAO', data: '2026-03-15T10:00:00.000Z', numero: 'NC/1', valor: '200.00', fatura: 'FAT/2026/000001' },
    { id: 'r1', tipo: 'RECEBIMENTO', data: '2026-03-12T10:00:00.000Z', numero: 'REC/1', debito: '0.00', credito: '500.00' },
    { id: 'f9', tipo: 'FATURA_RECIBO', data: '2026-03-10T10:00:00.000Z', numero: 'FR/1', debito: '100.00', credito: '100.00', venda: 'VND/7' },
  ],
};

it('abre o histórico do cliente, com os documentos, o motivo da desactivação e a compensação', async () => {
  const simulador = servidor();
  simulador.rotas['GET /clientes/{id}/historico'] = () => resposta(200, HISTORICO);
  const utilizador = await abrirEm(simulador, 'Clientes');
  await utilizador.click(await screen.findByRole('link', { name: `Histórico de ${JOSE.nome}` }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Histórico do cliente' })).toHaveFocus();
  const tabela = await screen.findByRole('table', { name: 'Histórico' });
  const [, desactivado, compensacao, recebimento, factura] = within(tabela).getAllByRole('row');
  expect(desactivado).toHaveTextContent(/Desactivado.*Motivo: Fechou a obra/);
  expect(compensacao).toHaveTextContent(/Compensação.*NC\/1.*Abateu 200,00 MT à factura FAT\/2026\/000001/);
  expect(recebimento).toHaveTextContent(/Recebimento.*REC\/1.*500,00/);
  expect(factura).toHaveTextContent(/Factura-recibo.*FR\/1.*Venda do POS VND\/7/);
  expect(within(factura as HTMLElement).getByRole('link', { name: 'FR/1' })).toBeVisible();
  expect(within(compensacao as HTMLElement).queryByRole('link')).not.toBeInTheDocument();
});

it('sem ler facturação não há histórico', async () => {
  await abrirEm(servidor(TUDO.filter((p) => p !== 'faturacao:leitura')), 'Clientes');
  await screen.findByRole('rowheader', { name: JOSE.nome });
  expect(screen.queryByRole('link', { name: `Histórico de ${JOSE.nome}` })).not.toBeInTheDocument();
});

it('activar outro registo não fecha a caixa do motivo nem perde o texto', async () => {
  const simulador = servidor();
  const EVA = { ...JOSE, id: 'aaaaaaaa-0000-0000-0000-000000000002', nome: 'Eva, Lda', activo: false };
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE, EVA], total: 2 });
  simulador.rotas['PUT /clientes/{id}/activacao'] = () => resposta(204);
  const utilizador = await abrirEm(simulador, 'Clientes');
  await utilizador.click(await screen.findByRole('button', { name: `Desactivar ${JOSE.nome}` }));
  await utilizador.type(screen.getByLabelText('Motivo (opcional)'), 'Fechou');
  await utilizador.click(screen.getByRole('button', { name: `Activar ${EVA.nome}` }));
  await waitFor(() => expect(screen.getByRole('button', { name: `Activar ${EVA.nome}` })).toHaveFocus());
  expect(screen.getByLabelText('Motivo (opcional)')).toHaveValue('Fechou');
});

it('quem já escreve o motivo não perde o foco quando a activação de outro acaba', async () => {
  const simulador = servidor();
  const EVA = { ...JOSE, id: 'aaaaaaaa-0000-0000-0000-000000000002', nome: 'Eva, Lda', activo: false };
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE, EVA], total: 2 });
  let acabar = () => {};
  simulador.rotas['PUT /clientes/{id}/activacao'] = () =>
    new Promise((ok) => {
      acabar = () => ok(resposta(204));
    });
  const utilizador = await abrirEm(simulador, 'Clientes');
  await utilizador.click(await screen.findByRole('button', { name: `Desactivar ${JOSE.nome}` }));
  const activar = () => screen.getByRole('button', { name: `Activar ${EVA.nome}` });
  await utilizador.click(activar());
  await utilizador.type(screen.getByLabelText('Motivo (opcional)'), 'Fechou');
  expect(activar()).toBeDisabled();
  acabar();
  await waitFor(() => expect(activar()).toBeEnabled());
  await utilizador.keyboard(' a obra');
  expect(screen.getByLabelText('Motivo (opcional)')).toHaveValue('Fechou a obra');
});

it.each([
  [[...TUDO, 'admin:ver_utilizadores'], true],
  [TUDO, false],
])('o autor no histórico só se mostra a quem vê os utilizadores (%#)', async (permissoes, mostra) => {
  const simulador = servidor(permissoes);
  simulador.rotas['GET /clientes/{id}/historico'] = () => resposta(200, HISTORICO);
  simulador.rotas['GET /utilizadores'] = () =>
    resposta(200, [{ id: ADMIN.id, nome: ADMIN.nome, nomeUtilizador: 'ana', activo: true, papeis: ['ADMIN'], bloqueado: false }]);
  const utilizador = await abrirEm(simulador, 'Clientes');
  await utilizador.click(await screen.findByRole('link', { name: `Histórico de ${JOSE.nome}` }));
  await screen.findByRole('table', { name: 'Histórico' });
  if (mostra) expect(await screen.findByText('Por ana')).toBeVisible();
  else {
    expect(screen.queryByText(/^Por /)).not.toBeInTheDocument();
    expect(simulador.pedidos.some((p) => p.caminho === '/utilizadores')).toBe(false);
  }
});
