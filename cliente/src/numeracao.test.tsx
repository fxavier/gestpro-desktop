import { screen, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, REGISTO_ILEGIVEL, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { adiada, modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = ['core_tenancy:ver', 'core_tenancy:configurar'];
type Registo = Esquemas['RegistoDeSeries'];

const EM_DIA: Registo = {
  situacao: 'EM_DIA',
  podeContinuar: false,
  series: [
    { serie: 'FAT/2027', encerrada: false, base: 12, registo: 12 },
    { serie: 'VND/2026', encerrada: true, base: 3 },
  ],
};
const POR_CONFIRMAR: Registo = {
  situacao: 'POR_CONFIRMAR',
  motivo: 'BASE_ATRASADA',
  detectadoEm: '2026-12-31T06:00:00.000Z',
  copiaDe: '2026-12-30T20:00:00.000Z',
  podeContinuar: true,
  series: [{ serie: 'FAT/2027', encerrada: false, base: 10, registo: 12 }],
};

function servidor(registo = POR_CONFIRMAR, permissoes = TUDO) {
  const simulador = new Simulador();
  comSessao(simulador, comPermissoes(permissoes));
  simulador.rotas['GET /series/registo'] = () => resposta(200, registo);
  simulador.rotas['POST /series/decisao'] = () => resposta(204);
  return simulador;
}

async function abrirEcra(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(screen.getByRole('link', { name: 'Numeração' }));
  await screen.findByRole('heading', { level: 1, name: 'Numeração' });
  return utilizador;
}

const CONTINUAR = 'Continuar';
const ENCERRAR = 'Encerrar as séries e abrir outras';

async function decidir(utilizador: UserEvent, botao = CONTINUAR) {
  await utilizador.click(await screen.findByRole('button', { name: botao }));
  await utilizador.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: `Sim: ${botao.toLowerCase()}` }));
}

const decisoes = (simulador: Simulador) =>
  simulador.pedidos.filter((p) => p.caminho === '/series/decisao').map((p) => p.corpo);

const recusar = (codigo: CodigoErro, estado: number, detalhes?: Record<string, string>) => () => ({
  estado,
  corpo: { ...recusa(codigo, estado).corpo, detalhes },
});

it('em dia: mostra cada série na base e no registo, sem nada para decidir', async () => {
  await abrirEcra(servidor(EM_DIA));
  expect(await screen.findByText(/^Em dia/)).toBeVisible();
  expect(screen.getByRole('row', { name: /FAT\/2027/ })).toHaveTextContent('FAT/20271212Aberta');
  expect(screen.getByRole('row', { name: /VND\/2026/ })).toHaveTextContent('VND/20263—Encerrada');
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
});

it('atrasado: diz que se acerta sozinho', async () => {
  await abrirEcra(servidor({ ...EM_DIA, situacao: 'ATRASADO' }));
  expect(await screen.findByText(/acerta-se sozinho na emissão seguinte/)).toBeVisible();
});

it.each([
  ['REPOSICAO', /Repôs-se uma cópia/],
  ['BASE_ATRASADA', /voltou atrás/],
  ['REGISTO_EM_FALTA', /não existe ou não se consegue aproveitar/],
  ['REGISTO_DIVERGENTE', /não são da mesma história/],
] as const)('por confirmar (%s): explica o que aconteceu', async (motivo, texto) => {
  await abrirEcra(servidor({ ...POR_CONFIRMAR, motivo }));
  expect(await screen.findByText(texto)).toBeVisible();
  expect(screen.getByText(/as cópias de segurança e as consultas continuam a funcionar/)).toBeVisible();
});

it('sem prova não oferece continuar e diz porquê', async () => {
  await abrirEcra(servidor({ ...POR_CONFIRMAR, motivo: 'REGISTO_EM_FALTA', podeContinuar: false }));
  expect(await screen.findByRole('button', { name: ENCERRAR })).toBeVisible();
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  expect(screen.getByText(/Não se pode continuar: o registo não prova os últimos números/)).toBeVisible();
});

it.each([
  [CONTINUAR, 'CONTINUAR'],
  [ENCERRAR, 'ENCERRAR'],
])('«%s» pede confirmação e só então decide', async (botao, decisao) => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(await screen.findByRole('button', { name: botao }));
  expect(screen.getByRole('alertdialog')).toHaveTextContent('não se desfaz');
  await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
  expect(screen.getByRole('button', { name: botao })).toHaveFocus();
  expect(decisoes(simulador)).toEqual([]);
  simulador.rotas['GET /series/registo'] = () => resposta(200, EM_DIA);
  await decidir(utilizador, botao);
  expect(await screen.findByText('Decisão registada.')).toBeVisible();
  expect(await screen.findByText(/^Em dia/)).toBeVisible();
  expect(decisoes(simulador)).toEqual([{ decisao }]);
});

it('SEM_PROVA: diz porquê e relê, já sem «Continuar»', async () => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = recusar('SEM_PROVA', 409);
  const utilizador = await abrirEcra(simulador);
  await screen.findByRole('button', { name: CONTINUAR });
  simulador.rotas['GET /series/registo'] = () => resposta(200, { ...POR_CONFIRMAR, podeContinuar: false });
  await decidir(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SEM_PROVA);
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
});

