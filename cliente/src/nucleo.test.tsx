import { act, screen, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { CIMENTO, comPermissoes, JOSE, LICENCA_EM_LEITURA, TAXAS } from './testes/dados';
import { adiada, modulos, recusa, resposta, Simulador } from './testes/simulador';

const EMPRESA: Esquemas['Empresa'] = { nome: 'Construções Índico, Lda', nuit: '400123456' };

const CATEGORIAS: Esquemas['Categoria'][] = [
  { id: 'k1', nome: 'Construção', activa: true },
  { id: 'k2', nome: 'Antiga', activa: false },
  { id: 'k3', nome: 'Geral', activa: true },
];

const VER = ['core_tenancy:ver', 'clientes:ver', 'produtos:ver'];
const TUDO = [
  ...VER,
  'core_tenancy:configurar',
  'clientes:criar',
  'clientes:editar',
  'clientes:desativar',
  'produtos:criar',
  'produtos:editar',
];

function servidor(permissoes = TUDO) {
  const simulador = new Simulador();
  let empresa = EMPRESA;
  let clientes = [JOSE];
  let produtos = [CIMENTO];
  simulador.rotas['GET /empresa'] = () => resposta(200, empresa);
  simulador.rotas['PUT /empresa'] = (pedido) => {
    empresa = { ...EMPRESA, ...(pedido.corpo as Esquemas['DadosDaEmpresa']) };
    return resposta(200, empresa);
  };
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: clientes, total: clientes.length });
  simulador.rotas['POST /clientes'] = (pedido) => {
    const novo = { ...(pedido.corpo as Esquemas['DadosDoCliente']), id: 'c2', codigo: 'CLI-2', activo: true };
    clientes = [...clientes, novo];
    return resposta(201, novo);
  };
  simulador.rotas['PUT /clientes/{id}'] = (pedido) => {
    clientes = [{ ...JOSE, ...(pedido.corpo as Esquemas['DadosDoCliente']) }];
    return resposta(200, clientes[0]);
  };
  simulador.rotas['DELETE /clientes/{id}/activacao'] = () => {
    clientes = [{ ...JOSE, activo: false }];
    return resposta(204);
  };
  simulador.rotas['PUT /clientes/{id}/activacao'] = () => {
    clientes = [JOSE];
    return resposta(204);
  };
  simulador.rotas['GET /produtos'] = () => resposta(200, { itens: produtos, total: 120 });
  simulador.rotas['GET /categorias'] = () => resposta(200, { itens: CATEGORIAS });
  simulador.rotas['GET /taxas'] = () => resposta(200, TAXAS);
  simulador.rotas['POST /produtos'] = (pedido) => {
    const novo = { stockMinimo: '0.0000', controlaStock: true, ...(pedido.corpo as Esquemas['DadosDoProduto']), id: 'p2', activo: true };
    produtos = [...produtos, novo];
    return resposta(201, novo);
  };
  simulador.rotas['PUT /produtos/{id}'] = () => recusa('SKU_EM_USO', 409);
  simulador.rotas['DELETE /produtos/{id}/activacao'] = () => resposta(204);
  comSessao(simulador, comPermissoes(permissoes));
  return simulador;
}

async function abrirEm(simulador: Simulador, area: string) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: area }));
  expect(await screen.findByRole('heading', { level: 1, name: area })).toHaveFocus();
  return utilizador;
}

const enviados = (simulador: Simulador, metodo: string) =>
  simulador.pedidos.filter((p) => p.metodo === metodo && p.caminho !== '/sessao');

const escolher = (utilizador: UserEvent, rotulo: string, valor: string) =>
  utilizador.selectOptions(screen.getByLabelText(rotulo), valor);

it('o menu só mostra as áreas que as permissões e os módulos deixam', async () => {
  const simulador = servidor(['clientes:ver', 'faturacao:ver']);
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos());
  await entrar(abrir(simulador));
  const areas = await screen.findByRole('navigation', { name: 'Áreas' });
  expect(within(areas).getAllByRole('link').map((a) => a.textContent)).toEqual(['Clientes']);
});

