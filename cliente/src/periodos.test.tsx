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
  dedutivel: '8.00',
  regularizacoes: '-16.00',
  creditoAnterior: '100.00',
  saldo: '1652.80',
  semIvaDasCompras: true,
  lancamento: 'dddddddd-0000-0000-0000-000000000009',
  linhas: [
    { conta: '44331', taxa: '0.16', base: '11105.00', imposto: '1776.80' },
    { conta: '44331', taxa: '0', base: '750.00', imposto: '0.00' },
    { conta: '44341', imposto: '-16.00' },
    { conta: '4437', imposto: '1652.80' },
  ],
  em: '2027-03-02T08:00:00Z',
  ...QUEM,
};
const DECLARADO = { ...APURAMENTO, declaracao: { entregueEm: '2027-03-09', referencia: 'M-77/2027', ...QUEM, porNome: 'Rui Declara', em: '2027-03-10T06:30:00Z' } };
/** Estornado o primeiro, e apurado outra vez com mais um papel. */
const OUTRA_VEZ = { ...APURAMENTO, id: 'a0000000-0000-0000-0000-000000000002', versao: 2, liquidado: '1792.80', saldo: '1668.80' };
const FECHO: Esquemas['FechoDoPeriodo'] = {
  id: 'f0000000-0000-0000-0000-000000000001',
  versao: 1,
  apuramento: APURAMENTO.id,
  balancete: [
    { conta: '411', debitos: '5631.80', creditos: '0.00', saldo: '5731.80' },
    { conta: '711', debitos: '0.00', creditos: '4855.00', saldo: '4855.00' },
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
  expect(ecra.queryByRole('heading', { name: 'Fecho do mês' })).not.toBeInTheDocument();
});

