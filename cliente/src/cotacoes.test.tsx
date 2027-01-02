import { screen, waitFor, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import { diaMais } from './maputo';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrirArea, clicar, comSessao, corpos, escolher, perdida, preencher, procurar } from './testes/apoio';
import { CIMENTO, comPermissoes, MOCAL } from './testes/dados';
import { modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = [
  'compras:ver',
  'compras:cotacao:criar',
  'compras:cotacao:enviar',
  'compras:cotacao:resposta',
  'compras:cotacao:adjudicar',
  'compras:cotacao:cancelar',
  'fornecedores:ver',
  'produtos:ver',
];
const OBRAS = { ...MOCAL, id: 'f2', nome: 'Obras & Filhos' };

const RESPOSTA: Esquemas['ConvidadoDaCotacao'] = {
  fornecedor: MOCAL.id,
  nome: MOCAL.nome,
  respondidaEm: '2026-12-12T08:00:00.000Z',
  total: '5050.00',
  prazoEntregaDias: 7,
  condicoesPagamento: '30 dias',
  linhas: [
    { ordem: 1, precoUnitario: '480.00', subtotal: '4800.00', prazoEntregaDias: 7, marca: 'CIM' },
    { ordem: 2, precoUnitario: '100.00', subtotal: '250.00', prazoEntregaDias: 10 },
  ],
};
/** Só deu preço a uma das duas linhas. */
const INCOMPLETA: Esquemas['ConvidadoDaCotacao'] = { ...RESPOSTA, fornecedor: OBRAS.id, nome: OBRAS.nome, total: '4700.00', linhas: [{ ordem: 1, precoUnitario: '470.00', subtotal: '4700.00', prazoEntregaDias: 7 }] };
const porResponder = (c: Esquemas['ConvidadoDaCotacao']): Esquemas['ConvidadoDaCotacao'] => ({ fornecedor: c.fornecedor, nome: c.nome, linhas: [] });

const cotacao = (outros: Partial<Esquemas['Cotacao']> = {}): Esquemas['Cotacao'] => ({
  id: 'q1',
  numero: 'RFQ/2026/000001',
  data: '2026-12-10T08:00:00.000Z',
  requisicao: { id: 'r1', numero: 'REQ/2026/000001' },
  validaAte: '2026-12-31',
  estado: 'ENVIADA',
  vencida: false,
  criadaEm: '2026-12-10T08:00:00.000Z',
  linhas: [
    { ordem: 1, produto: CIMENTO.id, descricao: CIMENTO.nome, unidadeMedida: 'saco', quantidade: '10.0000' },
    { ordem: 2, descricao: 'Lona', unidadeMedida: 'm2', quantidade: '2.5000', especificacoes: 'Azul' },
  ],
  convidados: [RESPOSTA, INCOMPLETA].map(porResponder),
  ...outros,
});

const REQUISICAO: Esquemas['Requisicao'] = {
  id: 'r1',
  numero: 'REQ/2026/000001',
  data: '2026-12-09T22:00:00.000Z',
  solicitante: 'u1',
  solicitanteNome: 'Ana Admin',
  departamento: 'Obras',
  prioridade: 'ALTA',
  justificacao: 'Cimento para a obra da Beira',
  total: '4855.00',
  estado: 'APROVADA',
  criadaEm: '2026-12-10T08:00:00.000Z',
  linhas: [{ ordem: 1, produto: CIMENTO.id, descricao: CIMENTO.nome, unidadeMedida: 'saco', quantidade: '1250.5000', precoEstimado: '485.50', subtotal: '4855.00' }],
  niveis: [],
};

function servidor({ permissoes = TUDO, c = cotacao(), compras = 'ACTIVO' as 'ACTIVO' | 'LEITURA' } = {}) {
  const s = new Simulador();
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ COMPRAS: compras, INVENTARIO: 'ACTIVO' }));
  s.rotas['GET /compras/cotacoes'] = () =>
    resposta(200, {
      itens: [{ ...c, convidados: c.convidados.length, respostas: c.convidados.filter((f) => f.respondidaEm).length }],
      total: 1,
      indicadores: { total: 8, emAberto: 3, comResposta: 2, adjudicadas: 1 },
    });
  s.rotas['GET /compras/cotacoes/{id}'] = () => resposta(200, c);
  s.rotas['POST /compras/cotacoes'] = () => resposta(201, c);
  s.rotas['GET /compras/requisicoes'] = () =>
    resposta(200, { itens: [{ ...REQUISICAO, solicitante: 'Ana Admin' }], total: 1, indicadores: { total: 1, pendentes: 0, aprovadas: 1, valor: '4855.00' } });
  s.rotas['GET /compras/requisicoes/{id}'] = () => resposta(200, REQUISICAO);
  s.rotas['GET /fornecedores'] = () => resposta(200, { itens: [MOCAL, OBRAS, { ...MOCAL, id: 'f3', nome: 'Antigo', activo: false }], total: 3 });
  s.rotas['GET /produtos'] = () => resposta(200, { itens: [CIMENTO], total: 1 });
  comSessao(s, comPermissoes(permissoes));
  return s;
}