it.each(['ACTIVO', 'LEITURA'] as const)('Facturas aparece com o módulo em %s', async (estado) => {
  const simulador = servidor(['faturacao:ver']);
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: estado }));
  await entrar(abrir(simulador));
  expect(await screen.findByRole('link', { name: 'Facturas' })).toBeVisible();
});

it('a empresa preenche-se; o nome e o NUIT são só da Licença', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Empresa');
  expect(await screen.findByText(EMPRESA.nuit ?? '')).toBeVisible();
  expect(screen.getByText(/vêm da Licença/)).toBeVisible();
  expect(screen.queryByLabelText('NUIT')).not.toBeInTheDocument();

  await preencher(utilizador, { Endereço: 'Av. 24 de Julho', Cidade: 'Maputo', Província: 'Maputo' });
  await escolher(utilizador, 'Regime de IVA', 'SIMPLIFICADO');
  await utilizador.click(screen.getByRole('button', { name: 'Gravar' }));
  expect(await screen.findByRole('status')).toHaveTextContent('Dados da empresa gravados.');
  // Os opcionais por preencher não seguem.
  expect(enviados(simulador, 'PUT')[0]?.corpo).toEqual({
    endereco: 'Av. 24 de Julho',
    cidade: 'Maputo',
    provincia: 'Maputo',
    regimeIva: 'SIMPLIFICADO',
  });
});

