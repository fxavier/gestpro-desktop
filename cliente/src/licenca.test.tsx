import { screen, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, mensagemDe, Recusa, REGISTO_ILEGIVEL, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { LICENCA_VALIDA, modulos, OPERADOR, recusa, resposta, Simulador } from './testes/simulador';

const PEDIDO = { versao: 1, id: 'GP-7F3K-92QX', chavePublica: 'MCowBQYDK2VwAyEAexemplo' } as const;

function comLicenca(licenca: Partial<Esquemas['Licenca']> = {}, quem?: typeof OPERADOR) {
  const simulador = new Simulador();
  simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, ...licenca });
  simulador.rotas['GET /instalacao'] = () => resposta(200, PEDIDO);
  comSessao(simulador, quem);
  return simulador;
}

async function abrirLicenca(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Licença' }));
  await screen.findByRole('heading', { name: 'Licença' });
  return utilizador;
}

const escolher = (utilizador: UserEvent, rotulo: string, nome: string, conteudo = 'cabecalho.conteudo.assinatura') =>
  utilizador.upload(screen.getByLabelText(rotulo), new File([conteudo], nome));

const LIC = 'Importar Licença (ficheiro .lic)';
const DESBLOQUEIO = 'Importar desbloqueio do relógio (ficheiro .desbloqueio)';

const valorDe = (termo: string) => screen.getByText(termo, { selector: 'dt' }).nextElementSibling;

it('mostra a situação, os módulos, os limites e os dias que faltam', async () => {
  const simulador = comLicenca();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO', CAIXA: 'DESLIGADO' }));
  await abrirLicenca(simulador);
  expect(await screen.findByText('Válida')).toBeVisible();
  expect(valorDe('Cliente')).toHaveTextContent('Exemplo, Lda.');
  expect(valorDe('Revisão')).toHaveTextContent('3');
  expect(valorDe('Dias restantes')).toHaveTextContent('198');
  expect(valorDe('Utilizadores')).toHaveTextContent('5');
  expect(valorDe('Armazéns')).toHaveTextContent('Sem limite');
  const lista = await screen.findByRole('list', { name: 'Módulos incluídos' });
  expect(within(lista).getAllByRole('listitem').map((i) => i.textContent)).toEqual(['Núcleo', 'Faturação', 'Caixa']);
});

it('importa uma Licença e actualiza o menu sem reiniciar', async () => {
  const simulador = comLicenca({ situacao: 'LEITURA', motivo: 'SEM_FICHEIRO', diasRestantes: undefined });
  simulador.rotas['PUT /licenca'] = () => {
    simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_VALIDA);
    simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO' }));
    return resposta(200, LICENCA_VALIDA);
  };
  const utilizador = await abrirLicenca(simulador);
  const notas = screen.getByRole('region', { name: 'Avisos' });
  expect(await within(notas).findByText('Instalação em Leitura.')).toBeVisible();
  await escolher(utilizador, LIC, 'empresa.lic', 'aaa.bbb.ccc\n');
  expect(await screen.findByText('Licença aplicada.')).toBeVisible();
  expect(await screen.findByRole('link', { name: 'Faturação' })).toBeVisible();
  expect(screen.queryByText(/Ainda não há Licença/)).not.toBeInTheDocument();
  expect(notas).toBeEmptyDOMElement();
  expect(simulador.pedidos.find((p) => p.metodo === 'PUT')?.corpo).toEqual({ ficheiro: 'aaa.bbb.ccc\n' });
});

it.each([
  'LICENCA_ILEGIVEL',
  'CHAVE_DESCONHECIDA',
  'ASSINATURA_INVALIDA',
  'VERSAO_NAO_SUPORTADA',
  'SEM_VALIDADE',
  'OUTRA_INSTALACAO',
  'REVISAO_INFERIOR',
  'REVISAO_EM_CONFLITO',
] satisfies CodigoErro[])('Licença recusada: %s', async (codigo) => {
  const simulador = comLicenca();
  simulador.rotas['PUT /licenca'] = () => recusa(codigo, 422);
  const utilizador = await abrirLicenca(simulador);
  await escolher(utilizador, LIC, 'empresa.lic');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO[codigo]);
  expect(screen.getByRole('alert')).toHaveFocus();
});

it('cada código de erro do contrato tem a sua mensagem', () => {
  const mensagens = Object.values(MENSAGENS_ERRO);
  expect(mensagens).toHaveLength(118);
  expect(new Set(mensagens).size).toBe(mensagens.length);
});

it('distingue não ler de não gravar o Registo externo de séries', () => {
  const falha = (qual: string) => mensagemDe(new Recusa(503, 'REGISTO_DE_SERIES_INDISPONIVEL', {}, { falha: qual }));
  expect(falha('gravacao')).toBe(MENSAGENS_ERRO.REGISTO_DE_SERIES_INDISPONIVEL);
  expect(falha('leitura')).toBe(REGISTO_ILEGIVEL);
});

it('não envia um ficheiro grande demais para ser uma Licença', async () => {
  const simulador = comLicenca();
  const utilizador = await abrirLicenca(simulador);
  await escolher(utilizador, LIC, 'enorme.lic', 'a'.repeat(20_001));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.LICENCA_ILEGIVEL);
  expect(simulador.pedidos.map((p) => p.metodo)).not.toContain('PUT');
});

