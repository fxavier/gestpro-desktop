import { act, render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { ContextoSessao } from './contexto';
import type { Resposta } from './ligacao/contrato';
import { Diagnostico } from './Licenca';
import { MENSAGENS_ERRO, MENSAGENS_LIGACAO } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { adiada, ADMIN, LICENCA_VALIDA, recusa, resposta, Simulador } from './testes/simulador';

const GUARDADO = '/home/ana/Transferências/gestpro-diagnostico-1798710000.zip';
const BOTAO = 'Guardar o diagnóstico';

function servidor(permissoes = ['core_tenancy:ver', 'core_tenancy:configurar']) {
  const simulador = new Simulador();
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_VALIDA);
  simulador.rotas['GET /instalacao'] = () => resposta(200, { versao: 1, id: 'GP-1', chavePublica: 'x' });
  simulador.rotas['GET /diagnostico'] = () => Promise.resolve({ estado: 200, corpo: { ficheiro: GUARDADO } });
  comSessao(simulador, comPermissoes(permissoes));
  return simulador;
}

async function abrirLicenca(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Licença' }));
  await screen.findByRole('heading', { name: 'Licença' });
  return utilizador;
}

it('guarda o diagnóstico, diz onde ficou e o que leva', async () => {
  const simulador = servidor();
  const utilizador = await abrirLicenca(simulador);
  expect(screen.getByText(/Não leva dados pessoais nem segredos/)).toBeVisible();
  await utilizador.click(await screen.findByRole('button', { name: BOTAO }));
  expect(await screen.findByText(GUARDADO, { exact: false })).toHaveAttribute('role', 'status');
  const [pedido] = simulador.pedidos.filter((p) => p.caminho === '/diagnostico');
  expect(pedido).toMatchObject({ metodo: 'GET', testemunho: 'testemunho-1' });
});

it('a recusa do servidor vê-se e nada se dá por guardado', async () => {
  const simulador = servidor();
  simulador.rotas['GET /diagnostico'] = () => recusa('SEM_PERMISSAO', 403);
  const utilizador = await abrirLicenca(simulador);
  await utilizador.click(await screen.findByRole('button', { name: BOTAO }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SEM_PERMISSAO);
  expect(screen.queryByText(/Ficheiro guardado/)).not.toBeInTheDocument();
});

it('se não se conseguir gravar o ficheiro, diz porquê', async () => {
  const simulador = servidor();
  simulador.rotas['GET /diagnostico'] = () => Promise.reject({ codigo: 'DOCUMENTO_NAO_GUARDADO' });
  const utilizador = await abrirLicenca(simulador);
  await utilizador.click(await screen.findByRole('button', { name: BOTAO }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_LIGACAO.DOCUMENTO_NAO_GUARDADO);
});

it('guarda-se com a Instalação em Leitura e sem Licença', async () => {
  const simulador = servidor();
  simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_EM_LEITURA, motivo: 'SEM_FICHEIRO' });
  const utilizador = await abrirLicenca(simulador);
  await utilizador.click(await screen.findByRole('button', { name: BOTAO }));
  expect(await screen.findByText(/Ficheiro guardado/)).toBeVisible();
});

const IMPORTAR = 'Importar Licença (ficheiro .lic)';

it.each(['GET /licenca', 'GET /modulos', 'GET /instalacao'] as const)('só aparece com o que está por cima: %s', async (rota) => {
  const simulador = servidor();
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  const licenca = await screen.findByRole('link', { name: 'Licença' });
  const boa = simulador.rotas[rota] as () => Resposta;
  const espera = adiada();
  simulador.rotas[rota] = () => espera.promessa;
  await utilizador.click(licenca);
  // O resto já chegou: só falta este.
  await act(() => new Promise((seguir) => setTimeout(seguir, 50)));
  expect(screen.queryByRole('button', { name: BOTAO })).not.toBeInTheDocument();
  if (rota !== 'GET /instalacao') expect(screen.queryByLabelText(IMPORTAR)).not.toBeInTheDocument();
  espera.entregar(boa());
  expect(await screen.findByRole('button', { name: BOTAO })).toBeVisible();
  expect(screen.getByLabelText(IMPORTAR)).toBeInTheDocument();
});

it.each(['GET /licenca', 'GET /modulos', 'GET /instalacao'] as const)('aparece mesmo que falhe %s', async (rota) => {
  const simulador = servidor();
  simulador.rotas[rota] = () => recusa('ERRO_INTERNO', 500);
  await abrirLicenca(simulador);
  expect(await screen.findByRole('button', { name: BOTAO })).toBeVisible();
  expect(screen.getByLabelText(IMPORTAR)).toBeInTheDocument();
});

it('sem permissão de configurar não há botão', async () => {
  await abrirLicenca(servidor(['core_tenancy:ver']));
  expect(screen.queryByRole('button', { name: BOTAO })).not.toBeInTheDocument();
});

it('numa sessão por PIN não há botão', () => {
  render(
    <ContextoSessao value={{ utilizador: ADMIN, sair: () => {}, porPin: true }}>
      <Diagnostico />
    </ContextoSessao>,
  );
  expect(screen.queryByRole('button', { name: BOTAO })).not.toBeInTheDocument();
});
