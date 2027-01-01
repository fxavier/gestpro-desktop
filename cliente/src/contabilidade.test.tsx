import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import type { Esquemas } from './servidor';
import { abrir, abrirArea, comSessao, entrar } from './testes/apoio';
import { comPermissoes, FACTURA } from './testes/dados';
import { modulos, OPERADOR, resposta, Simulador } from './testes/simulador';

const BALANCETE: Esquemas['Balancete'] = {
  contas: [
    { codigo: '411', nome: 'Clientes c/c', saldoAnterior: '100.00', debitos: '5631.80', creditos: '0.00', saldoActual: '5731.80' },
    { codigo: '711', nome: 'Vendas', saldoAnterior: '0.00', debitos: '0.00', creditos: '4855.00', saldoActual: '-4855.00' },
  ],
  totalDebitos: '5631.80',
  totalCreditos: '5631.80',
};
const LANCAMENTO: Esquemas['Lancamento'] = {
  id: FACTURA.lancamento,
  diario: 'VD',
  periodo: '2026-03',
  numero: '000001',
  data: '2026-03-10T22:30:00.000Z',
  historico: 'Factura FAT/2026/000001',
  valorTotal: '6381.80',
  partidas: [
    { conta: '411', nomeDaConta: 'Clientes c/c', lado: 'DEBITO', valor: '6381.80', historico: 'Cliente' },
    { conta: '711', nomeDaConta: 'Vendas', lado: 'CREDITO', valor: '5605.00', historico: 'Vendas' },
    { conta: '4433', nomeDaConta: 'IVA liquidado', lado: 'CREDITO', valor: '776.80', historico: 'IVA' },
  ],
};
const DA_CONTA: Esquemas['PaginaLancamentosDaConta'] = {
  itens: [
    { lancamento: FACTURA.lancamento, data: '2026-03-10T22:30:00.000Z', diario: 'VD', periodo: '2026-03', numero: '000001', historico: 'Cliente', lado: 'DEBITO', valor: '6381.80' },
  ],
  total: 51,
};
const VER = ['financas:relatorios:leitura', 'financas:ver', 'faturacao:ver'];

function servidor(quem = comPermissoes(VER)) {
  const simulador = new Simulador();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO' }));
  simulador.rotas['GET /contabilidade/balancete'] = () => resposta(200, BALANCETE);
  simulador.rotas['GET /contabilidade/lancamentos/{id}'] = () => resposta(200, LANCAMENTO);
  simulador.rotas['GET /contabilidade/contas/{codigo}/lancamentos'] = () => resposta(200, DA_CONTA);
  simulador.rotas['GET /faturas'] = () => resposta(200, { itens: [FACTURA], total: 1 });
  simulador.rotas['GET /faturas/{id}'] = () => resposta(200, FACTURA);
  simulador.rotas['GET /faturas/{id}/recebimentos'] = () => resposta(200, { itens: [] });
  comSessao(simulador, quem);
  return simulador;
}

const pedidos = (simulador: Simulador) => simulador.pedidos.map((p) => p.caminho).filter((c) => c.startsWith('/contabilidade/balancete'));

it('o balancete abre no mês corrente e volta a pedir-se quando o período muda', async () => {
  const simulador = servidor();
  const utilizador = await abrirArea(simulador, 'Balancete');
  const tabela = within(await screen.findByRole('table', { name: 'Balancete' }));
  expect(tabela.getByRole('row', { name: /411 Clientes/ })).toHaveTextContent(/5\s?731,80/);
  expect(tabela.getByRole('row', { name: /Totais/ })).toHaveTextContent(/5\s?631,80/);
  expect(pedidos(simulador)[0]).toMatch(/\?de=\d{4}-\d\d-01&ate=\d{4}-\d\d-\d\d$/);

  const de = screen.getByLabelText('De');
  await utilizador.clear(de);
  await utilizador.type(de, '2026-01-01');
  await screen.findByRole('table', { name: 'Balancete' });
  expect(pedidos(simulador).at(-1)).toMatch(/\?de=2026-01-01&ate=/);
});

