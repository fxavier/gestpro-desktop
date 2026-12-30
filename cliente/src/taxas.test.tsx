import { screen, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { MENSAGENS_ERRO, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { LICENCA_EM_LEITURA, TAXAS } from './testes/dados';
import { OPERADOR, recusa, resposta, Simulador } from './testes/simulador';

const FICHEIRO = 'Importar taxas (ficheiro .taxas)';
const ANTIGAS = /há mais de 12 meses/;

afterEach(() => void vi.useRealTimers());

function comTaxas(taxas: Partial<Esquemas['Taxas']> = {}, quem?: typeof OPERADOR) {
  const simulador = new Simulador();
  simulador.rotas['GET /taxas'] = () => resposta(200, { ...TAXAS, ...taxas });
  comSessao(simulador, quem);
  return simulador;
}

async function abrirTaxas(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Taxas' }));
  await screen.findByRole('heading', { level: 1, name: 'Taxas' });
  await screen.findByRole('table');
  return utilizador;
}

/** Só o Date: os temporizadores continuam os verdadeiros. */
const hojeE = (instante: string) => vi.useFakeTimers({ toFake: ['Date'], now: new Date(instante) });

const valorDe = (termo: string) => screen.getByText(termo, { selector: 'dt' }).nextElementSibling;

it('mostra o pacote, a data, a idade e a tabela, com as que acabaram', async () => {
  hojeE('2027-03-10T10:00:00Z');
  await abrirTaxas(comTaxas({ numero: 3, emitidoEm: '2027-01-05T08:00:00Z' }));
  expect(valorDe('Pacote')).toHaveTextContent('3');
  expect(valorDe('Emitido em')).toHaveTextContent('05/01/2027');
  expect(valorDe('Idade')).toHaveTextContent('64 dias');
  const filas = within(screen.getByRole('table')).getAllByRole('row').slice(1);
  expect(filas.map((f) => f.textContent)).toEqual([
    'Normal17%01/01/200831/12/2022',
    'Normal16%01/01/2023Sem fim marcado',
    'Reduzida5%01/01/2023Sem fim marcado',
    'Isenta0%01/01/2008Sem fim marcado',
  ]);
  expect(screen.queryByText(ANTIGAS)).not.toBeInTheDocument();
});

it.each([
  ['2028-01-05T07:59:00Z', false],
  ['2028-01-05T08:00:00Z', true],
])('às %s, avisar que as taxas têm 12 meses: %s', async (agora, avisa) => {
  hojeE(agora);
  await abrirTaxas(comTaxas({ numero: 3, emitidoEm: '2027-01-05T08:00:00Z' }));
  expect(screen.queryAllByText(ANTIGAS)).toHaveLength(avisa ? 1 : 0);
  // Avisa sem bloquear.
  expect(screen.getByLabelText(FICHEIRO)).toBeEnabled();
});

it('importa um pacote, mesmo em Leitura, e mostra logo as taxas novas', async () => {
  const simulador = comTaxas();
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  simulador.rotas['PUT /taxas'] = () => {
    simulador.rotas['GET /taxas'] = () => resposta(200, { ...TAXAS, numero: 4 });
    return resposta(200, { ...TAXAS, numero: 4 });
  };
  const utilizador = await abrirTaxas(simulador);
  expect(valorDe('Pacote')).toHaveTextContent('As que vêm com o programa');
  await utilizador.upload(screen.getByLabelText(FICHEIRO), new File(['aaa.bbb.ccc\n'], 'pacote.taxas'));
  expect(await screen.findByText('Taxas aplicadas.')).toBeVisible();
  expect(valorDe('Pacote')).toHaveTextContent('4');
  expect(simulador.pedidos.find((p) => p.metodo === 'PUT')?.corpo).toEqual({ ficheiro: 'aaa.bbb.ccc\n' });
});

it.each([
  'TAXAS_ILEGIVEIS',
  'CHAVE_DESCONHECIDA',
  'ASSINATURA_INVALIDA',
  'VERSAO_NAO_SUPORTADA',
  'PACOTE_ANTERIOR',
  'PACOTE_EM_CONFLITO',
  'TAXAS_INCOMPLETAS',
  'TAXAS_CONTRA_DOCUMENTOS',
] satisfies CodigoErro[])('pacote recusado: %s', async (codigo) => {
  const simulador = comTaxas();
  simulador.rotas['PUT /taxas'] = () => recusa(codigo, 422);
  const utilizador = await abrirTaxas(simulador);
  await utilizador.upload(screen.getByLabelText(FICHEIRO), new File(['a.b.c'], 'pacote.taxas'));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO[codigo]);
});

it('não envia um ficheiro grande demais para ser um pacote', async () => {
  const simulador = comTaxas();
  const utilizador = await abrirTaxas(simulador);
  await utilizador.upload(screen.getByLabelText(FICHEIRO), new File(['a'.repeat(20_001)], 'enorme.taxas'));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.TAXAS_ILEGIVEIS);
  expect(simulador.pedidos.map((p) => p.metodo)).not.toContain('PUT');
});

it('sem permissão vê as taxas mas não as importa', async () => {
  await abrirTaxas(comTaxas({}, OPERADOR));
  expect(screen.queryByLabelText(FICHEIRO)).not.toBeInTheDocument();
});