const passaA = (s: Simulador, c: Esquemas['Cotacao']) => void (s.rotas['GET /compras/cotacoes/{id}'] = () => resposta(200, c));

async function abrirCotacao(s: Simulador) {
  const u = await abrirArea(s, 'Cotações');
  await u.click(await screen.findByRole('link', { name: 'RFQ/2026/000001' }));
  await screen.findByRole('heading', { level: 1, name: 'Cotação RFQ/2026/000001' });
  return u;
}

it('lista as cotações com os indicadores, diz quais venceram, e filtra por elas', async () => {
  const s = servidor({ c: cotacao({ vencida: true }) });
  const u = await abrirArea(s, 'Cotações');
  const linha = (await screen.findByRole('link', { name: 'RFQ/2026/000001' })).closest('tr') as HTMLElement;
  expect(linha).toHaveTextContent(/REQ\/2026\/000001.*31\/12\/2026.*0 de 2.*Enviada, vencida/);
  expect(screen.getByRole('region', { name: 'Todas as cotações' })).toHaveTextContent(/Por responder.*3.*Com respostas.*2/);
  await escolher(u, 'Estado', 'Vencida');
  await waitFor(() => expect(s.pedidos.at(-1)?.caminho).toBe('/compras/cotacoes?estado=VENCIDA'));
});

it('pede cotações a partir de uma requisição, com as linhas dela; repetir manda o mesmo pedido', async () => {
  const s = servidor();
  s.rotas['POST /compras/cotacoes'] = perdida;
  const u = await abrirArea(s, 'Requisições de compra');
  await u.click(await screen.findByRole('link', { name: REQUISICAO.numero }));
  await clicar(u, 'Pedir cotações');
  expect(s.pedidos.some((p) => p.caminho === '/compras/cotacoes?requisicao=r1')).toBe(true);
  await preencher(u, { 'Válida até': '2027-12-31', Especificações: 'Sacos secos' });
  await procurar(u, 'Convidar fornecedor', MOCAL.nome);
  await procurar(u, 'Convidar fornecedor', OBRAS.nome);
  await clicar(u, `Retirar ${OBRAS.nome}`);
  await clicar(u, 'Rever a cotação');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent(/Moçal, Lda\..*não se podem convidar mais/);
  await clicar(u, 'Confirmar e criar');
  await screen.findByText(/Não se sabe se/);
  s.rotas['POST /compras/cotacoes'] = () => resposta(201, cotacao());
  await clicar(u, 'Confirmar e criar');
  await screen.findByRole('heading', { level: 1, name: 'Cotação RFQ/2026/000001' });
  const [primeiro, repetido] = corpos(s, '/compras/cotacoes');
  expect(repetido).toEqual(primeiro);
  expect(primeiro).toEqual({
    id: expect.any(String),
    requisicao: 'r1',
    validaAte: '2027-12-31',
    fornecedores: [MOCAL.id],
    linhas: [{ produto: CIMENTO.id, descricao: CIMENTO.nome, unidadeMedida: 'saco', quantidade: '1250.5', especificacoes: 'Sacos secos' }],
  });
});

