import { screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { MENSAGENS_ERRO, type CodigoErro } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { recusa, resposta, Simulador } from './testes/simulador';

const primeiroAdministrador = {
  'Código de arranque': 'ABCD-EFGH-JKLM-NPQR',
  'Nome de utilizador': 'ana',
  Nome: 'Ana Admin',
  'Palavra-passe': 'palavra-secreta-1',
  'Repetir a palavra-passe': 'palavra-secreta-1',
};

function porArrancar() {
  const simulador = new Simulador();
  simulador.rotas['GET /arranque'] = () => resposta(200, { faltaAdministrador: true });
  simulador.rotas['POST /arranque/administrador'] = () =>
    resposta(201, { codigoRecuperacao: 'AAAA-BBBB-CCCC-DDDD-EEEE-FFFF' });
  return simulador;
}

it('cria o primeiro administrador e mostra o Código de recuperação uma só vez', async () => {
  const simulador = porArrancar();
  const utilizador = abrir(simulador);
  await preencher(utilizador, primeiroAdministrador);
  await utilizador.click(screen.getByRole('button', { name: 'Criar administrador' }));

  expect(await screen.findByText('AAAA-BBBB-CCCC-DDDD-EEEE-FFFF')).toBeVisible();
  expect(simulador.pedidos.at(-1)?.corpo).toEqual({
    codigoArranque: 'ABCD-EFGH-JKLM-NPQR',
    nomeUtilizador: 'ana',
    nome: 'Ana Admin',
    palavraPasse: 'palavra-secreta-1',
  });
  // Só se avança depois de confirmar que se guardou.
  const continuar = screen.getByRole('button', { name: 'Continuar' });
  expect(continuar).toBeDisabled();
  await utilizador.click(screen.getByRole('checkbox', { name: 'Já guardei o Código de recuperação' }));
  await utilizador.click(continuar);
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
  expect(screen.queryByText(/AAAA-BBBB/)).not.toBeInTheDocument();
});

it('não envia nada se as palavras-passe forem diferentes', async () => {
  const simulador = porArrancar();
  const utilizador = abrir(simulador);
  await preencher(utilizador, { ...primeiroAdministrador, 'Repetir a palavra-passe': 'outra-diferente-2' });
  await utilizador.click(screen.getByRole('button', { name: 'Criar administrador' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('As palavras-passe não são iguais.');
  expect(simulador.pedidos.map((p) => p.metodo)).not.toContain('POST');
});

it('se o administrador já existir, leva à entrada com a mensagem', async () => {
  const simulador = porArrancar();
  simulador.rotas['POST /arranque/administrador'] = () => recusa('ARRANQUE_JA_FEITO', 409);
  const utilizador = abrir(simulador);
  await preencher(utilizador, primeiroAdministrador);
  await utilizador.click(screen.getByRole('button', { name: 'Criar administrador' }));
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
  expect(screen.getByRole('status')).toHaveTextContent(MENSAGENS_ERRO.ARRANQUE_JA_FEITO);
});

it('mostra os campos inválidos que o servidor indica', async () => {
  const simulador = porArrancar();
  simulador.rotas['POST /arranque/administrador'] = () =>
    recusa('PEDIDO_INVALIDO', 400, { palavraPasse: 'mínimo de 10 caracteres' });
  const utilizador = abrir(simulador);
  await preencher(utilizador, primeiroAdministrador);
  await utilizador.click(screen.getByRole('button', { name: 'Criar administrador' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Palavra-passe: mínimo de 10 caracteres');
});

it.each(['CREDENCIAIS_INVALIDAS', 'CONTA_BLOQUEADA'] satisfies CodigoErro[])('entrada recusada: %s', async (codigo) => {
  const simulador = new Simulador();
  simulador.rotas['POST /sessao'] = () => recusa(codigo, codigo === 'CONTA_BLOQUEADA' ? 423 : 401);
  const utilizador = abrir(simulador);
  await preencher(utilizador, { 'Nome de utilizador': 'ana', 'Palavra-passe': 'errada-errada' });
  await utilizador.click(screen.getByRole('button', { name: 'Entrar' }));
  const alerta = await screen.findByRole('alert');
  expect(alerta).toHaveTextContent(MENSAGENS_ERRO[codigo]);
  expect(alerta).toHaveFocus();
});

it('repõe o acesso do administrador com o Código de recuperação e mostra o novo', async () => {
  const simulador = new Simulador();
  simulador.rotas['POST /recuperacao'] = () => resposta(200, { codigoRecuperacao: 'GGGG-HHHH-JJJJ-KKKK-LLLL-MMMM' });
  const utilizador = abrir(simulador);
  await utilizador.click(await screen.findByRole('button', { name: 'Repor o acesso do administrador' }));
  await preencher(utilizador, {
    'Código de recuperação': 'AAAA-BBBB-CCCC-DDDD-EEEE-FFFF',
    'Nome de utilizador': 'ana',
    'Nova palavra-passe': 'palavra-secreta-2',
    'Repetir a palavra-passe': 'palavra-secreta-2',
  });
  await utilizador.click(screen.getByRole('button', { name: 'Repor o acesso' }));
  expect(await screen.findByText('GGGG-HHHH-JJJJ-KKKK-LLLL-MMMM')).toBeVisible();
  expect(screen.getByText(/O código anterior deixou de valer/)).toBeVisible();
});

it('entra, usa o testemunho só em memória e sai', async () => {
  const simulador = new Simulador();
  comSessao(simulador);
  const guardar = vi.spyOn(Storage.prototype, 'setItem');
  const registar = [vi.spyOn(console, 'log'), vi.spyOn(console, 'error'), vi.spyOn(console, 'warn')];
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  expect(screen.getByText('Ana Admin')).toBeVisible();

  await utilizador.click(screen.getByRole('button', { name: 'Sair' }));
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
  expect(simulador.pedidos.find((p) => p.metodo === 'DELETE')).toMatchObject({ testemunho: 'testemunho-1' });
  expect(guardar).not.toHaveBeenCalled();
  expect(window.location.href).not.toContain('testemunho');
  for (const espia of registar) expect(JSON.stringify(espia.mock.calls)).not.toContain('testemunho-1');
});

it('sai mesmo que o servidor recuse o pedido de saída', async () => {
  const simulador = new Simulador();
  comSessao(simulador);
  simulador.rotas['DELETE /sessao'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(screen.getByRole('button', { name: 'Sair' }));
  expect(await screen.findByRole('heading', { name: 'Entrar' })).toBeVisible();
});
