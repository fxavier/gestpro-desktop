import { screen, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { CIMENTO, comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { modulos, recusa, resposta, Simulador } from './testes/simulador';

const VER = ['inventario:ver', 'inventario:contagens:ver', 'produtos:ver'];
const TUDO = [
  ...VER,
  'inventario:configurar',
  'inventario:movimentar',
  'inventario:contagens:abrir',
  'inventario:contagens:registar',
  'inventario:contagens:justificar',
  'inventario:contagens:reconciliar',
  'inventario:contagens:concluir',
  'inventario:contagens:cancelar',
];

const SEDE: Esquemas['Armazem'] = { id: 'a1', codigo: 'SEDE', nome: 'Sede', activo: true };
const PORTO: Esquemas['Armazem'] = { id: 'a2', codigo: 'PORTO', nome: 'Porto', activo: true };
const SALDO: Esquemas['SaldoDeStock'] = {
  produto: CIMENTO.id,
  sku: 'CIM50',
  nome: CIMENTO.nome,
  unidadeMedida: 'saco',
  armazem: SEDE.id,
  saldo: '1250.5000',
};
const MOVIMENTO: Esquemas['MovimentoDeStock'] = {
  id: 'm1',
  pedido: 'q1',
  produto: CIMENTO.id,
  sku: 'CIM50',
  nome: CIMENTO.nome,
  armazem: SEDE.id,
  tipo: 'SAIDA',
  quantidade: '2.5000',
  documentoTipo: 'Perda',
  motivo: 'Sacos rasgados',
  criadoPor: 'u1',
  criadoEm: '2026-03-10T22:30:00.000Z',
};
const item = (outros: Partial<Esquemas['ItemDaContagem']> = {}): Esquemas['ItemDaContagem'] => ({
  produto: CIMENTO.id,
  sku: 'CIM50',
  nome: CIMENTO.nome,
  estado: 'PENDENTE',
  saldoSistema: '10.0000',
  ...outros,
});
const contagem = (outros: Partial<Esquemas['Contagem']> = {}): Esquemas['Contagem'] => ({
  id: 'n1',
  numero: 'CNT/2026/000001',
  armazem: SEDE.id,
  cega: false,
  estado: 'EM_CONTAGEM',
  abertaPor: 'u1',
  abertaEm: '2026-03-10T08:00:00.000Z',
  itens: [item()],
  ...outros,
});

function servidor(permissoes = TUDO, inventario: 'ACTIVO' | 'LEITURA' = 'ACTIVO') {
  const simulador = new Simulador();
  let actual = contagem();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ INVENTARIO: inventario }));
  simulador.rotas['GET /armazens'] = () => resposta(200, { itens: [SEDE, PORTO] });
  simulador.rotas['POST /armazens'] = () => recusa('LIMITE_DE_ARMAZENS', 409);
  simulador.rotas['GET /produtos'] = () => resposta(200, { itens: [CIMENTO], total: 1 });
  simulador.rotas['GET /categorias'] = () => resposta(200, { itens: [] });
  simulador.rotas['GET /stock/saldos'] = () => resposta(200, { itens: [SALDO], total: 1 });
  simulador.rotas['GET /stock/alertas'] = () =>
    resposta(200, { itens: [{ produto: CIMENTO.id, sku: 'CIM50', nome: CIMENTO.nome, saldo: '3.0000', minimo: '20.0000' }] });
  simulador.rotas['GET /stock/movimentos'] = () => resposta(200, { itens: [MOVIMENTO], total: 1 });
  simulador.rotas['POST /stock/entradas'] = () => resposta(201, SALDO);
  simulador.rotas['POST /stock/saidas'] = () => resposta(201, SALDO);
  simulador.rotas['POST /stock/transferencias'] = () => resposta(204);
  simulador.rotas['GET /contagens'] = () => resposta(200, { itens: [actual], total: 1 });
  simulador.rotas['POST /contagens'] = () => resposta(201, actual);
  simulador.rotas['GET /contagens/{id}'] = () => resposta(200, actual);
  simulador.rotas['PUT /contagens/{id}/itens/{produto}'] = (pedido) => {
    const { quantidade } = pedido.corpo as Esquemas['ItemContado'];
    const contado = item({ estado: 'CONTADO', contada: `${quantidade}.0000`, diferenca: '-2.0000' });
    actual = { ...actual, itens: [contado] };
    return resposta(200, contado);
  };
  simulador.rotas['PUT /contagens/{id}/itens/{produto}/justificacao'] = () => {
    const justificado = item({ estado: 'JUSTIFICADO', contada: '8.0000', justificacao: 'Partidos' });
    actual = { ...actual, itens: [justificado] };
    return resposta(200, justificado);
  };
  simulador.rotas['POST /contagens/{id}/reconciliacao'] = () => {
    actual = { ...actual, estado: 'RECONCILIADA' };
    return resposta(200, actual);
  };
  simulador.rotas['POST /contagens/{id}/conclusao'] = () => {
    actual = { ...actual, estado: 'CONCLUIDA' };
    return resposta(200, actual);
  };
  simulador.rotas['POST /contagens/{id}/cancelamento'] = () => {
    actual = { ...actual, estado: 'CANCELADA', motivoCancelamento: 'Engano no armazém' };
    return resposta(200, actual);
  };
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