it('os erros por campo ficam ligados aos campos', async () => {
  const simulador = servidor();
  simulador.rotas['PUT /empresa'] = () => recusa('PEDIDO_INVALIDO', 400, { email: 'Não é um endereço de e-mail.' });
  const utilizador = await abrirEm(simulador, 'Empresa');
  await utilizador.click(await screen.findByRole('button', { name: 'Gravar' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('E-mail: Não é um endereço de e-mail.');
  const campo = screen.getByLabelText('E-mail');
  expect(campo).toHaveAttribute('aria-invalid', 'true');
  expect(campo).toHaveAccessibleDescription('Não é um endereço de e-mail.');
  expect(screen.getByLabelText('Cidade')).not.toHaveAttribute('aria-invalid');
});

it('sem core_tenancy:configurar a empresa só se consulta', async () => {
  await abrirEm(servidor(VER), 'Empresa');
  expect(await screen.findByText('400123456')).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Gravar' })).not.toBeInTheDocument();
});

it('cria, altera, desactiva e activa clientes', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Clientes');
  await screen.findByRole('rowheader', { name: JOSE.nome });

  await preencher(utilizador, { Nome: 'Eva, Lda', NUIT: '100000022', 'Dias para pagamento': '15' });
  await escolher(utilizador, 'Tipo', 'JURIDICA');
  await utilizador.click(screen.getByRole('button', { name: 'Criar cliente' }));
  expect(await screen.findByRole('rowheader', { name: 'Eva, Lda' })).toBeVisible();
  expect(enviados(simulador, 'POST')[0]?.corpo).toEqual({ nome: 'Eva, Lda', tipo: 'JURIDICA', nuit: '100000022', diasPagamento: 15 });
  expect(screen.getByLabelText('Nome')).toHaveValue('');

  await utilizador.click(screen.getByRole('button', { name: `Alterar ${JOSE.nome}` }));
  expect(screen.getByLabelText('Nome')).toHaveValue(JOSE.nome);
  expect(screen.getByRole('heading', { name: `Alterar ${JOSE.nome}` })).toHaveFocus();
  await preencher(utilizador, { Cidade: 'Nampula' });
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  expect(await screen.findByRole('heading', { name: 'Novo cliente' })).toBeVisible();
  expect(enviados(simulador, 'PUT')[0]).toMatchObject({ caminho: `/clientes/${JOSE.id}`, corpo: { cidade: 'Nampula', nuit: JOSE.nuit } });

  await utilizador.click(screen.getByRole('button', { name: `Desactivar ${JOSE.nome}` }));
  await utilizador.click(screen.getByRole('button', { name: 'Desactivar' }));
  await utilizador.click(await screen.findByRole('button', { name: `Activar ${JOSE.nome}` }));
  expect(await screen.findByRole('button', { name: `Desactivar ${JOSE.nome}` })).toBeVisible();
});

it('dias para pagamento que não são um número inteiro não chegam a seguir', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Clientes');
  await preencher(utilizador, { Nome: 'Eva', NUIT: '100000022', 'Dias para pagamento': '1,5' });
  await utilizador.click(screen.getByRole('button', { name: 'Criar cliente' }));
  expect(await screen.findByLabelText('Dias para pagamento')).toHaveAttribute('aria-invalid', 'true');
  expect(enviados(simulador, 'POST')).toHaveLength(0);
});

it('a pesquisa e as páginas vão no pedido', async () => {
  const simulador = servidor();
  // O pedido periódico de /saude pode meter-se no meio.
  const ultimo = () => simulador.pedidos.filter((p) => p.caminho.startsWith('/produtos')).at(-1)?.caminho;
  const utilizador = await abrirEm(simulador, 'Produtos');
  expect(await screen.findByText('Página 1 de 3 (120 no total)')).toBeVisible();
  await utilizador.click(screen.getByRole('button', { name: 'Página seguinte' }));
  expect(await screen.findByText('Página 2 de 3 (120 no total)')).toBeVisible();
  expect(ultimo()).toBe('/produtos?pagina=1');
  await preencher(utilizador, { Pesquisar: 'cim & cal' });
  expect(await screen.findByText('Página 1 de 3 (120 no total)')).toBeVisible();
  expect(ultimo()).toBe('/produtos?pesquisa=cim+%26+cal');
});

it('cria produtos com vírgula decimal e mostra a recusa', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Produtos');
  expect((await screen.findByRole('rowheader', { name: CIMENTO.sku })).parentElement).toHaveTextContent('485,50');
  await preencher(utilizador, { 'Código (SKU)': 'AREIA', Nome: 'Areia', Unidade: 'm3', 'Preço de venda (MT)': '1 200,5' });
  expect(screen.getByLabelText('Categoria de IVA')).toHaveDisplayValue('Normal (16%)');
  await escolher(utilizador, 'Categoria de IVA', 'REDUZIDA');
  expect(screen.getByLabelText('Categoria de IVA')).toHaveDisplayValue('Reduzida (5%)');
  await utilizador.click(screen.getByRole('button', { name: 'Criar produto' }));
  expect(await screen.findByRole('rowheader', { name: 'AREIA' })).toBeVisible();
  expect(enviados(simulador, 'POST')[0]?.corpo).toEqual({ sku: 'AREIA', nome: 'Areia', unidadeMedida: 'm3', precoVenda: '1200.5', categoriaIva: 'REDUZIDA', controlaStock: true });

  await utilizador.click(screen.getByRole('button', { name: `Alterar ${CIMENTO.nome}` }));
  expect(screen.getByLabelText('Preço de venda (MT)')).toHaveValue('485,50');
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SKU_EM_USO);
  expect(screen.getByLabelText('Código (SKU)')).toHaveAccessibleDescription(MENSAGENS_ERRO.SKU_EM_USO);
});

const COMPLETO: Esquemas['Produto'] = { ...CIMENTO, categoria: 'k2', codigoBarras: '5601234567890', stockMinimo: '12500.5000', controlaStock: false };

