import { screen, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { Esquemas } from './servidor';
import { abrir, abrirArea, comSessao, entrar } from './testes/apoio';
import { comPermissoes } from './testes/dados';
import { daqui, modulos, OPERADOR, resposta, Simulador } from './testes/simulador';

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