it('do balancete vai-se à conta com o mesmo período, daí ao lançamento, e volta-se ao mesmo período', async () => {
  const simulador = servidor();
  const utilizador = await abrirArea(simulador, 'Balancete');
  const de = screen.getByLabelText('De');
  await utilizador.clear(de);
  await utilizador.type(de, '2026-01-01');
  const ate = screen.getByLabelText('Até');
  await utilizador.clear(ate);
  await utilizador.type(ate, '2026-03-31');
  await utilizador.click(await screen.findByRole('link', { name: '411 Clientes c/c' }));

  expect(await screen.findByRole('heading', { level: 1, name: 'Conta 411' })).toHaveFocus();
  expect(screen.getByText(/01\/01\/2026 a 31\/03\/2026/)).toBeVisible();
  const linha = within(await screen.findByRole('table', { name: 'Lançamentos da conta 411' })).getByRole('row', { name: /VD 2026-03\/000001/ });
  expect(linha).toHaveTextContent(/11\/03\/2026.*Cliente.*6\s?381,80/);
  const daConta = () => simulador.pedidos.map((p) => p.caminho).filter((c) => c.startsWith('/contabilidade/contas/'));
  expect(daConta()[0]).toBe('/contabilidade/contas/411/lancamentos?de=2026-01-01&ate=2026-03-31');
  await utilizador.click(screen.getByRole('button', { name: 'Página seguinte' }));
  await screen.findByText(/Página 2 de 2/);
  expect(daConta().at(-1)).toBe('/contabilidade/contas/411/lancamentos?de=2026-01-01&ate=2026-03-31&pagina=1');

  await utilizador.click(screen.getByRole('link', { name: 'Voltar ao balancete' }));
  expect(await screen.findByLabelText('De')).toHaveValue('2026-01-01');
  expect(screen.getByLabelText('Até')).toHaveValue('2026-03-31');

  await utilizador.click(await screen.findByRole('link', { name: '411 Clientes c/c' }));
  await utilizador.click(await screen.findByRole('link', { name: 'VD 2026-03/000001' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Lançamento VD 2026-03/000001' })).toHaveFocus();
});

it('no menu, «Balancete» volta ao mês corrente', async () => {
  const simulador = servidor();
  const utilizador = await abrirArea(simulador, 'Balancete');
  await screen.findByRole('table', { name: 'Balancete' });
  const deHoje = screen.getByLabelText<HTMLInputElement>('De').value;
  fireEvent.change(screen.getByLabelText('De'), { target: { value: '2026-03-01' } });
  await utilizador.click(await screen.findByRole('link', { name: /^411 / }));
  await utilizador.click(await screen.findByRole('link', { name: 'Voltar ao balancete' }));
  expect(screen.getByLabelText('De')).toHaveValue('2026-03-01');
  await utilizador.click(screen.getByRole('link', { name: 'Balancete' }));
  await waitFor(() => expect(screen.getByLabelText('De')).toHaveValue(deHoje));
});

it('sem permissão de ver lançamentos as contas do balancete não são ligações', async () => {
  await abrirArea(servidor(comPermissoes(['financas:relatorios:leitura'])), 'Balancete');
  await screen.findByRole('rowheader', { name: '411 Clientes c/c' });
  expect(screen.queryByRole('link', { name: '411 Clientes c/c' })).not.toBeInTheDocument();
});

it('um período ao contrário não se pede', async () => {
  const simulador = servidor();
  const utilizador = await abrirArea(simulador, 'Balancete');
  await screen.findByRole('table', { name: 'Balancete' });
  const antes = pedidos(simulador).length;
  const de = screen.getByLabelText('De');
  await utilizador.clear(de);
  await utilizador.type(de, '2999-01-01');
  expect(await screen.findByText(/não pode ser depois/)).toBeVisible();
  expect(screen.queryByRole('table')).not.toBeInTheDocument();
  expect(pedidos(simulador)).toHaveLength(antes);
});

it('da factura vai-se ao lançamento dela', async () => {
  const utilizador = await abrirArea(servidor(), 'Facturas');
  await utilizador.click(await screen.findByRole('link', { name: FACTURA.numero }));
  await utilizador.click(await screen.findByRole('link', { name: 'Ver o lançamento' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Lançamento VD 2026-03/000001' })).toHaveFocus();
  const linhas = within(screen.getByRole('table', { name: 'Partidas' })).getAllByRole('row');
  expect(linhas[1]).toHaveTextContent(/411 Clientes c\/c.*6\s?381,80/);
  expect(screen.getByText('Factura FAT/2026/000001')).toBeVisible();
});

it('sem permissão de ver lançamentos não há ligação', async () => {
  const utilizador = await abrirArea(servidor(comPermissoes(['faturacao:ver'])), 'Facturas');
  await utilizador.click(await screen.findByRole('link', { name: FACTURA.numero }));
  await screen.findByRole('heading', { level: 1, name: /Factura/ });
  expect(screen.queryByRole('link', { name: 'Ver o lançamento' })).not.toBeInTheDocument();
});

it('quem só vende não tem o balancete no menu', async () => {
  await entrar(abrir(servidor({ ...OPERADOR, permissoes: VER })));
  await screen.findByRole('link', { name: 'Facturas' });
  expect(screen.queryByRole('link', { name: 'Balancete' })).not.toBeInTheDocument();
});
