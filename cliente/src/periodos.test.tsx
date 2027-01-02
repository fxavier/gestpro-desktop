import { screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { UserEvent } from '@testing-library/user-event';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, abrirArea, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { adiada, daqui, LICENCA_VALIDA, modulos, OPERADOR, recusa, resposta, Simulador } from './testes/simulador';

type Periodo = Esquemas['Periodo'];
type Detalhe = Esquemas['PeriodoComImpedimentos'];

const AREA = 'IVA e fecho do mês';
const MES = '2027-02';
const TITULO = 'Fevereiro de 2027';
const VER = ['financas:iva:mapas'];
const QUEM = { por: '11111111-1111-1111-1111-111111111111', porNome: 'Ana Admin' };

const APURAMENTO: Esquemas['ApuramentoDoIva'] = {
  id: 'a0000000-0000-0000-0000-000000000001',
  versao: 1,
  liquidado: '1776.80',
  dedutivel: '0.00',
  regularizacoes: '-16.00',
  creditoAnterior: '100.00',
  saldo: '1660.80',
  semIvaDasCompras: true,
  lancamento: 'dddddddd-0000-0000-0000-000000000009',
  linhas: [
    { conta: '44331', taxa: '0.16', base: '11105.00', imposto: '1776.80' },
    { conta: '44331', taxa: '0', base: '750.00', imposto: '0.00' },
    { conta: '44341', imposto: '-16.00' },
    { conta: '4437', imposto: '1660.80' },
  ],
  em: '2027-03-02T08:00:00Z',
  ...QUEM,
};
const DECLARADO = { ...APURAMENTO, declaracao: { entregueEm: '2027-03-09', referencia: 'M-77/2027' } };
const FECHO: Esquemas['FechoDoPeriodo'] = {
  id: 'f0000000-0000-0000-0000-000000000001',
  versao: 1,
  apuramento: APURAMENTO.id,
  balancete: [
    { conta: '411', debitos: '5631.80', creditos: '0.00', saldo: '5731.80' },
    { conta: '711', debitos: '0.00', creditos: '4855.00', saldo: '-4855.00' },
  ],
  semCustoDasVendas: true,
  em: '2027-03-09T10:00:00Z',
  ...QUEM,
  porNome: 'Zeca Contas',
};
const ABERTO: Periodo = { mes: MES, estado: 'ABERTO', saltado: false };
const APURADO: Periodo = { mes: MES, estado: 'IVA_APURADO', saltado: false, apuramento: APURAMENTO };
const FECHADO: Periodo = { mes: MES, estado: 'FECHADO', saltado: false, apuramento: APURAMENTO, fecho: FECHO };

// Em Março: Fevereiro já acabou.
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2027-03-10T08:00:00Z') });
});
afterEach(() => {
  vi.useRealTimers();
});

/** O servidor com este mês; `estado.mes` é o que ele tem a seguir. */
function servidor(mes: Partial<Detalhe> = {}, permissoes: string[] = VER) {
  const simulador = new Simulador();
  const estado = { mes: { ...ABERTO, impedimentos: [], ...mes } as Detalhe };
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO', CAIXA: 'ACTIVO' }));
  simulador.rotas['GET /contabilidade/periodos'] = () => resposta(200, [estado.mes]);
  simulador.rotas['GET /contabilidade/periodos/{mes}'] = (_, qual) => resposta(200, { ...estado.mes, mes: qual });
  comSessao(simulador, comPermissoes(permissoes));
  return { simulador, estado };
}

async function abrirMes(simulador: Simulador) {
  const utilizador = await abrirArea(simulador, AREA);
  await utilizador.click(await screen.findByRole('link', { name: TITULO }));
  expect(await screen.findByRole('heading', { level: 1, name: TITULO })).toHaveFocus();
  await screen.findByRole('region', { name: 'Apuramento do IVA' });
  return utilizador;
}

