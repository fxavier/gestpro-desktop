import { act, screen, waitFor, within } from '@testing-library/react';
import { onlineManager } from '@tanstack/react-query';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { adiada, LICENCA_VALIDA, modulos, OPERADOR, recusa, resposta, Simulador } from './testes/simulador';

function comModulos(estados: Parameters<typeof modulos>[0], quem?: typeof OPERADOR) {
  const simulador = new Simulador();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos(estados));
  comSessao(simulador, quem);
  return simulador;
}

const menu = async () => {
  const navegacao = await screen.findByRole('navigation', { name: 'Módulos' });
  await within(navegacao).findByRole('link', { name: 'Núcleo' });
  return within(navegacao)
    .getAllByRole('link')
    .map((ligacao) => ligacao.textContent);
};

it.each([
  [
    'loja com POS',
    { FATURACAO: 'ACTIVO', INVENTARIO: 'ACTIVO', CAIXA: 'ACTIVO', VENDAS_POS: 'ACTIVO' },
    ['Núcleo', 'Faturação', 'Inventário', 'Caixa', 'Vendas e POS'],
  ],
  [
    'escritório de serviços',
    { FATURACAO: 'ACTIVO', SERVICOS: 'ACTIVO', PROJETOS: 'ACTIVO', CAIXA: 'DESLIGADO' },
    ['Núcleo', 'Faturação', 'Serviços', 'Projectos'],
  ],
  [
    'transportadora que perdeu o RH',
    { FATURACAO: 'ACTIVO', TRANSPORTE: 'ACTIVO', RH: 'LEITURA' },
    ['Núcleo', 'Faturação', 'Recursos Humanos (só leitura)', 'Transporte'],
  ],
  [
    'sem Licença, com documentos antigos',
    { FATURACAO: 'LEITURA', INVENTARIO: 'LEITURA' },
    ['Núcleo', 'Faturação (só leitura)', 'Inventário (só leitura)'],
  ],
] as const)('o menu segue o estado de cada módulo: %s', async (_nome, estados, esperado) => {
  const utilizador = abrir(comModulos(estados));
  await entrar(utilizador);
  expect(await menu()).toEqual(esperado);
});

it('um módulo abre uma página própria, que avisa quando está em leitura', async () => {
  const utilizador = abrir(comModulos({ FATURACAO: 'LEITURA' }));
  await entrar(utilizador);
  await menu();
  await utilizador.click(screen.getByRole('link', { name: 'Faturação (só leitura)' }));
  expect(await screen.findByRole('heading', { name: 'Faturação' })).toHaveFocus();
  expect(screen.getByText(/pode consultar e exportar, mas não gravar/)).toBeVisible();
});