it('não se convida duas vezes o mesmo, nem quem está desactivado; sem ninguém, avisa antes de criar', async () => {
  const u = await abrirArea(servidor(), 'Cotações');
  await clicar(u, 'Nova cotação');
  await preencher(u, { 'Válida até': '2027-12-31', Descrição: 'Lona', Unidade: 'm2', Quantidade: '1', 'Convidar fornecedor': 'x' });
  expect(await screen.findByRole('button', { name: 'Escolher Antigo' })).toBeDisabled();
  await clicar(u, 'Rever a cotação');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent('Sem fornecedores convidados, não se pode enviar');
  await clicar(u, 'Voltar');
  await clicar(u, `Escolher ${MOCAL.nome}`);
  await procurar(u, 'Convidar fornecedor', MOCAL.nome);
  expect(screen.getAllByRole('button', { name: `Retirar ${MOCAL.nome}` })).toHaveLength(1);
});

it('envia o rascunho; sem convidados diz porque não pode', async () => {
  const s = servidor({ c: cotacao({ estado: 'RASCUNHO' }) });
  s.rotas['POST /compras/cotacoes/{id}/envio'] = () => (passaA(s, cotacao()), resposta(200, cotacao()));
  const u = await abrirCotacao(s);
  await clicar(u, 'Marcar como enviada');
  expect(await screen.findByText('Cotação enviada.')).toBeVisible();
  passaA(s, cotacao({ estado: 'RASCUNHO', convidados: [] }));
  await u.click(screen.getByRole('link', { name: 'Cotações' }));
  await u.click(await screen.findByRole('link', { name: 'RFQ/2026/000001' }));
  await waitFor(() => expect(screen.getByRole('button', { name: 'Marcar como enviada' })).toBeDisabled());
  expect(screen.getByRole('button', { name: 'Marcar como enviada' })).toHaveAccessibleDescription(MENSAGENS_ERRO.COTACAO_SEM_FORNECEDORES);
});

it('regista a resposta de um fornecedor, só com as linhas a que deu preço', async () => {
  const s = servidor();
  const caminho = `/compras/cotacoes/q1/respostas/${OBRAS.id}`;
  const depois = cotacao({ estado: 'RESPONDIDA', convidados: [porResponder(RESPOSTA), INCOMPLETA] });
  s.rotas['PUT /compras/cotacoes/{id}/respostas/{fornecedor}'] = () => (passaA(s, depois), resposta(200, depois));
  const u = await abrirCotacao(s);
  await clicar(u, `Registar a resposta de ${OBRAS.nome}`);
  await preencher(u, { 'Prazo de entrega (dias)': '400' });
  await clicar(u, 'Gravar resposta');
  expect(await screen.findByRole('alert')).toHaveTextContent('Prazo de entrega: Um número inteiro de 1 a 365.');
  await preencher(u, { 'Prazo de entrega (dias)': '7', 'Condições de pagamento': '30 dias' });
  await clicar(u, 'Gravar resposta');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Indique o preço de pelo menos uma linha.'));
  const linha = within(screen.getByRole('group', { name: `1. ${CIMENTO.nome}` }));
  await u.type(linha.getByLabelText('Preço unitário, sem IVA (MT)'), '470');
  await u.type(linha.getByLabelText('Marca'), 'CIM');
  await clicar(u, 'Gravar resposta');
  expect(await screen.findByText(`Resposta de ${OBRAS.nome} registada.`)).toBeVisible();
  expect(corpos(s, caminho)).toEqual([
    { prazoEntregaDias: 7, condicoesPagamento: '30 dias', linhas: [{ ordem: 1, precoUnitario: '470', marca: 'CIM' }] },
  ]);
  const quadro = screen.getByRole('table', { name: 'Respostas' });
  expect(within(quadro).getByRole('rowheader', { name: OBRAS.nome }).closest('tr')).toHaveTextContent(/4700,00.*falta o preço de 1 linha/);
});

