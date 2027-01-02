import { act, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { render } from '@testing-library/react';
import { Aplicacao } from './Aplicacao';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes } from './testes/dados';
import { ADMIN, adiada, daqui, modulos, OPERADOR, recusa, resposta, Simulador } from './testes/simulador';

const RUI = { ...OPERADOR, permissoes: ['pos:operar', 'caixa:leitura', 'caixa:fecho', 'vendas:ver'] };
const OPERADORES: Esquemas['Operadores'] = { itens: [{ id: RUI.id, nome: 'Rui Caixa' }, { id: ADMIN.id, nome: 'Ana Admin' }] };
const T1: Esquemas['TerminalPos'] = { id: 't1', codigo: 'T1', nome: 'Caixa 1', activo: true, destePosto: true, posto: 'p1' };
const DE_OUTRO: Esquemas['SessaoDeCaixa'] = {
  id: 's1',
  numero: 'CXS/2026/000001',
  terminal: 't1',
  responsavel: ADMIN.id,
  estado: 'ABERTA',
  abertaEm: '2026-12-31T06:00:00.000Z',
  fundoInicial: '500.00',
  totalEntradas: '0.00',
  totalSaidas: '0.00',
  esperado: '500.00',
};

/** O que o contrato marca com x-por-pin, mais o que é público com o Posto. */
const PASSA_POR_PIN = /^(GET (\/saude|\/arranque|\/sessao|\/sessao\/operadores|\/modulos|\/licenca|\/avisos|\/terminais-pos|\/caixa\/.*|\/pos\/.*)|POST (\/sessao\/pin|\/caixa\/.*|\/pos\/.*)|DELETE \/sessao)$/;

function posto(quem = RUI) {
  const simulador = new Simulador();
  comSessao(simulador);
  simulador.rotas['GET /sessao/operadores'] = () => resposta(200, OPERADORES);
  simulador.rotas['POST /sessao/pin'] = () => resposta(201, { testemunho: 'por-pin', expiraEm: daqui(12), utilizador: quem });
  simulador.rotas['GET /sessao'] = () => resposta(200, quem);
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ CAIXA: 'ACTIVO', FATURACAO: 'ACTIVO' }));
  simulador.rotas['GET /terminais-pos'] = () => resposta(200, { itens: [{ ...T1, caixaAberto: 's1' }] });
  simulador.rotas['GET /caixa/sessoes'] = () => resposta(200, { itens: [DE_OUTRO], total: 1 });
  simulador.rotas['GET /caixa/sessoes/{id}'] = () => resposta(200, DE_OUTRO);
  simulador.rotas['GET /caixa/sessoes/{id}/movimentos'] = () => resposta(200, { itens: [], total: 0 });
  return simulador;
}

async function entrarComPin(simulador: Simulador, pin = '2580') {
  const utilizador = abrir(simulador);
  await utilizador.click(await screen.findByRole('button', { name: 'Entrar com PIN: Rui Caixa' }));
  await utilizador.type(screen.getByLabelText('PIN'), pin);
  await utilizador.click(screen.getByRole('button', { name: 'Entrar com o PIN' }));
  return utilizador;
}

it('entra por PIN escolhendo o nome, e a sessão só mostra o que é do POS', async () => {
  const simulador = posto({ ...ADMIN, id: RUI.id, permissoes: [...ADMIN.permissoes, 'caixa:leitura', 'faturacao:ver', 'clientes:ver'] });
  const utilizador = await entrarComPin(simulador);
  expect(await screen.findByRole('button', { name: 'Trocar de operador' })).toBeVisible();
  expect(screen.queryByRole('link', { name: /Utilizadores|Numeração|Postos|Clientes|Facturas|Taxas|Empresa|Terminais|palavra-passe|meu PIN|Licença|Faturação/ })).not.toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Impressora' })).toBeVisible();
  await utilizador.click(await screen.findByRole('link', { name: 'Sessões de caixa' }));
  await utilizador.click(await screen.findByRole('link', { name: DE_OUTRO.numero }));
  await screen.findByRole('heading', { name: `Caixa ${DE_OUTRO.numero}` });
  expect(simulador.pedidos.map((p) => `${p.metodo} ${p.caminho.split('?')[0]}`).filter((p) => !PASSA_POR_PIN.test(p))).toEqual([]);
  expect(simulador.pedidos.find((p) => p.caminho === '/sessao/pin')?.corpo).toEqual({ utilizador: RUI.id, pin: '2580' });
});

