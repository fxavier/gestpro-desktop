import { screen, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA, IMPRESSORA } from './testes/dados';
import { ADMIN, adiada, modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = [
  'core_tenancy:ver',
  'caixa:leitura',
  'caixa:configurar',
  'caixa:abertura',
  'caixa:fecho',
  'caixa:cancelar',
  'caixa:reforco',
  'caixa:sangria',
];

const T1: Esquemas['TerminalPos'] = { id: 't1', codigo: 'T1', nome: 'Caixa 1', activo: true, destePosto: true, posto: 'p1' };
const ABERTA: Esquemas['SessaoDeCaixa'] = {
  id: 's1',
  numero: 'CXS/2026/000001',
  terminal: 't1',
  responsavel: ADMIN.id,
  estado: 'ABERTA',
  abertaEm: '2026-12-31T06:00:00.000Z',
  fundoInicial: '500.00',
  totalEntradas: '100.00',
  totalSaidas: '0.00',
  esperado: '600.00',
};
const MOVIMENTO: Esquemas['MovimentoDeCaixa'] = {
  id: 'm1',
  tipo: 'ABERTURA',
  valor: '500.00',
  descricao: 'Abertura de caixa',
  criadoPor: ADMIN.id,
  criadoEm: ABERTA.abertaEm,
};

function servidor({ permissoes = TUDO, sessao = ABERTA as Esquemas['SessaoDeCaixa'] | null, caixa = 'ACTIVO' as 'ACTIVO' | 'LEITURA' } = {}) {
  const simulador = new Simulador();
  comSessao(simulador, comPermissoes(permissoes));
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ CAIXA: caixa }));
  if (caixa === 'LEITURA') simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  simulador.rotas['GET /postos'] = () => resposta(200, { itens: [] });
  simulador.rotas['GET /terminais-pos'] = () =>
    resposta(200, { itens: [sessao?.estado === 'ABERTA' ? { ...T1, caixaAberto: sessao.id } : T1] });
  simulador.rotas['GET /caixa/sessoes'] = () => resposta(200, { itens: sessao ? [sessao] : [], total: sessao ? 1 : 0 });
  if (sessao) {
    simulador.rotas['GET /caixa/sessoes/{id}'] = () => resposta(200, sessao);
    simulador.rotas['GET /caixa/sessoes/{id}/movimentos'] = () => resposta(200, { itens: [MOVIMENTO], total: 1 });
  }
  return simulador;
}

async function abrirEm(simulador: Simulador, area: string) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: area }));
  return utilizador;
}

async function abrirSessao(simulador: Simulador) {
  const utilizador = await abrirEm(simulador, 'Sessões de caixa');
  await utilizador.click(await screen.findByRole('link', { name: ABERTA.numero }));
  await screen.findByRole('heading', { name: `Caixa ${ABERTA.numero}` });
  return utilizador;
}

const corpos = (simulador: Simulador, caminho: string) =>
  simulador.pedidos.filter((p) => p.metodo === 'POST' && p.caminho === caminho).map((p) => p.corpo as { id?: string });