it('a recusa de uma linha volta à linha onde se escreveu, mesmo sem as que ficaram em branco', async () => {
  const s = servidor();
  s.rotas['PUT /compras/cotacoes/{id}/respostas/{fornecedor}'] = () => recusa('PEDIDO_INVALIDO', 400, { 'linhas[0].precoUnitario': 'Indique um preço maior do que zero.' });
  const u = await abrirCotacao(s);
  await clicar(u, `Registar a resposta de ${OBRAS.nome}`);
  await preencher(u, { 'Prazo de entrega (dias)': '7' });
  const segunda = within(screen.getByRole('group', { name: '2. Lona' })).getByLabelText('Preço unitário, sem IVA (MT)');
  await u.type(segunda, '0');
  await clicar(u, 'Gravar resposta');
  expect(await screen.findByRole('alert')).toHaveTextContent('Linha 2, Preço unitário: Indique um preço maior do que zero.');
  expect(segunda).toBeInvalid();
});

it('corrigir uma resposta parte do que lá está, porque a substitui inteira', async () => {
  const s = servidor({ c: cotacao({ estado: 'RESPONDIDA', convidados: [RESPOSTA] }) });
  s.rotas['PUT /compras/cotacoes/{id}/respostas/{fornecedor}'] = () => resposta(200, cotacao({ convidados: [RESPOSTA] }));
  const u = await abrirCotacao(s);
  await clicar(u, `Corrigir a resposta de ${MOCAL.nome}`);
  await clicar(u, 'Gravar resposta');
  await screen.findByText(/^Resposta de/);
  expect(corpos(s, `/compras/cotacoes/q1/respostas/${MOCAL.id}`)).toEqual([
    {
      prazoEntregaDias: 7,
      condicoesPagamento: '30 dias',
      linhas: [
        { ordem: 1, precoUnitario: '480.00', prazoEntregaDias: 7, marca: 'CIM' },
        { ordem: 2, precoUnitario: '100.00', prazoEntregaDias: 10 },
      ],
    },
  ]);
});

it('compara os preços e adjudica a quem deu preço a tudo', async () => {
  const s = servidor({ c: cotacao({ estado: 'RESPONDIDA', convidados: [RESPOSTA, INCOMPLETA] }) });
  const fim = cotacao({ estado: 'ADJUDICADA', vencedor: MOCAL.id, convidados: [RESPOSTA, INCOMPLETA] });
  s.rotas['POST /compras/cotacoes/{id}/adjudicacao'] = () => recusa('COTACAO_VENCIDA', 409);
  const u = await abrirCotacao(s);
  const precos = within(screen.getByRole('table', { name: 'Preços por linha' }));
  expect(precos.getByRole('rowheader', { name: 'Lona' }).closest('tr')).toHaveTextContent(/2,5 m2.*100,00.*Sem preço/);
  expect(screen.getByRole('button', { name: `Adjudicar a ${OBRAS.nome}` })).toBeDisabled();
  await clicar(u, `Adjudicar a ${MOCAL.nome}`);
  expect(screen.getByRole('alertdialog')).toHaveTextContent(/5050,00 MT.*já não se cancela/);
  await clicar(u, 'Confirmar e adjudicar');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.COTACAO_VENCIDA);
  s.rotas['POST /compras/cotacoes/{id}/adjudicacao'] = () => (passaA(s, fim), resposta(200, fim));
  await clicar(u, `Adjudicar a ${MOCAL.nome}`);
  await clicar(u, 'Confirmar e adjudicar');
  expect(await screen.findByText(`${MOCAL.nome} (vencedor)`)).toBeVisible();
  expect(corpos(s, '/compras/cotacoes/q1/adjudicacao')[1]).toEqual({ fornecedor: MOCAL.id });
});