it('NAO_ENCONTRADO: outra pessoa já decidiu', async () => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = recusar('NAO_ENCONTRADO', 404);
  const utilizador = await abrirEcra(simulador);
  await screen.findByRole('button', { name: CONTINUAR });
  simulador.rotas['GET /series/registo'] = () => resposta(200, EM_DIA);
  await decidir(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent('outra pessoa decidiu entretanto');
  expect(await screen.findByText(/^Em dia/)).toBeVisible();
});

it.each([
  [{ falha: 'gravacao' }, ['Nada se decidiu.', MENSAGENS_ERRO.REGISTO_DE_SERIES_INDISPONIVEL]],
  [{ falha: 'leitura' }, ['Nada se decidiu.', REGISTO_ILEGIVEL]],
  [{ falha: 'gravacao', decidido: 'sim' }, ['A decisão ficou tomada', 'acerta-se na próxima emissão']],
  [{ falha: 'gravacao', decidido: 'sim', repetir: 'sim' }, ['A decisão ficou tomada', 'repita a decisão']],
])('registo indisponível ao decidir (%o)', async (detalhes, textos) => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = recusar('REGISTO_DE_SERIES_INDISPONIVEL', 503, detalhes);
  const utilizador = await abrirEcra(simulador);
  await decidir(utilizador, ENCERRAR);
  const erro = await screen.findByRole('alert');
  for (const texto of textos) expect(erro).toHaveTextContent(texto);
});

it.each([
  ['resposta ilegível', () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' })],
  ['com um erro do servidor', () => Promise.resolve(recusa('ERRO_INTERNO', 500))],
])('uma decisão em dúvida (%s) relê a situação antes de se poder repetir', async (_caso, falha) => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = falha;
  const utilizador = await abrirEcra(simulador);
  await screen.findByRole('button', { name: CONTINUAR });
  const lenta = adiada();
  simulador.rotas['GET /series/registo'] = () => lenta.promessa;
  await decidir(utilizador);
  expect(await screen.findByText(/Não se sabe se a decisão ficou tomada/)).toBeVisible();
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  // A releitura falha: continua sem se poder repetir, e há como tentar outra vez.
  lenta.entregar(recusa('ERRO_INTERNO', 500));
  const reler = await screen.findByRole('button', { name: 'Reler a situação' });
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  simulador.rotas['GET /series/registo'] = () => resposta(200, POR_CONFIRMAR);
  await utilizador.click(reler);
  expect(await screen.findByRole('button', { name: CONTINUAR })).toBeEnabled();
  expect(decisoes(simulador)).toHaveLength(1);
});

it('sem resposta do servidor, ao voltar a ligação a situação é relida e a dúvida continua dita', async () => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = () => {
    simulador.rotas['GET /series/registo'] = () => resposta(200, EM_DIA);
    return Promise.reject({ codigo: 'SERVIDOR_INACESSIVEL' });
  };
  const utilizador = await abrirEcra(simulador);
  await decidir(utilizador);
  await utilizador.click(await screen.findByRole('button', { name: 'Tentar novamente' }));
  expect(await screen.findByText(/^Em dia/)).toBeVisible();
  expect(screen.getByText(/Não se sabe se a decisão ficou tomada/)).toBeVisible();
  expect(decisoes(simulador)).toHaveLength(1);
});

it('quem só consulta não decide', async () => {
  await abrirEcra(servidor(POR_CONFIRMAR, ['core_tenancy:ver']));
  expect(await screen.findByText(/voltou atrás/)).toBeVisible();
  expect(screen.queryByRole('button', { name: new RegExp(`${CONTINUAR}|Encerrar`) })).not.toBeInTheDocument();
  expect(screen.getByText(/Quem pode configurar a empresa/)).toBeVisible();
});

it('em Leitura decide-se na mesma', async () => {
  const simulador = servidor();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos());
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  const utilizador = await abrirEcra(simulador);
  await decidir(utilizador);
  expect(await screen.findByText('Decisão registada.')).toBeVisible();
});

it('o Início avisa quando a numeração está por confirmar, e só a quem a pode ver', async () => {
  const utilizador = abrir(servidor());
  await entrar(utilizador);
  expect(await screen.findByText(/A numeração está por confirmar/)).toBeVisible();
  await utilizador.click(screen.getByRole('link', { name: 'Decidir as séries' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Numeração' })).toBeVisible();
});

it('sem permissão não se consulta nem há ecrã', async () => {
  const simulador = servidor(POR_CONFIRMAR, []);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await screen.findByText('Escolha um módulo no menu.');
  expect(screen.queryByRole('link', { name: 'Numeração' })).not.toBeInTheDocument();
  expect(screen.queryByText(/por confirmar/)).not.toBeInTheDocument();
  expect(simulador.pedidos.filter((p) => p.caminho.startsWith('/series'))).toEqual([]);
});