/** O PUT substitui tudo: o que não seguir, apaga-se. */
it('alterar um produto devolve ao servidor a categoria, o código de barras e o stock que já tinha', async () => {
  const simulador = servidor();
  simulador.rotas['GET /produtos'] = () => resposta(200, { itens: [COMPLETO], total: 1 });
  simulador.rotas['PUT /produtos/{id}'] = () => resposta(200, COMPLETO);
  const utilizador = await abrirEm(simulador, 'Produtos');
  await utilizador.click(await screen.findByRole('button', { name: `Alterar ${CIMENTO.nome}` }));
  expect(screen.getByLabelText('Código de barras')).toHaveValue('5601234567890');
  expect(screen.getByLabelText('Controla stock')).toHaveDisplayValue('Não, é um serviço');
  expect(await screen.findByRole('option', { name: 'Antiga (desactivada)' })).toBeInTheDocument();
  expect(screen.getByLabelText('Categoria')).toHaveValue('k2');
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  expect(await screen.findByRole('heading', { name: 'Novo produto' })).toBeVisible();
  expect(enviados(simulador, 'PUT')[0]?.corpo).toEqual({
    sku: CIMENTO.sku,
    nome: CIMENTO.nome,
    unidadeMedida: CIMENTO.unidadeMedida,
    precoVenda: CIMENTO.precoVenda,
    categoriaIva: CIMENTO.categoriaIva,
    categoria: 'k2',
    codigoBarras: '5601234567890',
    stockMinimo: '12500.5',
    controlaStock: false,
  });
});

it('um produto cuja categoria não tem taxa hoje aparece, com o aviso, e guarda a categoria que tem', async () => {
  const simulador = servidor();
  const semTaxa: Esquemas['Produto'] = { ...COMPLETO, categoriaIva: 'REDUZIDA', taxaIva: undefined };
  simulador.rotas['GET /taxas'] = () => resposta(200, { ...TAXAS, iva: TAXAS.iva.filter((t) => t.categoria !== 'REDUZIDA') });
  simulador.rotas['GET /produtos'] = () => resposta(200, { itens: [semTaxa], total: 1 });
  simulador.rotas['PUT /produtos/{id}'] = () => resposta(200, semTaxa);
  const utilizador = await abrirEm(simulador, 'Produtos');
  expect((await screen.findByRole('rowheader', { name: CIMENTO.sku })).parentElement).toHaveTextContent('Sem taxa em vigor');
  await utilizador.click(screen.getByRole('button', { name: `Alterar ${CIMENTO.nome}` }));
  expect(screen.getByLabelText('Categoria de IVA')).toHaveDisplayValue('Reduzida (sem taxa em vigor)');
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  expect(await screen.findByRole('heading', { name: 'Novo produto' })).toBeVisible();
  expect(enviados(simulador, 'PUT')[0]?.corpo).toMatchObject({ categoriaIva: 'REDUZIDA' });
});

it.each(['por chegar', 'chegadas com o formulário aberto'])('categorias %s: alterar um produto não lhe tira a sua', async (quando) => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['GET /produtos'] = () => resposta(200, { itens: [COMPLETO], total: 1 });
  simulador.rotas['GET /categorias'] = () => lenta.promessa;
  simulador.rotas['PUT /produtos/{id}'] = () => resposta(200, COMPLETO);
  const utilizador = await abrirEm(simulador, 'Produtos');
  await utilizador.click(await screen.findByRole('button', { name: `Alterar ${CIMENTO.nome}` }));
  if (quando !== 'por chegar') {
    await act(async () => lenta.entregar(resposta(200, { itens: CATEGORIAS })));
    expect(await screen.findByRole('option', { name: 'Antiga (desactivada)' })).toBeInTheDocument();
  }
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  expect(await screen.findByRole('heading', { name: 'Novo produto' })).toBeVisible();
  expect(enviados(simulador, 'PUT')[0]?.corpo).toMatchObject({ categoria: 'k2' });
});