const regiao = (nome: string) => within(screen.getByRole('region', { name: nome }));

it('a lista diz de cada mês o estado e se está declarado', async () => {
  const { simulador } = servidor();
  simulador.rotas['GET /contabilidade/periodos'] = () =>
    resposta(200, [
      { ...ABERTO, mes: '2027-03' },
      APURADO,
      { ...FECHADO, mes: '2027-01', apuramento: DECLARADO },
      { mes: '2026-12', estado: 'FECHADO', saltado: true },
      { ...FECHADO, mes: '2026-11', fecho: undefined },
    ]);
  await abrirArea(simulador, AREA);
  const linhas = within(await screen.findByRole('table', { name: 'Meses' })).getAllByRole('row');
  expect(linhas[1]).toHaveTextContent(/Março de 2027.*Aberto/);
  expect(linhas[2]).toHaveTextContent(/Fevereiro de 2027.*IVA apurado.*Por declarar/);
  expect(linhas[3]).toHaveTextContent(/Janeiro de 2027.*Fechado.*Declarado, entregue em 09\/03\/2027/);
  expect(linhas[4]).toHaveTextContent(/Dezembro de 2026.*Fechado.*Mês saltado: o IVA de um mês mais recente já está apurado/);
  expect(linhas[5]).toHaveTextContent(/Novembro de 2026.*Fechado.*com o fecho de um mês mais recente/);
});

