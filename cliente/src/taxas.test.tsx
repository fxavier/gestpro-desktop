import { act, screen, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { MENSAGENS_ERRO, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA, TAXAS } from './testes/dados';
import { adiada, OPERADOR, recusa, resposta, Simulador } from './testes/simulador';

const FICHEIRO = 'Importar taxas (ficheiro .taxas)';
const ANTIGAS = /há mais de 12 meses/;

afterEach(() => void vi.useRealTimers());

function comTaxas(taxas: Partial<Esquemas['Taxas']> = {}, quem?: typeof OPERADOR) {
  const simulador = new Simulador();
  simulador.rotas['GET /taxas'] = () => resposta(200, { ...TAXAS, ...taxas });
  simulador.rotas['GET /taxas/documentos-afectados'] = () => resposta(200, { itens: [], total: 0 });
  comSessao(simulador, quem);
  return simulador;
}

async function abrirTaxas(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Taxas' }));
  await screen.findByRole('heading', { level: 1, name: 'Taxas' });
  await screen.findByRole('heading', { level: 2, name: 'IVA' });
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

it('o que fica por baixo da tabela só aparece com ela, e também se ela falhar', async () => {
  const simulador = comTaxas();
  const tabela = adiada();
  simulador.rotas['GET /taxas'] = () => tabela.promessa;
  simulador.rotas['GET /taxas/documentos-afectados'] = () => resposta(200, { itens: [], total: 60 });
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Taxas' }));
  await screen.findByRole('heading', { level: 1, name: 'Taxas' });
  // Os afectados já responderiam: só falta a tabela.
  await act(() => new Promise((seguir) => setTimeout(seguir, 50)));
  expect(screen.queryByLabelText(FICHEIRO)).not.toBeInTheDocument();
  expect(screen.queryByRole('heading', { name: 'Documentos afectados' })).not.toBeInTheDocument();
  tabela.entregar(recusa('ERRO_INTERNO', 500));
  expect(await screen.findByLabelText(FICHEIRO)).toBeEnabled();
  expect(await screen.findByRole('heading', { name: 'Documentos afectados' })).toBeVisible();
});

it('importa um pacote, mesmo em Leitura, e mostra logo as taxas novas', async () => {
  const simulador = comTaxas();
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  simulador.rotas['PUT /taxas'] = () => {
    simulador.rotas['GET /taxas'] = () => resposta(200, { ...TAXAS, numero: 4 });
    return resposta(200, { ...TAXAS, numero: 4, documentosAfectados: 0 });
  };
  const utilizador = await abrirTaxas(simulador);
  expect(valorDe('Pacote')).toHaveTextContent('As que vêm com o programa');
  await utilizador.upload(screen.getByLabelText(FICHEIRO), new File(['aaa.bbb.ccc\n'], 'pacote.taxas'));
  expect(await screen.findByText('Taxas aplicadas.')).toBeVisible();
  expect(valorDe('Pacote')).toHaveTextContent('4');
  expect(simulador.pedidos.find((p) => p.metodo === 'PUT')?.corpo).toEqual({ ficheiro: 'aaa.bbb.ccc\n' });
  expect(screen.queryByText(AFECTADOS)).not.toBeInTheDocument();
});

const AFECTADOS = /taxa que não estava em vigor/;

const AFECTADO: Esquemas['DocumentoAfectado'] = {
  id: 'dddddddd-0000-0000-0000-000000000001',
  tipo: 'FATURA_RECIBO',
  numero: 'FR/2027/000004',
  dataEmissao: '2027-01-14T22:00:00Z',
  taxas: [{ usada: '0.16', emVigor: '0.17' }, { usada: '0.05' }],
};

it('depois de importar, avisa dos documentos afectados e lista-os, sem propor correcção', async () => {
  const simulador = comTaxas();
  simulador.rotas['PUT /taxas'] = () => {
    simulador.rotas['GET /taxas/documentos-afectados'] = () => resposta(200, { itens: [AFECTADO], total: 1 });
    return resposta(200, { ...TAXAS, documentosAfectados: 1 });
  };
  const utilizador = await abrirTaxas(simulador);
  expect(screen.queryByText(AFECTADOS)).not.toBeInTheDocument();
  await utilizador.upload(screen.getByLabelText(FICHEIRO), new File(['a.b.c'], 'pacote.taxas'));
  const aviso = await screen.findByText(AFECTADOS);
  expect(aviso).toHaveRole('status');
  expect(aviso).toHaveTextContent(
    'Há 1 documento com uma taxa que não estava em vigor na data dele. Nada foi alterado: ficou com a taxa antiga. Confirme com o seu contabilista se é preciso corrigir, e como.',
  );
  const filas = within(screen.getByRole('table', { name: 'Documentos afectados' })).getAllByRole('row');
  expect(filas.map((f) => f.textContent)).toEqual([
    'DataTipoNúmeroTaxas',
    '15/01/2027Factura-reciboFR/2027/00000416% (em vigor: 17%)5% (em vigor: por confirmar)',
  ]);
});

it('avisa sempre que haja documentos afectados, também a quem não importa, e percorre as páginas', async () => {
  const simulador = comTaxas({}, comPermissoes(['core_tenancy:ver']));
  simulador.rotas['GET /taxas/documentos-afectados'] = ({ caminho }) =>
    resposta(200, { itens: [{ ...AFECTADO, numero: caminho.endsWith('?pagina=1') ? 'FAT/2027/000051' : 'FAT/2027/000001' }], total: 51 });
  const utilizador = await abrirTaxas(simulador);
  expect(await screen.findByText(AFECTADOS)).toHaveTextContent(
    'Há 51 documentos com uma taxa que não estava em vigor na data deles. Nada foi alterado: ficaram com a taxa antiga. Confirme com o seu contabilista se é preciso corrigir, e como.',
  );
  await utilizador.click(screen.getByRole('button', { name: 'Página seguinte' }));
  expect(await screen.findByText('FAT/2027/000051')).toBeVisible();
});

it('na segunda página, um pacote que encurte a lista volta à primeira', async () => {
  const simulador = comTaxas();
  simulador.rotas['GET /taxas/documentos-afectados'] = () => resposta(200, { itens: [AFECTADO], total: 51 });
  simulador.rotas['PUT /taxas'] = () => {
    simulador.rotas['GET /taxas/documentos-afectados'] = ({ caminho }) =>
      resposta(200, { itens: caminho.includes('pagina=') ? [] : [{ ...AFECTADO, numero: 'FAT/2027/000009' }], total: 1 });
    return resposta(200, { ...TAXAS, documentosAfectados: 1 });
  };
  const utilizador = await abrirTaxas(simulador);
  await utilizador.click(await screen.findByRole('button', { name: 'Página seguinte' }));
  await screen.findByText(/Página 2 de 2/);
  await utilizador.upload(screen.getByLabelText(FICHEIRO), new File(['a.b.c'], 'pacote.taxas'));
  expect(await screen.findByText('FAT/2027/000009')).toBeVisible();
  expect(screen.getByText(/Página 1 de 1/)).toBeVisible();
});

it('se a lista dos afectados não vier, di-lo em vez de parecer que não há nenhum', async () => {
  const simulador = comTaxas();
  simulador.rotas['GET /taxas/documentos-afectados'] = () => recusa('ERRO_INTERNO', 500);
  await abrirTaxas(simulador);
  expect(await screen.findByText(MENSAGENS_ERRO.ERRO_INTERNO)).toBeVisible();
});

it.each([
  'TAXAS_ILEGIVEIS',
  'CHAVE_DESCONHECIDA',
  'ASSINATURA_INVALIDA',
  'VERSAO_NAO_SUPORTADA',
  'PACOTE_ANTERIOR',
  'PACOTE_EM_CONFLITO',
  'TAXAS_INCOMPLETAS',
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
  const simulador = comTaxas({}, OPERADOR);
  await abrirTaxas(simulador);
  expect(screen.queryByLabelText(FICHEIRO)).not.toBeInTheDocument();
  expect(simulador.pedidos.map((p) => p.caminho)).not.toContain('/taxas/documentos-afectados');
});
