import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { ERROS_DE_COPIA } from './Copias';
import { MENSAGENS_ERRO, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { adiada, modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = ['core_tenancy:ver', 'core_tenancy:configurar'];
type Estado = Esquemas['EstadoDasCopias'];

const BOA = { em: '2026-12-31T06:00:00.000Z', pasta: '2026-12-31T060000Z', documentosEmFalta: 0 };
const FALHOU = { em: '2026-12-31T10:00:00.000Z', erro: 'DESTINO_EM_FALTA' as const };
const ACTIVAS: Estado = {
  situacao: 'ACTIVAS',
  emCurso: false,
  atrasada: false,
  destino: { pasta: '/media/copias', noDiscoDosDados: false },
  haChaveDoFornecedor: true,
  chaveDoFornecedor: false,
  ultimaCopia: BOA,
  ultimaTentativa: BOA,
  ultimoTeste: { em: '2026-12-30T06:00:00.000Z', pasta: '2026-12-30T060000Z' },
};
const COPIAR = 'Copiar agora';

function servidor(estado: Partial<Estado> = {}, permissoes = TUDO) {
  const simulador = new Simulador();
  comSessao(simulador, comPermissoes(permissoes));
  simulador.rotas['GET /copias'] = () => resposta(200, { ...ACTIVAS, ...estado });
  simulador.rotas['POST /copias'] = () => resposta(202);
  return simulador;
}

const passa = (simulador: Simulador, estado: Partial<Estado>) =>
  void (simulador.rotas['GET /copias'] = () => resposta(200, { ...ACTIVAS, ...estado }));

async function abrirEcra(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Cópias de segurança' }));
  await screen.findByRole('heading', { level: 1, name: 'Cópias de segurança' });
  await screen.findByText('Última cópia boa');
  return utilizador;
}

const pedidas = (simulador: Simulador) => simulador.pedidos.filter((p) => p.metodo === 'POST' && p.caminho === '/copias');
const avisos = () => screen.getByRole('region', { name: 'O que precisa de atenção' });
const botao = () => screen.getByRole('button', { name: COPIAR });

const recusar = (codigo: CodigoErro, detalhes?: Record<string, string>) => () => ({
  estado: 409,
  corpo: { ...recusa(codigo, 409).corpo, detalhes },
});

afterEach(() => void vi.useRealTimers());

it('com tudo em ordem: última cópia, destino e teste, sem avisos', async () => {
  await abrirEcra(servidor());
  const valor = (termo: string) => screen.getByText(termo).nextElementSibling;
  expect(valor('Última cópia boa')).toHaveTextContent('31/12/26, 08:00');
  expect(valor('Última tentativa')).toHaveTextContent('Correu bem');
  expect(valor('Destino')).toHaveTextContent('/media/copias');
  expect(valor('Último teste do restauro')).toHaveTextContent('Correu bem');
  expect(screen.queryByRole('region', { name: 'O que precisa de atenção' })).not.toBeInTheDocument();
});

it.each([
  ['sem destino', { situacao: 'SEM_DESTINO', destino: undefined, ultimaCopia: undefined, ultimaTentativa: undefined }, /ainda não há destino/],
  ['sem código', { situacao: 'SEM_CODIGO' }, /ainda não há um Código de recuperação/],
  ['sem escolha', { situacao: 'SEM_ESCOLHA' }, /falta dizer se nós também as podemos abrir/],
  ['velha', { atrasada: true }, /não é das últimas 24 horas/],
  ['nenhuma', { atrasada: true, ultimaCopia: undefined, ultimaTentativa: undefined }, /Ainda não há nenhuma cópia boa/],
  ['falhou', { ultimaTentativa: FALHOU }, /A última cópia falhou.*Ligue ao computador do Servidor/],
  ['a pen saiu depois', { destino: { pasta: 'E:\\', noDiscoDosDados: false, erro: 'DESTINO_EM_FALTA' } }, /Agora não se consegue usar o destino.*Ligue ao computador/],
  ['mesmo disco', { destino: { pasta: '/copias', noDiscoDosDados: true } }, /no mesmo disco dos dados/],
  ['PDF em falta', { ultimaCopia: { ...BOA, documentosEmFalta: 3 } }, /Faltam 3 PDF no servidor/],
  ['teste falhou', { ultimoTeste: { em: BOA.em, erro: 'TESTE_NAO_ABRE' } }, /O último teste do restauro falhou.*não serve para repor/],
] as [string, Partial<Estado>, RegExp][])('avisa: %s', async (_caso, estado, texto) => {
  await abrirEcra(servidor(estado));
  expect(avisos()).toHaveTextContent(texto);
});

it('a ligação para o código fica antes do que muda de tamanho', async () => {
  await abrirEcra(servidor({ atrasada: true }));
  const ligacao = screen.getByRole('link', { name: 'Código de recuperação e a nossa chave' });
  for (const abaixo of [screen.getByText('Última cópia boa'), avisos()])
    expect(ligacao.compareDocumentPosition(abaixo) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
});

it('a mesma falha não se diz duas vezes', async () => {
  await abrirEcra(servidor({ ultimaTentativa: FALHOU, destino: { pasta: 'E:\\', noDiscoDosDados: false, erro: 'DESTINO_EM_FALTA' } }));
  expect(within(avisos()).getAllByText(/Ligue ao computador/)).toHaveLength(1);
});

it('sem preparar o que falta não se copia, e o botão diz porquê', async () => {
  const simulador = servidor({ situacao: 'SEM_ESCOLHA' });
  const utilizador = await abrirEcra(simulador);
  expect(botao()).toHaveAttribute('aria-disabled', 'true');
  expect(botao()).toHaveAccessibleDescription(MENSAGENS_ERRO.COPIAS_SEM_ESCOLHA);
  await utilizador.click(botao());
  expect(pedidas(simulador)).toHaveLength(0);
});

it('copiar agora: segue a cópia até ao fim, sem perder o foco nem aceitar outra', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  passa(simulador, { emCurso: true });
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await utilizador.click(botao());
  expect(await screen.findByText(/Uma cópia ou um teste do restauro está em curso/)).toBeVisible();
  expect(botao()).toHaveFocus();
  await utilizador.click(botao());
  expect(pedidas(simulador)).toHaveLength(1);
  const nova = { ...BOA, em: '2026-12-31T12:00:00.000Z' };
  passa(simulador, { ultimaCopia: nova, ultimaTentativa: nova });
  await act(() => vi.advanceTimersByTimeAsync(6000));
  expect(await screen.findByText(/^Cópia feita/)).toHaveAttribute('role', 'status');
  expect(botao()).not.toHaveAttribute('aria-disabled');
  // Acabada, já não se pergunta nada.
  const antes = simulador.pedidos.length;
  await act(() => vi.advanceTimersByTimeAsync(30_000));
  expect(simulador.pedidos.filter((p) => p.caminho === '/copias').length).toBe(simulador.pedidos.slice(0, antes).filter((p) => p.caminho === '/copias').length);
});

it('com o disco adormecido o pedido é aceite, e a falha que só chega depois vê-se', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  passa(simulador, { emCurso: true });
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await utilizador.click(botao());
  await screen.findByText(/está em curso/);
  passa(simulador, { ultimaTentativa: { em: '2026-12-31T12:00:00.000Z', erro: 'DESTINO_INACESSIVEL' } });
  await act(() => vi.advanceTimersByTimeAsync(6000));
  const alerta = await screen.findByRole('alert');
  expect(alerta).toHaveTextContent('A cópia que pediu falhou.');
  expect(alerta).toHaveTextContent(ERROS_DE_COPIA.DESTINO_INACESSIVEL);
});

it('uma falha antiga não passa pela da cópia pedida agora', async () => {
  const simulador = servidor({ ultimaTentativa: FALHOU });
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(botao());
  expect(await screen.findByText(/parou sem deixar resultado/)).toBeVisible();
  expect(screen.queryByText(/A cópia que pediu falhou/)).not.toBeInTheDocument();
});

it('aceite e sem se conseguir ler o estado: não inventa o fim, e volta a perguntar', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  simulador.rotas['GET /copias'] = () => recusa('ERRO_INTERNO', 500);
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await utilizador.click(botao());
  expect(await screen.findByText(/A cópia começou/)).toBeVisible();
  expect(screen.queryByText(/parou sem deixar resultado|^Cópia feita/)).not.toBeInTheDocument();
  const nova = { ...BOA, em: '2026-12-31T12:00:00.000Z' };
  passa(simulador, { ultimaCopia: nova, ultimaTentativa: nova });
  await act(() => vi.advanceTimersByTimeAsync(6000));
  expect(await screen.findByText(/^Cópia feita/)).toBeVisible();
});

