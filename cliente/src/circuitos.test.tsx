import { screen, waitFor, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, abrirArea, clicar, comSessao, corpos, entrar, escolher, perdida, preencher } from './testes/apoio';
import { comPermissoes } from './testes/dados';
import { modulos, recusa, resposta, Simulador } from './testes/simulador';

const CIRCUITO: Esquemas['Circuito'] = {
  id: 'w1',
  tipo: 'REQUISICAO_COMPRA',
  nome: 'Requisições da sede',
  activo: true,
  niveis: [
    {
      nivel: 1,
      nome: 'Chefia',
      minimo: '0.00',
      maximo: '50000.00',
      quorum: 'QUALQUER_UM',
      aprovadores: [
        { id: 'u1', nome: 'Ana', podeAprovar: true },
        { id: 'u9', nome: 'Zeca', podeAprovar: false },
      ],
    },
  ],
};

function servidor(permissoes = ['compras:configurar', 'compras:ver'], compras: 'ACTIVO' | 'LEITURA' = 'ACTIVO') {
  const s = new Simulador();
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ COMPRAS: compras, INVENTARIO: 'ACTIVO' }));
  s.rotas['GET /compras/circuitos'] = () => resposta(200, [CIRCUITO]);
  s.rotas['GET /compras/aprovadores'] = () => resposta(200, [{ id: 'u1', nome: 'Ana' }, { id: 'u2', nome: 'Rui' }]);
  s.rotas['POST /compras/circuitos'] = () => resposta(201, CIRCUITO);
  s.rotas['PUT /compras/circuitos/{id}'] = () => resposta(200, CIRCUITO);
  s.rotas['POST /compras/circuitos/{id}/activacao'] = () => resposta(200, { ...CIRCUITO, activo: false });
  comSessao(s, comPermissoes(permissoes));
  return s;
}

it('lista os circuitos e avisa de quem já não pode aprovar', async () => {
  await abrirArea(servidor(), 'Circuitos de aprovação');
  const linha = (await screen.findByRole('rowheader', { name: CIRCUITO.nome })).closest('tr') as HTMLElement;
  expect(linha).toHaveTextContent(/Requisições de compra.*1\. Chefia, de 0,00 a 50\s?000,00 MT.*basta um: Ana, Zeca \(já não pode aprovar\).*Activo/);
});

const CONFIGURA = ['clientes:ver', 'compras:configurar', 'compras:ver'];
const NAO_CONFIGURA = ['clientes:ver', 'compras:criar', 'compras:ver'];
/** O que o servidor deixa de um módulo em Leitura: só o que termina em consulta. */
const emLeitura = (permissoes: string[]) => permissoes.filter((p) => !p.startsWith('compras:') || p.endsWith(':ver'));

it.each([
  ['activo, a quem configura', CONFIGURA, 'ACTIVO', true],
  ['activo, a quem não configura', NAO_CONFIGURA, 'ACTIVO', false],
  ['em Leitura, a quem configurava', emLeitura(CONFIGURA), 'LEITURA', false],
  ['em Leitura, a quem não configurava', emLeitura(NAO_CONFIGURA), 'LEITURA', false],
] as const)('o menu dos circuitos com o módulo %s', async (_, permissoes, estado, aparece) => {
  const u = abrir(servidor([...permissoes], estado));
  await entrar(u);
  // As outras áreas de Compras já lá estão: o que falta não está por carregar.
  await screen.findByRole('link', { name: 'Requisições de compra' });
  expect(screen.queryAllByRole('link', { name: 'Circuitos de aprovação' })).toHaveLength(aparece ? 1 : 0);
});

// A sessão ainda traz a permissão de antes de o módulo passar a Leitura: o menu mostra-se e o ecrã não deixa mudar.
it('em Leitura, o ecrã dos circuitos não tem nenhum botão para os mudar', async () => {
  await abrirArea(servidor(CONFIGURA, 'LEITURA'), 'Circuitos de aprovação');
  const linha = (await screen.findByRole('rowheader', { name: CIRCUITO.nome })).closest('tr') as HTMLElement;
  expect(linha).toHaveTextContent(/1\. Chefia, de 0,00 a 50\s?000,00 MT.*Ana/);
  expect(screen.getByText(MENSAGENS_ERRO.MODULO_EM_LEITURA)).toBeVisible();
  expect(screen.queryByRole('button', { name: /Novo circuito|Alterar|Activar|Desactivar/ })).not.toBeInTheDocument();
});

it('em Leitura, se o servidor não deixa ler os circuitos, diz que falta a permissão', async () => {
  const s = servidor(CONFIGURA, 'LEITURA');
  s.rotas['GET /compras/circuitos'] = () => recusa('SEM_PERMISSAO', 403);
  const u = abrir(s);
  await entrar(u);
  await u.click(await screen.findByRole('link', { name: 'Circuitos de aprovação' }));
  const recusado = await screen.findByRole('alert');
  expect(recusado).toHaveTextContent(MENSAGENS_ERRO.SEM_PERMISSAO);
  // A recusa fica com o foco, e não o título.
  await waitFor(() => expect(recusado).toHaveFocus());
});

