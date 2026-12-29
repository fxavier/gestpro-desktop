import { screen, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { ADMIN, recusa, resposta, Simulador } from './testes/simulador';

const rui: Esquemas['Utilizador'] = {
  id: '22222222-2222-2222-2222-222222222222',
  nomeUtilizador: 'rui',
  nome: 'Rui Caixa',
  papeis: ['OPERADOR'],
  activo: true,
  bloqueado: true,
};

function comUtilizadores(quem = ADMIN) {
  const simulador = new Simulador();
  let lista = [rui];
  simulador.rotas['GET /utilizadores'] = () => resposta(200, lista);
  simulador.rotas['POST /utilizadores'] = (pedido) => {
    const { nomeUtilizador, nome, papeis } = pedido.corpo as Esquemas['Utilizador'];
    const novo = { id: '33333333-3333-3333-3333-333333333333', nomeUtilizador, nome, papeis, activo: true, bloqueado: false };
    lista = [...lista, novo];
    return resposta(201, novo);
  };
  simulador.rotas['DELETE /utilizadores/{id}/activacao'] = () => {
    lista = [{ ...rui, activo: false }];
    return resposta(204);
  };
  simulador.rotas['PUT /utilizadores/{id}/activacao'] = () => recusa('LIMITE_DE_UTILIZADORES', 409);
  comSessao(simulador, quem);
  return simulador;
}

async function abrirUtilizadores(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Utilizadores' }));
  await screen.findByRole('rowheader', { name: 'rui' });
  return utilizador;
}

const novo = {
  'Nome de utilizador': 'eva',
  Nome: 'Eva Gestora',
  'Palavra-passe': 'palavra-secreta-3',
  'Repetir a palavra-passe': 'palavra-secreta-3',
};

it('lista, cria e desactiva utilizadores', async () => {
  const simulador = comUtilizadores();
  const utilizador = await abrirUtilizadores(simulador);
  expect(screen.getByRole('rowheader', { name: 'rui' }).parentElement).toHaveTextContent('Operador');
  expect(screen.getByRole('rowheader', { name: 'rui' }).parentElement).toHaveTextContent('Bloqueado');

  await preencher(utilizador, novo);
  await utilizador.click(screen.getByRole('checkbox', { name: 'Gestor' }));
  await utilizador.click(screen.getByRole('button', { name: 'Criar utilizador' }));
  expect(await screen.findByRole('rowheader', { name: 'eva' })).toBeVisible();
  expect(simulador.pedidos.find((p) => p.metodo === 'POST' && p.caminho === '/utilizadores')?.corpo).toEqual({
    nomeUtilizador: 'eva',
    nome: 'Eva Gestora',
    palavraPasse: 'palavra-secreta-3',
    papeis: ['GESTOR'],
  });
  // O formulário fica limpo, sem a palavra-passe.
  expect(screen.getByLabelText('Palavra-passe')).toHaveValue('');

  await utilizador.click(screen.getByRole('button', { name: 'Desactivar rui' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Activar rui' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.LIMITE_DE_UTILIZADORES);
});

it.each(['NOME_UTILIZADOR_EM_USO', 'SEM_PERMISSAO', 'INSTALACAO_EM_LEITURA'] satisfies CodigoErro[])(
  'criação recusada: %s',
  async (codigo) => {
    const simulador = comUtilizadores();
    simulador.rotas['POST /utilizadores'] = () => recusa(codigo, 409);
    const utilizador = await abrirUtilizadores(simulador);
    await preencher(utilizador, novo);
    await utilizador.click(screen.getByRole('button', { name: 'Criar utilizador' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO[codigo]);
  },
);

it('não deixa a Instalação sem administrador', async () => {
  const simulador = comUtilizadores();
  simulador.rotas['DELETE /utilizadores/{id}/activacao'] = () => recusa('ULTIMO_ADMINISTRADOR', 409);
  const utilizador = await abrirUtilizadores(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Desactivar rui' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ULTIMO_ADMINISTRADOR);
});

it('só com ver_utilizadores não oferece alterar nada', async () => {
  await abrirUtilizadores(comUtilizadores({ ...ADMIN, permissoes: ['admin:ver_utilizadores'] }));
  expect(screen.queryByRole('button', { name: /Desactivar|Activar|Criar/ })).not.toBeInTheDocument();
});

it('muda a própria palavra-passe', async () => {
  const simulador = comUtilizadores();
  let vezes = 0;
  simulador.rotas['PUT /sessao/palavra-passe'] = () =>
    ++vezes === 1 ? recusa('CREDENCIAIS_INVALIDAS', 401) : resposta(204);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'A minha palavra-passe' }));
  const campos = {
    'Palavra-passe actual': 'palavra-secreta-1',
    'Nova palavra-passe': 'palavra-secreta-9',
    'Repetir a palavra-passe': 'palavra-secreta-9',
  };
  await preencher(utilizador, campos);
  await utilizador.click(screen.getByRole('button', { name: 'Mudar a palavra-passe' }));
  // Errar a palavra-passe actual não termina a sessão.
  const conteudo = screen.getByRole('main');
  expect(await within(conteudo).findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.CREDENCIAIS_INVALIDAS);
  await preencher(utilizador, campos);
  await utilizador.click(screen.getByRole('button', { name: 'Mudar a palavra-passe' }));
  expect(await screen.findByText(/Palavra-passe mudada/)).toBeVisible();
  expect(simulador.pedidos.at(-1)?.corpo).toEqual({ actual: 'palavra-secreta-1', nova: 'palavra-secreta-9' });
});