it.each([
  [recusar('DESTINO_DAS_COPIAS_INDISPONIVEL', { erro: 'DESTINO_CHEIO' }), ERROS_DE_COPIA.DESTINO_CHEIO],
  [recusar('COPIA_EM_CURSO'), 'Já está a ser feita uma cópia de segurança, ou um teste do restauro.'],
  [recusar('COPIAS_SEM_DESTINO'), MENSAGENS_ERRO.COPIAS_SEM_DESTINO],
])('a recusa diz o que fazer, e o estado relê-se (%#)', async (falha, texto) => {
  const simulador = servidor();
  simulador.rotas['POST /copias'] = falha;
  const utilizador = await abrirEcra(simulador);
  const lidas = () => simulador.pedidos.filter((p) => p.metodo === 'GET' && p.caminho === '/copias').length;
  const antes = lidas();
  await utilizador.click(botao());
  expect(await screen.findByRole('alert')).toHaveTextContent(texto);
  await waitFor(() => expect(lidas()).toBeGreaterThan(antes));
});

it('uma resposta que se perdeu não se dá por falhada: manda ver o estado', async () => {
  const simulador = servidor();
  simulador.rotas['POST /copias'] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  const utilizador = await abrirEcra(simulador);
  passa(simulador, { emCurso: true });
  await utilizador.click(botao());
  expect(await screen.findByRole('alert')).toHaveTextContent('Não se sabe se a cópia começou.');
  expect(await screen.findByText(/está em curso/)).toBeVisible();
});

