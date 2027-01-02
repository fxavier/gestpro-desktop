import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { LICENCA_EM_LEITURA } from './testes/dados';
import { ADMIN, adiada, daqui, LICENCA_VALIDA, modulos, recusa, resposta, Simulador } from './testes/simulador';

type Aviso = Esquemas['Aviso'];
type Papel = (typeof PAPEIS)[number];

const PAPEIS = ['ADMIN', 'GESTOR', 'FINANCEIRO', 'OPERADOR', 'OPERADOR por PIN', 'LEITURA'] as const;
const CONFIGURAR = 'core_tenancy:configurar';
const FECHAR = 'financas:fechar_periodo';
/** Só as que contam para os avisos. */
const PERMISSOES: Record<Papel, string[]> = {
  ADMIN: ['core_tenancy:ver', 'faturacao:leitura', CONFIGURAR, FECHAR],
  GESTOR: ['core_tenancy:ver', 'faturacao:leitura'],
  FINANCEIRO: ['core_tenancy:ver', 'faturacao:leitura', FECHAR],
  OPERADOR: ['core_tenancy:ver', 'faturacao:leitura'],
  'OPERADOR por PIN': ['core_tenancy:ver', 'faturacao:leitura'],
  LEITURA: ['core_tenancy:ver', 'faturacao:leitura'],
};

/** O que o servidor tem a dizer e a quem: filtra ele, como em `avisos.md`. */
function avisar(simulador: Simulador, papel: Papel, ...avisos: [Aviso, string?][]) {
  const itens = avisos.filter(([, permissao]) => !permissao || PERMISSOES[papel].includes(permissao)).map(([aviso]) => aviso);
  simulador.rotas['GET /avisos'] = () => resposta(200, { itens });
}

function servidor(papel: Papel = 'ADMIN') {
  const simulador = new Simulador();
  const quem = { ...ADMIN, nome: 'Rui', papeis: [papel.split(' ')[0] as Esquemas['UtilizadorAutenticado']['papeis'][number]], permissoes: PERMISSOES[papel] };
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO' }));
  comSessao(simulador, quem);
  avisar(simulador, papel);
  if (papel === 'OPERADOR por PIN') {
    simulador.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [{ id: quem.id, nome: 'Rui' }] });
    simulador.rotas['POST /sessao/pin'] = () => resposta(201, { testemunho: 'por-pin', expiraEm: daqui(12), utilizador: quem });
  }
  return simulador;
}

/** Até ao Início, com tudo o que ele pede já respondido. */
async function noInicio(simulador: Simulador, papel: Papel = 'ADMIN') {
  const utilizador = abrir(simulador);
  if (papel === 'OPERADOR por PIN') {
    await utilizador.click(await screen.findByRole('button', { name: 'Entrar com PIN: Rui' }));
    await utilizador.type(screen.getByLabelText('PIN'), '2580');
    await utilizador.click(screen.getByRole('button', { name: 'Entrar com o PIN' }));
  } else {
    await entrar(utilizador);
  }
  await screen.findByText('Escolha um módulo no menu.');
  await screen.findByRole('navigation', { name: 'Administração' });
  await assentar();
  return utilizador;
}

const assentar = () => act(() => new Promise<void>((pronto) => setTimeout(pronto, 20)));
const vezes = (texto: RegExp) => document.body.textContent.match(new RegExp(texto, 'g'))?.length ?? 0;
const zona = () => screen.getByRole('region', { name: 'Avisos' });
const pedidos = (simulador: Simulador) => simulador.pedidos.filter((p) => p.caminho === '/avisos').length;

const aviso = (codigo: string, gravidade: Aviso['gravidade'] = 'FORTE', dados: Aviso['dados'] = {}): Aviso => ({ codigo, gravidade, dados });