it('importa um desbloqueio do relógio, ou diz que já foi usado', async () => {
  const simulador = comLicenca({ relogioRecuado: true });
  let vezes = 0;
  simulador.rotas['PUT /licenca/desbloqueio'] = () =>
    ++vezes === 1 ? resposta(204) : recusa('DESBLOQUEIO_JA_USADO', 409);
  const utilizador = await abrirLicenca(simulador);
  await escolher(utilizador, DESBLOQUEIO, 'relogio.desbloqueio');
  expect(await screen.findByText('Desbloqueio aplicado.')).toBeVisible();
  await escolher(utilizador, DESBLOQUEIO, 'relogio.desbloqueio');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.DESBLOQUEIO_JA_USADO);
});

it('mostra os dados do pedido de licença e copia-os', async () => {
  const utilizador = await abrirLicenca(comLicenca());
  const pedido = await screen.findByRole('textbox', { name: 'Dados do pedido de licença' });
  expect(JSON.parse((pedido as HTMLTextAreaElement).value)).toEqual(PEDIDO);
  await utilizador.click(screen.getByRole('button', { name: 'Copiar' }));
  expect(await screen.findByText('Copiado.')).toBeVisible();
  expect(JSON.parse(await navigator.clipboard.readText())).toEqual(PEDIDO);
});

it('sem permissão vê a situação mas não importa nem pede os dados da Instalação', async () => {
  const simulador = comLicenca({}, OPERADOR);
  await abrirLicenca(simulador);
  expect(await screen.findByText('Válida')).toBeVisible();
  expect(screen.queryByLabelText(LIC)).not.toBeInTheDocument();
  expect(simulador.pedidos.map((p) => p.caminho)).not.toContain('/instalacao');
});

async function avisos(licenca: Partial<Esquemas['Licenca']>, quem?: typeof OPERADOR) {
  const utilizador = abrir(comLicenca(licenca, quem));
  await entrar(utilizador);
  return screen.findByRole('region', { name: 'Avisos' });
}

it.each([
  [30, 'aviso'],
  [15, 'aviso forte'],
  [7, 'aviso urgente'],
])('a %i dias do fim avisa o administrador', async (dias, classe) => {
  const regiao = await avisos({ diasRestantes: dias });
  const texto = await within(regiao).findByText(new RegExp(`A Licença termina dentro de ${dias} dias`));
  expect(texto).toHaveClass(...classe.split(' '));
});

it.each([
  ['a mais de 30 dias', { diasRestantes: 31 }, undefined],
  ['a quem não é administrador', { diasRestantes: 3 }, OPERADOR],
])('não avisa do fim da Licença %s', async (_caso, licenca, quem) => {
  const regiao = await avisos(licenca, quem);
  // Espera que a Licença chegue antes de afirmar que não há aviso.
  await screen.findByRole('link', { name: 'Núcleo' });
  expect(regiao).toBeEmptyDOMElement();
});

it('em Tolerância diz quantos dias faltam para a Leitura', async () => {
  const regiao = await avisos({
    situacao: 'TOLERANCIA',
    validaAte: '2027-07-15T12:00:00Z',
    toleranciaAte: '2027-07-30T12:00:00Z',
    diasRestantes: 1,
  });
  expect(await within(regiao).findByText(/Tolerância/)).toHaveTextContent(
    'A Licença terminou a 15/07/2027. Tolerância: falta 1 dia para a Instalação passar a Leitura.',
  );
});

it.each([
  [{}, 'A Licença terminou e a Tolerância passou.'],
  [{ motivo: 'SEM_FICHEIRO' as const }, 'Ainda não há Licença.'],
  [{ motivo: 'FICHEIRO_RECUSADO' as const }, 'O ficheiro da Licença foi recusado.'],
])('em Leitura avisa toda a gente e diz porquê', async (motivo, porque) => {
  const regiao = await avisos({ situacao: 'LEITURA', diasRestantes: undefined, ...motivo }, OPERADOR);
  await within(regiao).findByText('Instalação em Leitura.');
  expect(regiao).toHaveTextContent(porque);
});

it('avisa do relógio recuado e de limites excedidos', async () => {
  const regiao = await avisos({ relogioRecuado: true, excedida: true });
  expect(await within(regiao).findByText(/O relógio do servidor está atrasado/)).toBeVisible();
  expect(within(regiao).getByText(/Excedido/)).toBeVisible();
  expect(regiao).toHaveTextContent('O resto continua a funcionar.');
});

it('com o relógio recuado e em Leitura, não promete que o resto funciona', async () => {
  const regiao = await avisos({ relogioRecuado: true, situacao: 'LEITURA', diasRestantes: undefined });
  await within(regiao).findByText('Instalação em Leitura.');
  expect(regiao).toHaveTextContent('.desbloqueio');
  expect(regiao).not.toHaveTextContent('O resto continua a funcionar');
});

it('com o relógio atrasado e em Leitura, diz-se primeiro o que bloqueia tudo', async () => {
  const regiao = await avisos({ relogioRecuado: true, situacao: 'LEITURA', diasRestantes: undefined });
  const leitura = await within(regiao).findByText('Instalação em Leitura.');
  const relogio = within(regiao).getByText(/O relógio do servidor está atrasado/);
  expect(leitura.compareDocumentPosition(relogio) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(screen.getByText('2 avisos')).toBeVisible();
});
