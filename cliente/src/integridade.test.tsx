import { screen, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { Esquemas } from './servidor';
import { abrir, abrirArea, comSessao, entrar } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { modulos, OPERADOR, recusa, resposta, Simulador } from './testes/simulador';

const AREA = 'Integridade das facturas';
const PERMISSOES = ['core_tenancy:ver', 'faturacao:leitura'];
const CERTO: Esquemas['Integridade'] = { verificadas: 1234, falhas: [] };
const ESTRAGADO: Esquemas['Integridade'] = {
  verificadas: 7,
  falhas: [
    { numero: 'FAT/2027/000002', motivo: 'HASH_NAO_BATE' },
    { numero: 'FAT/2027/000002', motivo: 'TOTAIS_NAO_BATEM' },
    { numero: 'FAT/2027/000006', motivo: 'NUMERO_EM_FALTA' },
  ],
};

// No dia a seguir às verificações dos testes.
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-01-16T08:00:00Z') });
});
afterEach(() => {
  vi.useRealTimers();
});

function servidor(ultima: Esquemas['UltimaVerificacao'] = {}, quem = comPermissoes(PERMISSOES)) {
  const simulador = new Simulador();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO' }));
  simulador.rotas['GET /faturas/integridade/ultima'] = () => resposta(200, ultima);
  simulador.rotas['GET /faturas/integridade'] = () => resposta(200, CERTO);
  comSessao(simulador, quem);
  return simulador;
}

it('verifica a pedido e diz que está tudo certo, quantos documentos viu e o que não vê', async () => {
  const simulador = servidor();
  const utilizador = await abrirArea(simulador, AREA);
  expect(await screen.findByText(/Ainda não houve nenhuma verificação/)).toBeVisible();
  await utilizador.click(screen.getByRole('button', { name: 'Verificar agora' }));
  expect((await screen.findByText(/Está tudo certo/)).closest('p')).toHaveTextContent('1234 documentos');
  expect(screen.getByText('O que esta verificação não apanha')).toBeInTheDocument();
});

it('diz que documentos não batem certo, porquê, e o que fazer', async () => {
  const simulador = servidor();
  simulador.rotas['GET /faturas/integridade'] = () => resposta(200, ESTRAGADO);
  const utilizador = await abrirArea(simulador, AREA);
  await utilizador.click(await screen.findByRole('button', { name: 'Verificar agora' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Há 2 documentos que não batem certo');
  const linhas = within(screen.getByRole('table', { name: 'Documentos que não batem certo' })).getAllByRole('row');
  expect(linhas).toHaveLength(3);
  expect(linhas[1]).toHaveTextContent(/FAT\/2027\/000002.*alterado depois de emitido.*não somam/);
  expect(linhas[2]).toHaveTextContent(/FAT\/2027\/000006.*desapareceu/);
  expect(screen.getByText(/contacte o suporte/)).toBeVisible();
  expect(screen.queryByText(/HASH_NAO_BATE|hash/i)).not.toBeInTheDocument();
});

it('mostra a última verificação que o servidor fez sozinho, com os números perdidos à parte', async () => {
  const perdidos = [{ desde: 'FAT/2027/000003', ate: 'FAT/2027/000005' }];
  await abrirArea(servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: true, resultado: { ...CERTO, perdidos } }), AREA);
  expect(await screen.findByText(/Está tudo certo/)).toBeVisible();
  expect(screen.getByText(/15\/01\/27.*22:00.*sozinho/)).toBeVisible();
  expect(screen.getByText('FAT/2027/000003 a FAT/2027/000005')).toBeVisible();
});

it('uma verificação que não acabou não passa por boa', async () => {
  await abrirArea(servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: true }), AREA);
  expect(await screen.findByText(/não chegou ao fim/)).toBeVisible();
  expect(screen.queryByText(/Está tudo certo/)).not.toBeInTheDocument();
});

it('com 1000 falhas avisa que pode haver mais', async () => {
  const falhas = Array.from({ length: 1000 }, (_, i) => ({ numero: `FAT/2027/${i}`, motivo: 'NUMERO_EM_FALTA' as const }));
  await abrirArea(servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: false, resultado: { verificadas: 1, falhas } }), AREA);
  expect(await screen.findByText(/pode haver mais/)).toBeVisible();
});

it('uma recusa mostra-se, e o resultado anterior já não conta', async () => {
  const simulador = servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: true, resultado: CERTO });
  simulador.rotas['GET /faturas/integridade'] = () => {
    simulador.rotas['GET /faturas/integridade/ultima'] = () => resposta(200, { feitaEm: '2027-01-16T08:00:00Z', automatica: false });
    return recusa('ERRO_INTERNO', 500);
  };
  const utilizador = await abrirArea(simulador, AREA);
  await utilizador.click(await screen.findByRole('button', { name: 'Verificar agora' }));
  expect(await screen.findByRole('alert')).toHaveFocus();
  expect(await screen.findByText(/não chegou ao fim/)).toBeVisible();
  expect(screen.queryByText(/Está tudo certo/)).not.toBeInTheDocument();
});