it('enquanto o pedido vai a caminho não segue outro', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /copias'] = () => lenta.promessa;
  const utilizador = await abrirEcra(simulador);
  await utilizador.dblClick(botao());
  expect(pedidas(simulador)).toHaveLength(1);
  lenta.entregar(resposta(202));
});

it('em Leitura consulta-se e copia-se na mesma', async () => {
  const simulador = servidor();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos());
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(botao());
  expect(pedidas(simulador)).toHaveLength(1);
});

it('quem só consulta vê o estado e não copia', async () => {
  await abrirEcra(servidor({ atrasada: true }, ['core_tenancy:ver']));
  expect(avisos()).toBeVisible();
  expect(screen.queryByRole('button', { name: COPIAR })).not.toBeInTheDocument();
});

const AVISO_NO_INICIO = /As cópias de segurança precisam de atenção/;

it.each([
  ['falharam', { ultimaTentativa: FALHOU }],
  ['estão atrasadas', { atrasada: true }],
  ['não têm destino', { situacao: 'SEM_DESTINO', destino: undefined }],
  ['não passaram no teste', { ultimoTeste: { em: BOA.em, erro: 'TESTE_NAO_ABRE' } }],
  ['não chegam ao destino', { destino: { pasta: 'E:\\', noDiscoDosDados: false, erro: 'DESTINO_EM_FALTA' } }],
] as [string, Partial<Estado>][])('o Início avisa quando as cópias %s', async (_caso, estado) => {
  const utilizador = abrir(servidor(estado));
  await entrar(utilizador);
  expect(await screen.findByText(AVISO_NO_INICIO)).toBeVisible();
  await utilizador.click(screen.getByRole('link', { name: 'Ver as cópias de segurança' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Cópias de segurança' })).toBeVisible();
});

it('o Início não avisa do que não é grave', async () => {
  const simulador = servidor({ destino: { pasta: '/copias', noDiscoDosDados: true } });
  await entrar(abrir(simulador));
  await waitFor(() => expect(simulador.pedidos.some((p) => p.caminho === '/copias')).toBe(true));
  await screen.findByText('Escolha um módulo no menu.');
  expect(screen.queryByText(AVISO_NO_INICIO)).not.toBeInTheDocument();
});

const QUARTO_DE_HORA = 15 * 60_000;

const mexer = () => act(async () => void fireEvent.pointerMove(window));

it('o Início relê as cópias quando alguém volta a mexer, e sozinho não pede nada', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  const simulador = servidor();
  await entrar(abrir(simulador));
  await screen.findByText('Escolha um módulo no menu.');
  passa(simulador, { atrasada: true });
  const antes = simulador.pedidos.filter((p) => p.testemunho && p.caminho !== '/saude').length;
  await act(() => vi.advanceTimersByTimeAsync(9 * 3_600_000)); // o servidor acaba a sessão às 8 horas sem uso
  expect(simulador.pedidos.filter((p) => p.testemunho && p.caminho !== '/saude')).toHaveLength(antes);
  await mexer();
  expect(await screen.findByText(AVISO_NO_INICIO)).toBeVisible();
});

it('o ecrã também, e sem perguntar mais do que de quarto em quarto de hora', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  const simulador = servidor();
  await abrirEcra(simulador);
  const lidas = () => simulador.pedidos.filter((p) => p.caminho === '/copias').length;
  const antes = lidas();
  passa(simulador, { atrasada: true });
  await act(() => vi.advanceTimersByTimeAsync(QUARTO_DE_HORA - 60_000));
  await mexer();
  expect(lidas()).toBe(antes);
  await act(() => vi.advanceTimersByTimeAsync(2 * 60_000));
  await mexer();
  await mexer();
  await waitFor(() => expect(avisos()).toHaveTextContent(/não é das últimas 24 horas/));
  expect(lidas()).toBe(antes + 1);
});

it('uma cópia que já estava em curso ao abrir o ecrã também se segue até ao fim', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  const simulador = servidor({ emCurso: true });
  await abrirEcra(simulador);
  expect(screen.getByText(/está em curso/)).toBeVisible();
  passa(simulador, {});
  await act(() => vi.advanceTimersByTimeAsync(6000));
  await waitFor(() => expect(screen.queryByText(/está em curso/)).not.toBeInTheDocument());
});