const COPIAS: Esquemas['EstadoDasCopias'] = { situacao: 'ACTIVAS', emCurso: false, atrasada: false, haChaveDoFornecedor: false };
const BOA = { em: '2026-12-31T06:00:00.000Z', pasta: 'x', documentosEmFalta: 0 };
const comCopias = (estado: Partial<Esquemas['EstadoDasCopias']>) => (s: Simulador) =>
  void (s.rotas['GET /copias'] = () => resposta(200, { ...COPIAS, ...estado }));
const comLicenca = (licenca: Partial<Esquemas['Licenca']>) => (s: Simulador) =>
  void (s.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, ...licenca }));
const comRegisto = (registo: Partial<Esquemas['RegistoDeSeries']>) => (s: Simulador) =>
  void (s.rotas['GET /series/registo'] = () => resposta(200, { situacao: 'EM_DIA', podeContinuar: false, series: [], ...registo }));
const comVerificacao = (ultima: Esquemas['UltimaVerificacao']) => (s: Simulador) =>
  void (s.rotas['GET /faturas/integridade/ultima'] = () => resposta(200, ultima));

const TODOS = [...PAPEIS];
const SO_ADMIN: Papel[] = ['ADMIN'];
const SEM_PIN = TODOS.filter((p) => p !== 'OPERADOR por PIN');
const QUEM_VE_INTEGRIDADE = SEM_PIN.filter((p) => p !== 'OPERADOR');
const AS_COPIAS = /As cópias de segurança precisam de atenção/;
const FALHAS = { verificadas: 3, falhas: [{ numero: 'FAT/2027/000002', motivo: 'HASH_NAO_BATE' as const }] };
const ALTERNATIVA = (...textos: RegExp[]) => new RegExp(textos.map((t) => t.source).join('|'));

interface Caso {
  nome: string;
  /** Os textos que o dizem, na faixa ou no Início. */
  texto: RegExp;
  quem: Papel[];
  preparar?: (s: Simulador) => void;
  doServidor?: [Aviso, string?];
}

