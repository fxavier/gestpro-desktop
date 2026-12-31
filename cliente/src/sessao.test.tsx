import { act, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MENSAGENS_ERRO, MENSAGENS_LIGACAO } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { adiada, daqui, LICENCA_VALIDA, modulos, recusa, resposta, Simulador, ADMIN } from './testes/simulador';

function instalacao() {
  const simulador = new Simulador();
  comSessao(simulador);
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO' }));
  return simulador;
}

const sair = () => screen.getByRole('button', { name: 'Sair' });
const semRede = () => {
  throw { codigo: 'SERVIDOR_INACESSIVEL' };
};
const certificadoErrado = () => {
  throw { codigo: 'CERTIFICADO_INESPERADO' };
};
const alarme = () => screen.getByRole('alertdialog', { name: 'Perigo: certificado do servidor inesperado' });

describe('sair', () => {
  it('limpa o Posto sem esperar pelo servidor', async () => {
    const simulador = instalacao();
    simulador.rotas['DELETE /sessao'] = () => adiada().promessa;
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    await utilizador.click(sair());
    expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
    expect(screen.queryByRole('link', { name: 'Faturação' })).not.toBeInTheDocument();
    expect(simulador.pedidos).toContainEqual(expect.objectContaining({ metodo: 'DELETE', testemunho: 'testemunho-1' }));
  });

  it.each([
    ['uma saída atrasada', resposta(204)],
    ['uma saída recusada tarde', recusa('SESSAO_INVALIDA', 401)],
  ])('%s não termina a sessão seguinte', async (_caso, tarde) => {
    const simulador = instalacao();
    const saida = adiada();
    simulador.rotas['DELETE /sessao'] = () => saida.promessa;
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    await utilizador.click(sair());
    await entrar(utilizador);
    await act(async () => saida.entregar(tarde));
    expect(sair()).toBeVisible();
  });

  it('um 401 atrasado da sessão anterior não termina a actual', async () => {
    const simulador = instalacao();
    const lento = adiada();
    simulador.rotas['GET /modulos'] = () => lento.promessa;
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    await utilizador.click(sair());
    simulador.rotas['GET /modulos'] = () => resposta(200, modulos());
    await entrar(utilizador);
    await act(async () => lento.entregar(recusa('SESSAO_INVALIDA', 401)));
    expect(sair()).toBeVisible();
  });

  it('a sessão seguinte não vê o que ficou em cache da anterior', async () => {
    const utilizador = abrir(instalacaoComCache());
    await entrar(utilizador);
    await screen.findByRole('link', { name: 'Faturação' });
    await utilizador.click(sair());
    await entrar(utilizador);
    expect(screen.queryByRole('link', { name: 'Faturação' })).not.toBeInTheDocument();
  });
});

/** Só responde aos módulos na primeira sessão: a segunda fica à espera. */
function instalacaoComCache() {
  const simulador = instalacao();
  simulador.rotas['GET /modulos'] = (pedido) =>
    pedido.testemunho === 'testemunho-1' ? resposta(200, modulos({ FATURACAO: 'ACTIVO' })) : adiada().promessa;
  return simulador;
}

describe('alarme do certificado', () => {
  it.each([
    ['o servidor inacessível', (p: ReturnType<typeof adiada>) => p.falhar({ codigo: 'SERVIDOR_INACESSIVEL' })],
    ['a base de dados em baixo', (p: ReturnType<typeof adiada>) => p.entregar(recusa('BASE_DADOS_INDISPONIVEL', 503))],
  ])('não é substituído por um pedido paralelo que dá %s', async (_caso, concluir) => {
    const simulador = instalacao();
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    const paralelo = adiada();
    simulador.rotas['GET /modulos'] = () => paralelo.promessa;
    simulador.rotas['GET /licenca'] = certificadoErrado;
    await utilizador.click(screen.getByRole('link', { name: 'Licença' }));
    expect(alarme()).toBeVisible();
    await act(async () => concluir(paralelo));
    expect(alarme()).toBeVisible();
  });

  it('não é apagado por uma verificação de saúde que já ia a caminho', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const simulador = instalacao();
      const utilizador = abrir(simulador);
      await entrar(utilizador);
      const emCurso = adiada();
      simulador.rotas['GET /saude'] = () => emCurso.promessa;
      await act(() => vi.advanceTimersByTimeAsync(15_000));
      simulador.rotas['GET /licenca'] = certificadoErrado;
      await utilizador.click(screen.getByRole('link', { name: 'Licença' }));
      expect(alarme()).toBeVisible();
      simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_VALIDA);
      await act(async () => emCurso.entregar(resposta(200, { servidor: 'OK', baseDados: 'OK', versao: '0.1.0' })));
      expect(alarme()).toBeVisible();
    } finally {
      vi.useRealTimers();
    }
  });

  it('levantado durante uma nova tentativa, não é apagado pelo sucesso dela', async () => {
    const simulador = instalacao();
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    const paralelo = adiada();
    simulador.rotas['GET /modulos'] = () => paralelo.promessa;
    simulador.rotas['GET /licenca'] = semRede;
    await utilizador.click(screen.getByRole('link', { name: 'Licença' }));
    const tentativa = adiada();
    simulador.rotas['GET /saude'] = () => tentativa.promessa;
    await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
    await act(async () => paralelo.falhar({ codigo: 'CERTIFICADO_INESPERADO' }));
    // Nada volta a levantar o alarme: só a protecção o pode segurar.
    simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_VALIDA);
    simulador.rotas['GET /modulos'] = () => resposta(200, modulos());
    await act(async () => tentativa.entregar(resposta(200, { servidor: 'OK', baseDados: 'OK', versao: '0.1.0' })));
    expect(alarme()).toBeVisible();
  });

  it('leva o foco quando substitui outro aviso', async () => {
    const simulador = instalacao();
    simulador.falha = 'SERVIDOR_INACESSIVEL';
    const utilizador = abrir(simulador);
    await screen.findByRole('alertdialog');
    simulador.falha = 'CERTIFICADO_INESPERADO';
    await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
    expect(alarme()).toHaveFocus();
  });
});