it('o apuramento mostra as linhas, o saldo por extenso, quem o fez e o que não entra, e nunca diz «a pagar»', async () => {
  const { simulador } = servidor(APURADO);
  await abrirMes(simulador);
  const iva = regiao('Apuramento do IVA');
  expect(iva.getByText('Saldo').nextSibling).toHaveTextContent(/1\s?652,80 MT, a favor do Estado/);
  expect(iva.getByText('IVA dedutível').nextSibling).toHaveTextContent(/^8,00 MT$/);
  expect(iva.getAllByText('Regularizações')[0]?.nextSibling).toHaveTextContent(/^-16,00 MT$/);
  expect(iva.getByText('Crédito do mês anterior').nextSibling).toHaveTextContent(/^100,00 MT$/);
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

it.each([
  ['0.50', /^IVA das vendas, lançado sem documento.*Divergência: 0,50 MT/, /Há 0,50 MT de IVA lançado a mais do que o dos documentos: mostre-o ao contabilista/],
  ['-0.50', /^IVA das vendas, lançado sem documento.*Divergência: -0,50 MT/, /Há 0,50 MT de IVA lançado a menos do que o dos documentos: mostre-o ao contabilista/],
])('uma divergência de %s diz-se na linha do que se lançou sem documento, e explica-se', async (divergencia, linha, explicacao) => {
  const linhas = [
    { conta: '44331', taxa: '0.16', base: '100.00', imposto: '16.00' },
    { conta: '44331', imposto: divergencia, divergencia },
  ];
  await abrirMes(servidor({ ...APURADO, apuramento: { ...APURAMENTO, linhas } }).simulador);
  const iva = regiao('Apuramento do IVA');
  const [, primeira, segunda] = within(iva.getByRole('table', { name: 'Linhas do apuramento' })).getAllByRole('row');
  expect(primeira).toHaveTextContent(/^IVA liquidado nas vendas/);
  expect(primeira).not.toHaveTextContent(/Divergência/);
  expect(segunda).toHaveTextContent(linha);
  expect(iva.getByText(explicacao)).toBeVisible();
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
  expect(regiao('Apuramento do IVA').getByText('Declaração registada').nextSibling).toHaveTextContent(/10\/03\/27.*08:30.*por Rui Declara/);
  const fecho = regiao('Fecho do mês');
  expect(fecho.getByText('Fechado em').nextSibling).toHaveTextContent(/09\/03\/27.*12:00.*por Zeca Contas/);
  expect(fecho.getByText(/Não tem o custo das vendas/)).toBeVisible();
  expect(fecho.getByText(new RegExp(aceite))).toBeVisible();
  const linhas = within(fecho.getByRole('table', { name: 'Balancete guardado' })).getAllByRole('row');
  expect(linhas[1]).toHaveTextContent(/411.*5\s?631,80.*0,00.*5\s?731,80/);
  expect(linhas[2]).toHaveTextContent(/711.*0,00.*4\s?855,00.*4\s?855,00/);
  expect(linhas[2]).not.toHaveTextContent('-');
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
/** A pergunta só aparece depois de se pedir o mês outra vez, e tem o nome do botão. */
const perguntar = async (u: UserEvent, nome: string) => {
  await clicar(u, nome);
  await screen.findByRole('region', { name: nome });
};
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
  expect(screen.getByText(/já não entram documentos com data deste mês nem dos anteriores/)).toBeVisible();
  expect(screen.getByText(/Um mês anterior sem apuramento fica saltado/)).toBeVisible();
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
  await perguntar(utilizador, 'Estornar o apuramento');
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
  await perguntar(utilizador, 'Estornar o apuramento');
  await preencher(utilizador, { Motivo: 'engano' });
  await clicar(utilizador, 'Confirmar o estorno');
  await waitFor(() => expect(screen.getByLabelText('Motivo')).toHaveAccessibleDescription(expect.stringContaining(mensagem)));
  expect(screen.getByLabelText('Motivo')).toHaveValue('engano');
});

it('estornar com o IVA de um mês mais recente apurado: diz porquê e fecha o formulário', async () => {
  const { simulador } = servidor(APURADO, APURAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/estorno'] = () => recusa('PERIODO_SEGUINTE_APURADO', 409);
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Estornar o apuramento');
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
  await perguntar(utilizador, 'Registar a declaração');
  expect(screen.getByText(/É definitivo/)).toBeVisible();
  expect(screen.getByText(/O GestPro não entrega nada à AT/)).toBeVisible();
  await preencher(utilizador, { 'Entregue em': '2027-03-09', Referência: 'M-77/2027' });
  await clicar(utilizador, 'Confirmar a declaração');
  expect(await screen.findByText('Declaração registada.')).toHaveFocus();
  expect(enviados(simulador, '/iva/declaracao')).toEqual([{ apuramento: APURAMENTO.id, entregueEm: '2027-03-09', referencia: 'M-77/2027' }]);
  expect(screen.queryByRole('button', { name: 'Registar a declaração' })).not.toBeInTheDocument();
  const estornar = screen.getByRole('button', { name: 'Estornar o apuramento' });
  expect(estornar).toBeDisabled();
  expect(estornar).toHaveAccessibleDescription(MENSAGENS_ERRO.IVA_JA_DECLARADO);
});

it('uma declaração entregue antes de o mês acabar não se envia; a futura recusa-a o servidor, e diz-se no campo', async () => {
  const { simulador } = servidor(APURADO, DECLARAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/declaracao'] = () => recusa('PEDIDO_INVALIDO', 400);
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Registar a declaração');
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
  await perguntar(utilizador, 'Registar a declaração');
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

it.each([
  ['Apurar o IVA', {}],
  ['Fechar o mês', APURADO],
])('com o relógio atrasado, «%s» não se pode', async (nome, mes) => {
  const { simulador } = servidor(mes, [...APURAR, 'financas:fechar_periodo']);
  simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, relogioRecuado: true });
  await abrirMes(simulador);
  const botao = screen.getByRole('button', { name: nome });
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

it('antes de o mês acabar não se oferece a verificação: não servia para o fecho', async () => {
  vi.setSystemTime(new Date('2027-02-20T08:00:00Z'));
  await abrirMes(servidor({ impedimentos: [T('INTEGRIDADE_POR_VERIFICAR')] }, [...VER, 'faturacao:leitura']).simulador);
  const item = within(regiao(FALTA).getByRole('listitem'));
  expect(item.getByText(/Falta verificar as facturas/)).toBeVisible();
  expect(item.queryByRole('button', { name: 'Verificar agora' })).not.toBeInTheDocument();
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

const FECHAR = [...VER, 'financas:fechar_periodo'];
const REABRIR = [...VER, 'financas:periodo:reabrir'];
const PAPEIS = 'Há facturas em papel, com data deste mês, por registar?';
const responder = async (u: UserEvent, resposta: 'Sim' | 'Não') =>
  u.click(within(screen.getByRole('group', { name: PAPEIS })).getByRole('radio', { name: resposta }));
const corposDoFecho = (s: Simulador) => enviados(s, '/fecho') as Esquemas['NovoFecho'][];

/** Fecha como o servidor verdadeiro: o mesmo `id` devolve o fecho, e recusa-se se entretanto se reabriu. */
function comFecho(mes: Partial<Detalhe> = APURADO, permissoes = FECHAR) {
  const { simulador, estado } = servidor(mes, permissoes);
  const usados = new Set<string>();
  const fechar = (corpo: unknown) => {
    const { id, integridadeAceite } = corpo as Esquemas['NovoFecho'];
    if (usados.has(id) && estado.mes.fecho?.id !== id) return recusa('OPERACAO_JA_REGISTADA', 409);
    if (!usados.has(id)) estado.mes = { ...FECHADO, apuramento: estado.mes.apuramento, fecho: { ...FECHO, id, integridadeAceite }, impedimentos: [] };
    usados.add(id);
    return resposta<Detalhe>(201, estado.mes);
  };
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = ({ corpo }) => fechar(corpo);
  simulador.rotas['POST /contabilidade/periodos/{mes}/reabertura'] = () => {
    estado.mes = { ...APURADO, impedimentos: [], reabertura: { ...QUEM, em: '2027-03-10T07:00:00Z', motivo: 'Faltava um recebimento' } };
    return resposta(200, estado.mes);
  };
  return { simulador, estado, fechar };
}

it('antes de fechar lê-se o que o fecho não tem, e responde-se pelas facturas em papel', async () => {
  const { simulador } = comFecho();
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Fechar o mês');
  expect(screen.getByRole('heading', { name: 'Fechar fevereiro de 2027?' })).toHaveFocus();
  const pergunta = regiao('Fechar o mês');
  expect(pergunta.getByText(/não entra nenhum lançamento com data deste mês nem dos anteriores/)).toBeVisible();
  expect(pergunta.getByText(/Não tem o custo das vendas/)).toBeVisible();
  expect(pergunta.getByText(/Falta o IVA das compras/)).toBeVisible();
  const confirmar = pergunta.getByRole('button', { name: 'Confirmar o fecho' });
  expect(confirmar).toBeDisabled();
  expect(confirmar).toHaveAccessibleDescription(/Responda primeiro/);
  await responder(utilizador, 'Não');
  await clicar(utilizador, 'Confirmar o fecho');
  expect(await screen.findByText('Mês fechado. O balancete ficou guardado.')).toHaveFocus();
  expect(corposDoFecho(simulador)).toEqual([{ id: expect.stringMatching(/^[0-9a-f-]{36}$/) }]);
  expect(screen.getByRole('table', { name: 'Balancete guardado' })).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Fechar o mês' })).not.toBeInTheDocument();
});

it('com papéis por registar diz como se registam, e só fecha sem eles quem o disser', async () => {
  const { simulador } = comFecho(APURADO, [...FECHAR, 'faturacao:contingencia:registar']);
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Sim');
  const pergunta = regiao('Fechar o mês');
  expect(pergunta.getByText(/estorne o apuramento, registe-as e apure outra vez/)).toBeVisible();
  expect(pergunta.getByRole('link', { name: 'Registar factura de contingência' })).toBeVisible();
  expect(pergunta.getByRole('button', { name: 'Confirmar o fecho' })).toBeDisabled();
  await utilizador.click(pergunta.getByRole('checkbox', { name: /Fechar sem elas/ }));
  await clicar(utilizador, 'Confirmar o fecho');
  await screen.findByText(/^Mês fechado/);
});

it('com o IVA já declarado, os papéis já não entram e o fecho não se desfaz: diz as duas coisas', async () => {
  const utilizador = await abrirMes(comFecho({ ...APURADO, apuramento: DECLARADO }).simulador);
  await perguntar(utilizador, 'Fechar o mês');
  const pergunta = regiao('Fechar o mês');
  expect(pergunta.getByText(/já está declarado.*já não se reabre/)).toBeVisible();
  await responder(utilizador, 'Sim');
  expect(pergunta.getByText(/já não se podem registar com data deste mês. Fale com o contabilista/)).toBeVisible();
  expect(pergunta.queryByRole('link')).not.toBeInTheDocument();
});

it('com alguma coisa em falta não se fecha, e diz-se onde ver o quê', async () => {
  await abrirMes(comFecho({ impedimentos: [T('IVA_POR_APURAR')] }).simulador);
  const botao = screen.getByRole('button', { name: 'Fechar o mês' });
  expect(botao).toBeDisabled();
  expect(botao).toHaveAccessibleDescription(/Veja em «O que falta para fechar»/);
});

it('os impedimentos que vêm na recusa aparecem um a um, mesmo que já não se consiga pedir o mês', async () => {
  const { simulador } = comFecho();
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = () => {
    simulador.rotas['GET /contabilidade/periodos/{mes}'] = () => recusa('ERRO_INTERNO', 500);
    return resposta<Esquemas['Erro']>(409, {
      type: 'about:blank', title: '', status: 409, codigo: 'PERIODO_COM_IMPEDIMENTOS',
      impedimentos: [T('MES_ANTERIOR_ABERTO', { mes: '2027-01' }), T('CAIXA_ABERTO', { terminais: TERMINAIS })],
    });
  };
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Não');
  await clicar(utilizador, 'Confirmar o fecho');
  expect(await screen.findByText(MENSAGENS_ERRO.PERIODO_COM_IMPEDIMENTOS)).toBeVisible();
  const itens = regiao(FALTA).getAllByRole('listitem');
  expect(itens).toHaveLength(2);
  expect(itens[0]).toHaveTextContent(/janeiro de 2027 está por fechar/);
  expect(itens[1]).toHaveTextContent(/Balcão, Esplanada/);
  expect(screen.queryByRole('region', { name: 'Fechar o mês' })).not.toBeInTheDocument();
});

it('se a resposta do fecho se perder, repetir leva o mesmo id, mesmo saindo do ecrã', async () => {
  const { simulador, fechar } = comFecho();
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Não');
  await clicar(utilizador, 'Confirmar o fecho');
  expect(await screen.findByText(/Não se sabe se o mês ficou fechado. Repetir não o fecha duas vezes/)).toBeVisible();
  await clicar(utilizador, 'Confirmar o fecho');
  await waitFor(() => expect(corposDoFecho(simulador)).toHaveLength(2));

  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = ({ corpo }) => fechar(corpo);
  await utilizador.click(screen.getByRole('link', { name: 'Ver todos os meses' }));
  await utilizador.click(await screen.findByRole('link', { name: TITULO }));
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Não');
  await clicar(utilizador, 'Confirmar o fecho');
  await screen.findByText(/^Mês fechado/);
  const ids = corposDoFecho(simulador).map((c) => c.id);
  expect(ids).toHaveLength(3);
  expect(new Set(ids).size).toBe(1);
});

it('um fecho que afinal ficou feito, e depois se reabriu, não gasta o id no fecho seguinte', async () => {
  const { simulador, fechar } = comFecho(APURADO, [...FECHAR, ...REABRIR]);
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = ({ corpo }) => {
    fechar(corpo);
    simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = (pedido) => fechar(pedido.corpo);
    return Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  };
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Não');
  await clicar(utilizador, 'Confirmar o fecho');
  await screen.findByRole('table', { name: 'Balancete guardado' });
  await perguntar(utilizador, 'Reabrir o mês');
  await preencher(utilizador, { Motivo: 'Faltava um recebimento' });
  await clicar(utilizador, 'Confirmar a reabertura');
  await screen.findByText(/^Mês reaberto/);
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Não');
  await clicar(utilizador, 'Confirmar o fecho');
  expect(await screen.findByText(/^Mês fechado/)).toBeVisible();
  const [primeiro, segundo] = corposDoFecho(simulador).map((c) => c.id);
  expect(segundo).not.toBe(primeiro);
});

it('se outro reabriu o mês entretanto, a repetição não passa por fecho, e a tentativa seguinte leva outro id', async () => {
  const { simulador, fechar } = comFecho();
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = ({ corpo }) => {
    fechar(corpo);
    simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = (pedido) => fechar(pedido.corpo);
    // Fechou, e noutro Posto reabriram-no antes de este voltar a ver o mês.
    void simulador.rotas['POST /contabilidade/periodos/{mes}/reabertura']?.({ metodo: 'POST', caminho: '' }, MES);
    return Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  };
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Não');
  await clicar(utilizador, 'Confirmar o fecho');
  await screen.findByText(/Não se sabe se o mês ficou fechado/);
  await clicar(utilizador, 'Confirmar o fecho');
  expect(await screen.findByRole('alert')).toHaveTextContent(/o seu pedido tinha fechado este mês, mas entretanto foi reaberto/i);
  expect(screen.queryByText(MENSAGENS_ERRO.OPERACAO_JA_REGISTADA)).not.toBeInTheDocument();
  expect(screen.getByText('Última reabertura')).toBeVisible();
  expect(screen.queryByText(/^Mês fechado/)).not.toBeInTheDocument();
  await clicar(utilizador, 'Confirmar o fecho');
  await screen.findByText(/^Mês fechado/);
  const ids = corposDoFecho(simulador).map((c) => c.id);
  expect(ids[1]).toBe(ids[0]);
  expect(ids[2]).not.toBe(ids[0]);
});

it('com a verificação em falha, quem pode reabrir fecha com motivo, e só se o aceitar', async () => {
  const { simulador } = comFecho({ ...APURADO, impedimentos: [T('INTEGRIDADE_FALHADA')] }, [...FECHAR, ...REABRIR]);
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Não');
  const confirmar = screen.getByRole('button', { name: 'Confirmar o fecho' });
  expect(confirmar).toBeDisabled();
  expect(screen.queryByLabelText('Motivo para fechar assim')).not.toBeInTheDocument();
  await utilizador.click(screen.getByRole('checkbox', { name: /Aceito fechar com documentos que não batem certo/ }));
  await preencher(utilizador, { 'Motivo para fechar assim': ' Visto com o suporte em 9 de Março ' });
  await utilizador.click(confirmar);
  await screen.findByText(/^Mês fechado/);
  expect(corposDoFecho(simulador)).toEqual([{ id: expect.any(String), integridadeAceite: 'Visto com o suporte em 9 de Março' }]);
  expect(screen.getByText(/Fechou-se com documentos que não batiam certo. Motivo: Visto com o suporte/)).toBeVisible();
});

it('com a verificação em falha, quem só fecha não a pode aceitar', async () => {
  await abrirMes(comFecho({ ...APURADO, impedimentos: [T('INTEGRIDADE_FALHADA')] }).simulador);
  expect(screen.getByRole('button', { name: 'Fechar o mês' })).toBeDisabled();
  expect(regiao(FALTA).getByRole('listitem')).toHaveTextContent(/só fecha o mês quem também o pode reabrir/);
});

it('aceitar a verificação não deixa passar o resto que falte', async () => {
  const impedimentos = [T('SERIES_POR_CONFIRMAR'), T('INTEGRIDADE_FALHADA')];
  await abrirMes(comFecho({ ...APURADO, impedimentos }, [...FECHAR, ...REABRIR]).simulador);
  expect(screen.getByRole('button', { name: 'Fechar o mês' })).toBeDisabled();
});

it('reabrir pede motivo, diz que o IVA continua apurado, e mostra quem reabriu', async () => {
  const { simulador } = comFecho(FECHADO, REABRIR);
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Reabrir o mês');
  expect(screen.getByRole('heading', { name: 'Reabrir fevereiro de 2027?' })).toHaveFocus();
  expect(screen.getByText(/O IVA continua apurado.*é preciso também estornar o apuramento/)).toBeVisible();
  await preencher(utilizador, { Motivo: 'Faltava um recebimento' });
  await clicar(utilizador, 'Confirmar a reabertura');
  expect(await screen.findByText('Mês reaberto. O IVA continua apurado.')).toHaveFocus();
  expect(enviados(simulador, '/reabertura')).toEqual([{ motivo: 'Faltava um recebimento' }]);
  expect(screen.getByText('Última reabertura').nextSibling).toHaveTextContent(/por Ana Admin/);
});

it('com um mês mais recente fechado, reabrir é recusado e diz qual reabrir primeiro', async () => {
  const { simulador } = comFecho(FECHADO, REABRIR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/reabertura'] = () => recusa('PERIODO_SEGUINTE_FECHADO', 409);
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Reabrir o mês');
  await preencher(utilizador, { Motivo: 'Faltava um recebimento' });
  await clicar(utilizador, 'Confirmar a reabertura');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PERIODO_SEGUINTE_FECHADO);
});

it('um mês declarado não se reabre, e diz-se porquê; um fechado por arrasto nem o oferece', async () => {
  const { simulador, estado } = comFecho({ ...FECHADO, apuramento: DECLARADO }, REABRIR);
  const utilizador = await abrirMes(simulador);
  expect(screen.getByRole('button', { name: 'Reabrir o mês' })).toHaveAccessibleDescription(MENSAGENS_ERRO.IVA_JA_DECLARADO);
  estado.mes = { ...FECHADO, fecho: undefined, impedimentos: [] };
  await utilizador.click(screen.getByRole('link', { name: 'Ver todos os meses' }));
  await utilizador.click(await screen.findByRole('link', { name: TITULO }));
  await screen.findByText(/com o fecho de um mês mais recente/);
  await waitFor(() => expect(screen.queryByRole('button', { name: 'Reabrir o mês' })).not.toBeInTheDocument());
});

it.each([
  ['só consulta', VER, APURADO, []],
  ['só consulta', VER, FECHADO, []],
  ['financas:fechar_periodo', FECHAR, APURADO, ['Fechar o mês']],
  ['financas:fechar_periodo', FECHAR, FECHADO, []],
  ['financas:periodo:reabrir', REABRIR, APURADO, []],
  ['financas:periodo:reabrir', REABRIR, FECHADO, ['Reabrir o mês']],
  ['financas:iva:apurar, o do GESTOR', APURAR, APURADO, []],
] as const)('no fecho, com %s só se vê o que se pode fazer (%#)', async (_, permissoes, mes, esperado) => {
  await abrirMes(servidor(mes, [...permissoes]).simulador);
  expect(['Fechar o mês', 'Reabrir o mês'].filter((nome) => screen.queryByRole('button', { name: nome }))).toEqual(esperado);
});

it.each([
  ['fechar', APURADO, 'Fechar o mês'],
  ['reabrir', FECHADO, 'Reabrir o mês'],
] as const)('em Leitura não se pode %s, e diz-se porquê', async (_, mes, nome) => {
  const { simulador } = servidor(mes, [...FECHAR, ...REABRIR]);
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  await abrirMes(simulador);
  const botao = screen.getByRole('button', { name: nome });
  await waitFor(() => expect(botao).toHaveAccessibleDescription(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA));
  expect(botao).toBeDisabled();
});

it('os documentos do mês guardam-se daqui, com o aviso de que não é o ficheiro oficial', async () => {
  const { simulador } = servidor(FECHADO, [...VER, 'faturacao:exportar']);
  simulador.rotas['GET /faturacao/documentos-do-mes/csv'] = () => Promise.resolve({ estado: 200, corpo: { ficheiro: '/t/docs.csv' } });
  const utilizador = await abrirMes(simulador);
  expect(screen.getByText(/Não é\s+o ficheiro oficial da AT/)).toBeVisible();
  await clicar(utilizador, 'Guardar para o contabilista (CSV)');
  expect(await screen.findByText('Ficheiro guardado em /t/docs.csv')).toBeVisible();
  expect(simulador.pedidos.at(-1)?.caminho).toBe(`/faturacao/documentos-do-mes/csv?mes=${MES}`);
});

it('sem permissão de exportar não há documentos do mês', async () => {
  await abrirMes(servidor(FECHADO).simulador);
  expect(screen.queryByRole('button', { name: /Guardar para o contabilista/ })).not.toBeInTheDocument();
});

it('se a rede cair a meio do fecho, o que se respondeu fica, e repetir leva o mesmo id', async () => {
  const { simulador, fechar } = comFecho();
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = () => Promise.reject({ codigo: 'SERVIDOR_INACESSIVEL' });
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Não');
  await clicar(utilizador, 'Confirmar o fecho');
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = ({ corpo }) => fechar(corpo);
  await utilizador.click(within(await screen.findByRole('alertdialog', { name: 'Servidor indisponível' })).getByRole('button', { name: 'Tentar novamente' }));
  await clicar(utilizador, 'Confirmar o fecho');
  await screen.findByText(/^Mês fechado/);
  const [primeiro, segundo] = corposDoFecho(simulador).map((c) => c.id);
  expect(segundo).toBe(primeiro);
});

it('o mapa do IVA guarda-se num ficheiro, também em Leitura, e diz-se onde ficou', async () => {
  const { simulador } = servidor(APURADO);
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  simulador.rotas['GET /contabilidade/periodos/{mes}/iva/mapa'] = () => Promise.resolve({ estado: 200, corpo: { ficheiro: '/t/iva.csv' } });
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Guardar o mapa do IVA (CSV)');
  expect(await screen.findByText('Ficheiro guardado em /t/iva.csv')).toHaveFocus();
});

it('se o apuramento já tiver sido estornado, o mapa diz porque não sai, e sem apuramento não se oferece', async () => {
  const { simulador, estado } = servidor(APURADO);
  simulador.rotas['GET /contabilidade/periodos/{mes}/iva/mapa'] = () => {
    estado.mes = { ...ABERTO, impedimentos: [] };
    return Promise.resolve(recusa('PERIODO_NAO_APURADO', 409));
  };
  const utilizador = await abrirMes(simulador);
  await clicar(utilizador, 'Guardar o mapa do IVA (CSV)');
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PERIODO_NAO_APURADO);
  expect(screen.queryByRole('button', { name: 'Guardar o mapa do IVA (CSV)' })).not.toBeInTheDocument();
});

it.each([
  ['Registar a declaração', APURADO],
  ['Estornar o apuramento', APURADO],
  ['Fechar o mês', APURADO],
  ['Reabrir o mês', FECHADO],
] as const)('«%s» pede o mês outra vez, e a confirmação mostra o que veio', async (nome, mes) => {
  const { simulador, estado } = servidor(mes, [...APURAR, ...DECLARAR, ...FECHAR, ...REABRIR]);
  const utilizador = await abrirMes(simulador);
  const antes = consultas(simulador);
  await perguntar(utilizador, nome);
  expect(consultas(simulador)).toBe(antes + 1);
  let pergunta = regiao(nome);
  expect(pergunta.getByText('Apuramento').nextSibling).toHaveTextContent(/^Versão 1, de 02\/03\/27.*10:00, por Ana Admin/);
  expect(pergunta.getByText('Saldo').nextSibling).toHaveTextContent(/1\s?652,80 MT, a favor do Estado/);
  expect(pergunta.getByText('Declaração').nextSibling).toHaveTextContent('Por registar');
  expect(pergunta.queryByText(/mudou/)).not.toBeInTheDocument();
  await clicar(utilizador, 'Voltar');

  estado.mes = { ...estado.mes, apuramento: OUTRA_VEZ };
  await perguntar(utilizador, nome);
  pergunta = regiao(nome);
  expect(pergunta.getByText(/Este mês mudou desde o que estava a ver/)).toBeVisible();
  expect(pergunta.getByText('Apuramento').nextSibling).toHaveTextContent(/^Versão 2/);
  expect(pergunta.getByText('Saldo').nextSibling).toHaveTextContent(/1\s?668,80 MT/);
});

it('fechar um mês já declarado mostra a declaração na confirmação', async () => {
  const utilizador = await abrirMes(comFecho({ ...APURADO, apuramento: DECLARADO }).simulador);
  await perguntar(utilizador, 'Fechar o mês');
  expect(regiao('Fechar o mês').getByText('Declaração').nextSibling).toHaveTextContent('Entregue em 09/03/2027, referência M-77/2027');
});

it('sem se conseguir pedir o mês outra vez, não se confirma nada', async () => {
  const { simulador } = servidor(APURADO, DECLARAR);
  const utilizador = await abrirMes(simulador);
  simulador.rotas['GET /contabilidade/periodos/{mes}'] = () => recusa('ERRO_INTERNO', 500);
  await clicar(utilizador, 'Registar a declaração');
  expect(await screen.findByText(/Não se conseguiu ver como está este mês agora/)).toBeVisible();
  expect(screen.queryByRole('region', { name: 'Registar a declaração' })).not.toBeInTheDocument();
});

it.each([
  ['Registar a declaração', APURADO, { ...APURADO, apuramento: DECLARADO }],
  ['Estornar o apuramento', APURADO, ABERTO],
  ['Fechar o mês', APURADO, { ...APURADO, impedimentos: [T('CAIXA_ABERTO', { terminais: TERMINAIS })] }],
  ['Reabrir o mês', FECHADO, APURADO],
] as const)('se entretanto já não se puder «%s», não se pergunta: diz-se que mudou', async (nome, antes, agora) => {
  const { simulador, estado } = servidor(antes, [...APURAR, ...DECLARAR, ...FECHAR, ...REABRIR]);
  const utilizador = await abrirMes(simulador);
  estado.mes = { impedimentos: [], ...agora } as Detalhe;
  await clicar(utilizador, nome);
  expect(await screen.findByRole('alert')).toHaveTextContent(/Este mês mudou desde o que estava a ver/);
  expect(screen.queryByRole('region', { name: nome })).not.toBeInTheDocument();
});

it('se o IVA se apurou outra vez antes de confirmar, mostra os valores novos, e só a confirmação seguinte os declara', async () => {
  const { simulador, estado } = servidor(APURADO, DECLARAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/declaracao'] = ({ corpo }) => {
    if ((corpo as Esquemas['NovaDeclaracaoDoIva']).apuramento === OUTRA_VEZ.id) {
      estado.mes = { ...APURADO, apuramento: { ...DECLARADO, ...OUTRA_VEZ }, impedimentos: [] };
      return resposta(200, estado.mes);
    }
    estado.mes = { ...APURADO, apuramento: OUTRA_VEZ, impedimentos: [] };
    return recusa('PERIODO_NAO_APURADO', 409);
  };
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Registar a declaração');
  await preencher(utilizador, { 'Entregue em': '2027-03-09', Referência: 'M-77/2027' });
  await clicar(utilizador, 'Confirmar a declaração');
  expect(await screen.findByRole('alert')).toHaveTextContent(/O IVA deste mês foi apurado outra vez.*A declaração não ficou registada/);
  const pergunta = regiao('Registar a declaração');
  expect(pergunta.getByText('Apuramento').nextSibling).toHaveTextContent(/^Versão 2/);
  expect(pergunta.getByText('Saldo').nextSibling).toHaveTextContent(/1\s?668,80 MT/);
  expect(screen.getByLabelText('Referência')).toHaveValue('M-77/2027');
  await clicar(utilizador, 'Confirmar a declaração');
  expect(await screen.findByText('Declaração registada.')).toHaveFocus();
  expect(enviados(simulador, '/iva/declaracao').map((c) => (c as Esquemas['NovaDeclaracaoDoIva']).apuramento)).toEqual([APURAMENTO.id, OUTRA_VEZ.id]);
});

it('o que se declara é o apuramento que a confirmação mostra, mesmo que o ecrã já tenha lido outro por trás', async () => {
  const { simulador, estado } = servidor(APURADO, DECLARAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/declaracao'] = () => recusa('PERIODO_NAO_APURADO', 409);
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Registar a declaração');
  estado.mes = { ...APURADO, apuramento: OUTRA_VEZ, impedimentos: [] };
  await clicar(utilizador, 'Ver outra vez o que falta');
  await waitFor(() => expect(regiao('Apuramento do IVA').getAllByText(/1\s?668,80 MT/).length).toBeGreaterThan(0));
  expect(regiao('Registar a declaração').getByText('Apuramento').nextSibling).toHaveTextContent(/^Versão 1/);
  await preencher(utilizador, { 'Entregue em': '2027-03-09', Referência: 'M-77/2027' });
  await clicar(utilizador, 'Confirmar a declaração');
  await screen.findByRole('alert');
  expect(enviados(simulador, '/iva/declaracao').map((c) => (c as Esquemas['NovaDeclaracaoDoIva']).apuramento)).toEqual([APURAMENTO.id]);
});

it('se outro declarou o IVA entretanto, a confirmação do fecho diz que o mês mudou', async () => {
  const { simulador, estado } = comFecho(APURADO);
  const utilizador = await abrirMes(simulador);
  estado.mes = { ...estado.mes, apuramento: DECLARADO };
  await perguntar(utilizador, 'Fechar o mês');
  const pergunta = regiao('Fechar o mês');
  expect(pergunta.getByText(/Este mês mudou desde o que estava a ver/)).toBeVisible();
  expect(pergunta.getByText('Declaração').nextSibling).toHaveTextContent('Entregue em 09/03/2027, referência M-77/2027');
});

it('se o apuramento se estornou antes de confirmar, diz-se, e já não há o que declarar', async () => {
  const { simulador, estado } = servidor(APURADO, DECLARAR);
  simulador.rotas['POST /contabilidade/periodos/{mes}/iva/declaracao'] = () => {
    estado.mes = { ...ABERTO, impedimentos: [] };
    return recusa('PERIODO_NAO_APURADO', 409);
  };
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Registar a declaração');
  await preencher(utilizador, { 'Entregue em': '2027-03-09', Referência: 'M-77/2027' });
  await clicar(utilizador, 'Confirmar a declaração');
  expect(await screen.findByRole('alert')).toHaveTextContent(/O apuramento que viu foi estornado.*A declaração não ficou registada/);
  expect(screen.queryByRole('region', { name: 'Registar a declaração' })).not.toBeInTheDocument();
});

it('se o mês já foi reaberto e fechado outra vez por outro, a repetição di-lo na mesma', async () => {
  const { simulador, estado } = comFecho();
  const fechar = () => {
    estado.mes = { ...FECHADO, impedimentos: [] };
    return recusa('OPERACAO_JA_REGISTADA', 409);
  };
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = () => fechar();
  const utilizador = await abrirMes(simulador);
  await perguntar(utilizador, 'Fechar o mês');
  await responder(utilizador, 'Não');
  await clicar(utilizador, 'Confirmar o fecho');
  expect(await screen.findByRole('alert')).toHaveTextContent(/entretanto foi reaberto/);
  expect(screen.getByRole('table', { name: 'Balancete guardado' })).toBeVisible();
});

it('uma recusa do fecho não apaga o motivo que se escreveu', async () => {
  const { simulador } = comFecho({ ...APURADO, impedimentos: [T('INTEGRIDADE_FALHADA')] }, [...FECHAR, ...REABRIR]);
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = () => recusa('PERIODO_COM_IMPEDIMENTOS', 409);
  const utilizador = await abrirMes(simulador);
  const aceitar = async () => {
    await perguntar(utilizador, 'Fechar o mês');
    await responder(utilizador, 'Não');
    await utilizador.click(screen.getByRole('checkbox', { name: /Aceito fechar/ }));
  };
  await aceitar();
  await preencher(utilizador, { 'Motivo para fechar assim': 'Visto com o suporte' });
  await clicar(utilizador, 'Confirmar o fecho');
  await screen.findByRole('alert');
  await aceitar();
  expect(screen.getByLabelText('Motivo para fechar assim')).toHaveValue('Visto com o suporte');
});

it.each([
  ['fechado', FECHADO],
  ['saltado', { ...ABERTO, estado: 'FECHADO', saltado: true } as Periodo],
])('num mês %s não se lê que o mês ainda pode mudar', async (_, mes) => {
  await abrirMes(servidor(mes, [...VER, 'faturacao:exportar']).simulador);
  const documentos = regiao('Documentos do mês');
  expect(documentos.queryByText(/O mês ainda pode mudar/)).not.toBeInTheDocument();
  expect(documentos.getByText(/Enquanto o mês estiver fechado, os documentos dele não mudam/)).toBeVisible();
});

it('num mês por fechar lê-se que ainda pode mudar', async () => {
  await abrirMes(servidor(APURADO, [...VER, 'faturacao:exportar']).simulador);
  expect(regiao('Documentos do mês').getByText(/O mês ainda pode mudar/)).toBeVisible();
});