it('uma recusa também apaga o que se acabou de verificar', async () => {
  const simulador = servidor({ feitaEm: '2027-01-16T08:00:00Z', automatica: false });
  const utilizador = await abrirArea(simulador, AREA);
  await utilizador.click(await screen.findByRole('button', { name: 'Verificar agora' }));
  expect(await screen.findByText(/Está tudo certo/)).toBeVisible();
  simulador.rotas['GET /faturas/integridade'] = () => recusa('ERRO_INTERNO', 500);
  await utilizador.click(screen.getByRole('button', { name: 'Verificar agora' }));
  expect(await screen.findByText(/não chegou ao fim/)).toBeVisible();
  expect(screen.queryByText(/Está tudo certo/)).not.toBeInTheDocument();
});

it('o que se verificou agora também vale no Início', async () => {
  const simulador = servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: true, resultado: CERTO });
  simulador.rotas['GET /faturas/integridade'] = () => {
    simulador.rotas['GET /faturas/integridade/ultima'] = () => resposta(200, { feitaEm: '2027-01-16T08:00:00Z', automatica: false, resultado: ESTRAGADO });
    return resposta(200, ESTRAGADO);
  };
  const utilizador = await abrirArea(simulador, AREA);
  await utilizador.click(await screen.findByRole('button', { name: 'Verificar agora' }));
  await screen.findByRole('table', { name: 'Documentos que não batem certo' });
  await utilizador.click(screen.getByRole('link', { name: 'Início' }));
  expect(await screen.findByRole('link', { name: 'Ver a integridade das facturas' })).toBeVisible();
});

it('uma verificação com mais de quatro dias não diz que está tudo certo', async () => {
  vi.setSystemTime(new Date('2027-01-19T20:00:01Z'));
  await abrirArea(servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: true, resultado: CERTO }), AREA);
  expect(await screen.findByText(/há mais de quatro dias/)).toBeVisible();
  expect(screen.queryByText(/Está tudo certo/)).not.toBeInTheDocument();
});

it('com quatro dias certos ainda vale', async () => {
  vi.setSystemTime(new Date('2027-01-19T20:00:00Z'));
  await abrirArea(servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: true, resultado: CERTO }), AREA);
  expect(await screen.findByText(/Está tudo certo/)).toBeVisible();
});

it.each([
  ['com falhas', ESTRAGADO],
  ['por acabar', undefined],
])('%s: o diagnóstico, só o guarda quem o pode guardar', async (_, resultado) => {
  await abrirArea(servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: true, resultado }), AREA);
  expect(await screen.findByText(/peça a um administrador que guarde o diagnóstico/i)).toBeVisible();
  expect(screen.queryByText(/no ecrã «Licença»/)).not.toBeInTheDocument();
});

it.each([
  ['com falhas', ESTRAGADO],
  ['por acabar', undefined],
])('%s: a quem configura diz onde se guarda o diagnóstico', async (_, resultado) => {
  const quem = comPermissoes([...PERMISSOES, 'core_tenancy:configurar']);
  await abrirArea(servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: true, resultado }, quem), AREA);
  expect(await screen.findByText(/guarde o diagnóstico, no ecrã «Licença»/i)).toBeVisible();
  expect(screen.queryByText(/peça a um administrador/i)).not.toBeInTheDocument();
});

it('em Leitura também se verifica', async () => {
  const simulador = servidor();
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'LEITURA' }));
  await abrirArea(simulador, AREA);
  expect(await screen.findByRole('button', { name: 'Verificar agora' })).toBeEnabled();
});

it.each([
  ['há falhas', { feitaEm: '2027-01-15T20:00:00Z', automatica: true, resultado: ESTRAGADO }],
  ['não acabou', { feitaEm: '2027-01-15T20:00:00Z', automatica: true }],
  ['a última tem mais de quatro dias', { feitaEm: '2027-01-12T07:59:59Z', automatica: true, resultado: CERTO }],
])('o Início avisa o administrador quando %s', async (_, ultima) => {
  const utilizador = abrir(servidor(ultima));
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Ver a integridade das facturas' }));
  expect(await screen.findByRole('heading', { level: 1, name: AREA })).toHaveFocus();
});

it('o Início não avisa quando está tudo certo', async () => {
  const simulador = servidor({ feitaEm: '2027-01-15T20:00:00Z', automatica: true, resultado: CERTO });
  await entrar(abrir(simulador));
  await screen.findByRole('link', { name: AREA });
  expect(screen.queryByRole('link', { name: 'Ver a integridade das facturas' })).not.toBeInTheDocument();
});

it('quem só vende não a tem no menu nem a pede', async () => {
  const simulador = servidor({}, { ...OPERADOR, permissoes: PERMISSOES });
  await entrar(abrir(simulador));
  await screen.findByRole('link', { name: 'Numeração' });
  expect(screen.queryByRole('link', { name: AREA })).not.toBeInTheDocument();
  expect(simulador.pedidos.some((p) => p.caminho.startsWith('/faturas/integridade'))).toBe(false);
});
