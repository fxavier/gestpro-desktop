import { screen, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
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

const escolher = async (utilizador: UserEvent, rotulo: string, nome: string, conteudo = 'cabecalho.conteudo.assinatura') =>
  utilizador.upload(await screen.findByLabelText(rotulo), new File([conteudo], nome));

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
  expect(mensagens).toHaveLength(170);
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

const PERIODO = 'POST /licenca/periodo-provisorio';
const POR_INICIAR: Partial<Esquemas['Licenca']> = {
  situacao: 'LEITURA',
  motivo: 'SEM_FICHEIRO',
  diasRestantes: undefined,
  periodoProvisorio: { porIniciar: true, ate: '2027-01-22T09:00:00Z' },
};
const PROVISORIA: Partial<Esquemas['Licenca']> = {
  situacao: 'PROVISORIA',
  diasRestantes: 7,
  periodoProvisorio: { porIniciar: false, ate: '2027-01-22T09:00:00Z' },
};

it('num computador novo explica o Período provisório e inicia-o, depois de confirmar', async () => {
  const simulador = comLicenca(POR_INICIAR);
  simulador.rotas[PERIODO] = () => {
    simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, ...PROVISORIA });
    return resposta(201, { ...LICENCA_VALIDA, ...PROVISORIA });
  };
  const utilizador = await abrirLicenca(simulador);
  const seccao = await screen.findByRole('region', { name: 'Período provisório' });
  expect(seccao).toHaveTextContent('7 dias');
  expect(seccao).toHaveTextContent('uma só vez');
  expect(seccao).toHaveTextContent('Pedido de licença');
  await utilizador.click(within(seccao).getByRole('button', { name: 'Iniciar o Período provisório' }));
  expect(simulador.pedidos.map((p) => p.caminho)).not.toContain('/licenca/periodo-provisorio');
  await utilizador.click(await screen.findByRole('button', { name: 'Iniciar agora' }));
  expect(await screen.findByText('Período provisório', { selector: 'dd' })).toBeVisible();
  expect(valorDe('Dias restantes')).toHaveTextContent('7');
  expect(within(seccao).getByRole('status')).toHaveTextContent('Período provisório iniciado.');
  // O botão que se carregou já não existe: o foco fica na secção, e não se perde.
  expect(seccao).toHaveFocus();
  expect(seccao).toHaveTextContent(/termina a 22\/01\/2027/);
  expect(within(seccao).queryByRole('button')).not.toBeInTheDocument();
  const notas = screen.getByRole('region', { name: 'Avisos' });
  expect(notas).toHaveTextContent('Período provisório: faltam 7 dias para a Instalação passar a Leitura.');
  expect(notas).toHaveTextContent('Peça a Licença desta Instalação');
});