it('muda a categoria e o stock de um produto, e mostra porque não pode deixar de o controlar', async () => {
  const simulador = servidor();
  simulador.rotas['PUT /produtos/{id}'] = () => recusa('PRODUTO_COM_STOCK', 409);
  const utilizador = await abrirEm(simulador, 'Produtos');
  await utilizador.click(await screen.findByRole('button', { name: `Alterar ${CIMENTO.nome}` }));
  await screen.findByRole('option', { name: 'Geral' });
  // Uma categoria desactivada não se escolhe de novo.
  expect(screen.queryByRole('option', { name: /Antiga/ })).not.toBeInTheDocument();
  await escolher(utilizador, 'Categoria', 'k3');
  await escolher(utilizador, 'Controla stock', 'nao');
  await preencher(utilizador, { 'Código de barras': ' 123 ', 'Stock mínimo': '1.500' });
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  expect(await screen.findByLabelText('Stock mínimo')).toHaveAttribute('aria-invalid', 'true');
  expect(enviados(simulador, 'PUT')).toHaveLength(0);

  await preencher(utilizador, { 'Stock mínimo': '2,5' });
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  await vi.waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PRODUTO_COM_STOCK));
  expect(enviados(simulador, 'PUT')[0]?.corpo).toMatchObject({ categoria: 'k3', codigoBarras: '123', stockMinimo: '2.5', controlaStock: false });
});

it.each(['Clientes', 'Produtos'])('só com ver, %s não oferece gravar', async (area) => {
  await abrirEm(servidor(VER), area);
  await screen.findByRole('rowheader', { name: area === 'Clientes' ? JOSE.nome : CIMENTO.sku });
  expect(screen.queryByRole('button', { name: /Criar|Alterar|Desactivar|Activar/ })).not.toBeInTheDocument();
});

it.each([
  ['Empresa', ['Gravar']],
  ['Clientes', ['Criar cliente', `Alterar ${JOSE.nome}`, `Desactivar ${JOSE.nome}`]],
  ['Produtos', ['Criar produto', `Alterar ${CIMENTO.nome}`, `Desactivar ${CIMENTO.nome}`]],
])('em Leitura, %s mostra as acções indisponíveis e porquê', async (area, botoes) => {
  const simulador = servidor();
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await abrirEm(simulador, area);
  for (const nome of botoes) {
    const botao = await screen.findByRole('button', { name: nome });
    expect(botao).toBeDisabled();
    expect(botao).toHaveAccessibleDescription(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA);
  }
});

it('NUIT_EM_USO aparece junto do NUIT', async () => {
  const simulador = servidor();
  simulador.rotas['POST /clientes'] = () => recusa('NUIT_EM_USO', 409);
  const utilizador = await abrirEm(simulador, 'Clientes');
  await preencher(utilizador, { Nome: 'Eva', NUIT: '400000011' });
  await utilizador.click(screen.getByRole('button', { name: 'Criar cliente' }));
  await screen.findByRole('alert');
  expect(screen.getByLabelText('NUIT')).toHaveAccessibleDescription(`9 algarismos ${MENSAGENS_ERRO.NUIT_EM_USO}`);
});

it('a resposta de um registo não fecha o formulário de outro', async () => {
  const simulador = servidor();
  const lenta = adiada();
  const eva = { ...JOSE, id: 'c2', nome: 'Eva, Lda' };
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE, eva], total: 2 });
  simulador.rotas['PUT /clientes/{id}'] = () => lenta.promessa;
  const utilizador = await abrirEm(simulador, 'Clientes');
  await utilizador.click(await screen.findByRole('button', { name: `Alterar ${JOSE.nome}` }));
  await utilizador.click(screen.getByRole('button', { name: 'Gravar alterações' }));
  await utilizador.click(screen.getByRole('button', { name: `Alterar ${eva.nome}` }));
  await act(async () => lenta.entregar(resposta(200, JOSE)));
  expect(screen.getByRole('heading', { name: `Alterar ${eva.nome}` })).toBeVisible();
});
