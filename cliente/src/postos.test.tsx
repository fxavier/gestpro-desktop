import { screen, waitFor, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { adiada, daqui, modulos, recusa, resposta, Simulador } from './testes/simulador';

const SEM_POSTO = () => recusa('POSTO_NAO_EMPARELHADO', 401);

const BALCAO: Esquemas['Posto'] = {
  id: 'p1',
  nome: 'Balcão',
  emparelhadoEm: '2026-12-01T08:00:00.000Z',
  ultimoUsoEm: '2026-12-30T08:00:00.000Z',
  activo: true,
  esteProprio: true,
};
const ARMAZEM_PC: Esquemas['Posto'] = {
  ...BALCAO,
  id: 'p2',
  nome: 'Armazém',
  esteProprio: false,
  ultimoUsoEm: BALCAO.emparelhadoEm,
};
const T1: Esquemas['TerminalPos'] = { id: 't1', codigo: 'T1', nome: 'Caixa 1', activo: true, destePosto: true, posto: 'p1' };

const TUDO = ['core_tenancy:ver', 'core_tenancy:configurar', 'caixa:leitura', 'caixa:configurar'];

function servidor(permissoes = TUDO) {
  const simulador = new Simulador();
  comSessao(simulador, comPermissoes(permissoes));
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ CAIXA: 'ACTIVO' }));
  simulador.rotas['GET /postos'] = () => resposta(200, { itens: [BALCAO, ARMAZEM_PC], limite: 3 });
  simulador.rotas['GET /terminais-pos'] = () => resposta(200, { itens: [T1] });
  return simulador;
}

async function abrirPostos(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Postos' }));
  await screen.findByRole('table', { name: 'Postos' });
  return utilizador;
}

it('um computador por emparelhar pede o código e, emparelhado, passa a Entrar', async () => {
  const simulador = servidor();
  simulador.rotas['GET /sessao/operadores'] = SEM_POSTO;
  const utilizador = abrir(simulador);
  expect(await screen.findByRole('heading', { name: 'Emparelhar este computador' })).toBeVisible();
  expect(screen.queryByLabelText('Palavra-passe')).not.toBeInTheDocument();

  simulador.rotas['POST /postos'] = () => recusa('CODIGO_EMPARELHAMENTO_INVALIDO', 403);
  await preencher(utilizador, { 'Código de emparelhamento': 'ABCD-EFGH', 'Nome deste computador': ' Balcão ' });
  await utilizador.click(screen.getByRole('button', { name: 'Emparelhar' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.CODIGO_EMPARELHAMENTO_INVALIDO);

  simulador.rotas['POST /postos'] = () => resposta(201, BALCAO);
  simulador.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [] });
  await utilizador.click(screen.getByRole('button', { name: 'Emparelhar' }));
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
  expect(screen.getByRole('status')).toHaveTextContent('Este computador ficou emparelhado.');
  expect(simulador.pedidos.filter((p) => p.caminho === '/postos').at(-1)?.corpo).toEqual({
    codigo: 'ABCD-EFGH',
    nome: 'Balcão',
  });
});

it('um Posto desactivado a meio da sessão volta ao Emparelhamento e diz porquê', async () => {
  const simulador = servidor();
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  simulador.rotas['GET /sessao/operadores'] = SEM_POSTO;
  simulador.rotas['GET /postos'] = SEM_POSTO;
  await utilizador.click(await screen.findByRole('link', { name: 'Postos' }));
  expect(await screen.findByRole('heading', { name: 'Emparelhar este computador' })).toBeVisible();
  expect(screen.getByRole('status')).toHaveTextContent(MENSAGENS_ERRO.POSTO_NAO_EMPARELHADO);
  expect(screen.queryByRole('button', { name: 'Sair' })).not.toBeInTheDocument();
});

it('lista os Postos com o limite, o Terminal POS de cada um e sem desactivar o próprio', async () => {
  await abrirPostos(servidor());
  expect(screen.getByText('2 Postos activos de 3 que a Licença permite.')).toBeVisible();
  const [, balcao, outro] = within(screen.getByRole('table', { name: 'Postos' })).getAllByRole('row');
  expect(balcao).toHaveTextContent('Balcão (este computador)');
  expect(balcao).toHaveTextContent('T1 — Caixa 1');
  expect(outro).toHaveTextContent('Nunca usado');
  expect(screen.queryByRole('button', { name: 'Desactivar Balcão' })).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Desactivar Armazém' })).toBeEnabled();
});