it('um PIN errado apaga-se do ecrã e diz porquê', async () => {
  const simulador = posto();
  simulador.rotas['POST /sessao/pin'] = () => recusa('PIN_ERRADO', 401);
  await entrarComPin(simulador, '1111');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PIN_ERRADO);
  expect(screen.getByLabelText('PIN')).toHaveValue('');
});

it('com o PIN bloqueado diz que não passa com o tempo e leva à palavra-passe', async () => {
  const simulador = posto();
  simulador.rotas['POST /sessao/pin'] = () => recusa('PIN_BLOQUEADO', 403);
  const utilizador = await entrarComPin(simulador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PIN_BLOQUEADO);
  expect(screen.getByText(/não passa com o tempo/)).toBeVisible();
  await utilizador.click(screen.getByRole('button', { name: 'Usar a palavra-passe' }));
  expect(screen.getByLabelText('Nome de utilizador')).toHaveFocus();
});

it('a sessão por PIN bloqueia ao fim de 10 minutos sem uso', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  try {
    const simulador = posto();
    await entrarComPin(simulador);
    await screen.findByRole('button', { name: 'Trocar de operador' });
    await act(() => vi.advanceTimersByTimeAsync(9 * 60_000));
    expect(screen.getByRole('button', { name: 'Trocar de operador' })).toBeVisible();
    await act(() => vi.advanceTimersByTimeAsync(2 * 60_000));
    expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
    expect(screen.getByRole('status')).toHaveTextContent('bloqueou por falta de uso');
    expect(simulador.pedidos).toContainEqual(expect.objectContaining({ metodo: 'DELETE', caminho: '/sessao' }));
  } finally {
    vi.useRealTimers();
  }
});

it('usar o ecrã volta a contar os 10 minutos', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  try {
    const utilizador = await entrarComPin(posto());
    await screen.findByRole('button', { name: 'Trocar de operador' });
    await act(() => vi.advanceTimersByTimeAsync(8 * 60_000));
    await utilizador.keyboard('{Shift}');
    await act(() => vi.advanceTimersByTimeAsync(8 * 60_000));
    expect(screen.getByRole('button', { name: 'Trocar de operador' })).toBeVisible();
  } finally {
    vi.useRealTimers();
  }
});

it('depois de o computador dormir, a primeira tecla bloqueia em vez de voltar a contar', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  try {
    const utilizador = await entrarComPin(posto());
    await screen.findByRole('button', { name: 'Trocar de operador' });
    // O relógio andou; os temporizadores não.
    vi.setSystemTime(Date.now() + 14 * 60_000);
    await utilizador.keyboard('{F2}');
    expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
    expect(screen.getByRole('status')).toHaveTextContent('bloqueou por falta de uso');
  } finally {
    vi.useRealTimers();
  }
});

it('define o próprio PIN com a palavra-passe e apaga-o do ecrã', async () => {
  const simulador = posto();
  simulador.rotas['PUT /sessao/pin'] = () => recusa('PIN_FRACO', 422);
  const utilizador = userEvent.setup();
  render(<Aplicacao ligacao={simulador} />);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'O meu PIN' }));
  await preencher(utilizador, { 'Palavra-passe actual': 'palavra-secreta-1', 'Novo PIN': '1234', 'Repetir o PIN': '1234' });
  await utilizador.click(screen.getByRole('button', { name: 'Definir o PIN' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PIN_FRACO);
  expect(screen.getByLabelText('Novo PIN')).toHaveValue('');
  expect(screen.getByLabelText('Repetir o PIN')).toHaveValue('');

  await preencher(utilizador, { 'Palavra-passe actual': 'palavra-secreta-1', 'Novo PIN': '2580', 'Repetir o PIN': '2581' });
  await utilizador.click(screen.getByRole('button', { name: 'Definir o PIN' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Os PIN não são iguais.');
  simulador.rotas['PUT /sessao/pin'] = () => resposta(204);
  await preencher(utilizador, { 'Palavra-passe actual': 'palavra-secreta-1', 'Novo PIN': '2580', 'Repetir o PIN': '2580' });
  await utilizador.click(screen.getByRole('button', { name: 'Definir o PIN' }));
  expect(await screen.findByText('PIN definido.')).toBeVisible();
  expect(simulador.pedidos.filter((p) => p.metodo === 'PUT').map((p) => p.corpo)).toEqual([
    { palavraPasse: 'palavra-secreta-1', pin: '1234' },
    { palavraPasse: 'palavra-secreta-1', pin: '2580' },
  ]);
});

it('um administrador apaga o PIN de outra pessoa', async () => {
  const simulador = posto();
  comSessao(simulador);
  simulador.rotas['GET /utilizadores'] = () =>
    resposta(200, [{ id: RUI.id, nomeUtilizador: 'rui', nome: 'Rui', papeis: ['OPERADOR'], activo: true, bloqueado: false }]);
  simulador.rotas['DELETE /utilizadores/{id}/pin'] = () => resposta(204);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Utilizadores' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Apagar o PIN de rui' }));
  expect(await screen.findByText('PIN de rui apagado.')).toBeVisible();
});