const CASOS: Caso[] = [
  {
    nome: 'Licença a acabar', texto: /A Licença termina dentro de 7 dias/, quem: SO_ADMIN,
    preparar: comLicenca({ diasRestantes: 7 }),
    doServidor: [aviso('LICENCA_A_ACABAR', 'URGENTE', { dias: 7, validaAte: '2027-07-15T21:59:59Z' }), CONFIGURAR],
  },
  {
    nome: 'Tolerância', texto: /Tolerância: faltam 9 dias para a Instalação passar a Leitura/, quem: SO_ADMIN,
    preparar: comLicenca({ situacao: 'TOLERANCIA', diasRestantes: 9 }),
    doServidor: [aviso('LICENCA_EM_TOLERANCIA', 'URGENTE', { dias: 9, validaAte: '2027-07-15T21:59:59Z' }), CONFIGURAR],
  },
  {
    nome: 'Período provisório', texto: /Período provisório: faltam 5 dias/, quem: SO_ADMIN,
    preparar: comLicenca({ situacao: 'PROVISORIA', diasRestantes: 5, periodoProvisorio: { porIniciar: false, ate: daqui(100) } }),
    doServidor: [aviso('PERIODO_PROVISORIO', 'URGENTE', { dias: 5, ate: daqui(100) }), CONFIGURAR],
  },
  {
    nome: 'Instalação em Leitura', texto: /Instalação em Leitura\./, quem: TODOS,
    preparar: comLicenca(LICENCA_EM_LEITURA),
    doServidor: [aviso('INSTALACAO_EM_LEITURA', 'URGENTE', { motivo: 'LICENCA_TERMINADA' })],
  },
  {
    nome: 'relógio recuado', texto: /O relógio do servidor está atrasado/, quem: TODOS,
    preparar: comLicenca({ relogioRecuado: true }),
    doServidor: [aviso('RELOGIO_RECUADO', 'URGENTE')],
  },
  {
    nome: 'limite excedido', texto: /Excedido:/, quem: SO_ADMIN,
    preparar: comLicenca({ excedida: true }),
    doServidor: [aviso('LIMITE_EXCEDIDO', 'FORTE', { limite: 'UTILIZADORES', tem: 6, permite: 5 }), CONFIGURAR],
  },
  {
    nome: 'numeração por confirmar', texto: /A numeração está por confirmar/, quem: TODOS,
    preparar: comRegisto({ situacao: 'POR_CONFIRMAR', motivo: 'REPOSICAO' }),
    doServidor: [aviso('SERIES_POR_CONFIRMAR', 'URGENTE', { motivo: 'REPOSICAO' })],
  },
  {
    nome: 'séries só com datas futuras', texto: /só aceitam datas futuras/, quem: SEM_PIN,
    preparar: comRegisto({ soEncerrar: 'RELOGIO_ADIANTADO' }),
  },
  {
    nome: 'cópias por configurar', texto: ALTERNATIVA(AS_COPIAS, /Não se fazem cópias/), quem: SEM_PIN,
    preparar: comCopias({ situacao: 'SEM_ESCOLHA' }),
    doServidor: [aviso('COPIAS_POR_CONFIGURAR', 'FORTE', { falta: 'SEM_ESCOLHA' }), CONFIGURAR],
  },
  {
    nome: 'cópia atrasada, com a última falhada', texto: ALTERNATIVA(AS_COPIAS, /A última cópia boa é de/), quem: SEM_PIN,
    preparar: comCopias({ atrasada: true, ultimaCopia: BOA, ultimaTentativa: { em: BOA.em, erro: 'DESTINO_EM_FALTA' } }),
    doServidor: [aviso('COPIA_ATRASADA', 'FORTE', { ultimaEm: BOA.em, erro: 'DESTINO_EM_FALTA' }), CONFIGURAR],
  },
  {
    nome: 'última cópia falhada, ainda sem atraso', texto: AS_COPIAS, quem: SEM_PIN,
    preparar: comCopias({ ultimaCopia: BOA, ultimaTentativa: { em: BOA.em, erro: 'DESTINO_EM_FALTA' } }),
  },
  {
    nome: 'destino que não se consegue usar', texto: AS_COPIAS, quem: SEM_PIN,
    preparar: comCopias({ destino: { pasta: '/x', noDiscoDosDados: false, erro: 'DESTINO_EM_FALTA' } }),
  },
  {
    nome: 'teste do restauro falhado', texto: ALTERNATIVA(AS_COPIAS, /O último teste do restauro falhou/), quem: SEM_PIN,
    preparar: comCopias({ ultimoTeste: { em: BOA.em, erro: 'TESTE_NAO_ABRE' } }),
    doServidor: [aviso('RESTAURO_POR_TESTAR', 'FORTE', { ultimoEm: BOA.em, erro: 'TESTE_NAO_ABRE' }), CONFIGURAR],
  },
  {
    nome: 'integridade falhada', texto: ALTERNATIVA(/Há facturas ou notas que não batem certo/, /1 documento não bate certo/), quem: QUEM_VE_INTEGRIDADE,
    preparar: comVerificacao({ feitaEm: daqui(-1), automatica: true, resultado: FALHAS }),
    doServidor: [aviso('INTEGRIDADE_FALHADA', 'URGENTE', { falhas: 1, verificadaEm: daqui(-1) }), CONFIGURAR],
  },
  {
    nome: 'verificação que não acabou', texto: /A última verificação das facturas não chegou ao fim/, quem: QUEM_VE_INTEGRIDADE,
    preparar: comVerificacao({ feitaEm: daqui(-1), automatica: true }),
  },
  {
    nome: 'verificação com mais de quatro dias', texto: /foi há mais de quatro dias/, quem: QUEM_VE_INTEGRIDADE,
    preparar: comVerificacao({ feitaEm: daqui(-97), automatica: true, resultado: { verificadas: 1, falhas: [] } }),
  },
  { nome: 'disco com pouco espaço', texto: /O disco do Servidor está quase cheio/, quem: SO_ADMIN, doServidor: [aviso('DISCO_CHEIO', 'AVISO', { livres: 2 ** 30 }), CONFIGURAR] },
  { nome: 'disco cheio', texto: /O disco do Servidor está quase cheio/, quem: TODOS, doServidor: [aviso('DISCO_CHEIO', 'URGENTE', { livres: 2 ** 28 })] },
  { nome: 'restauro por testar', texto: /teste do restauro foi a/, quem: SO_ADMIN, doServidor: [aviso('RESTAURO_POR_TESTAR', 'AVISO', { ultimoEm: BOA.em }), CONFIGURAR] },
  { nome: 'taxas antigas', texto: /As taxas têm 200 dias/, quem: SO_ADMIN, doServidor: [aviso('TAXAS_ANTIGAS', 'AVISO', { dias: 200 }), CONFIGURAR] },
  { nome: 'renovação sem contacto', texto: /não consegue falar com o serviço de renovação/, quem: SO_ADMIN, doServidor: [aviso('RENOVACAO_SEM_CONTACTO', 'AVISO', { dias: 20 }), CONFIGURAR] },
  { nome: 'mês por fechar', texto: /Falta fechar o mês de janeiro de 2027/, quem: ['ADMIN', 'FINANCEIRO'], doServidor: [aviso('MES_POR_FECHAR', 'AVISO', { mes: '2027-01', quantos: 1 }), FECHAR] },
  { nome: 'uma parte por verificar', texto: /Não foi possível verificar uma parte do sistema/, quem: SO_ADMIN, doServidor: [aviso('AVISO_INDISPONIVEL', 'AVISO', { fonte: 'COPIAS' }), CONFIGURAR] },
  { nome: 'um aviso que este Posto não conhece', texto: /Há um aviso que esta versão não conhece\. Actualize este Posto\./, quem: TODOS, doServidor: [aviso('OUTRO', 'AVISO')] },
];