it('gera o convite de Emparelhamento, mesmo em Leitura', async () => {
  const simulador = servidor(['core_tenancy:ver', 'core_tenancy:configurar']);
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  simulador.rotas['POST /postos/codigos'] = () =>
    resposta(201, {
      codigo: 'K7MP-2XQR-9TBC-4HNV',
      expiraEm: daqui(1),
      impressaoDigital: 'ab'.repeat(32),
      enderecos: ['https://192.168.1.10:8443', 'https://servidor:8443'],
    });
  const utilizador = await abrirPostos(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Gerar código de emparelhamento' }));
  const convite = await screen.findByRole('region', { name: 'Convite de emparelhamento' });
  expect(convite).toHaveTextContent('K7MP-2XQR-9TBC-4HNV');
  expect(convite).toHaveTextContent('ab'.repeat(32));
  expect(convite).toHaveTextContent('https://servidor:8443');
});

it('o que fica por baixo da lista só aparece com ela, também quando se volta ao ecrã', async () => {
  const simulador = servidor();
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  const botoes = () => screen.queryAllByRole('button', { name: /^(Gerar código de emparelhamento|Ligar o Terminal POS)$/ });
  for (let volta = 1; volta <= 2; volta++) {
    const lista = adiada();
    simulador.rotas['GET /postos'] = () => lista.promessa;
    await utilizador.click(await screen.findByRole('link', { name: 'Postos' }));
    await screen.findByRole('heading', { level: 1, name: 'Postos' });
    expect(botoes()).toHaveLength(0);
    lista.entregar(resposta(200, { itens: [BALCAO, ARMAZEM_PC] }));
    await waitFor(() => expect(botoes()).toHaveLength(2));
    await utilizador.click(screen.getByRole('link', { name: 'Lista de módulos' }));
  }
});

it('o botão de emparelhar também espera pelos Terminais, que alargam a lista, e aparece se falharem', async () => {
  const simulador = servidor();
  const terminais = adiada();
  simulador.rotas['GET /terminais-pos'] = () => terminais.promessa;
  await abrirPostos(simulador);
  const gerar = { name: 'Gerar código de emparelhamento' };
  expect(screen.queryByRole('button', gerar)).not.toBeInTheDocument();
  terminais.entregar(recusa('ERRO_INTERNO', 500));
  expect(await screen.findByRole('button', gerar)).toBeEnabled();
});

it('desactiva um Posto só depois de confirmar', async () => {
  const simulador = servidor();
  simulador.rotas['DELETE /postos/{id}/activacao'] = () => resposta(204);
  const utilizador = await abrirPostos(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Desactivar Armazém' }));
  expect(simulador.pedidos.some((p) => p.metodo === 'DELETE')).toBe(false);
  await utilizador.click(
    within(screen.getByRole('alertdialog', { name: 'Desactivar o Posto «Armazém»?' })).getByRole('button', {
      name: 'Desactivar',
    }),
  );
  expect(await screen.findByRole('status')).toHaveTextContent('Posto «Armazém» desactivado.');
  expect(simulador.pedidos).toContainEqual(expect.objectContaining({ metodo: 'DELETE', caminho: '/postos/p2/activacao' }));
});

it('liga um Terminal POS a um Posto e tira-o', async () => {
  const simulador = servidor();
  simulador.rotas['PUT /terminais-pos/{id}/posto'] = () => resposta(204);
  const utilizador = await abrirPostos(simulador);
  await utilizador.selectOptions(await screen.findByLabelText('Terminal POS'), 't1');
  await utilizador.selectOptions(screen.getByLabelText('Passa a funcionar em'), 'p2');
  await utilizador.click(screen.getByRole('button', { name: 'Ligar o Terminal POS' }));
  await screen.findByText('Terminal POS ligado.');
  await utilizador.selectOptions(screen.getByLabelText('Passa a funcionar em'), '');
  await utilizador.click(screen.getByRole('button', { name: 'Ligar o Terminal POS' }));
  await screen.findByText('Terminal POS ligado.');
  expect(simulador.pedidos.filter((p) => p.caminho === '/terminais-pos/t1/posto').map((p) => p.corpo)).toEqual([
    { posto: 'p2' },
    {},
  ]);
});

it('quem só consulta não vê acções', async () => {
  await abrirPostos(servidor(['core_tenancy:ver']));
  expect(screen.queryByRole('button', { name: /Desactivar|Gerar|Ligar/ })).not.toBeInTheDocument();
});

it('mostra o erro da lista e deixa tentar de novo', async () => {
  const simulador = servidor();
  simulador.rotas['GET /postos'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Postos' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);
  expect(screen.getByRole('button', { name: 'Gerar código de emparelhamento' })).toBeEnabled();
  simulador.rotas['GET /postos'] = () => resposta(200, { itens: [] });
  await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
  expect(await screen.findByText('Ainda não há Postos.')).toBeVisible();
});