describe('mudar de servidor', () => {
  const voltar = () => screen.getByRole('button', { name: 'Voltar à ligação guardada' });

  it('a partir da entrada, volta atrás sem perder o que se escreveu', async () => {
    const utilizador = abrir(instalacao());
    await preencher(utilizador, { 'Nome de utilizador': 'ana' });
    await utilizador.click(screen.getByRole('button', { name: 'Mudar de servidor' }));
    expect(screen.getByRole('heading', { name: 'Ligar ao servidor' })).toBeVisible();
    await utilizador.click(voltar());
    expect(screen.getByLabelText('Nome de utilizador')).toHaveValue('ana');
  });

  it('com o servidor em baixo, volta à sessão e ao formulário por gravar', async () => {
    const simulador = instalacao();
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    await utilizador.click(screen.getByRole('link', { name: 'A minha palavra-passe' }));
    await preencher(utilizador, { 'Palavra-passe actual': 'por-gravar' });
    simulador.rotas['PUT /sessao/palavra-passe'] = semRede;
    await utilizador.click(screen.getByRole('button', { name: 'Mudar a palavra-passe' }));
    await utilizador.click(await screen.findByRole('button', { name: 'Indicar outro servidor' }));
    expect(screen.getByText(/perde a sessão aberta/)).toBeVisible();
    await utilizador.click(voltar());
    await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
    expect(await screen.findByLabelText('Palavra-passe actual')).toHaveValue('por-gravar');
    expect(sair()).toBeVisible();
  });

  it('não perde o Código de recuperação que está no ecrã', async () => {
    const simulador = instalacao();
    simulador.rotas['GET /arranque'] = () => resposta(200, { faltaAdministrador: true });
    simulador.rotas['POST /arranque/administrador'] = () => resposta(201, { codigoRecuperacao: 'AAAA-BBBB' });
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const utilizador = abrir(simulador);
      await utilizador.click(await screen.findByRole('button', { name: 'Criar administrador' }));
      await screen.findByText('AAAA-BBBB');
      simulador.falha = 'SERVIDOR_INACESSIVEL';
      await act(() => vi.advanceTimersByTimeAsync(15_000));
      await utilizador.click(screen.getByRole('button', { name: 'Indicar outro servidor' }));
      await utilizador.click(voltar());
      simulador.falha = null;
      await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
      expect(await screen.findByText('AAAA-BBBB')).toBeVisible();
    } finally {
      vi.useRealTimers();
    }
  });

  it('não deixa voltar enquanto está a ligar', async () => {
    const simulador = instalacao();
    let concluir!: () => void;
    simulador.definirLigacao = () => new Promise<void>((feito) => (concluir = feito));
    const utilizador = abrir(simulador);
    await utilizador.click(await screen.findByRole('button', { name: 'Mudar de servidor' }));
    await utilizador.click(screen.getByRole('button', { name: 'Ligar' }));
    expect(voltar()).toBeDisabled();
    await act(async () => concluir());
    expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
  });

  it('volta a deixar voltar se a ligação falhar', async () => {
    const simulador = instalacao();
    simulador.falhaAoDefinir = 'SERVIDOR_INACESSIVEL';
    const utilizador = abrir(simulador);
    await utilizador.click(await screen.findByRole('button', { name: 'Mudar de servidor' }));
    await utilizador.click(screen.getByRole('button', { name: 'Ligar' }));
    await screen.findByRole('alert');
    expect(voltar()).toBeEnabled();
  });

  it('ao ligar a outro servidor começa sem sessão', async () => {
    const simulador = instalacao();
    const utilizador = abrir(simulador);
    await utilizador.click(await screen.findByRole('button', { name: 'Mudar de servidor' }));
    await preencher(utilizador, {
      'Endereço do servidor': 'https://10.0.0.9:8443',
      'Impressão digital do certificado': 'c'.repeat(64),
    });
    await utilizador.click(screen.getByRole('button', { name: 'Ligar' }));
    expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
    expect(screen.queryByRole('heading', { name: 'Ligar ao servidor' })).not.toBeInTheDocument();
  });
});