const enviados = (simulador: Simulador, metodo: string, caminho: string) =>
  simulador.pedidos.filter((p) => p.metodo === metodo && p.caminho === caminho).map((p) => p.corpo as Record<string, unknown>);

const fila = (nome: string | RegExp) => screen.getByRole('rowheader', { name: nome }).parentElement;

async function escolherProduto(utilizador: UserEvent) {
  await preencher(utilizador, { 'Pesquisar produto': 'CIM' });
  await utilizador.click(await screen.findByRole('button', { name: `Escolher ${CIMENTO.nome}` }));
}

it('mostra os saldos, filtra por armazém e avisa do stock mínimo', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Stock');
  const alertas = await screen.findByRole('table', { name: 'Alertas de stock mínimo' });
  expect(alertas).toHaveTextContent(/CIM50.*3.*20/);
  const saldos = await screen.findByRole('table', { name: 'Saldos' });
  expect(saldos).toHaveTextContent(/CIM50.*Sede.*1250,5.*saco/);
  await utilizador.selectOptions(screen.getByLabelText('Filtrar por armazém'), PORTO.id);
  await screen.findByRole('table', { name: 'Saldos' });
  expect(simulador.pedidos.at(-1)?.caminho).toBe(`/stock/saldos?armazem=${PORTO.id}`);
});

it('lista os movimentos com filtros por armazém e produto', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Movimentos de stock');
  expect(await screen.findByRole('table', { name: 'Movimentos' })).toHaveTextContent(/11\/03\/26.*Saída.*Sede.*2,5.*Sacos rasgados/);
  await utilizador.selectOptions(screen.getByLabelText('Filtrar por armazém'), SEDE.id);
  await preencher(utilizador, { 'Filtrar por produto': 'CIM' });
  await utilizador.click(await screen.findByRole('button', { name: `Escolher ${CIMENTO.nome}` }));
  await screen.findByRole('table', { name: 'Movimentos' });
  expect(simulador.pedidos.at(-1)?.caminho).toBe(`/stock/movimentos?armazem=${SEDE.id}&produto=${CIMENTO.id}`);
});

it('repetir uma entrada depois de uma falha de rede manda o mesmo id; a seguinte manda outro', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Movimentos de stock');
  await utilizador.click(await screen.findByRole('button', { name: 'Nova entrada' }));
  await escolherProduto(utilizador);
  await preencher(utilizador, { Quantidade: '12,5' });
  simulador.rotas['POST /stock/entradas'] = () => Promise.reject({ codigo: 'PEDIDO_RECUSADO' });
  await utilizador.click(screen.getByRole('button', { name: 'Registar entrada' }));
  await screen.findByRole('alert');
  simulador.rotas['POST /stock/entradas'] = () => resposta(201, SALDO);
  await utilizador.click(screen.getByRole('button', { name: 'Registar entrada' }));
  expect(await screen.findByRole('status')).toHaveTextContent('Entrada registada. Saldo: 1250,5 saco.');

  await escolherProduto(utilizador);
  await preencher(utilizador, { Quantidade: '1' });
  await utilizador.click(screen.getByRole('button', { name: 'Registar entrada' }));
  await screen.findByRole('status');
  const [primeira, repetida, outra] = enviados(simulador, 'POST', '/stock/entradas');
  expect(primeira).toEqual({ id: expect.any(String), produto: CIMENTO.id, armazem: SEDE.id, quantidade: '12.5', razao: 'Manual' });
  expect(repetida).toEqual(primeira);
  expect(outra?.id).not.toBe(primeira?.id);
});

