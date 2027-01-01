import { QueryClient } from '@tanstack/react-query';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { ERROS_DE_COPIA } from './Copias';
import { MENSAGENS_ERRO, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes } from './testes/dados';
import { adiada, daqui, recusa, resposta, Simulador } from './testes/simulador';

const NOVO = 'ABCD-EFGH-JKLM-NPQR-STUV-WXYZ';
const ANTIGO = '2345-6789-ABCD-EFGH-JKLM-NPQR';
const PASSE = 'palavra-secreta-1';
const ESTADO: Esquemas['EstadoDasCopias'] = {
  situacao: 'ACTIVAS',
  emCurso: false,
  atrasada: false,
  destino: { pasta: '/media/copias', noDiscoDosDados: false },
  haChaveDoFornecedor: true,
  chaveDoFornecedor: false,
};

function servidor(estado: Partial<Esquemas['EstadoDasCopias']> = {}) {
  const simulador = new Simulador();
  comSessao(simulador, comPermissoes(['core_tenancy:ver', 'core_tenancy:configurar']));
  let actual = { ...ESTADO, ...estado };
  simulador.rotas['GET /copias'] = () => resposta(200, actual);
  simulador.rotas['POST /recuperacao/codigo'] = () => resposta(201, { codigoRecuperacao: NOVO });
  simulador.rotas['POST /recuperacao/codigo/confirmacao'] = () => resposta(200, { abre: true });
  simulador.rotas['PUT /copias/chave-do-fornecedor'] = ({ corpo }) => {
    actual = { ...actual, chaveDoFornecedor: (corpo as { autorizar: boolean }).autorizar };
    return resposta(204);
  };
  return simulador;
}

async function abrirEcra(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Cópias de segurança' }));
  await utilizador.click(await screen.findByRole('link', { name: 'Código de recuperação e a nossa chave' }));
  await screen.findByRole('heading', { level: 1, name: 'Código de recuperação' });
  await screen.findByRole('button', { name: 'Gerar um código novo' });
  return utilizador;
}

const corpos = (simulador: Simulador, caminho: string) => simulador.pedidos.filter((p) => p.caminho === caminho && p.metodo !== 'GET').map((p) => p.corpo);
const gerados = (simulador: Simulador) => corpos(simulador, '/recuperacao/codigo');
const gerar = (utilizador: UserEvent) => utilizador.click(screen.getByRole('button', { name: 'Gerar um código novo' }));
const recusar = (codigo: CodigoErro, estado: number, detalhes?: Record<string, string>) => () => ({
  estado,
  corpo: { ...recusa(codigo, estado).corpo, detalhes },
});

async function trocar(utilizador: UserEvent) {
  await preencher(utilizador, { 'Código actual': ANTIGO, 'A sua palavra-passe': PASSE });
  await gerar(utilizador);
}

it('troca com o código actual, mostra o novo uma só vez e pede que se confirme que ficou guardado', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  expect(screen.getByText(/Se o perder/)).toBeVisible();
  await trocar(utilizador);
  expect(await screen.findByText(NOVO)).toBeVisible();
  expect(gerados(simulador)).toEqual([{ palavraPasse: PASSE, codigoActual: ANTIGO }]);
  const continuar = screen.getByRole('button', { name: 'Continuar' });
  expect(continuar).toBeDisabled();
  await utilizador.click(screen.getByLabelText('Já guardei o Código de recuperação'));
  await utilizador.click(continuar);
  expect(screen.queryByText(NOVO)).not.toBeInTheDocument();
  expect(await screen.findByText(/^O código novo está a valer/)).toBeVisible();
  expect(screen.getByLabelText('A sua palavra-passe')).toHaveValue('');
});

