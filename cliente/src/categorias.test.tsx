import { screen, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, abrirArea, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA, TAXAS } from './testes/dados';
import { OPERADOR, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = ['produtos:ver', 'produtos:criar', 'produtos:editar', 'financas:configurar'];

function servidor(quem = comPermissoes(TUDO)) {
  const simulador = new Simulador();
  let categorias: Esquemas['Categoria'][] = [
    { id: 'k1', nome: 'Construção', descricao: 'Cimento e ferro', activa: true },
    { id: 'k2', nome: 'Serviços', activa: true, contaVendas: '712' },
  ];
  const mudar = (id: string, mudanca: Partial<Esquemas['Categoria']>) => {
    categorias = categorias.map((c) => (c.id === id ? { ...c, ...mudanca } : c));
    return categorias.find((c) => c.id === id);
  };
  simulador.rotas['GET /categorias'] = () => resposta(200, { itens: categorias });
  simulador.rotas['POST /categorias'] = (pedido) => {
    const nova = { ...(pedido.corpo as Esquemas['DadosDaCategoria']), id: 'k3', activa: true };
    categorias = [...categorias, nova];
    return resposta(201, nova);
  };
  simulador.rotas['PUT /categorias/{id}'] = (pedido, id) => resposta(200, mudar(id, pedido.corpo as Esquemas['DadosDaCategoria']));
  simulador.rotas['PUT /categorias/{id}/conta-vendas'] = (pedido, id) =>
    resposta(200, mudar(id, { contaVendas: (pedido.corpo as Esquemas['ContaDeVendas']).conta }));
  simulador.rotas['DELETE /categorias/{id}/activacao'] = (_, id) => {
    mudar(id, { activa: false });
    return resposta(204);
  };
  simulador.rotas['GET /produtos'] = () => resposta(200, { itens: [], total: 0 });
  simulador.rotas['GET /taxas'] = () => resposta(200, TAXAS);
  comSessao(simulador, quem);
  return simulador;
}

const enviado = (simulador: Simulador, metodo: string) =>
  simulador.pedidos.filter((p) => p.metodo === metodo && p.caminho.startsWith('/categorias')).map(({ caminho, corpo }) => ({ caminho, corpo }));

it('mostra a conta de vendas de cada uma, e a 711 quando não tem outra', async () => {
  await abrirArea(servidor(), 'Categorias');
  expect(await screen.findByRole('row', { name: /Construção/ })).toHaveTextContent('711');
  expect(screen.getByRole('row', { name: /Serviços/ })).toHaveTextContent('712');
});

it('cria-se uma categoria, e usa-se logo num produto', async () => {
  const simulador = servidor();
  const utilizador = await abrirArea(simulador, 'Categorias');
  await preencher(utilizador, { Nome: ' Ferragens ' });
  await utilizador.click(screen.getByRole('button', { name: 'Criar categoria' }));
  expect(await screen.findByRole('row', { name: /Ferragens/ })).toBeVisible();
  expect(enviado(simulador, 'POST')).toEqual([{ caminho: '/categorias', corpo: { nome: 'Ferragens' } }]);
  await utilizador.click(screen.getByRole('link', { name: 'Produtos' }));
  expect(await screen.findByRole('option', { name: 'Ferragens' })).toBeInTheDocument();
});

it('altera-se o nome e desactiva-se', async () => {
  const simulador = servidor();
  const utilizador = await abrirArea(simulador, 'Categorias');
  await utilizador.click(await screen.findByRole('button', { name: 'Alterar Construção' }));
  const formulario = within(screen.getByRole('region', { name: 'Alterar Construção' }));
  expect(formulario.getByLabelText('Descrição')).toHaveValue('Cimento e ferro');
  await preencher(utilizador, { Nome: 'Obras' });
  await utilizador.click(formulario.getByRole('button', { name: 'Gravar alterações' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Desactivar Obras' }));
  expect(await screen.findByRole('button', { name: 'Activar Obras' })).toBeVisible();
  expect(enviado(simulador, 'PUT')).toEqual([{ caminho: '/categorias/k1', corpo: { nome: 'Obras', descricao: 'Cimento e ferro' } }]);
});

it('a conta de vendas muda-se à parte, e vazia volta à 711', async () => {
  const simulador = servidor();
  const utilizador = await abrirArea(simulador, 'Categorias');
  await utilizador.click(await screen.findByRole('button', { name: 'Conta de vendas de Serviços' }));
  expect(screen.getByRole('heading', { name: 'Conta de vendas de Serviços' })).toHaveFocus();
  expect(screen.getByLabelText('Conta de vendas')).toHaveValue('712');
  await utilizador.clear(screen.getByLabelText('Conta de vendas'));
  await utilizador.click(screen.getByRole('button', { name: 'Gravar a conta' }));
  expect(await screen.findByText('Conta de vendas gravada.')).toBeVisible();
  expect(screen.getByRole('row', { name: /Serviços/ })).toHaveTextContent('711');
  expect(enviado(simulador, 'PUT')).toEqual([{ caminho: '/categorias/k2/conta-vendas', corpo: {} }]);
});

it('uma conta que não serve diz-se ao pé do campo', async () => {
  const simulador = servidor();
  simulador.rotas['PUT /categorias/{id}/conta-vendas'] = () => recusa('CONTA_VENDAS_INVALIDA', 409);
  const utilizador = await abrirArea(simulador, 'Categorias');
  await utilizador.click(await screen.findByRole('button', { name: 'Conta de vendas de Construção' }));
  await preencher(utilizador, { 'Conta de vendas': '719' });
  await utilizador.click(screen.getByRole('button', { name: 'Gravar a conta' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.CONTA_VENDAS_INVALIDA);
  expect(screen.getByLabelText('Conta de vendas')).toBeInvalid();
});

it('sem permissão de configurar a contabilidade, a conta só se vê', async () => {
  await abrirArea(servidor(comPermissoes(['produtos:ver', 'produtos:editar'])), 'Categorias');
  expect(await screen.findByRole('button', { name: 'Alterar Serviços' })).toBeVisible();
  expect(screen.queryByRole('button', { name: /Conta de vendas de/ })).not.toBeInTheDocument();
});

it('em Leitura só se consulta', async () => {
  const simulador = servidor();
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await abrirArea(simulador, 'Categorias');
  for (const nome of ['Alterar Serviços', 'Conta de vendas de Serviços', 'Desactivar Serviços', 'Criar categoria'])
    expect(await screen.findByRole('button', { name: nome })).toBeDisabled();
});

it('quem só vende chega lá pelos Produtos, e não pelo menu', async () => {
  const utilizador = abrir(servidor({ ...OPERADOR, permissoes: ['produtos:ver', 'produtos:criar', 'produtos:editar'] }));
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Produtos' }));
  expect(within(screen.getByRole('navigation', { name: 'Áreas' })).queryByRole('link', { name: 'Categorias' })).not.toBeInTheDocument();
  await utilizador.click(await screen.findByRole('link', { name: 'Ver as categorias' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Categorias' })).toHaveFocus();
});