it('um mês sem movimento, que não vem na lista, também se abre', async () => {
  const { simulador } = servidor();
  simulador.rotas['GET /contabilidade/periodos'] = () => resposta(200, []);
  const utilizador = await abrirArea(simulador, AREA);
  expect(await screen.findByText(/Ainda não há nenhum mês com movimentos/)).toBeVisible();
  const campo = screen.getByLabelText('Mês');
  await utilizador.clear(campo);
  await utilizador.click(screen.getByRole('button', { name: 'Abrir o mês' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Indique o mês (AAAA-MM).');
  await utilizador.type(campo, '2026-08');
  await utilizador.click(screen.getByRole('button', { name: 'Abrir o mês' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Agosto de 2026' })).toHaveFocus();
  expect(await screen.findByText('Aberto')).toBeVisible();
  expect(simulador.pedidos.some((p) => p.caminho === '/contabilidade/periodos/2026-08')).toBe(true);
});

it('um mês saltado aparece fechado, com a razão por extenso e sem nada para fazer', async () => {
  const todas = [...VER, 'financas:iva:apurar', 'financas:iva:declarar', 'financas:fechar_periodo', 'financas:periodo:reabrir'];
  const { simulador } = servidor({ estado: 'FECHADO', saltado: true }, todas);
  await abrirMes(simulador);
  const ecra = within(screen.getByRole('main'));
  expect(ecra.getByText('Fechado')).toBeVisible();
  expect(ecra.getByText(/Mês saltado: o IVA de um mês mais recente já está apurado.*não se apura nem se fecha/)).toBeVisible();
  expect(ecra.queryByRole('button', { name: /Apurar|Estornar|declaração|Fechar|Reabrir/ })).not.toBeInTheDocument();
});

it('o apuramento mostra as linhas, o saldo por extenso, quem o fez e o que não entra, e nunca diz «a pagar»', async () => {
  const { simulador } = servidor(APURADO);
  await abrirMes(simulador);
  const iva = regiao('Apuramento do IVA');
  expect(iva.getByText('Saldo').nextSibling).toHaveTextContent(/1\s?660,80 MT, a favor do Estado/);
  expect(iva.getByText('Apurado').nextSibling).toHaveTextContent(/02\/03\/27.*10:00.*por Ana Admin/);
  expect(iva.getByText(/Não entra o IVA das compras/)).toBeVisible();
  const linhas = within(iva.getByRole('table', { name: 'Linhas do apuramento' })).getAllByRole('row');
  expect(linhas).toHaveLength(4);
  expect(linhas[1]).toHaveTextContent(/IVA liquidado nas vendas.*44331.*16%.*11\s?105,00.*1\s?776,80/);
  expect(linhas[3]).toHaveTextContent(/Regularizações.*44341.*-16,00/);
  expect(screen.getByRole('main')).not.toHaveTextContent(/a pagar/i);
});

it.each([
  ['-96.00', /^96,00 MT, a favor da empresa/],
  ['0.00', /^0,00 MT: nada a favor do Estado nem da empresa/],
])('um saldo de %s diz de quem é', async (saldo, texto) => {
  await abrirMes(servidor({ ...APURADO, apuramento: { ...APURAMENTO, saldo } }).simulador);
  expect(regiao('Apuramento do IVA').getByText('Saldo').nextSibling).toHaveTextContent(texto);
});

it('uma divergência nas linhas mostra-se e explica-se', async () => {
  const linhas = [{ conta: '44331', taxa: '0.16', base: '100.00', imposto: '16.50', divergencia: '0.50' }];
  await abrirMes(servidor({ ...APURADO, apuramento: { ...APURAMENTO, linhas } }).simulador);
  const iva = regiao('Apuramento do IVA');
  expect(iva.getByRole('columnheader', { name: 'Divergência (MT)' })).toBeVisible();
  expect(iva.getByText(/mostre-a ao contabilista/)).toBeVisible();
});

it('do apuramento vai-se ao lançamento dele, só com permissão', async () => {
  const { simulador } = servidor(APURADO, [...VER, 'financas:ver']);
  await abrirMes(simulador);
  expect(regiao('Apuramento do IVA').getByRole('link', { name: 'Ver o lançamento' })).toBeVisible();
});

it('a declaração e o fecho mostram-se com o balancete gravado, quem fechou e o que o fecho não tem', async () => {
  const aceite = 'Documento de teste, visto pelo suporte';
  await abrirMes(servidor({ ...FECHADO, apuramento: DECLARADO, fecho: { ...FECHO, integridadeAceite: aceite } }).simulador);
  expect(regiao('Apuramento do IVA').getByText('Declaração').nextSibling).toHaveTextContent('Entregue em 09/03/2027, referência M-77/2027');
  const fecho = regiao('Fecho do mês');
  expect(fecho.getByText('Fechado em').nextSibling).toHaveTextContent(/09\/03\/27.*12:00.*por Zeca Contas/);
  expect(fecho.getByText(/Não tem o custo das vendas/)).toBeVisible();
  expect(fecho.getByText(new RegExp(aceite))).toBeVisible();
  const linhas = within(fecho.getByRole('table', { name: 'Balancete guardado' })).getAllByRole('row');
  expect(linhas[1]).toHaveTextContent(/411.*5\s?631,80.*0,00.*5\s?731,80/);
  expect(linhas[2]).toHaveTextContent(/711.*-4\s?855,00/);
});

it('a última reabertura diz quem, quando e porquê', async () => {
  const reabertura = { ...QUEM, em: '2027-03-09T12:00:00Z', motivo: 'Faltava um recebimento' };
  await abrirMes(servidor({ ...APURADO, reabertura }).simulador);
  const fecho = regiao('Fecho do mês');
  expect(fecho.getByText('Última reabertura').nextSibling).toHaveTextContent(/09\/03\/27.*14:00.*por Ana Admin/);
  expect(fecho.getByText('Faltava um recebimento')).toBeVisible();
});

it('sem a permissão dos mapas não está no menu', async () => {
  const { simulador } = servidor({}, ['financas:relatorios:leitura']);
  await entrar(abrir(simulador));
  await screen.findByRole('link', { name: 'Balancete' });
  expect(screen.queryByRole('link', { name: AREA })).not.toBeInTheDocument();
});

it('quem só vende não o tem no menu, embora o papel traga a permissão', async () => {
  const { simulador } = servidor();
  comSessao(simulador, { ...OPERADOR, permissoes: [...VER, 'clientes:ver'] });
  await entrar(abrir(simulador));
  await screen.findByRole('link', { name: 'Clientes' });
  expect(screen.queryByRole('link', { name: AREA })).not.toBeInTheDocument();
});

it('por PIN não há nada disto', async () => {
  const { simulador } = servidor();
  const quem = comPermissoes([...VER, 'caixa:leitura']);
  simulador.rotas['GET /sessao/operadores'] = () => resposta(200, { itens: [{ id: quem.id, nome: quem.nome }] });
  simulador.rotas['POST /sessao/pin'] = () => resposta(201, { testemunho: 'por-pin', expiraEm: daqui(12), utilizador: quem });
  const utilizador = abrir(simulador);
  await utilizador.click(await screen.findByRole('button', { name: `Entrar com PIN: ${quem.nome}` }));
  await utilizador.type(screen.getByLabelText('PIN'), '2580');
  await utilizador.click(screen.getByRole('button', { name: 'Entrar com o PIN' }));
  await screen.findByRole('link', { name: 'Sessões de caixa' });
  expect(screen.queryByRole('link', { name: AREA })).not.toBeInTheDocument();
  expect(simulador.pedidos.some((p) => p.caminho.startsWith('/contabilidade'))).toBe(false);
});

const APURAR = [...VER, 'financas:iva:apurar'];
const DECLARAR = [...VER, 'financas:iva:declarar'];
const clicar = async (u: UserEvent, nome: string) => u.click(await screen.findByRole('button', { name: nome }));
const enviados = (s: Simulador, caminho: string) =>
  s.pedidos.filter((p) => p.metodo === 'POST' && p.caminho === `/contabilidade/periodos/${MES}${caminho}`).map((p) => p.corpo);
const consultas = (s: Simulador) => s.pedidos.filter((p) => p.caminho === `/contabilidade/periodos/${MES}`).length;

it('apurar mostra logo o apuramento, e antes avisa das facturas em papel', async () => {
  const { simulador, estado } = servidor({}, APURAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva'] = () => {
    estado.mes = { ...APURADO, impedimentos: [] };
    return resposta(201, APURAMENTO);
  };
  const utilizador = await abrirMes(simulador);
  expect(screen.getByText(/Registe primeiro as facturas em papel com data deste mês/)).toBeVisible();
  await clicar(utilizador, 'Apurar o IVA');
  expect(await screen.findByText('IVA apurado. Confira as linhas e o saldo.')).toHaveFocus();
  expect(screen.getByRole('table', { name: 'Linhas do apuramento' })).toBeVisible();
  expect(enviados(simulador, '/iva')).toHaveLength(1);
});

it('dois cliques em apurar dão um só pedido', async () => {
  const { simulador } = servidor({}, APURAR);
  const { promessa, entregar } = adiada();
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva'] = () => promessa;
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Apurar o IVA');
  await clicar(utilizador, 'Apurar o IVA');
  entregar(resposta(201, APURAMENTO));
  await screen.findByText(/IVA apurado\. Confira/);
  expect(enviados(simulador, '/iva')).toHaveLength(1);
});

it('com um mês anterior por apurar, a recusa diz qual e leva lá', async () => {
  const { simulador } = servidor({}, APURAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva'] = () =>
    resposta<Esquemas['Erro']>(409, { type: 'about:blank', title: '', status: 409, codigo: 'PERIODO_ANTERIOR_POR_APURAR', detalhes: { mes: '2026-12' } });
  const utilizador = await abrirMes(simulador);
  const antes = consultas(simulador);
  await clicar(utilizador, 'Apurar o IVA');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PERIODO_ANTERIOR_POR_APURAR);
  expect(screen.getByRole('alert')).toHaveFocus();
  expect(consultas(simulador)).toBeGreaterThan(antes);
  await utilizador.click(screen.getByRole('link', { name: 'Abrir dezembro de 2026' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Dezembro de 2026' })).toHaveFocus();
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});

it('se outro já tiver apurado, diz-se, e o ecrã mostra o que ele fez', async () => {
  const { simulador, estado } = servidor({}, APURAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva'] = () => {
    estado.mes = { ...APURADO, impedimentos: [] };
    return recusa('PERIODO_JA_APURADO', 409);
  };
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Apurar o IVA');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PERIODO_JA_APURADO);
  expect(await screen.findByRole('table', { name: 'Linhas do apuramento' })).toBeVisible();
});

it('estornar pede o motivo e confirmação, e o mês fica aberto', async () => {
  const { simulador, estado } = servidor(APURADO, APURAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/estorno'] = () => {
    estado.mes = { ...ABERTO, impedimentos: [] };
    return resposta(200, estado.mes);
  };
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Estornar o apuramento');
  expect(screen.getByRole('heading', { name: 'Estornar o apuramento de fevereiro de 2027?' })).toHaveFocus();
  expect(enviados(simulador, '/iva/estorno')).toEqual([]);
  await preencher(utilizador, { Motivo: '  Faltava uma factura em papel ' });
  await clicar(utilizador, 'Confirmar o estorno');
  expect(await screen.findByText(/^Apuramento estornado\./)).toHaveFocus();
  expect(enviados(simulador, '/iva/estorno')).toEqual([{ motivo: 'Faltava uma factura em papel' }]);
  expect(screen.getByText('O IVA deste mês não está apurado.')).toBeVisible();
  expect(screen.queryByLabelText('Motivo')).not.toBeInTheDocument();
});

it('um motivo curto demais fica no campo, com o que se escreveu', async () => {
  const { simulador } = servidor(APURADO, APURAR);
  const mensagem = 'Tem de ter entre 10 e 500 caracteres.';
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/estorno'] = () => recusa('PEDIDO_INVALIDO', 400, { motivo: mensagem });
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Estornar o apuramento');
  await preencher(utilizador, { Motivo: 'engano' });
  await clicar(utilizador, 'Confirmar o estorno');
  await waitFor(() => expect(screen.getByLabelText('Motivo')).toHaveAccessibleDescription(expect.stringContaining(mensagem)));
  expect(screen.getByLabelText('Motivo')).toHaveValue('engano');
});

it('estornar com o IVA de um mês mais recente apurado: diz porquê e fecha o formulário', async () => {
  const { simulador } = servidor(APURADO, APURAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/estorno'] = () => recusa('PERIODO_SEGUINTE_APURADO', 409);
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Estornar o apuramento');
  await preencher(utilizador, { Motivo: 'Faltava uma factura' });
  const antes = consultas(simulador);
  await clicar(utilizador, 'Confirmar o estorno');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PERIODO_SEGUINTE_APURADO);
  expect(screen.queryByLabelText('Motivo')).not.toBeInTheDocument();
  expect(consultas(simulador)).toBeGreaterThan(antes);
});

it('declarar diz que é definitivo, e depois já não se estorna', async () => {
  const { simulador, estado } = servidor(APURADO, [...DECLARAR, ...APURAR]);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/declaracao'] = () => {
    estado.mes = { ...APURADO, apuramento: DECLARADO, impedimentos: [] };
    return resposta(200, estado.mes);
  };
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Registar a declaração');
  expect(screen.getByText(/É definitivo/)).toBeVisible();
  expect(screen.getByText(/O GestPro não entrega nada à AT/)).toBeVisible();
  await preencher(utilizador, { 'Entregue em': '2027-03-09', Referência: 'M-77/2027' });
  await clicar(utilizador, 'Confirmar a declaração');
  expect(await screen.findByText('Declaração registada.')).toHaveFocus();
  expect(enviados(simulador, '/iva/declaracao')).toEqual([{ entregueEm: '2027-03-09', referencia: 'M-77/2027' }]);
  expect(screen.queryByRole('button', { name: 'Registar a declaração' })).not.toBeInTheDocument();
  const estornar = screen.getByRole('button', { name: 'Estornar o apuramento' });
  expect(estornar).toBeDisabled();
  expect(estornar).toHaveAccessibleDescription(MENSAGENS_ERRO.IVA_JA_DECLARADO);
});

it('uma declaração entregue antes de o mês acabar não se envia; a futura recusa-a o servidor, e diz-se no campo', async () => {
  const { simulador } = servidor(APURADO, DECLARAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/declaracao'] = () => recusa('PEDIDO_INVALIDO', 400);
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Registar a declaração');
  await preencher(utilizador, { 'Entregue em': '2027-02-27', Referência: 'M-77/2027' });
  await clicar(utilizador, 'Confirmar a declaração');
  const erro = /Indique um dia entre 28\/02\/2027 e hoje/;
  await waitFor(() => expect(screen.getByLabelText('Entregue em')).toHaveAccessibleDescription(expect.stringMatching(erro)));
  expect(enviados(simulador, '/iva/declaracao')).toEqual([]);
  await preencher(utilizador, { 'Entregue em': '2027-03-11' });
  await clicar(utilizador, 'Confirmar a declaração');
  await waitFor(() => expect(enviados(simulador, '/iva/declaracao')).toHaveLength(1));
  await waitFor(() => expect(screen.getByLabelText('Entregue em')).toHaveAccessibleDescription(expect.stringMatching(erro)));
});

it('uma declaração já registada por outro: diz-se e mostra-se a dele', async () => {
  const { simulador, estado } = servidor(APURADO, DECLARAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/declaracao'] = () => {
    estado.mes = { ...APURADO, apuramento: DECLARADO, impedimentos: [] };
    return recusa('IVA_JA_DECLARADO', 409);
  };
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Registar a declaração');
  await preencher(utilizador, { 'Entregue em': '2027-03-10', Referência: 'X' });
  await clicar(utilizador, 'Confirmar a declaração');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.IVA_JA_DECLARADO);
  expect(screen.getByText(/referência M-77\/2027/)).toBeVisible();
});

it('pode declarar-se depois do fecho', async () => {
  await abrirMes(servidor(FECHADO, DECLARAR).simulador);
  expect(await screen.findByRole('button', { name: 'Registar a declaração' })).toBeEnabled();
});

const ACCOES = ['Apurar o IVA', 'Estornar o apuramento', 'Registar a declaração'];
const visiveis = () => ACCOES.filter((nome) => screen.queryByRole('button', { name: nome }));

it.each([
  ['só consulta', VER, [], []],
  ['financas:iva:apurar', APURAR, ['Apurar o IVA'], ['Estornar o apuramento']],
  ['financas:iva:declarar', DECLARAR, [], ['Registar a declaração']],
] as const)('no IVA, com %s só se vê o que se pode fazer', async (_, permissoes, aberto, apurado) => {
  const { simulador, estado } = servidor({}, [...permissoes]);
  const utilizador = await abrirMes(simulador);
  expect(visiveis()).toEqual(aberto);
  estado.mes = { ...APURADO, impedimentos: [] };
  await utilizador.click(screen.getByRole('link', { name: 'Ver todos os meses' }));
  await utilizador.click(await screen.findByRole('link', { name: TITULO }));
  await screen.findByRole('table', { name: 'Linhas do apuramento' });
  expect(visiveis()).toEqual(apurado);
});

it('em Leitura consulta-se, e as acções dizem porque não se fazem', async () => {
  const { simulador } = servidor(APURADO, [...APURAR, ...DECLARAR]);
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await abrirMes(simulador);
  for (const nome of ['Estornar o apuramento', 'Registar a declaração']) {
    const botao = await screen.findByRole('button', { name: nome });
    await waitFor(() => expect(botao).toBeDisabled());
    expect(botao).toHaveAccessibleDescription(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA);
  }
  expect(screen.getByRole('table', { name: 'Linhas do apuramento' })).toBeVisible();
});

it('com o relógio atrasado não se apura', async () => {
  const { simulador } = servidor({}, APURAR);
  simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, relogioRecuado: true });
  await abrirMes(simulador);
  const botao = screen.getByRole('button', { name: 'Apurar o IVA' });
  await waitFor(() => expect(botao).toBeDisabled());
  expect(botao).toHaveAccessibleDescription(MENSAGENS_ERRO.RELOGIO_RECUADO);
});

it('um mês por acabar di-lo, e quem decide é o servidor', async () => {
  const { simulador } = servidor({}, APURAR);
  simulador.rotas['GET /contabilidade/periodos'] = () => resposta(200, []);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva'] = () => recusa('PERIODO_POR_TERMINAR', 409);
  const utilizador = await abrirArea(simulador, AREA);
  await clicar(utilizador, 'Abrir o mês');
  expect(await screen.findByText(/Este mês ainda não acabou: só se apura e se fecha depois de 31\/03\/2027/)).toBeVisible();
  await clicar(utilizador, 'Apurar o IVA');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PERIODO_POR_TERMINAR);
});

const FALTA = 'O que falta para fechar';
/** As permissões dos ecrãs a que os impedimentos levam. */
const LA = ['financas:relatorios:leitura', 'core_tenancy:ver', 'faturacao:leitura', 'caixa:leitura'];
const TERMINAIS = [
  { id: 't1', nome: 'Balcão' },
  { id: 't2', nome: 'Esplanada' },
];
const T = (codigo: Esquemas['Impedimento']['codigo'], dados: Esquemas['Impedimento']['dados'] = {}) => ({ codigo, dados });

it.each([
  ['IVA_POR_APURAR', T('IVA_POR_APURAR'), /O IVA deste mês está por apurar.*Apure-o em cima/, undefined],
  ['MES_ANTERIOR_ABERTO', T('MES_ANTERIOR_ABERTO', { mes: '2026-12' }), /O mês de dezembro de 2026 está por fechar.*Feche primeiro esse mês/, 'Abrir dezembro de 2026'],
  ['BALANCETE_DESEQUILIBRADO', T('BALANCETE_DESEQUILIBRADO'), /débitos e os créditos.*não são iguais.*contacte o suporte/, 'Ver o balancete do mês'],
  ['SERIES_POR_CONFIRMAR', T('SERIES_POR_CONFIRMAR'), /numeração está por confirmar.*administrador/, 'Ver a numeração'],
  ['INTEGRIDADE_POR_VERIFICAR', T('INTEGRIDADE_POR_VERIFICAR'), /Falta verificar as facturas e as notas.*depois de o mês acabar/, 'Ver a integridade das facturas'],
  ['INTEGRIDADE_FALHADA', T('INTEGRIDADE_FALHADA'), /Há facturas ou notas que não batem certo/, 'Ver a integridade das facturas'],
  ['CAIXA_ABERTO', T('CAIXA_ABERTO', { terminais: TERMINAIS }), /Há caixas abertos.*Balcão.*Esplanada.*Feche-os/, 'Ver as sessões de caixa'],
] as const)('%s diz-se por extenso, com o que fazer, e a ligação só para quem lá pode entrar', async (codigo, impedimento, texto, ligacao) => {
  const { simulador } = servidor({ impedimentos: [impedimento] }, [...APURAR, ...LA]);
  const utilizador = await abrirMes(simulador);
  const item = regiao(FALTA).getByRole('listitem');
  expect(item).toHaveTextContent(texto);
  expect(item).not.toHaveTextContent(codigo);
  if (!ligacao) return;
  await utilizador.click(within(item).getByRole('link', { name: ligacao }));
  await waitFor(() => expect(screen.queryByRole('heading', { level: 1, name: TITULO })).not.toBeInTheDocument());
});

it.each([
  ['BALANCETE_DESEQUILIBRADO', T('BALANCETE_DESEQUILIBRADO')],
  ['SERIES_POR_CONFIRMAR', T('SERIES_POR_CONFIRMAR')],
  ['INTEGRIDADE_POR_VERIFICAR', T('INTEGRIDADE_POR_VERIFICAR')],
  ['INTEGRIDADE_FALHADA', T('INTEGRIDADE_FALHADA')],
  ['CAIXA_ABERTO', T('CAIXA_ABERTO', { terminais: TERMINAIS })],
])('%s: sem permissão no outro ecrã não há ligação nem botão', async (_, impedimento) => {
  await abrirMes(servidor({ impedimentos: [impedimento] }).simulador);
  const item = within(regiao(FALTA).getByRole('listitem'));
  expect(item.queryByRole('link')).not.toBeInTheDocument();
  expect(item.queryByRole('button')).not.toBeInTheDocument();
});

it('quem não pode apurar lê a quem o pedir', async () => {
  await abrirMes(servidor({ impedimentos: [T('IVA_POR_APURAR')] }).simulador);
  expect(regiao(FALTA).getByRole('listitem')).toHaveTextContent(/Peça a quem o possa apurar/);
});

it('a verificação em falta faz-se daqui, e o que ela achar aparece logo', async () => {
  const { simulador, estado } = servidor({ ...APURADO, impedimentos: [T('INTEGRIDADE_POR_VERIFICAR')] }, [...VER, 'faturacao:leitura']);
  simulador.rotas['GET /faturas/integridade'] = () => {
    estado.mes = { ...estado.mes, impedimentos: [T('INTEGRIDADE_FALHADA')] };
    return resposta(200, { verificadas: 3, falhas: [{ numero: 'FAT/2027/000002', motivo: 'HASH_NAO_BATE' }] });
  };
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Verificar agora');
  expect(await screen.findByText(/^Verificação feita\./)).toHaveFocus();
  expect(regiao(FALTA).getByRole('listitem')).toHaveTextContent(/não batem certo/);
});

it('enquanto verifica, di-lo; e se falhar, diz porquê', async () => {
  const { simulador } = servidor({ ...APURADO, impedimentos: [T('INTEGRIDADE_POR_VERIFICAR')] }, [...VER, 'faturacao:leitura']);
  const { promessa, entregar } = adiada();
  simulador.rotas['GET /faturas/integridade'] = () => promessa;
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Verificar agora');
  expect(screen.getByText(/A verificar\. Com muitos documentos pode demorar/)).toHaveAttribute('role', 'status');
  entregar(recusa('ERRO_INTERNO', 500));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);
});

it('com a Faturação desligada não se oferece uma verificação que o servidor recusaria', async () => {
  const permissoes = [...VER, 'faturacao:leitura', 'core_tenancy:modulos:configurar'];
  const { simulador } = servidor({ ...APURADO, impedimentos: [T('INTEGRIDADE_POR_VERIFICAR')] }, permissoes);
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'DESLIGADO' }));
  await abrirMes(simulador);
  const item = regiao(FALTA).getByRole('listitem');
  expect(item).toHaveTextContent(/o Servidor também a faz sozinho/);
  expect(within(item).queryByRole('button')).not.toBeInTheDocument();
});

it('sem nada em falta di-lo, e num mês fechado não se fala disso', async () => {
  const { simulador, estado } = servidor(APURADO);
  const utilizador = await abrirMes(simulador);
  expect(regiao(FALTA).getByText('Não falta nada para fechar este mês.')).toBeVisible();
  estado.mes = { ...FECHADO, impedimentos: [] };
  await clicar(utilizador, 'Ver outra vez o que falta');
  await waitFor(() => expect(screen.queryByRole('region', { name: FALTA })).not.toBeInTheDocument());
});