it('abre o caixa do Terminal POS deste computador e repetir manda o mesmo id', async () => {
  const simulador = servidor({ sessao: null });
  simulador.rotas['POST /caixa/sessoes'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await abrirEm(simulador, 'Sessões de caixa');
  await preencher(utilizador, { 'Fundo inicial (MT)': '500,50' });
  await utilizador.click(screen.getByRole('button', { name: 'Abrir caixa' }));
  expect(await screen.findByText(/Não se sabe se o pedido anterior ficou registado/)).toBeVisible();
  simulador.rotas['POST /caixa/sessoes'] = () => resposta(201, ABERTA);
  await utilizador.click(screen.getByRole('button', { name: 'Abrir caixa' }));
  expect(await screen.findByText('Caixa CXS/2026/000001 aberto.')).toBeVisible();
  const [a, b] = corpos(simulador, '/caixa/sessoes');
  expect(a).toEqual({ id: expect.any(String), terminal: 't1', fundoInicial: '500.50' });
  expect(b?.id).toBe(a?.id);
});

it('uma abertura antiga que o servidor devolve já fechada não passa por caixa aberto', async () => {
  const simulador = servidor({ sessao: null });
  simulador.rotas['POST /caixa/sessoes'] = () => resposta(201, { ...ABERTA, estado: 'FECHADA' });
  const utilizador = await abrirEm(simulador, 'Sessões de caixa');
  await preencher(utilizador, { 'Fundo inicial (MT)': '500' });
  await utilizador.click(screen.getByRole('button', { name: 'Abrir caixa' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('já tinha sido registado e esse caixa já não está aberto');
});

it('sem Terminal POS neste computador diz o que falta', async () => {
  const simulador = servidor({ sessao: null });
  simulador.rotas['GET /terminais-pos'] = () => resposta(200, { itens: [{ ...T1, destePosto: false }] });
  await abrirEm(simulador, 'Sessões de caixa');
  expect(await screen.findByText(/Este computador não tem um Terminal POS/)).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Abrir caixa' })).not.toBeInTheDocument();
});

it('com o caixa aberto não mostra o esperado nem os totais de que se tira: conta-se às cegas', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Sessões de caixa');
  const lista = await screen.findByRole('table', { name: 'Sessões de caixa' });
  expect(lista).not.toHaveTextContent('600,00');
  await utilizador.click(screen.getByRole('link', { name: ABERTA.numero }));
  await screen.findByRole('heading', { name: `Caixa ${ABERTA.numero}` });
  expect(screen.queryByText(/Esperado|Entradas|Saídas|Diferença/)).not.toBeInTheDocument();
  await utilizador.click(screen.getByRole('button', { name: 'Fechar o caixa' }));
  expect(document.body).not.toHaveTextContent('600,00');
  expect(await screen.findByRole('table', { name: 'Movimentos do caixa' })).toHaveTextContent('Abertura de caixa');
});

it('regista um reforço e uma sangria, cada um com o seu id', async () => {
  const simulador = servidor();
  simulador.rotas['POST /caixa/sessoes/{id}/reforcos'] = () => resposta(201, ABERTA);
  simulador.rotas['POST /caixa/sessoes/{id}/sangrias'] = () => recusa('SALDO_DE_CAIXA_INSUFICIENTE', 409);
  const utilizador = await abrirSessao(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Reforçar' }));
  await preencher(utilizador, { 'Valor (MT)': '50', Motivo: 'Trocos' });
  await utilizador.click(screen.getByRole('button', { name: 'Registar reforço' }));
  expect(await screen.findByText('Reforço registado.')).toBeVisible();
  await utilizador.click(screen.getByRole('button', { name: 'Fazer sangria' }));
  await preencher(utilizador, { 'Valor (MT)': '9000', Motivo: 'Depósito' });
  await utilizador.click(screen.getByRole('button', { name: 'Registar sangria' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SALDO_DE_CAIXA_INSUFICIENTE);
  expect(corpos(simulador, '/caixa/sessoes/s1/reforcos')).toEqual([{ id: expect.any(String), valor: '50', motivo: 'Trocos' }]);
});

it('fecha com a contagem e mostra a diferença que o servidor deu', async () => {
  let fechada = false;
  const simulador = servidor();
  const resultado: Esquemas['SessaoDeCaixa'] = { ...ABERTA, estado: 'FECHADA', contado: '590.00', diferenca: '-10.00' };
  simulador.rotas['GET /caixa/sessoes/{id}'] = () => resposta(200, fechada ? resultado : ABERTA);
  simulador.rotas['POST /caixa/sessoes/{id}/fecho'] = () => {
    fechada = true;
    return resposta(200, resultado);
  };
  const utilizador = await abrirSessao(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Fechar o caixa' }));
  await preencher(utilizador, { 'Dinheiro contado (MT)': '590' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar o fecho' }));
  expect(await screen.findByText('Caixa fechado.')).toBeVisible();
  expect(screen.getByText('Diferença (MT)').parentElement).toHaveTextContent('-10,00 (falta dinheiro)');
  expect(screen.getByText('Esperado no caixa (MT)').parentElement).toHaveTextContent('600,00');
  expect(corpos(simulador, '/caixa/sessoes/s1/fecho')).toEqual([{ contado: '590' }]);
  expect(screen.queryByRole('button', { name: 'Fechar o caixa' })).not.toBeInTheDocument();
});

it('se a resposta do fecho se perdeu, a repetição recusada mostra o caixa já fechado', async () => {
  let fechada = false;
  const simulador = servidor();
  simulador.rotas['GET /caixa/sessoes/{id}'] = () => resposta(200, { ...ABERTA, estado: fechada ? 'FECHADA' : 'ABERTA' });
  simulador.rotas['POST /caixa/sessoes/{id}/fecho'] = () => {
    fechada = true;
    return recusa('SESSAO_CAIXA_FECHADA', 409);
  };
  const utilizador = await abrirSessao(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Fechar o caixa' }));
  await preencher(utilizador, { 'Dinheiro contado (MT)': '600' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar o fecho' }));
  expect(await screen.findByText('Fechado')).toBeVisible();
  expect(screen.getByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SESSAO_CAIXA_FECHADA);
});

it('cancela com motivo e a recusa por movimentos explica-se', async () => {
  const simulador = servidor();
  simulador.rotas['POST /caixa/sessoes/{id}/cancelamento'] = () => recusa('CAIXA_COM_MOVIMENTOS', 409);
  const utilizador = await abrirSessao(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Cancelar o caixa' }));
  await preencher(utilizador, { 'Motivo do cancelamento': 'Aberto por engano' });
  await utilizador.click(screen.getByRole('button', { name: 'Confirmar o cancelamento' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.CAIXA_COM_MOVIMENTOS);
});

it('em Leitura fecha-se o caixa aberto, mas não se abre nem se movimenta, e diz porquê', async () => {
  // O servidor tira as permissões de gravar em Leitura.
  const simulador = servidor({ permissoes: ['caixa:leitura'], caixa: 'LEITURA' });
  await abrirSessao(simulador);
  expect(await screen.findByText(/pode fechar o caixa, mas não abrir nem movimentar/)).toBeVisible();
  expect(screen.getByRole('button', { name: 'Fechar o caixa' })).toBeEnabled();
  expect(screen.getByRole('button', { name: 'Reforçar' })).toBeDisabled();
});

it('quem não opera só consulta', async () => {
  await abrirSessao(servidor({ permissoes: ['caixa:leitura'] }));
  expect(await screen.findByRole('table', { name: 'Movimentos do caixa' })).toBeVisible();
  expect(screen.queryByRole('button', { name: /Reforçar|sangria|Fechar o caixa|Cancelar o caixa/ })).not.toBeInTheDocument();
});

it('o caixa de um Terminal POS de outro computador não se movimenta daqui, mas fecha-se', async () => {
  const simulador = servidor();
  simulador.rotas['GET /terminais-pos'] = () => resposta(200, { itens: [{ ...T1, destePosto: false, caixaAberto: 's1' }] });
  await abrirSessao(simulador);
  expect(await screen.findByRole('button', { name: 'Reforçar' })).toBeDisabled();
  expect(screen.getByRole('button', { name: 'Fechar o caixa' })).toBeEnabled();
});

it('o histórico filtra por estado e uma resposta lenta mostra que está a carregar', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['GET /caixa/sessoes'] = () => lenta.promessa;
  const utilizador = await abrirEm(simulador, 'Sessões de caixa');
  expect(await screen.findByText('A carregar…')).toBeVisible();
  simulador.rotas['GET /caixa/sessoes'] = () => resposta(200, { itens: [], total: 0 });
  await utilizador.selectOptions(screen.getByLabelText('Estado'), 'FECHADA');
  expect(await screen.findByText('Não há nada para mostrar.')).toBeVisible();
  expect(simulador.pedidos.at(-1)?.caminho).toBe('/caixa/sessoes?estado=FECHADA');
});

it('cria, altera e desactiva um Terminal POS e a recusa com caixa aberto explica-se', async () => {
  const simulador = servidor();
  simulador.rotas['POST /terminais-pos'] = () => resposta(201, T1);
  simulador.rotas['DELETE /terminais-pos/{id}/activacao'] = () => recusa('TERMINAL_COM_CAIXA_ABERTO', 409);
  const utilizador = await abrirEm(simulador, 'Terminais POS');
  await preencher(utilizador, { Código: ' T2 ', Nome: 'Caixa 2' });
  await utilizador.click(screen.getByRole('button', { name: 'Criar Terminal POS' }));
  await utilizador.click(screen.getByRole('button', { name: 'Desactivar Caixa 1' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.TERMINAL_COM_CAIXA_ABERTO);
  expect(corpos(simulador, '/terminais-pos')).toEqual([{ codigo: 'T2', nome: 'Caixa 2' }]);
});

it('define o armazém de que vende um Terminal POS', async () => {
  const simulador = servidor({ permissoes: [...TUDO, 'pos:configurar', 'pos:operar', 'inventario:ver'] });
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ CAIXA: 'ACTIVO', VENDAS_POS: 'ACTIVO', INVENTARIO: 'ACTIVO' }));
  simulador.rotas['GET /armazens'] = () =>
    resposta(200, { itens: [{ id: 'a1', codigo: 'SEDE', nome: 'Sede', activo: true }, { id: 'a2', codigo: 'PORTO', nome: 'Porto', activo: true }] });
  simulador.rotas['GET /pos/terminais/{id}/armazem'] = () => recusa('NAO_ENCONTRADO', 404);
  simulador.rotas['PUT /pos/terminais/{id}/armazem'] = () => resposta(204);
  const utilizador = await abrirEm(simulador, 'Terminais POS');
  await utilizador.click(await screen.findByRole('button', { name: 'Armazém de Caixa 1' }));
  const seccao = await screen.findByRole('region', { name: 'Armazém de Caixa 1' });
  expect(await within(seccao).findByText('Ainda não se disse de que armazém vende.')).toBeVisible();
  await utilizador.selectOptions(within(seccao).getByLabelText('Vende do armazém'), 'a2');
  await utilizador.click(within(seccao).getByRole('button', { name: 'Gravar o armazém' }));
  expect(await within(seccao).findByText('Armazém gravado.')).toBeVisible();
  expect(simulador.pedidos).toContainEqual(
    expect.objectContaining({ metodo: 'PUT', caminho: '/pos/terminais/t1/armazem', corpo: { armazem: 'a2' } }),
  );
});

it.each([
  ['Reforçar', 'Registar reforço', 'reforcos'],
  ['Fazer sangria', 'Registar sangria', 'sangrias'],
] as const)('%s: repetir depois de uma falha manda o mesmo id', async (abrirAccao, registar, rota) => {
  const simulador = servidor();
  simulador.rotas[`POST /caixa/sessoes/{id}/${rota}`] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await abrirSessao(simulador);
  await utilizador.click(screen.getByRole('button', { name: abrirAccao }));
  await preencher(utilizador, { 'Valor (MT)': '50', Motivo: 'Trocos' });
  await utilizador.click(screen.getByRole('button', { name: registar }));
  await screen.findByText(/Não se sabe/);
  await utilizador.click(screen.getByRole('button', { name: registar }));
  await screen.findByRole('alert');
  const [a, b] = corpos(simulador, `/caixa/sessoes/s1/${rota}`);
  expect(b?.id).toBe(a?.id);
});

it('uma abertura em dúvida que se vê feita não deixa o id para a abertura seguinte', async () => {
  const simulador = servidor({ sessao: null });
  let aberta = false;
  simulador.rotas['GET /terminais-pos'] = () => {
    const [pedido] = corpos(simulador, '/caixa/sessoes');
    return resposta(200, { itens: [aberta && pedido?.id ? { ...T1, caixaAberto: pedido.id } : T1] });
  };
  simulador.rotas['POST /caixa/sessoes'] = () => {
    aberta = true;
    return recusa('ERRO_INTERNO', 500);
  };
  const utilizador = await abrirEm(simulador, 'Sessões de caixa');
  const abrirCaixa = async () => {
    await preencher(utilizador, { 'Fundo inicial (MT)': '500' });
    await utilizador.click(screen.getByRole('button', { name: 'Abrir caixa' }));
  };
  const mudarDeEcra = async () => {
    await utilizador.click(screen.getByRole('link', { name: 'Início' }));
    await utilizador.click(screen.getByRole('link', { name: 'Sessões de caixa' }));
  };
  await abrirCaixa();
  await mudarDeEcra();
  expect(await screen.findByRole('link', { name: 'Ver o caixa aberto' })).toBeVisible();
  // Fechado entretanto, por outra pessoa.
  aberta = false;
  await mudarDeEcra();
  await abrirCaixa();
  await screen.findByRole('alert');
  const [a, b] = corpos(simulador, '/caixa/sessoes');
  expect(b?.id).not.toBe(a?.id);
});

const IMPULSO = 'aW1w';

async function sangrar(utilizador: ReturnType<typeof abrir>) {
  await utilizador.click(screen.getByRole('button', { name: 'Fazer sangria' }));
  await preencher(utilizador, { 'Valor (MT)': '50', Motivo: 'Depósito' });
  await utilizador.click(screen.getByRole('button', { name: 'Registar sangria' }));
}

it.each([
  ['Reforçar', 'Registar reforço', 'reforcos', 'Reforço registado.'],
  ['Fazer sangria', 'Registar sangria', 'sangrias', 'Sangria registada.'],
])('«%s» abre a gaveta com o impulso da resposta', async (abrirForm, registar, rota, feito) => {
  const simulador = servidor();
  simulador.rotas[`POST /caixa/sessoes/{id}/${rota}` as 'POST /caixa/sessoes/{id}/sangrias'] = () =>
    resposta(201, { ...ABERTA, abrirGaveta: IMPULSO });
  const utilizador = await abrirSessao(simulador);
  await utilizador.click(screen.getByRole('button', { name: abrirForm }));
  await preencher(utilizador, { 'Valor (MT)': '50', Motivo: 'Trocos' });
  await utilizador.click(screen.getByRole('button', { name: registar }));
  expect(await screen.findByText(feito)).toBeVisible();
  expect(simulador.impressos).toEqual([IMPULSO]);
});

it('a gaveta que não abre não desfaz a sangria, e o aviso fica ao mudar de ecrã', async () => {
  const simulador = servidor();
  simulador.falhaAoImprimir = 'IMPRESSORA_INACESSIVEL';
  simulador.rotas['POST /caixa/sessoes/{id}/sangrias'] = () => resposta(201, { ...ABERTA, abrirGaveta: IMPULSO });
  const utilizador = await abrirSessao(simulador);
  await sangrar(utilizador);
  expect(await screen.findByText('Sangria registada.')).toBeVisible();
  expect(await screen.findByRole('alert')).toHaveTextContent(/A gaveta não abriu\..*A operação ficou registada/);
  await utilizador.click(screen.getByRole('link', { name: 'Início' }));
  expect(screen.getByRole('alert')).toHaveTextContent('A gaveta não abriu.');
});

it('num Posto sem impressora, a gaveta avisa uma vez por sessão', async () => {
  const simulador = servidor();
  simulador.falhaAoImprimir = 'SEM_IMPRESSORA';
  simulador.rotas['POST /caixa/sessoes/{id}/sangrias'] = () => resposta(201, { ...ABERTA, abrirGaveta: IMPULSO });
  const utilizador = await abrirSessao(simulador);
  await sangrar(utilizador);
  const aviso = await screen.findByRole('alert');
  expect(aviso).toHaveTextContent('A gaveta não abriu.');
  // A operação seguinte não tira o aviso por fechar, nem o repete depois de fechado.
  await sangrar(utilizador);
  expect(screen.getByRole('alert')).toHaveTextContent('A gaveta não abriu.');
  await utilizador.click(screen.getByRole('button', { name: 'Fechar o aviso' }));
  await sangrar(utilizador);
  await screen.findByText('Sangria registada.');
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});

const terminada: Esquemas['SessaoDeCaixa'] = { ...ABERTA, estado: 'FECHADA', contado: '600.00', diferenca: '0.00' };

it('com o caixa aberto não há resumo para imprimir', async () => {
  await abrirSessao(servidor());
  expect(screen.queryByRole('button', { name: /resumo/i })).not.toBeInTheDocument();
});

it.each(['FECHADA', 'CANCELADA'] as const)('imprime o resumo de um caixa terminado (%s)', async (estado) => {
  const simulador = servidor();
  simulador.impressora = IMPRESSORA;
  simulador.rotas['GET /caixa/sessoes/{id}'] = () => resposta(200, { ...terminada, estado });
  simulador.rotas['POST /caixa/sessoes/{id}/resumo'] = () => resposta(200, { conteudo: 'cmVzdW1v' });
  const utilizador = await abrirSessao(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir o resumo' }));
  expect(await screen.findByText('Impresso.')).toBeVisible();
  expect(simulador.impressos).toEqual(['cmVzdW1v']);
  expect(corpos(simulador, '/caixa/sessoes/s1/resumo')).toEqual([{ colunas: 42, paginaDeCodigo: IMPRESSORA.paginaDeCodigo }]);
});

it('sem impressora, o resumo diz o que fazer', async () => {
  const simulador = servidor();
  simulador.rotas['GET /caixa/sessoes/{id}'] = () => resposta(200, terminada);
  const utilizador = await abrirSessao(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir o resumo' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Escolha-a no ecrã «Impressora».');
});

it('o aviso da gaveta fica no cabeçalho, fora do conteúdo', async () => {
  const simulador = servidor();
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  simulador.rotas['POST /caixa/sessoes/{id}/sangrias'] = () => resposta(201, { ...ABERTA, abrirGaveta: IMPULSO });
  const utilizador = await abrirSessao(simulador);
  await sangrar(utilizador);
  const aviso = await screen.findByRole('alert');
  expect(screen.getByRole('banner')).toContainElement(aviso);
});