it('o stock inicial leva o custo e diz que ainda não entra na contabilidade', async () => {
  const simulador = servidor();
  simulador.rotas['POST /stock/entradas'] = () => recusa('STOCK_INICIAL_REPETIDO', 409);
  const utilizador = await abrirEm(simulador, 'Movimentos de stock');
  await utilizador.click(await screen.findByRole('button', { name: 'Nova entrada' }));
  await escolherProduto(utilizador);
  await utilizador.selectOptions(screen.getByLabelText('Razão'), 'StockInicial');
  expect(screen.getByLabelText('Custo unitário (MT)')).toHaveAccessibleDescription(/ainda não entra em nenhuma conta/);
  await preencher(utilizador, { Quantidade: '10', 'Custo unitário (MT)': '312,5' });
  await utilizador.click(screen.getByRole('button', { name: 'Registar entrada' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.STOCK_INICIAL_REPETIDO);
  expect(enviados(simulador, 'POST', '/stock/entradas')[0]).toMatchObject({ razao: 'StockInicial', custoUnitario: '312.5' });
});

it('uma saída sem stock diz o que há, e um movimento já registado pode recomeçar-se', async () => {
  const simulador = servidor();
  simulador.rotas['POST /stock/saidas'] = () =>
    resposta(409, { type: 'about:blank', title: 'x', status: 409, codigo: 'STOCK_INSUFICIENTE', detalhes: { disponivel: '3.0000', pedido: '5.0000' } });
  const utilizador = await abrirEm(simulador, 'Movimentos de stock');
  await utilizador.click(await screen.findByRole('button', { name: 'Nova saída' }));
  await escolherProduto(utilizador);
  await preencher(utilizador, { Quantidade: '5', Motivo: 'Partidos' });
  await utilizador.click(screen.getByRole('button', { name: 'Registar saída' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Disponível: 3; pedido: 5.');
  expect(screen.getByLabelText('Quantidade')).toHaveAttribute('aria-invalid', 'true');

  simulador.rotas['POST /stock/saidas'] = () => recusa('MOVIMENTO_JA_REGISTADO', 409);
  await utilizador.click(screen.getByRole('button', { name: 'Registar saída' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Registar como novo' }));
  simulador.rotas['POST /stock/saidas'] = () => resposta(201, SALDO);
  await utilizador.click(screen.getByRole('button', { name: 'Registar saída' }));
  await screen.findByRole('status');
  const [a, b, c] = enviados(simulador, 'POST', '/stock/saidas');
  expect(b?.id).toBe(a?.id);
  expect(c?.id).not.toBe(a?.id);
});

it('transfere entre armazéns', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Movimentos de stock');
  await utilizador.click(await screen.findByRole('button', { name: 'Nova transferência' }));
  await escolherProduto(utilizador);
  await utilizador.selectOptions(screen.getByLabelText('Armazém de destino'), PORTO.id);
  await preencher(utilizador, { Quantidade: '4', Motivo: 'Reposição' });
  await utilizador.click(screen.getByRole('button', { name: 'Transferir stock' }));
  expect(await screen.findByRole('status')).toHaveTextContent('Transferência registada.');
  expect(enviados(simulador, 'POST', '/stock/transferencias')[0]).toMatchObject({ origem: SEDE.id, destino: PORTO.id, quantidade: '4' });
});

it('sem permissão de movimentar não há botões; em Leitura ficam indisponíveis e dizem porquê', async () => {
  await abrirEm(servidor(VER), 'Movimentos de stock');
  await screen.findByRole('table', { name: 'Movimentos' });
  expect(screen.queryByRole('button', { name: 'Nova entrada' })).not.toBeInTheDocument();
});

it('em Leitura consulta-se e não se movimenta', async () => {
  const simulador = servidor(VER, 'LEITURA');
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await abrirEm(simulador, 'Movimentos de stock');
  expect(await screen.findByRole('button', { name: 'Nova entrada' })).toBeDisabled();
  expect(screen.getByText(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA, { selector: 'p' })).toBeVisible();
});

it('cria armazéns, mostra a recusa e não deixa mudar o código', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Armazéns');
  await screen.findByRole('rowheader', { name: 'SEDE' });
  await preencher(utilizador, { Código: 'NOVO', Nome: 'Novo' });
  await utilizador.click(screen.getByRole('button', { name: 'Criar armazém' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.LIMITE_DE_ARMAZENS);
  await utilizador.click(screen.getByRole('button', { name: 'Alterar Sede' }));
  expect(screen.getByLabelText('Código')).toHaveAttribute('readonly');
});

it('abre uma contagem cega e o ecrã diz que o saldo não se vê', async () => {
  const simulador = servidor();
  const cega = contagem({ cega: true, itens: [item({ saldoSistema: undefined })] });
  simulador.rotas['POST /contagens'] = () => resposta(201, cega);
  simulador.rotas['GET /contagens/{id}'] = () => resposta(200, cega);
  const utilizador = await abrirEm(simulador, 'Contagens');
  await utilizador.click(await screen.findByLabelText('Contagem cega'));
  await utilizador.click(screen.getByRole('button', { name: 'Abrir contagem' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Contagem CNT/2026/000001' })).toHaveFocus();
  expect(screen.getByText(/Contagem cega: o servidor não manda o saldo/)).toBeVisible();
  expect(screen.queryByRole('columnheader', { name: 'Saldo do sistema' })).not.toBeInTheDocument();
  expect(screen.queryByRole('columnheader', { name: 'Diferença' })).not.toBeInTheDocument();
  expect(enviados(simulador, 'POST', '/contagens')[0]).toEqual({ armazem: SEDE.id, cega: true });
});

it('uma contagem do princípio ao fim: contar, justificar, reconciliar e concluir', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Contagens');
  await utilizador.click(await screen.findByRole('link', { name: 'CNT/2026/000001' }));
  await utilizador.click(await screen.findByRole('button', { name: `Contar ${CIMENTO.nome}` }));
  await preencher(utilizador, { 'Quantidade contada': '8' });
  const rota = `/contagens/n1/itens/${CIMENTO.id}`;
  const contar = simulador.rotas['PUT /contagens/{id}/itens/{produto}'];
  simulador.rotas['PUT /contagens/{id}/itens/{produto}'] = () => Promise.reject({ codigo: 'PEDIDO_RECUSADO' });
  await utilizador.click(screen.getByRole('button', { name: 'Registar contagem' }));
  await screen.findByRole('alert');
  simulador.rotas['PUT /contagens/{id}/itens/{produto}'] = contar;
  await utilizador.click(screen.getByRole('button', { name: 'Registar contagem' }));
  await screen.findByRole('cell', { name: 'Contado' });
  const [primeira, repetida] = enviados(simulador, 'PUT', rota);
  expect(repetida).toEqual(primeira);
  expect(primeira).toEqual({ id: expect.any(String), quantidade: '8' });
  expect(fila('CIM50')).toHaveTextContent(/-2/);

  await utilizador.click(screen.getByRole('button', { name: `Justificar ${CIMENTO.nome}` }));
  await preencher(utilizador, { Justificação: 'Partidos' });
  await utilizador.click(screen.getByRole('button', { name: 'Gravar justificação' }));
  await screen.findByRole('cell', { name: 'Justificado' });

  simulador.rotas['POST /contagens/{id}/reconciliacao'] = () => recusa('DISCREPANCIA_SEM_APROVACAO', 409);
  await utilizador.click(screen.getByRole('button', { name: 'Reconciliar' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Confirmar e reconciliar' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.DISCREPANCIA_SEM_APROVACAO);
  simulador.rotas['POST /contagens/{id}/reconciliacao'] = () => {
    simulador.rotas['GET /contagens/{id}'] = () => resposta(200, contagem({ estado: 'RECONCILIADA' }));
    return resposta(200, contagem({ estado: 'RECONCILIADA' }));
  };
  await utilizador.click(screen.getByRole('button', { name: 'Reconciliar' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Confirmar e reconciliar' }));
  simulador.rotas['GET /contagens/{id}'] = () => resposta(200, contagem({ estado: 'CONCLUIDA' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Concluir contagem' }));
  expect(await screen.findByText('Concluída', { selector: 'dd' })).toBeVisible();
});

it('cancela uma contagem com motivo, também em Leitura', async () => {
  const simulador = servidor(VER, 'LEITURA');
  const utilizador = await abrirEm(simulador, 'Contagens');
  expect(await screen.findByRole('button', { name: 'Abrir contagem' })).toBeDisabled();
  await utilizador.click(screen.getByRole('link', { name: 'CNT/2026/000001' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Cancelar contagem' }));
  await preencher(utilizador, { 'Motivo do cancelamento': 'Engano no armazém' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar cancelamento' }));
  expect(await screen.findByText('Cancelada', { selector: 'dd' })).toBeVisible();
  expect(within(screen.getByRole('main')).queryByRole('button', { name: `Contar ${CIMENTO.nome}` })).not.toBeInTheDocument();
});