it.each(['SERIES_POR_CONFIRMAR', 'PERIODO_PROVISORIO_JA_USADO'] satisfies CodigoErro[])(
  'Período provisório recusado: %s',
  async (codigo) => {
    const simulador = comLicenca(POR_INICIAR);
    simulador.rotas[PERIODO] = () => recusa(codigo, 409);
    const utilizador = await abrirLicenca(simulador);
    await utilizador.click(await screen.findByRole('button', { name: 'Iniciar o Período provisório' }));
    await utilizador.click(await screen.findByRole('button', { name: 'Iniciar agora' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO[codigo]);
    if (codigo === 'SERIES_POR_CONFIRMAR') expect(screen.getByRole('link', { name: 'Ir para «Numeração»' })).toBeVisible();
  },
);

it('se outro administrador já o iniciou, mostra a recusa e como ficou, sem o botão', async () => {
  const simulador = comLicenca(POR_INICIAR);
  simulador.rotas[PERIODO] = () => {
    simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, ...PROVISORIA });
    return recusa('PERIODO_PROVISORIO_JA_USADO', 409);
  };
  const utilizador = await abrirLicenca(simulador);
  await utilizador.click(await screen.findByRole('button', { name: 'Iniciar o Período provisório' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Iniciar agora' }));
  expect(await screen.findByText('Período provisório', { selector: 'dd' })).toBeVisible();
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PERIODO_PROVISORIO_JA_USADO);
  expect(screen.getByRole('alert')).toHaveFocus();
  expect(screen.queryByRole('button', { name: 'Iniciar o Período provisório' })).not.toBeInTheDocument();
  expect(screen.queryByText('Período provisório iniciado.')).not.toBeInTheDocument();
});

it('parado pelo relógio, com o fim ainda por chegar, não diz que terminou', async () => {
  await abrirLicenca(comLicenca({ ...POR_INICIAR, periodoProvisorio: { porIniciar: false, ate: '2099-01-22T09:00:00Z' } }));
  const seccao = await screen.findByRole('region', { name: 'Período provisório' });
  expect(seccao).toHaveTextContent('O período não está a decorrer');
  expect(seccao).toHaveTextContent('22/01/2099');
  expect(seccao).toHaveTextContent('relógio do servidor');
  expect(seccao).not.toHaveTextContent('terminou');
  expect(screen.getByRole('region', { name: 'Avisos' })).not.toHaveTextContent('O Período provisório terminou.');
});

it('sem permissão, ou sem período por iniciar, não há botão', async () => {
  await abrirLicenca(comLicenca(POR_INICIAR, OPERADOR));
  expect(await screen.findByRole('region', { name: 'Período provisório' })).toHaveTextContent('administrador');
  expect(screen.queryByRole('button', { name: 'Iniciar o Período provisório' })).not.toBeInTheDocument();
});

it('acabado o Período provisório, diz porque está em Leitura e o que fazer', async () => {
  const simulador = comLicenca({ ...POR_INICIAR, periodoProvisorio: { porIniciar: false, ate: '2026-01-22T09:00:00Z' } });
  await abrirLicenca(simulador);
  expect(await screen.findByRole('region', { name: 'Período provisório' })).toHaveTextContent(/terminou a 22\/01\/2026/);
  expect(screen.getByRole('region', { name: 'Avisos' })).toHaveTextContent('O Período provisório terminou.');
  expect(screen.queryByRole('button', { name: 'Iniciar o Período provisório' })).not.toBeInTheDocument();
});

it('com o ecrã parado, passa a Leitura quando o Período provisório acaba', async () => {
  let ate: string | undefined;
  const regiao = await avisos({
    ...PROVISORIA,
    validaAte: '2099-07-15T12:00:00Z',
    toleranciaAte: '2099-07-30T12:00:00Z',
    diasRestantes: 1,
    // O prazo conta desde a primeira resposta: entrar pode demorar mais do que ele.
    get periodoProvisorio() {
      return { porIniciar: false, ate: (ate ??= new Date(Date.now() + 1500).toISOString()) };
    },
  });
  await within(regiao).findByText(/falta 1 dia/);
  expect(await within(regiao).findByText('Instalação em Leitura.', {}, { timeout: 4000 })).toBeVisible();
  expect(regiao).toHaveTextContent('O Período provisório terminou.');
});

it('as datas e as horas são as de Maputo, seja qual for o fuso do Posto', async () => {
  vi.stubEnv('TZ', 'Pacific/Honolulu');
  try {
    expect(new Date('2099-07-15T22:30:00Z').getHours()).toBe(12);
    await abrirLicenca(
      comLicenca({
        situacao: 'TOLERANCIA',
        diasRestantes: 1,
        validaAte: '2099-07-15T22:30:00Z',
        toleranciaAte: '2099-07-30T22:30:00Z',
        periodoProvisorio: { porIniciar: false, ate: '2099-01-22T22:30:00Z' },
      }),
    );
    expect(await screen.findByRole('region', { name: 'Período provisório' })).toHaveTextContent('23/01/2099, às 00:30');
    expect(valorDe('Válida até')).toHaveTextContent('16/07/2099');
    expect(valorDe('Fim da Tolerância')).toHaveTextContent('31/07/2099');
    expect(screen.getByRole('region', { name: 'Avisos' })).toHaveTextContent('A Licença terminou a 16/07/2099.');
  } finally {
    vi.unstubAllEnvs();
  }
});

it('sem Período provisório não se fala dele', async () => {
  await abrirLicenca(comLicenca());
  await screen.findByText('Válida');
  expect(screen.queryByRole('region', { name: 'Período provisório' })).not.toBeInTheDocument();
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
