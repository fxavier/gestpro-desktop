import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { Aplicacao } from './Aplicacao';
import type { CodigoFalhaLigacao } from './ligacao/contrato';
import { MENSAGENS_ERRO, MENSAGENS_LIGACAO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { recusa, resposta, Simulador } from './testes/simulador';

const impressao = 'b'.repeat(64);

async function indicar(simulador: Simulador) {
  const utilizador = userEvent.setup();
  render(<Aplicacao ligacao={simulador} />);
  await utilizador.type(await screen.findByLabelText('Endereço do servidor'), 'https://10.0.0.2:8443');
  await utilizador.type(screen.getByLabelText('Impressão digital do certificado'), impressao);
  await utilizador.click(screen.getByRole('button', { name: 'Ligar' }));
  return utilizador;
}

function semServidor() {
  const simulador = new Simulador();
  simulador.ligacao = null;
  return simulador;
}

it('sem ligação, pede o endereço e a impressão digital e liga ao que o utilizador indicou', async () => {
  const simulador = semServidor();
  await indicar(simulador);
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
  expect(simulador.ligacao).toEqual({ endereco: 'https://10.0.0.2:8443', impressaoDigital: impressao });
});

it.each(Object.keys(MENSAGENS_LIGACAO) as CodigoFalhaLigacao[])('a falha %s tem a sua mensagem', async (codigo) => {
  const simulador = semServidor();
  simulador.falhaAoDefinir = codigo;
  await indicar(simulador);
  const alerta = await screen.findByRole('alert');
  expect(alerta).toHaveTextContent(MENSAGENS_LIGACAO[codigo]);
  expect(alerta).toHaveFocus();
  expect(simulador.ligacao).toBeNull();
});

it('as mensagens das falhas são todas diferentes', () => {
  const mensagens = Object.values(MENSAGENS_LIGACAO);
  expect(new Set(mensagens).size).toBe(mensagens.length);
});

it('um certificado inesperado é um alarme sem forma de o aceitar', async () => {
  const simulador = new Simulador();
  simulador.falha = 'CERTIFICADO_INESPERADO';
  const utilizador = userEvent.setup();
  render(<Aplicacao ligacao={simulador} />);
  const alarme = await screen.findByRole('alertdialog', { name: 'Perigo: certificado do servidor inesperado' });
  expect(alarme).toHaveTextContent(MENSAGENS_LIGACAO.CERTIFICADO_INESPERADO);
  expect(screen.getAllByRole('button').map((b) => b.textContent)).toEqual([
    'Tentar novamente',
    'Indicar a ligação de novo',
  ]);
  // Voltar a indicar começa do zero: nada vem preenchido com o que o servidor apresentou.
  await utilizador.click(screen.getByRole('button', { name: 'Indicar a ligação de novo' }));
  expect(screen.getByLabelText('Impressão digital do certificado')).toHaveValue('');
});

it('o alarme do certificado só sai quando o utilizador tenta de novo e o certificado está certo', async () => {
  const simulador = new Simulador();
  simulador.falha = 'CERTIFICADO_INESPERADO';
  const utilizador = userEvent.setup();
  render(<Aplicacao ligacao={simulador} />);
  await screen.findByRole('alertdialog');
  simulador.falha = null;
  await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
});

it('com o servidor inacessível pára a operação e retoma quando ele volta', async () => {
  const simulador = new Simulador();
  simulador.falha = 'SERVIDOR_INACESSIVEL';
  const utilizador = userEvent.setup();
  render(<Aplicacao ligacao={simulador} />);
  const aviso = await screen.findByRole('alertdialog', { name: 'Servidor indisponível' });
  expect(aviso).toHaveTextContent('Não é possível vender nem registar');
  simulador.falha = null;
  await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
});

it('com a base de dados indisponível pára a operação', async () => {
  const simulador = new Simulador();
  simulador.rotas['GET /saude'] = () => ({
    estado: 503,
    corpo: { servidor: 'OK', baseDados: 'INDISPONIVEL', versao: '0.1.0' },
  });
  render(<Aplicacao ligacao={simulador} />);
  expect(await screen.findByRole('alertdialog', { name: 'Base de dados indisponível' })).toBeVisible();
});

it('não opera com um servidor de outra versão', async () => {
  const simulador = new Simulador();
  simulador.rotas['GET /saude'] = () => ({ estado: 200, corpo: { servidor: 'OK', baseDados: 'OK', versao: '0.2.0' } });
  render(<Aplicacao ligacao={simulador} />);
  expect(await screen.findByRole('alertdialog', { name: 'Versão diferente do servidor' })).toHaveTextContent('0.2.0');
});

describe('o servidor de um pacote de teste', () => {
  const AVISO = /não tem valor fiscal/;
  function deTeste() {
    const simulador = new Simulador();
    simulador.rotas['GET /saude'] = () => resposta(200, { servidor: 'OK', baseDados: 'OK', versao: '0.1.0-teste' });
    return simulador;
  }

  it('continua a dizer-se de teste depois de entrar e com a operação parada', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const simulador = deTeste();
      comSessao(simulador);
      await entrar(abrir(simulador));
      expect(screen.getByText(AVISO)).toBeVisible();
      simulador.falha = 'SERVIDOR_INACESSIVEL';
      await act(() => vi.advanceTimersByTimeAsync(15_000));
      expect(screen.getByRole('alertdialog', { name: 'Servidor indisponível' })).toBeVisible();
      expect(screen.getByText(AVISO)).toBeVisible();
    } finally {
      vi.useRealTimers();
    }
  });

  it('avisa logo no ecrã de entrada, e o outro servidor não avisa', async () => {
    const { unmount } = render(<Aplicacao ligacao={deTeste()} />);
    expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
    expect(screen.getByText(AVISO)).toBeVisible();
    unmount();
    render(<Aplicacao ligacao={new Simulador()} />);
    expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
    expect(screen.queryByText(AVISO)).not.toBeInTheDocument();
  });
});