describe('ecrã parado', () => {
  beforeEach(() => void vi.useFakeTimers({ shouldAdvanceTime: true }));
  afterEach(() => void vi.useRealTimers());

  const passar = (horas: number) => act(() => vi.advanceTimersByTimeAsync(horas * 3_600_000));
  // O estado das cópias é a excepção: relê-se de quarto em quarto de hora (copias.test.tsx).
  const comSessaoNoServidor = (simulador: Simulador) =>
    simulador.pedidos.filter((p) => p.testemunho && !['/saude', '/copias'].includes(p.caminho));

  it('passa a Tolerância e depois a Leitura sem pedir nada ao servidor', async () => {
    const simulador = instalacao();
    simulador.rotas['GET /licenca'] = () =>
      resposta(200, { ...LICENCA_VALIDA, validaAte: daqui(1), toleranciaAte: daqui(3), diasRestantes: 1 });
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    const avisos = screen.getByRole('region', { name: 'Avisos' });
    await within(avisos).findByText(/termina dentro de/);
    const antes = comSessaoNoServidor(simulador).length;
    await passar(2);
    expect(avisos).toHaveTextContent('Tolerância: falta 1 dia');
    await passar(2);
    expect(avisos).toHaveTextContent('Instalação em Leitura.');
    expect(comSessaoNoServidor(simulador)).toHaveLength(antes);
  });

  it('um Posto com o relógio adiantado não contradiz o servidor', async () => {
    const simulador = instalacao();
    simulador.rotas['GET /licenca'] = () =>
      resposta(200, { ...LICENCA_VALIDA, validaAte: daqui(-48), toleranciaAte: daqui(-24) });
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    await screen.findByRole('link', { name: 'Faturação' });
    await passar(1);
    expect(screen.getByRole('region', { name: 'Avisos' })).toBeEmptyDOMElement();
  });

  it('termina a sessão quando ela expira, sem pedir nada', async () => {
    const simulador = instalacao();
    simulador.rotas['POST /sessao'] = () => resposta(201, { testemunho: 't', expiraEm: daqui(1), utilizador: ADMIN });
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    await screen.findByRole('link', { name: 'Faturação' });
    const antes = comSessaoNoServidor(simulador).length;
    await passar(2);
    expect(screen.getByRole('heading', { name: 'Entrar' })).toBeVisible();
    expect(screen.getByRole('status')).toHaveTextContent(MENSAGENS_ERRO.SESSAO_INVALIDA);
    expect(comSessaoNoServidor(simulador)).toHaveLength(antes);
  });
});

describe('mensagens', () => {
  it('o relógio certo com o último instante errado resolve-se com um .desbloqueio', async () => {
    const simulador = instalacao();
    simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, relogioRecuado: true });
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    expect(await screen.findByText(/relógio do servidor está atrasado/)).toHaveTextContent('.desbloqueio');
    expect(MENSAGENS_ERRO.RELOGIO_RECUADO).toContain('.desbloqueio');
  });

  it('a conta bloqueada desbloqueia-se sozinha', () => {
    expect(MENSAGENS_ERRO.CONTA_BLOQUEADA).toContain('15 minutos');
    expect(MENSAGENS_ERRO.CONTA_BLOQUEADA).not.toContain('administrador');
    expect(MENSAGENS_LIGACAO.LIGACAO_NAO_GUARDADA).toContain('anterior');
  });

  it('diz quando não consegue ler a Licença ou os módulos', async () => {
    const simulador = instalacao();
    simulador.rotas['GET /licenca'] = () => recusa('ERRO_INTERNO', 500);
    simulador.rotas['GET /instalacao'] = () => resposta(200, { versao: 1, id: 'GP-7F3K-92QX', chavePublica: 'x' });
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    const avisos = screen.getByRole('region', { name: 'Avisos' });
    expect(await within(avisos).findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);

    simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_VALIDA);
    simulador.rotas['GET /modulos'] = () => recusa('ERRO_INTERNO', 500);
    await utilizador.click(sair());
    await entrar(utilizador);
    await utilizador.click(screen.getByRole('link', { name: 'Licença' }));
    const conteudo = screen.getByRole('main');
    expect(await within(conteudo).findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);
  });

  it('sem área de transferência, manda copiar à mão', async () => {
    const simulador = instalacao();
    simulador.rotas['GET /instalacao'] = () => resposta(200, { versao: 1, id: 'GP-7F3K-92QX', chavePublica: 'x' });
    const utilizador = abrir(simulador);
    await entrar(utilizador);
    await utilizador.click(screen.getByRole('link', { name: 'Licença' }));
    const copiar = await screen.findByRole('button', { name: 'Copiar' });
    const original = Object.getOwnPropertyDescriptor(navigator, 'clipboard');
    Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true });
    try {
      await utilizador.click(copiar);
      expect(await screen.findByText(/Seleccione o texto/)).toBeVisible();
    } finally {
      if (original) Object.defineProperty(navigator, 'clipboard', original);
    }
  });
});