async function fecharDeOutro(simulador: Simulador) {
  const utilizador = await entrarComPin(simulador);
  await utilizador.click(await screen.findByRole('link', { name: 'Sessões de caixa' }));
  await utilizador.click(await screen.findByRole('link', { name: DE_OUTRO.numero }));
  await utilizador.click(await screen.findByRole('button', { name: 'Fechar o caixa' }));
  await preencher(utilizador, { 'Dinheiro contado (MT)': '500' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar o fecho' }));
  return utilizador;
}

it('o que pede aprovação repete-se com o supervisor e o PIN, que se apaga a cada tentativa', async () => {
  const simulador = posto();
  simulador.rotas['POST /caixa/sessoes/{id}/fecho'] = (pedido) => {
    if (!pedido.aprovacao) return recusa('APROVACAO_NECESSARIA', 403);
    if (pedido.aprovacao.pin !== '9753') return recusa('PIN_ERRADO', 401);
    return resposta(200, { ...DE_OUTRO, estado: 'FECHADA', contado: '500.00', diferenca: '0.00' });
  };
  const utilizador = await fecharDeOutro(simulador);
  const dialogo = await screen.findByRole('dialog', { name: 'Aprovação do supervisor' });
  // Ninguém se aprova a si próprio.
  expect(within(dialogo).getAllByRole('option').map((o) => o.textContent)).toEqual(['Ana Admin']);
  const pin = within(dialogo).getByLabelText('PIN do supervisor');
  expect(pin).toHaveFocus();
  // Sem 4 a 6 algarismos não se gasta uma tentativa.
  await utilizador.type(pin, '12{Enter}');
  expect(await within(dialogo).findByRole('alert')).toHaveTextContent('O PIN tem 4 a 6 algarismos.');
  expect(pin).toHaveValue('');
  await utilizador.type(pin, '1111');
  await utilizador.click(within(dialogo).getByRole('button', { name: 'Aprovar' }));
  expect(await within(dialogo).findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PIN_ERRADO);
  expect(pin).toHaveValue('');
  await utilizador.type(pin, '9753{Enter}');
  expect(await screen.findByText('Caixa fechado.')).toBeVisible();
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(simulador.pedidos.filter((p) => p.caminho.endsWith('/fecho')).map((p) => p.aprovacao)).toEqual([
    undefined,
    { utilizador: ADMIN.id, pin: '1111' },
    { utilizador: ADMIN.id, pin: '9753' },
  ]);
});

it('desistir da aprovação não faz nada e diz porquê', async () => {
  const simulador = posto();
  simulador.rotas['POST /caixa/sessoes/{id}/fecho'] = () => recusa('APROVACAO_NECESSARIA', 403);
  const utilizador = await fecharDeOutro(simulador);
  await screen.findByRole('dialog');
  await utilizador.keyboard('{Escape}');
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.APROVACAO_NECESSARIA);
});

it('uma sessão que acaba com a aprovação a caminho volta à entrada sem guardar o PIN', async () => {
  const simulador = posto();
  const lenta = adiada();
  simulador.rotas['POST /caixa/sessoes/{id}/fecho'] = (pedido) =>
    pedido.aprovacao ? lenta.promessa : recusa('APROVACAO_NECESSARIA', 403);
  const utilizador = await fecharDeOutro(simulador);
  const dialogo = await screen.findByRole('dialog');
  await utilizador.type(within(dialogo).getByLabelText('PIN do supervisor'), '9753{Enter}');
  expect(within(dialogo).getByRole('button', { name: 'Cancelar' })).toBeDisabled();
  await act(async () => lenta.entregar(recusa('SESSAO_INVALIDA', 401)));
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
  expect(document.body.innerHTML).not.toContain('9753');
});

it('sem PIN definido por ninguém, a entrada é só pela palavra-passe', async () => {
  const simulador = posto();
  simulador.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [] });
  simulador.rotas['GET /sessao'] = () => resposta(200, comPermissoes([]));
  abrir(simulador);
  await screen.findByLabelText('Palavra-passe');
  expect(screen.queryByText(/Entrar com PIN/)).not.toBeInTheDocument();
});