describe('o servidor com uma base de ensaio', () => {
  const faixa = () => screen.queryByText(/não tem valor fiscal/);
  const saude = (ensaio: boolean, versao = '0.1.0') => () => resposta<Esquemas['Saude']>(200, { servidor: 'OK', baseDados: 'OK', versao, ensaio });

  it('di-lo antes da sessão, depois de entrar, e também sem servidor ou sem base de dados', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      const simulador = new Simulador();
      simulador.rotas['GET /saude'] = saude(true);
      comSessao(simulador);
      const utilizador = abrir(simulador);
      expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
      expect(faixa()).toHaveTextContent('Base de ensaio. O que aqui se emite não tem valor fiscal.');
      await entrar(utilizador);
      expect(faixa()).toBeVisible();
      simulador.falha = 'SERVIDOR_INACESSIVEL';
      await act(() => vi.advanceTimersByTimeAsync(15_000));
      expect(screen.getByRole('alertdialog', { name: 'Servidor indisponível' })).toBeVisible();
      expect(faixa()).toBeVisible();
      simulador.falha = null;
      // Sem base de dados o servidor não sabe: vale o que já se mostrava.
      simulador.rotas['GET /saude'] = () => resposta(503, { servidor: 'OK', baseDados: 'INDISPONIVEL', versao: '0.1.0' });
      await act(() => vi.advanceTimersByTimeAsync(15_000));
      expect(screen.getByRole('alertdialog', { name: 'Base de dados indisponível' })).toBeVisible();
      expect(faixa()).toBeVisible();
      simulador.rotas['GET /saude'] = saude(false);
      await act(() => vi.advanceTimersByTimeAsync(15_000));
      expect(faixa()).not.toBeInTheDocument();
    } finally {
      vi.useRealTimers();
    }
  });

  it('com um pacote de teste, a mesma faixa diz as duas coisas', async () => {
    const simulador = new Simulador();
    simulador.rotas['GET /saude'] = saude(true, '0.1.0-teste');
    abrir(simulador);
    expect(await screen.findByText(/não tem valor fiscal/)).toHaveTextContent('Pacote de teste e base de ensaio. O que aqui se emite não tem valor fiscal.');
  });
});

it('dá pela queda e pelo regresso do servidor sem o utilizador fazer nada', async () => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  try {
    const simulador = new Simulador();
    let arranques = 0;
    simulador.rotas['GET /arranque'] = () =>
      ++arranques === 1 ? recusa('ERRO_INTERNO', 500) : resposta(200, { faltaAdministrador: false });
    render(<Aplicacao ligacao={simulador} />);
    expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);

    simulador.falha = 'SERVIDOR_INACESSIVEL';
    await act(() => vi.advanceTimersByTimeAsync(15_000));
    expect(screen.getByRole('alertdialog', { name: 'Servidor indisponível' })).toBeVisible();

    simulador.falha = null;
    await act(() => vi.advanceTimersByTimeAsync(15_000));
    // Volta sozinho e repete o que tinha falhado.
    expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
  } finally {
    vi.useRealTimers();
  }
});