it('vencida, só se cancela', async () => {
  const s = servidor({ c: cotacao({ estado: 'RESPONDIDA', vencida: true, convidados: [RESPOSTA] }) });
  const fim = cotacao({ estado: 'CANCELADA', motivoFim: 'Fora de prazo' });
  s.rotas['POST /compras/cotacoes/{id}/cancelamento'] = () => (passaA(s, fim), resposta(200, fim));
  const u = await abrirCotacao(s);
  expect(screen.getByText(/A validade passou em 31\/12\/2026/)).toBeVisible();
  expect(screen.queryByRole('button', { name: /^(Adjudicar|Corrigir|Registar)/ })).not.toBeInTheDocument();
  await clicar(u, 'Cancelar cotação');
  await preencher(u, { 'Motivo do cancelamento': 'Fora de prazo' });
  await clicar(u, 'Confirmar cancelamento');
  expect(await screen.findByText('Cotação cancelada.')).toBeVisible();
  expect(screen.getByText('Fora de prazo')).toBeVisible();
});

it('quem só vê não cria, não responde nem adjudica', async () => {
  const s = servidor({ permissoes: ['compras:ver'], c: cotacao({ estado: 'RESPONDIDA', convidados: [RESPOSTA] }) });
  const u = await abrirArea(s, 'Cotações');
  await screen.findByRole('link', { name: 'RFQ/2026/000001' });
  expect(screen.queryByRole('button', { name: 'Nova cotação' })).not.toBeInTheDocument();
  await u.click(screen.getByRole('link', { name: 'RFQ/2026/000001' }));
  await screen.findByRole('table', { name: 'Respostas' });
  expect(screen.queryByRole('button', { name: /^(Adjudicar|Corrigir|Registar|Cancelar)/ })).not.toBeInTheDocument();
});

it('com o módulo em Leitura consulta-se, e não se cria nem se responde', async () => {
  const s = servidor({ permissoes: ['compras:ver'], compras: 'LEITURA' });
  const u = await abrirArea(s, 'Cotações');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Nova cotação' })).toBeDisabled());
  await u.click(await screen.findByRole('link', { name: 'RFQ/2026/000001' }));
  expect(await screen.findByRole('button', { name: `Registar a resposta de ${MOCAL.nome}` })).toBeDisabled();
});

it('uma validade já passada pelo relógio do Posto segue com um aviso, e a recusa é a do servidor', async () => {
  const PASSADA = /Pelo relógio deste computador, esta validade já passou/;
  const s = servidor();
  s.rotas['POST /compras/cotacoes'] = () => recusa('PEDIDO_INVALIDO', 400);
  const u = await abrirArea(s, 'Cotações');
  await clicar(u, 'Nova cotação');
  const data = screen.getByLabelText('Válida até');
  expect(data).not.toHaveAccessibleDescription(PASSADA);
  await preencher(u, { 'Válida até': diaMais(new Date().toISOString(), 0), Descrição: 'Lona', Unidade: 'm2', Quantidade: '1' });
  expect(data).not.toHaveAccessibleDescription(PASSADA);
  await preencher(u, { 'Válida até': diaMais(new Date().toISOString(), -1) });
  await clicar(u, 'Rever a cotação');
  await clicar(u, 'Confirmar e criar');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PEDIDO_INVALIDO);
  expect(corpos(s, '/compras/cotacoes')).toHaveLength(1);
  expect(data).toHaveAccessibleDescription(PASSADA);
  expect(data).toBeValid();
});

it('um convidado desactivado entretanto fica assinalado junto da pesquisa', async () => {
  const s = servidor();
  s.rotas['POST /compras/cotacoes'] = () => recusa('FORNECEDOR_INACTIVO', 409);
  const u = await abrirArea(s, 'Cotações');
  await clicar(u, 'Nova cotação');
  await preencher(u, { 'Válida até': '2099-12-31', Descrição: 'Lona', Unidade: 'm2', Quantidade: '1' });
  await procurar(u, 'Convidar fornecedor', MOCAL.nome);
  await clicar(u, 'Rever a cotação');
  await clicar(u, 'Confirmar e criar');
  await screen.findByRole('alert');
  expect(screen.getByLabelText('Convidar fornecedor')).toHaveAccessibleDescription(MENSAGENS_ERRO.FORNECEDOR_INACTIVO);
});