it('a lista de módulos mostra os quatro estados e permite ligar e desligar', async () => {
  const simulador = comModulos({ FATURACAO: 'ACTIVO', CAIXA: 'DESLIGADO', RH: 'LEITURA' });
  const pedidos: string[] = [];
  simulador.rotas['DELETE /modulos/{codigo}/ligacao'] = (_pedido, codigo) => {
    pedidos.push(`desligar ${codigo}`);
    return recusa('MODULO_COM_DEPENDENTES', 409);
  };
  simulador.rotas['PUT /modulos/{codigo}/ligacao'] = (_pedido, codigo) => {
    pedidos.push(`ligar ${codigo}`);
    simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO', CAIXA: 'ACTIVO' }));
    return resposta(204);
  };
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Lista de módulos' }));
  const linha = async (nome: string) => (await screen.findByRole('rowheader', { name: nome })).parentElement;
  expect(await linha('Faturação')).toHaveTextContent('Activo');
  expect(await linha('Caixa')).toHaveTextContent('Desligado');
  expect(await linha('Recursos Humanos')).toHaveTextContent('Módulo em Leitura');
  expect(await linha('Vendas e POS')).toHaveTextContent('Caixa, Faturação, Inventário');
  expect(await linha('Tickets')).toHaveTextContent('Indisponível');

  await utilizador.click(screen.getByRole('button', { name: 'Desligar Faturação' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.MODULO_COM_DEPENDENTES);
  await utilizador.click(screen.getByRole('button', { name: 'Ligar Caixa' }));
  await waitFor(() => expect(screen.getByRole('link', { name: 'Caixa' })).toBeVisible());
  expect(pedidos).toEqual(['desligar FATURACAO', 'ligar CAIXA']);
});

it('sem permissão não oferece ligar módulos nem gerir utilizadores', async () => {
  const utilizador = abrir(comModulos({ CAIXA: 'DESLIGADO' }, OPERADOR));
  await entrar(utilizador);
  expect(screen.queryByRole('link', { name: 'Utilizadores' })).not.toBeInTheDocument();
  await utilizador.click(await screen.findByRole('link', { name: 'Lista de módulos' }));
  await screen.findByRole('rowheader', { name: 'Caixa' });
  expect(screen.queryByRole('button', { name: /Ligar|Desligar/ })).not.toBeInTheDocument();
});

it('uma sessão expirada volta à entrada e apaga o que estava em cache', async () => {
  const simulador = comModulos({ FATURACAO: 'ACTIVO' });
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await screen.findByRole('link', { name: 'Faturação' });

  simulador.rotas['GET /modulos'] = () => recusa('SESSAO_INVALIDA', 401);
  await utilizador.click(screen.getByRole('link', { name: 'Lista de módulos' }));
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
  expect(screen.getByRole('status')).toHaveTextContent(MENSAGENS_ERRO.SESSAO_INVALIDA);
  expect(screen.queryByRole('link', { name: 'Faturação' })).not.toBeInTheDocument();

  // Nada da sessão anterior reaparece enquanto a nova carrega.
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos());
  await entrar(utilizador);
  expect(await menu()).toEqual(['Núcleo']);
  expect(simulador.pedidos.at(-1)?.testemunho).toBe('testemunho-2');
});

it('funciona sem internet: o servidor está na rede local', async () => {
  onlineManager.setOnline(false);
  try {
    const utilizador = abrir(comModulos({ FATURACAO: 'ACTIVO' }));
    await entrar(utilizador);
    expect(await menu()).toEqual(['Núcleo', 'Faturação']);
  } finally {
    onlineManager.setOnline(true);
  }
});

it('se o servidor cair a meio, pára a operação sem perder a sessão', async () => {
  const simulador = comModulos({ FATURACAO: 'ACTIVO' });
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_VALIDA);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await screen.findByRole('link', { name: 'Faturação' });
  simulador.falha = 'SERVIDOR_INACESSIVEL';
  await utilizador.click(screen.getByRole('link', { name: 'Lista de módulos' }));
  expect(await screen.findByRole('alertdialog', { name: 'Servidor indisponível' })).toBeVisible();
  expect(screen.queryByRole('link', { name: 'Faturação' })).not.toBeInTheDocument();
  simulador.falha = null;
  await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
  expect(await screen.findByRole('link', { name: 'Faturação' })).toBeVisible();
});

// O menu não muda de sítio depois de aparecer: um clique rápido caía na ligação vizinha.
const FIXAS = ['Início', 'Impressora', 'Lista de módulos', 'Clientes'];
const ADMINISTRADOR = { ...OPERADOR, permissoes: ['clientes:ver'] };

it('enquanto não se conhecem os módulos não há ligações que possam descer', async () => {
  const simulador = comModulos({ FATURACAO: 'ACTIVO' }, ADMINISTRADOR);
  const lenta = adiada();
  simulador.rotas['GET /modulos'] = () => lenta.promessa;
  await entrar(abrir(simulador));
  expect(await screen.findByText('Escolha um módulo no menu.')).toBeVisible();
  expect(screen.getByText('A carregar…')).toBeVisible();
  for (const nome of FIXAS) expect(screen.queryByRole('link', { name: nome })).not.toBeInTheDocument();
  await act(async () => lenta.entregar(resposta(200, modulos({ FATURACAO: 'ACTIVO' }))));
  for (const nome of FIXAS) expect(await screen.findByRole('link', { name: nome })).toBeVisible();
});

it('se a lista de módulos falhar, as ligações que não dependem dela aparecem', async () => {
  const simulador = comModulos({}, ADMINISTRADOR);
  simulador.rotas['GET /modulos'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  for (const nome of FIXAS) expect(await screen.findByRole('link', { name: nome })).toBeVisible();
  expect(screen.getByRole('button', { name: 'Tentar novamente' })).toBeVisible();
  // Mudar de ecrã volta a pedir a lista: as ligações não desaparecem entretanto.
  simulador.rotas['GET /modulos'] = () => adiada().promessa;
  await utilizador.click(screen.getByRole('link', { name: 'Impressora' }));
  await screen.findByRole('heading', { name: 'Impressora deste computador' });
  for (const nome of FIXAS) expect(screen.getByRole('link', { name: nome })).toBeVisible();
  // Nem a falha dá lugar a «A carregar…», mais baixo, que puxava as ligações para cima.
  expect(within(screen.getByRole('navigation', { name: 'Módulos' })).getByRole('alert')).toBeVisible();
});