it('se a releitura falhar, di-lo e deixa o que se sabia', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  simulador.rotas['POST /copias'] = recusar('COPIA_EM_CURSO');
  simulador.rotas['GET /copias'] = () => recusa('ERRO_INTERNO', 500);
  await utilizador.click(botao());
  expect(await screen.findByText(MENSAGENS_ERRO.ERRO_INTERNO)).toBeVisible();
  expect(screen.getByText('/media/copias')).toBeVisible();
});

it('sem permissão não se consulta nem há ecrã', async () => {
  const simulador = servidor({ atrasada: true }, []);
  await entrar(abrir(simulador));
  await screen.findByText('Escolha um módulo no menu.');
  expect(screen.queryByRole('link', { name: /[Cc]ópias/ })).not.toBeInTheDocument();
  expect(simulador.pedidos.filter((p) => p.caminho === '/copias')).toEqual([]);
});

it('os comandos do servidor copiam-se tal como se usam em cada sistema, e o ecrã não finge fazê-los', async () => {
  await abrirEcra(servidor());
  const zona = screen.getByRole('region', { name: 'No computador do Servidor' });
  const comandos = [...zona.querySelectorAll('code')].map((c) => c.textContent);
  const WINDOWS = 'powershell -NoProfile -ExecutionPolicy Bypass -File "C:\\Program Files\\GestPro Servidor\\pacote\\instalacao\\gestpro-instalacao.ps1"';
  const UBUNTU = 'sudo /usr/lib/gestpro-servidor/pacote/instalacao/gestpro-instalacao.sh';
  const MACOS = 'sudo "/Library/Application Support/GestPro Servidor/pacote/instalacao/gestpro-instalacao.sh"';
  expect(comandos).toEqual([
    `${WINDOWS} destino "E:\\GestPro"`,
    `${UBUNTU} destino "/mnt/copias/gestpro"`,
    `${MACOS} destino "/Volumes/Copias/GestPro"`,
    `${WINDOWS} repor "E:\\GestPro\\${BOA.pasta}"`,
    `${UBUNTU} repor "/mnt/copias/gestpro/${BOA.pasta}"`,
    `${MACOS} repor "/Volumes/Copias/GestPro/${BOA.pasta}"`,
  ]);
  expect(zona).toHaveTextContent('PowerShell aberto como administrador');
  expect(within(zona).queryByRole('button')).not.toBeInTheDocument();
});

it.each([
  [true, 'Sim'],
  [false, 'Não'],
  [undefined, 'Por responder'],
])('mostra a quem consulta se nós as podemos abrir (%s)', async (chaveDoFornecedor, texto) => {
  await abrirEcra(servidor({ chaveDoFornecedor }, ['core_tenancy:ver']));
  expect(screen.getByText('Nós também as abrimos').nextElementSibling).toHaveTextContent(texto);
  expect(screen.queryByRole('link', { name: 'Código de recuperação e a nossa chave' })).not.toBeInTheDocument();
});