describe.each(CASOS)('$nome', ({ texto, quem, preparar, doServidor }) => {
  it.each(PAPEIS)('%s', async (papel) => {
    const simulador = servidor(papel);
    preparar?.(simulador);
    if (doServidor) avisar(simulador, papel, doServidor);
    await noInicio(simulador, papel);
    expect(vezes(texto)).toBe(quem.includes(papel) ? 1 : 0);
  });
});

it('quem não trata disto é mandado avisar o administrador, e quem trata não', async () => {
  for (const papel of ['GESTOR', 'ADMIN'] as const) {
    const simulador = servidor(papel);
    comCopias({ ultimaTentativa: { em: BOA.em, erro: 'DESTINO_EM_FALTA' } })(simulador);
    comVerificacao({ feitaEm: daqui(-1), automatica: true })(simulador);
    await noInicio(simulador, papel);
    expect(vezes(/Avise o administrador/)).toBe(papel === 'ADMIN' ? 0 : 2);
    cleanup();
  }
});

it('a quem não configura, o que pára a venda só diz que chame o administrador; por PIN, sem ligações', async () => {
  const simulador = servidor('OPERADOR por PIN');
  avisar(
    simulador,
    'OPERADOR por PIN',
    [aviso('DISCO_CHEIO', 'URGENTE', { livres: 2 ** 28 })],
    [aviso('RELOGIO_RECUADO', 'URGENTE')],
    [aviso('SERIES_POR_CONFIRMAR', 'URGENTE', { motivo: 'REPOSICAO' })],
    [aviso('COPIA_ATRASADA'), CONFIGURAR],
  );
  await noInicio(simulador, 'OPERADOR por PIN');
  const itens = within(zona()).getAllByText(/Chame o administrador\./);
  expect(itens).toHaveLength(3);
  expect(zona()).not.toHaveTextContent(/desbloqueio|MB|cópia/);
  expect(within(zona()).queryByRole('link')).not.toBeInTheDocument();
});