it('cria um circuito com dois níveis; repetir manda o mesmo pedido', async () => {
  const s = servidor();
  s.rotas['POST /compras/circuitos'] = perdida;
  const u = await abrirArea(s, 'Circuitos de aprovação');
  await clicar(u, 'Novo circuito');
  await escolher(u, 'Para aprovar', 'Pedidos de compra');
  await preencher(u, { 'Nome do circuito': 'Pedidos grandes' });
  await clicar(u, 'Juntar nível');
  const [um, dois] = screen.getAllByRole('group', { name: /^Nível/ }) as [HTMLElement, HTMLElement];
  await screen.findAllByLabelText('Rui');
  for (const [grupo, nome, de, ate, quem] of [[um, 'Chefia', '0', '50 000', ['Ana']], [dois, 'Direcção', '50000,01', '900000', ['Ana', 'Rui']]] as const) {
    await u.type(within(grupo).getByLabelText('Nome do nível'), nome);
    await u.type(within(grupo).getByLabelText('De (MT)'), de);
    await u.type(within(grupo).getByLabelText('Até (MT)'), ate);
    for (const pessoa of quem) await u.click(within(grupo).getByLabelText(pessoa));
  }
  await u.selectOptions(within(dois).getByLabelText('Quem tem de aprovar'), 'Todos');
  await clicar(u, 'Criar circuito');
  await screen.findByText(/Não se sabe se/);
  s.rotas['POST /compras/circuitos'] = () => resposta(201, CIRCUITO);
  await clicar(u, 'Criar circuito');
  expect(await screen.findByText('Circuito criado.')).toBeVisible();
  const [primeiro, repetido] = corpos(s, '/compras/circuitos');
  expect(repetido).toEqual(primeiro);
  expect(primeiro).toEqual({
    id: expect.any(String),
    tipo: 'PEDIDO_COMPRA',
    nome: 'Pedidos grandes',
    activo: true,
    niveis: [
      { nivel: 1, nome: 'Chefia', minimo: '0', maximo: '50000', quorum: 'QUALQUER_UM', aprovadores: ['u1'] },
      { nivel: 2, nome: 'Direcção', minimo: '50000.01', maximo: '900000', quorum: 'TODOS', aprovadores: ['u1', 'u2'] },
    ],
  });
});

it('um nível sem ninguém, ou com os limites trocados, não chega a seguir', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Circuitos de aprovação');
  await clicar(u, 'Novo circuito');
  await preencher(u, { 'Nome do circuito': 'X', 'Nome do nível': 'Chefia', 'De (MT)': '10', 'Até (MT)': '10' });
  await clicar(u, 'Criar circuito');
  expect(await screen.findByRole('alert')).toHaveTextContent('Nível 1, Até: Tem de ser maior do que o mínimo.');
  await preencher(u, { 'Até (MT)': '11' });
  await clicar(u, 'Criar circuito');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Nível 1, Aprovadores: Escolha pelo menos uma pessoa.'));
  expect(corpos(s, '/compras/circuitos')).toEqual([]);
});

it('altera um circuito: quem já não pode aprovar sai, e o ecrã di-lo', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Circuitos de aprovação');
  await clicar(u, `Alterar ${CIRCUITO.nome}`);
  expect(await screen.findByText(/Zeca já não pode aprovar.*sai ao gravar/)).toBeVisible();
  expect(screen.queryByLabelText('Para aprovar')).not.toBeInTheDocument();
  expect(await screen.findByLabelText('Ana')).toBeChecked();
  await preencher(u, { 'Até (MT)': '60000' });
  await clicar(u, 'Gravar alterações');
  expect(await screen.findByText('Circuito alterado.')).toBeVisible();
  expect(corpos(s, '/compras/circuitos/w1')).toEqual([
    {
      nome: CIRCUITO.nome,
      activo: true,
      niveis: [{ nivel: 1, nome: 'Chefia', minimo: '0.00', maximo: '60000', quorum: 'QUALQUER_UM', aprovadores: ['u1'] }],
    },
  ]);
});

it('desactiva, e ao activar mostra porque o servidor recusa, com os nomes', async () => {
  const s = servidor();
  const u = await abrirArea(s, 'Circuitos de aprovação');
  s.rotas['GET /compras/circuitos'] = () => resposta(200, [{ ...CIRCUITO, activo: false }]);
  await clicar(u, `Desactivar ${CIRCUITO.nome}`);
  s.rotas['POST /compras/circuitos/{id}/activacao'] = () => {
    const r = recusa('APROVADOR_SEM_PERMISSAO', 422);
    return { ...r, corpo: { ...(r.corpo as Esquemas['Erro']), detalhes: { nomes: 'Zeca' } } };
  };
  await clicar(u, `Activar ${CIRCUITO.nome}`);
  const erro = await screen.findByRole('alert');
  expect(erro).toHaveTextContent(MENSAGENS_ERRO.APROVADOR_SEM_PERMISSAO);
  expect(erro).toHaveTextContent('Zeca');
  expect(corpos(s, '/compras/circuitos/w1/activacao')).toEqual([{ activo: false }, { activo: true }]);
});