it('com o código novo no ecrã, o menu não o deixa perder', async () => {
  const utilizador = await abrirEcra(servidor());
  await trocar(utilizador);
  await screen.findByText(NOVO);
  await utilizador.click(screen.getByRole('link', { name: 'Início' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Antes de sair');
  expect(screen.getByText(NOVO)).toBeVisible();
  await utilizador.click(screen.getByLabelText('Já guardei o Código de recuperação'));
  await utilizador.click(screen.getByRole('button', { name: 'Continuar' }));
  await utilizador.click(screen.getByRole('link', { name: 'Início' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Início' })).toBeVisible();
});

const sair = (utilizador: UserEvent) => utilizador.click(screen.getByRole('button', { name: 'Sair' }));
/** Verdadeiro se fechar ou recarregar a janela pede confirmação. */
const fecharAvisa = () => !fireEvent(window, new Event('beforeunload', { cancelable: true }));

async function guardarNoPapel(utilizador: UserEvent) {
  await utilizador.click(screen.getByLabelText('Já guardei o Código de recuperação'));
  await utilizador.click(screen.getByRole('button', { name: 'Continuar' }));
}

it.each([
  ['o menu', (u: UserEvent) => u.click(screen.getByRole('link', { name: 'Início' }))],
  ['«Sair»', sair],
])('com o pedido a caminho, %s não deixa o código novo para trás', async (_caso, irEmbora) => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /recuperacao/codigo'] = () => lenta.promessa;
  const utilizador = await abrirEcra(simulador);
  expect(fecharAvisa()).toBe(false);
  await trocar(utilizador);
  await irEmbora(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent('O código novo vem a caminho');
  expect(fecharAvisa()).toBe(true);
  await act(async () => lenta.entregar(resposta(201, { codigoRecuperacao: NOVO })));
  expect(await screen.findByText(NOVO)).toBeVisible();
});

const INTERROMPIDO = /^Não se confirmou que o último Código de recuperação ficou guardado/;
async function semAviso(simulador: Simulador) {
  await entrar(abrir(simulador));
  await screen.findByRole('heading', { level: 1, name: 'Início' });
  expect(screen.queryByText(INTERROMPIDO)).not.toBeInTheDocument();
}
const fecharNoX = cleanup; // nada avisa o programa: nem um clique no X nem uma falha de energia

it.each([
  ['com o código no ecrã', true],
  ['com o pedido a caminho', false],
])('fechar o programa %s fica dito na vez seguinte, até se guardar outro', async (_caso, chegou) => {
  const simulador = servidor();
  if (!chegou) simulador.rotas['POST /recuperacao/codigo'] = () => new Promise<never>(() => {});
  let utilizador = await abrirEcra(simulador);
  await trocar(utilizador);
  await (chegou ? screen.findByText(NOVO) : waitFor(() => expect(gerados(simulador)).toHaveLength(1)));
  fecharNoX();
  simulador.rotas['POST /recuperacao/codigo'] = () => resposta(201, { codigoRecuperacao: NOVO });
  utilizador = abrir(simulador);
  await entrar(utilizador);
  expect(await screen.findByText(INTERROMPIDO)).toBeVisible();
  await utilizador.click(await screen.findByRole('link', { name: 'Gerar outro código' }));
  await screen.findByRole('button', { name: 'Gerar um código novo' });
  await trocar(utilizador);
  await screen.findByText(NOVO);
  await guardarNoPapel(utilizador);
  fecharNoX();
  await semAviso(simulador);
});

it('uma recusa certa não deixa a marca para a vez seguinte', async () => {
  const simulador = servidor();
  simulador.rotas['POST /recuperacao/codigo'] = recusar('CREDENCIAIS_INVALIDAS', 401);
  await trocar(await abrirEcra(simulador));
  await screen.findByRole('alert');
  fecharNoX();
  await semAviso(simulador);
});

/** Como se o programa tivesse fechado com um código por guardar. */
async function interromper(simulador: Simulador) {
  await trocar(await abrirEcra(simulador));
  await screen.findByText(NOVO);
  fecharNoX();
}

it('uma recusa certa não apaga a dúvida que já havia', async () => {
  const simulador = servidor();
  await interromper(simulador);
  simulador.rotas['POST /recuperacao/codigo'] = recusar('CREDENCIAIS_INVALIDAS', 401);
  await trocar(await abrirEcra(simulador));
  await waitFor(() => expect(screen.getByLabelText('A sua palavra-passe')).toBeInvalid());
  fecharNoX();
  await entrar(abrir(simulador));
  expect(await screen.findByText(INTERROMPIDO)).toBeVisible();
});

it('quem já o tem guardado di-lo, sem gerar outro', async () => {
  const simulador = servidor();
  await interromper(simulador);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('button', { name: 'Já tenho guardado o código que está a valer' }));
  expect(screen.queryByText(INTERROMPIDO)).not.toBeInTheDocument();
  fecharNoX();
  await semAviso(simulador);
  expect(gerados(simulador)).toHaveLength(1);
});

it('noutro servidor não se avisa de nada, e ao voltar a este sim', async () => {
  const simulador = servidor();
  await interromper(simulador);
  const este = simulador.ligacao;
  simulador.ligacao = { endereco: 'https://outro:8443', impressaoDigital: 'b'.repeat(64) };
  await semAviso(simulador);
  fecharNoX();
  simulador.ligacao = este;
  await entrar(abrir(simulador));
  expect(await screen.findByText(INTERROMPIDO)).toBeVisible();
});

it('a impressão digital escrita com maiúsculas e «:» é a mesma que o programa guarda', async () => {
  const simulador = servidor();
  const endereco = 'https://192.168.1.10:8443';
  simulador.ligacao = { endereco, impressaoDigital: Array(32).fill('AB').join(':') };
  await interromper(simulador);
  simulador.ligacao = { endereco, impressaoDigital: 'ab'.repeat(32) };
  await entrar(abrir(simulador));
  expect(await screen.findByText(INTERROMPIDO)).toBeVisible();
});

it('quem não gere o código não é avisado', async () => {
  const simulador = servidor();
  await interromper(simulador);
  comSessao(simulador, comPermissoes(['core_tenancy:ver']));
  await semAviso(simulador);
});

it('repor o acesso com o código também o deixa marcado até se guardar', async () => {
  const simulador = servidor();
  simulador.rotas['POST /recuperacao'] = () => resposta(200, { codigoRecuperacao: NOVO });
  async function repor() {
    const utilizador = abrir(simulador);
    await utilizador.click(await screen.findByRole('button', { name: 'Repor o acesso do administrador' }));
    await preencher(utilizador, {
      'Código de recuperação': ANTIGO,
      'Nome de utilizador': 'ana',
      'Nova palavra-passe': 'palavra-secreta-2',
      'Repetir a palavra-passe': 'palavra-secreta-2',
    });
    await utilizador.click(screen.getByRole('button', { name: 'Repor o acesso' }));
    await screen.findByText(NOVO);
    return utilizador;
  }
  await repor();
  fecharNoX();
  await entrar(abrir(simulador));
  expect(await screen.findByText(INTERROMPIDO)).toBeVisible();
  fecharNoX();
  const utilizador = await repor();
  await guardarNoPapel(utilizador);
  await entrar(utilizador);
  await screen.findByRole('heading', { level: 1, name: 'Início' });
  expect(screen.queryByText(INTERROMPIDO)).not.toBeInTheDocument();
});

it('uma recusa certa solta a saída', async () => {
  const simulador = servidor();
  simulador.rotas['POST /recuperacao/codigo'] = recusar('CREDENCIAIS_INVALIDAS', 401);
  const utilizador = await abrirEcra(simulador);
  await trocar(utilizador);
  await screen.findByRole('alert');
  await waitFor(() => expect(fecharAvisa()).toBe(false)); // o React só solta a janela depois de desenhar o erro
  await sair(utilizador);
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
  expect(screen.queryByText(/Não se sabe se o código mudou/)).not.toBeInTheDocument();
});

it('com o código no ecrã, «Sair» e fechar a janela avisam até ele estar guardado', async () => {
  const utilizador = await abrirEcra(servidor());
  await trocar(utilizador);
  await screen.findByText(NOVO);
  expect(fecharAvisa()).toBe(true);
  await sair(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent('Antes de sair');
  expect(screen.getByText(NOVO)).toBeVisible();
  await guardarNoPapel(utilizador);
  expect(fecharAvisa()).toBe(false);
  await sair(utilizador);
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
});

it('se a sessão cair com o código à vista, ele fica até se guardar, e só depois se pede a entrada', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  await trocar(utilizador);
  await screen.findByText(NOVO);
  simulador.rotas['GET /copias'] = () => recusa('SESSAO_INVALIDA', 401);
  await act(async () => void fireEvent(window, new Event('visibilitychange')));
  expect(await screen.findByText(MENSAGENS_ERRO.SESSAO_INVALIDA)).toBeVisible();
  expect(screen.getByText(NOVO)).toBeVisible();
  expect(fecharAvisa()).toBe(true);
  expect(screen.queryByRole('button', { name: 'Entrar' })).not.toBeInTheDocument();
  await guardarNoPapel(utilizador);
  expect(await screen.findByRole('button', { name: 'Entrar' })).toBeVisible();
  expect(screen.queryByText(NOVO)).not.toBeInTheDocument();
});

it('se a sessão cair com o pedido a caminho, espera-se pelo código e mostra-se', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /recuperacao/codigo'] = () => lenta.promessa;
  const utilizador = await abrirEcra(simulador);
  await trocar(utilizador);
  simulador.rotas['GET /copias'] = () => recusa('SESSAO_INVALIDA', 401);
  await act(async () => void fireEvent(window, new Event('visibilitychange')));
  expect(await screen.findByText(/^O código novo vem a caminho/)).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Entrar' })).not.toBeInTheDocument();
  await act(async () => lenta.entregar(resposta(201, { codigoRecuperacao: NOVO })));
  expect(await screen.findByText(NOVO)).toBeVisible();
});

it('indicar outro servidor com o pedido a caminho avisa antes de o código se perder, e outra vez ao voltar', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /recuperacao/codigo'] = () => lenta.promessa;
  const utilizador = await abrirEcra(simulador);
  await trocar(utilizador);
  simulador.falha = 'SERVIDOR_INACESSIVEL';
  await act(async () => void fireEvent(window, new Event('visibilitychange')));
  await utilizador.click(await screen.findByRole('button', { name: 'Indicar outro servidor' }));
  expect(screen.getByText(/^Se ligar de novo, perde/)).toHaveTextContent('Código de recuperação que esteja no ecrã ou a caminho');
  const ligar = async (impressao: string) => {
    await preencher(utilizador, { 'Endereço do servidor': 'https://10.0.0.2:8443', 'Impressão digital do certificado': impressao });
    await utilizador.click(screen.getByRole('button', { name: 'Ligar' }));
    await entrar(utilizador);
    await screen.findByRole('heading', { level: 1, name: 'Início' });
  };
  await ligar('b'.repeat(64));
  await act(async () => lenta.entregar(resposta(201, { codigoRecuperacao: NOVO })));
  expect(screen.queryByText(NOVO)).not.toBeInTheDocument();
  expect(screen.queryByText(INTERROMPIDO)).not.toBeInTheDocument();
  const copias = await screen.findByRole('link', { name: 'Cópias de segurança' });
  simulador.falha = 'SERVIDOR_INACESSIVEL';
  await utilizador.click(copias);
  await utilizador.click(await screen.findByRole('button', { name: 'Indicar outro servidor' }));
  await ligar('a'.repeat(64));
  expect(await screen.findByText(INTERROMPIDO)).toBeVisible();
});

it('mal se diz a dúvida, o menu já deixa sair', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /recuperacao/codigo'] = () => lenta.promessa;
  await trocar(await abrirEcra(simulador));
  // Carrega assim que a dúvida entra no ecrã, antes dos efeitos que o React deixa para depois.
  const aEspreita = new MutationObserver(() => {
    if (!screen.queryByText(/Não se sabe se o código mudou/)) return;
    aEspreita.disconnect();
    screen.getByRole('link', { name: 'Início' }).click();
  });
  aEspreita.observe(document.body, { childList: true, subtree: true });
  lenta.falhar({ codigo: 'RESPOSTA_INVALIDA' });
  expect(await screen.findByRole('heading', { level: 1, name: 'Início' })).toBeVisible();
});

it('a dúvida sobre o código não se perde ao mudar de ecrã nem ao sair, e acaba com o código seguinte', async () => {
  const simulador = servidor();
  const DUVIDA = /Não se sabe se o código mudou.*gere outro/;
  simulador.rotas['POST /recuperacao/codigo'] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  const utilizador = await abrirEcra(simulador);
  await trocar(utilizador);
  await screen.findByText(DUVIDA);
  await utilizador.click(screen.getByRole('link', { name: 'Início' }));
  await screen.findByRole('heading', { level: 1, name: 'Início' });
  expect(await screen.findByText(DUVIDA)).toBeVisible();
  await sair(utilizador);
  await screen.findByRole('heading', { name: 'Entrar' });
  expect(screen.queryByText(DUVIDA)).not.toBeInTheDocument(); // quem está à entrada pode não ser quem o resolve
  await entrar(utilizador);
  expect(await screen.findByText(DUVIDA)).toBeVisible();
  simulador.rotas['POST /recuperacao/codigo'] = () => resposta(201, { codigoRecuperacao: NOVO });
  await utilizador.click(await screen.findByRole('link', { name: 'Gerar outro código' }));
  await screen.findByRole('button', { name: 'Gerar um código novo' });
  await trocar(utilizador);
  await screen.findByText(NOVO);
  await guardarNoPapel(utilizador);
  expect(screen.queryByText(DUVIDA)).not.toBeInTheDocument();
});

it('o código não fica guardado em lado nenhum do cliente', async () => {
  const consola = (['log', 'info', 'warn', 'error', 'debug'] as const).map((nivel) => vi.spyOn(console, nivel));
  const montar = vi.spyOn(QueryClient.prototype, 'mount');
  const utilizador = await abrirEcra(servidor());
  await trocar(utilizador);
  await screen.findByText(NOVO);
  expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain(NOVO);
  const consultas = montar.mock.contexts[0] as QueryClient;
  const emCache = [...consultas.getQueryCache().getAll(), ...consultas.getMutationCache().getAll()];
  expect(emCache.length).toBeGreaterThan(0);
  expect(JSON.stringify(emCache.map((c) => [c.state, c.options]))).not.toContain(NOVO);
  expect(JSON.stringify(consola.flatMap((c) => c.mock.calls))).not.toContain(NOVO);
  vi.restoreAllMocks();
});

it('sem o código actual é preciso dizê-lo, e explica-se o que se perde', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  await preencher(utilizador, { 'A sua palavra-passe': PASSE });
  await gerar(utilizador);
  await waitFor(() => expect(screen.getByLabelText('Código actual')).toBeInvalid());
  expect(gerados(simulador)).toEqual([]);
  await utilizador.click(screen.getByLabelText('Não tenho o código actual'));
  expect(screen.queryByLabelText('Código actual')).not.toBeInTheDocument();
  expect(screen.getByText(/cópias já feitas só abrem com o código da altura/)).toBeVisible();
  await gerar(utilizador);
  expect(await screen.findByText(NOVO)).toBeVisible();
  expect(gerados(simulador)).toEqual([{ palavraPasse: PASSE }]);
});

it('a primeira vez não pede código nenhum', async () => {
  const simulador = servidor({ situacao: 'SEM_CODIGO' });
  const utilizador = await abrirEcra(simulador);
  expect(screen.queryByLabelText('Código actual')).not.toBeInTheDocument();
  await preencher(utilizador, { 'A sua palavra-passe': PASSE });
  await gerar(utilizador);
  await screen.findByText(NOVO);
  expect(gerados(simulador)).toEqual([{ palavraPasse: PASSE }]);
});

it('gerado o primeiro, o ecrã deixa de dizer que o código não serve', async () => {
  const simulador = servidor({ situacao: 'SEM_CODIGO' });
  const utilizador = await abrirEcra(simulador);
  expect(screen.getByText(/o código que tem não as abre/)).toBeVisible();
  await preencher(utilizador, { 'A sua palavra-passe': PASSE });
  simulador.rotas['POST /recuperacao/codigo'] = () => {
    simulador.rotas['GET /copias'] = () => resposta(200, ESTADO);
    return resposta(201, { codigoRecuperacao: NOVO });
  };
  await gerar(utilizador);
  await screen.findByText(NOVO);
  await guardarNoPapel(utilizador);
  expect(await screen.findByLabelText('Código actual')).toBeVisible();
  expect(screen.queryByText(/o código que tem não as abre/)).not.toBeInTheDocument();
});

it.each([
  ['CREDENCIAIS_INVALIDAS', 401, 'A sua palavra-passe'],
  ['CODIGO_RECUPERACAO_INVALIDO', 403, 'Código actual'],
] as const)('%s mostra-se no campo certo', async (codigo, estado, campo) => {
  const simulador = servidor();
  simulador.rotas['POST /recuperacao/codigo'] = recusar(codigo, estado);
  const utilizador = await abrirEcra(simulador);
  await trocar(utilizador);
  await screen.findByRole('alert');
  expect(screen.getByLabelText(campo)).toBeInvalid();
});

it('se a resposta se perder, diz que o código pode ter mudado e como o saber', async () => {
  const simulador = servidor();
  simulador.rotas['POST /recuperacao/codigo'] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  const utilizador = await abrirEcra(simulador);
  await trocar(utilizador);
  const erro = await screen.findByRole('alert');
  expect(erro).toHaveTextContent('Não se sabe se o código mudou.');
  expect(erro).toHaveTextContent('Não deite fora o antigo');
});

it.each([
  [true, /^Este código abre a cópia mais recente.*não prova que é o que está a valer.*faça outra cópia/],
  [false, /^Este código não abre a cópia mais recente/],
])('experimenta o código que se guardou (abre: %s)', async (abre, texto) => {
  const simulador = servidor();
  simulador.rotas['POST /recuperacao/codigo/confirmacao'] = () => resposta(200, { abre });
  const utilizador = await abrirEcra(simulador);
  await preencher(utilizador, { 'Código de recuperação': ` ${ANTIGO} ` });
  await utilizador.click(screen.getByRole('button', { name: 'Experimentar' }));
  expect(await screen.findByText(texto)).toBeVisible();
  expect(corpos(simulador, '/recuperacao/codigo/confirmacao')).toEqual([{ codigoRecuperacao: ANTIGO }]);
  expect(screen.getByLabelText('Código de recuperação')).toHaveValue('');
});

it.each([
  ['SEM_COPIAS', /ainda não há nenhuma cópia/],
  ['DESTINO_EM_FALTA', ERROS_DE_COPIA.DESTINO_EM_FALTA],
])('se não se conseguir experimentar, diz porquê (%s)', async (erro, texto) => {
  const simulador = servidor();
  simulador.rotas['POST /recuperacao/codigo/confirmacao'] = recusar('DESTINO_DAS_COPIAS_INDISPONIVEL', 409, { erro });
  const utilizador = await abrirEcra(simulador);
  await preencher(utilizador, { 'Código de recuperação': ANTIGO });
  await utilizador.click(screen.getByRole('button', { name: 'Experimentar' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(texto);
});

it('a escolha da nossa chave não tem resposta por omissão e diz o que significa', async () => {
  const simulador = servidor({ situacao: 'SEM_ESCOLHA', chaveDoFornecedor: undefined });
  const utilizador = await abrirEcra(simulador);
  const zona = within(screen.getByRole('region', { name: 'A nossa chave' }));
  for (const opcao of zona.getAllByRole('radio')) expect(opcao).not.toBeChecked();
  expect(zona.getByText(/podemos ler os dados da empresa/)).toBeVisible();
  await utilizador.click(zona.getByRole('button', { name: 'Guardar a escolha' }));
  expect(await zona.findByRole('alert')).toHaveTextContent('Escolha uma das respostas.');
  await utilizador.click(zona.getByRole('radio', { name: /^Não/ }));
  const lidas = () => simulador.pedidos.filter((p) => p.metodo === 'GET' && p.caminho === '/copias').length;
  const antes = lidas();
  await utilizador.click(zona.getByRole('button', { name: 'Guardar a escolha' }));
  expect(await zona.findByText(/^Escolha guardada/)).toBeVisible();
  await waitFor(() => expect(lidas()).toBeGreaterThan(antes));
  expect(corpos(simulador, '/copias/chave-do-fornecedor')).toEqual([{ autorizar: false }]);
});

it('mostra a escolha feita, e diz se esta versão ainda não traz a chave', async () => {
  await abrirEcra(servidor({ chaveDoFornecedor: true, haChaveDoFornecedor: false }));
  const zona = within(screen.getByRole('region', { name: 'A nossa chave' }));
  expect(zona.getByRole('radio', { name: /^Sim/ })).toBeChecked();
  expect(zona.getByText(/ainda não traz a nossa chave/)).toBeVisible();
});

it('uma escolha que o servidor não guardou não se dá por feita', async () => {
  const simulador = servidor();
  simulador.rotas['PUT /copias/chave-do-fornecedor'] = recusar('SEM_PERMISSAO', 403);
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(screen.getByRole('radio', { name: /^Sim/ }));
  await utilizador.click(screen.getByRole('button', { name: 'Guardar a escolha' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SEM_PERMISSAO);
  expect(screen.queryByText(/^Escolha guardada/)).not.toBeInTheDocument();
});

/** Antes da sessão também se recebe um código: ao repor o acesso e ao criar o primeiro administrador. */
describe.each([
  {
    onde: 'ao repor o acesso',
    rota: 'POST /recuperacao',
    botao: 'Repor o acesso',
    campos: {
      'Código de recuperação': ANTIGO,
      'Nome de utilizador': 'ana',
      'Nova palavra-passe': 'palavra-secreta-2',
      'Repetir a palavra-passe': 'palavra-secreta-2',
    } as Record<string, string>,
    recusado: 'CODIGO_RECUPERACAO_INVALIDO',
  },
  {
    onde: 'ao criar o primeiro administrador',
    rota: 'POST /arranque/administrador',
    botao: 'Criar administrador',
    campos: {
      'Código de arranque': 'ABCD-EFGH-JKLM-NPQR',
      'Nome de utilizador': 'ana',
      Nome: 'Ana Admin',
      'Palavra-passe': 'palavra-secreta-1',
      'Repetir a palavra-passe': 'palavra-secreta-1',
    } as Record<string, string>,
    recusado: 'CODIGO_ARRANQUE_INVALIDO',
  },
] as const)('$onde', ({ rota, botao, campos, recusado }) => {
  const repor = rota === 'POST /recuperacao';
  async function enviar(simulador: Simulador) {
    simulador.rotas['GET /arranque'] = () => resposta(200, { faltaAdministrador: !repor });
    const utilizador = abrir(simulador);
    if (repor) await utilizador.click(await screen.findByRole('button', { name: 'Repor o acesso do administrador' }));
    await preencher(utilizador, campos);
    await utilizador.click(screen.getByRole('button', { name: botao }));
    return utilizador;
  }
  /** Como da vez seguinte: o administrador já existe. */
  async function voltarAEntrar(simulador: Simulador) {
    fecharNoX();
    simulador.rotas['GET /arranque'] = () => resposta(200, { faltaAdministrador: false });
    await entrar(abrir(simulador));
    await screen.findByRole('heading', { level: 1, name: 'Início' });
  }

  it('com o pedido a caminho, fechar pede confirmação, diz-se que se espere e o código chega ao ecrã', async () => {
    const simulador = servidor();
    const lenta = adiada();
    simulador.rotas[rota] = () => lenta.promessa;
    const utilizador = await enviar(simulador);
    expect(fecharAvisa()).toBe(true);
    expect(screen.getByText(/^O código novo vem a caminho/)).toBeVisible();
    if (repor) {
      await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
      expect(screen.queryByRole('button', { name: 'Entrar' })).not.toBeInTheDocument();
    }
    await act(async () => lenta.entregar(resposta(repor ? 200 : 201, { codigoRecuperacao: NOVO })));
    expect(await screen.findByText(NOVO)).toBeVisible();
    await guardarNoPapel(utilizador);
    expect(await screen.findByRole('button', { name: 'Entrar' })).toBeVisible();
    await voltarAEntrar(simulador);
    expect(screen.queryByText(INTERROMPIDO)).not.toBeInTheDocument();
  });

  it('fechar no X com o pedido a caminho fica dito na vez seguinte', async () => {
    const simulador = servidor();
    simulador.rotas[rota] = () => new Promise<never>(() => {});
    await enviar(simulador);
    await voltarAEntrar(simulador);
    expect(await screen.findByText(INTERROMPIDO)).toBeVisible();
  });

  it('uma recusa certa diz-se no formulário, que fica como estava, e não deixa marca', async () => {
    const simulador = servidor();
    simulador.rotas[rota] = recusar(recusado, 403);
    await enviar(simulador);
    expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO[recusado]);
    expect(screen.getByLabelText('Nome de utilizador')).toHaveValue('ana');
    await waitFor(() => expect(fecharAvisa()).toBe(false));
    await voltarAEntrar(simulador);
    expect(screen.queryByText(INTERROMPIDO)).not.toBeInTheDocument();
  });

  it('uma resposta perdida diz-se logo, e depois a quem entrar', async () => {
    const simulador = servidor();
    simulador.rotas[rota] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
    const utilizador = await enviar(simulador);
    expect(await screen.findByRole('alert')).toHaveTextContent(repor ? 'Não se sabe se o acesso foi reposto' : 'Não se sabe se o administrador ficou criado');
    if (repor) await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
    else {
      simulador.rotas[rota] = recusar('ARRANQUE_JA_FEITO', 409);
      await utilizador.click(screen.getByRole('button', { name: botao }));
    }
    await screen.findByRole('button', { name: 'Entrar' });
    await entrar(utilizador);
    expect(await screen.findByText(/Não se sabe se o código mudou.*gere outro/)).toBeVisible();
    await voltarAEntrar(simulador);
    expect(await screen.findByText(INTERROMPIDO)).toBeVisible();
  });
});

/** A entrada ficou à espera, e entretanto pediu-se um código para repor o acesso. */
describe.each(['com a palavra-passe', 'com PIN'])('uma entrada atrasada %s', (como) => {
  const porPin = como === 'com PIN';
  async function reporComEntradaEmCurso() {
    const simulador = servidor();
    const entrada = adiada();
    const codigo = adiada();
    if (porPin) simulador.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [{ id: 'o1', nome: 'Rui' }] });
    const normal = simulador.rotas['POST /sessao'];
    simulador.rotas[porPin ? 'POST /sessao/pin' : 'POST /sessao'] = () => entrada.promessa;
    simulador.rotas['POST /recuperacao'] = () => codigo.promessa;
    const utilizador = abrir(simulador);
    if (porPin) {
      await utilizador.click(await screen.findByRole('button', { name: 'Entrar com PIN: Rui' }));
      await preencher(utilizador, { PIN: '1234' });
      await utilizador.click(screen.getByRole('button', { name: 'Entrar com o PIN' }));
    } else {
      await preencher(utilizador, { 'Nome de utilizador': 'ana', 'Palavra-passe': PASSE });
      await utilizador.click(screen.getByRole('button', { name: 'Entrar' }));
    }
    await utilizador.click(screen.getByRole('button', { name: 'Repor o acesso do administrador' }));
    await preencher(utilizador, {
      'Código de recuperação': ANTIGO,
      'Nome de utilizador': 'ana',
      'Nova palavra-passe': 'palavra-secreta-2',
      'Repetir a palavra-passe': 'palavra-secreta-2',
    });
    await utilizador.click(screen.getByRole('button', { name: 'Repor o acesso' }));
    const chegar = {
      entrada: () =>
        act(async () =>
          entrada.entregar(
            resposta(201, { testemunho: 'atrasado', expiraEm: daqui(12), utilizador: comPermissoes(['core_tenancy:ver', 'core_tenancy:configurar']) }),
          ),
        ),
      recusa: () => act(async () => entrada.entregar(recusa('POSTO_NAO_EMPARELHADO', 403))),
      codigo: () => act(async () => codigo.entregar(resposta(200, { codigoRecuperacao: NOVO }))),
    };
    return { simulador, utilizador, chegar, normal };
  }

  it.each([
    ['antes do código', ['entrada', 'codigo']],
    ['depois do código', ['codigo', 'entrada']],
    ['recusada antes do código', ['recusa', 'codigo']],
    ['recusada depois do código', ['codigo', 'recusa']],
  ] as const)('que chega %s não o esconde', async (_caso, ordem) => {
    const { simulador, utilizador, chegar, normal } = await reporComEntradaEmCurso();
    for (const qual of ordem) await chegar[qual]();
    expect(await screen.findByText(NOVO)).toBeVisible();
    // A sessão que já ninguém espera não fica aberta no servidor.
    const fechadas = simulador.pedidos.filter((p) => p.metodo === 'DELETE').map((p) => p.testemunho);
    expect(fechadas).toEqual((ordem as readonly string[]).includes('entrada') ? ['atrasado'] : []);
    await guardarNoPapel(utilizador);
    simulador.rotas['POST /sessao'] = normal;
    expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
    await entrar(utilizador);
    expect(await screen.findByRole('heading', { level: 1, name: 'Início' })).toBeVisible();
  });
});