it('cada aviso leva ao ecrã onde se trata dele', async () => {
  const simulador = servidor();
  avisar(simulador, 'ADMIN', [aviso('COPIA_ATRASADA')], [aviso('SERIES_POR_CONFIRMAR', 'URGENTE', { motivo: 'REPOSICAO' })], [aviso('TAXAS_ANTIGAS', 'AVISO', { dias: 200 })],
    [aviso('INTEGRIDADE_FALHADA', 'URGENTE', { falhas: 2 })], [aviso('MES_POR_FECHAR', 'AVISO', { mes: '2027-01', quantos: 3 })]);
  await noInicio(simulador);
  expect(within(zona()).getAllByRole('link').map((l) => l.getAttribute('href'))).toEqual(['/copias', '/numeracao', '/taxas', '/integridade', '/periodos/2027-01']);
  expect(zona()).toHaveTextContent('2 documentos não batem certo');
  expect(zona()).toHaveTextContent('e ao todo 3 meses');
  expect(zona()).toHaveTextContent('Ainda não há nenhuma cópia boa.');
});

it('se não se conseguem ler, diz-se, o Início continua a avisar do que sabe, e repete-se à mão', async () => {
  const simulador = servidor();
  comCopias({ atrasada: true })(simulador);
  simulador.rotas['GET /avisos'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await noInicio(simulador);
  expect(within(zona()).getByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);
  expect(vezes(AS_COPIAS)).toBe(1);
  avisar(simulador, 'ADMIN', [aviso('COPIA_ATRASADA'), CONFIGURAR]);
  await utilizador.click(within(zona()).getByRole('button', { name: 'Tentar novamente' }));
  await waitFor(() => expect(zona()).toHaveTextContent('Ainda não há nenhuma cópia boa.'));
  expect(within(zona()).queryByRole('alert')).not.toBeInTheDocument();
  expect(vezes(AS_COPIAS)).toBe(0);
});

it('a falha passa sozinha quando o servidor volta a responder a outro pedido', async () => {
  const simulador = servidor();
  const utilizador = await noInicio(simulador);
  comLicenca({ revisao: 4 })(simulador);
  simulador.rotas['GET /avisos'] = () => recusa('ERRO_INTERNO', 500);
  await utilizador.click(screen.getByRole('link', { name: 'Licença' }));
  expect(await within(zona()).findByRole('alert')).toBeVisible();
  avisar(simulador, 'ADMIN');
  await utilizador.click(screen.getByRole('link', { name: 'Taxas' }));
  await waitFor(() => expect(zona()).toBeEmptyDOMElement());
});

it('se uma fonte não respondeu, o Início diz o que sabe dela', async () => {
  const simulador = servidor();
  comCopias({ atrasada: true })(simulador);
  avisar(simulador, 'ADMIN', [aviso('AVISO_INDISPONIVEL', 'AVISO', { fonte: 'COPIAS' }), CONFIGURAR]);
  await noInicio(simulador);
  expect(vezes(AS_COPIAS)).toBe(1);
});

it('um motivo que o servidor já diz não esconde outro que só o Início sabe', async () => {
  const simulador = servidor();
  comCopias({ atrasada: true, destino: { pasta: '/x', noDiscoDosDados: false, erro: 'DESTINO_CHEIO' } })(simulador);
  avisar(simulador, 'ADMIN', [aviso('COPIA_ATRASADA'), CONFIGURAR]);
  await noInicio(simulador);
  expect(vezes(/Ainda não há nenhuma cópia boa/)).toBe(1);
  expect(vezes(AS_COPIAS)).toBe(1);
});

it('enquanto os avisos não chegam, o Início não diz o que vai aparecer na faixa', async () => {
  const simulador = servidor();
  const lenta = adiada();
  comCopias({ atrasada: true })(simulador);
  simulador.rotas['GET /avisos'] = () => lenta.promessa;
  await noInicio(simulador);
  expect(vezes(AS_COPIAS)).toBe(0);
  lenta.entregar(resposta(200, { itens: [] }));
  expect(await screen.findByText(AS_COPIAS)).toBeVisible();
});

it('a quem não configura o Início diz logo o que sabe, sem esperar pelos avisos; menos as séries, que também vêm na faixa', async () => {
  const simulador = servidor('GESTOR');
  comCopias({ atrasada: true })(simulador);
  comVerificacao({ feitaEm: daqui(-1), automatica: true, resultado: FALHAS })(simulador);
  comRegisto({ situacao: 'POR_CONFIRMAR', motivo: 'REPOSICAO' })(simulador);
  const lenta = adiada();
  simulador.rotas['GET /avisos'] = () => lenta.promessa;
  await noInicio(simulador, 'GESTOR');
  expect(vezes(AS_COPIAS)).toBe(1);
  expect(vezes(/Há facturas ou notas que não batem certo/)).toBe(1);
  expect(vezes(/A numeração está por confirmar/)).toBe(0);
  lenta.entregar(resposta(200, { itens: [aviso('SERIES_POR_CONFIRMAR', 'URGENTE', { motivo: 'REPOSICAO' })] }));
  await waitFor(() => expect(vezes(/A numeração está por confirmar/)).toBe(1));
  expect(vezes(AS_COPIAS)).toBe(1);
});

/** O caixa não pode perder o que lhe pára a venda por uma fonte não ter respondido. */
it.each([
  ['a Leitura', comLicenca(LICENCA_EM_LEITURA), /Instalação em Leitura\./],
  ['o relógio recuado', comLicenca({ relogioRecuado: true }), /O relógio do servidor está atrasado/],
  ['os dois', comLicenca({ ...LICENCA_EM_LEITURA, relogioRecuado: true }), /Instalação em Leitura\.|O relógio do servidor está atrasado/],
])('por PIN, %s aparece mesmo que a fonte do licenciamento falhe, à entrada e noutro ecrã', async (nome, preparar, texto) => {
  const simulador = servidor('OPERADOR por PIN');
  const quantos = nome === 'os dois' ? 2 : 1;
  preparar(simulador);
  // Chega depois da Licença: a falha dela é mais recente do que o que o Posto sabe.
  simulador.rotas['GET /avisos'] = () => new Promise((pronto) => setTimeout(() => pronto(resposta(200, { itens: [] })), 10));
  const utilizador = await noInicio(simulador, 'OPERADOR por PIN');
  expect(vezes(texto)).toBe(quantos);
  await utilizador.click(screen.getByRole('link', { name: 'Impressora' }));
  await assentar();
  expect(vezes(texto)).toBe(quantos);
  expect(pedidos(simulador)).toBe(1);
});

it('se a Licença muda com o primeiro pedido ainda no ar, vale a resposta do que se pediu depois', async () => {
  const simulador = servidor();
  const primeira = adiada();
  simulador.rotas['GET /avisos'] = () => primeira.promessa;
  const utilizador = await noInicio(simulador);
  comLicenca({ revisao: 4 })(simulador);
  avisar(simulador, 'ADMIN', [aviso('TAXAS_ANTIGAS', 'AVISO', { dias: 200 })]);
  await utilizador.click(screen.getByRole('link', { name: 'Licença' }));
  await waitFor(() => expect(zona()).toHaveTextContent('As taxas têm 200 dias'));
  primeira.entregar(resposta(200, { itens: [aviso('DISCO_CHEIO', 'AVISO', { livres: 2 ** 30 })] }));
  await assentar();
  expect(zona()).toHaveTextContent('As taxas têm 200 dias');
  expect(zona()).not.toHaveTextContent('O disco');
  expect(pedidos(simulador)).toBe(2);
});

it('mudar de ecrã não os volta a pedir', async () => {
  const simulador = servidor();
  const utilizador = await noInicio(simulador);
  expect(pedidos(simulador)).toBe(1);
  for (const area of ['Licença', 'Lista de módulos', 'Início']) {
    await utilizador.click(screen.getByRole('link', { name: area }));
    await screen.findByRole('heading', { level: 1 });
    await assentar();
  }
  expect(pedidos(simulador)).toBe(1);
});

/** O que muda num ecrã e o aviso que isso leva. O servidor deixa de o dizer ao mesmo tempo. */
it.each([
  ['a Licença', 'Licença', comLicenca({ revisao: 4 })],
  ['as cópias', 'Cópias de segurança', comCopias({ ultimaCopia: BOA })],
  ['a verificação', 'Integridade das facturas', comVerificacao({ feitaEm: daqui(-1), automatica: false, resultado: { verificadas: 1, falhas: [] } })],
  ['a numeração', 'Numeração', comRegisto({ series: [{ serie: 'FAT/2027', encerrada: true, base: 1 }] })],
])('quando muda %s voltam a pedir-se', async (_nome, area, mudar) => {
  const simulador = servidor();
  avisar(simulador, 'ADMIN', [aviso('TAXAS_ANTIGAS', 'AVISO', { dias: 200 })]);
  const utilizador = await noInicio(simulador);
  expect(pedidos(simulador)).toBe(1);
  mudar(simulador);
  avisar(simulador, 'ADMIN');
  await utilizador.click(screen.getByRole('link', { name: area }));
  await waitFor(() => expect(zona()).toBeEmptyDOMElement());
  await assentar();
  expect(pedidos(simulador)).toBe(2);
});

it('importada a Licença, a faixa da Leitura sai logo, mesmo que os avisos demorem', async () => {
  const simulador = servidor();
  comLicenca(LICENCA_EM_LEITURA)(simulador);
  avisar(simulador, 'ADMIN', [aviso('INSTALACAO_EM_LEITURA', 'URGENTE', { motivo: 'LICENCA_TERMINADA' })]);
  const utilizador = await noInicio(simulador);
  expect(zona()).toHaveTextContent('Instalação em Leitura.');
  comLicenca({})(simulador);
  simulador.rotas['GET /avisos'] = () => adiada().promessa;
  await utilizador.click(screen.getByRole('link', { name: 'Licença' }));
  await waitFor(() => expect(zona()).toBeEmptyDOMElement());
});

describe('com o ecrã parado', () => {
  afterEach(() => void vi.useRealTimers());

  it('voltam a pedir-se ao fim de 15 minutos, quando alguém mexe, e nunca sozinhos', async () => {
    const simulador = servidor();
    await noInicio(simulador);
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const mexer = () => act(async () => void fireEvent.pointerMove(window));
    avisar(simulador, 'ADMIN', [aviso('DISCO_CHEIO', 'AVISO', { livres: 2 ** 30 })]);
    await act(() => vi.advanceTimersByTimeAsync(14 * 60_000));
    await mexer();
    expect(pedidos(simulador)).toBe(1);
    await act(() => vi.advanceTimersByTimeAsync(2 * 3_600_000));
    expect(pedidos(simulador)).toBe(1);
    await mexer();
    await waitFor(() => expect(zona()).toHaveTextContent('Restam 1024 MB'));
    await mexer();
    expect(pedidos(simulador)).toBe(2);
  });

  it('voltar a um ecrã passados mais de cinco minutos, com tudo igual, não os pede outra vez', async () => {
    const simulador = servidor();
    await noInicio(simulador);
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const copias = () => simulador.pedidos.filter((p) => p.caminho === '/copias').length;
    fireEvent.click(screen.getByRole('link', { name: 'Impressora' }));
    await act(() => vi.advanceTimersByTimeAsync(6 * 60_000));
    const antes = copias();
    fireEvent.click(screen.getByRole('link', { name: 'Início' }));
    await act(() => vi.advanceTimersByTimeAsync(1000));
    expect(copias()).toBe(antes + 1);
    expect(pedidos(simulador)).toBe(1);
  });
});
