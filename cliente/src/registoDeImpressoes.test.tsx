import { screen, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import type { Esquemas } from './servidor';
import { abrirArea, comSessao } from './testes/apoio';
import { comPermissoes, FACTURA } from './testes/dados';
import { ADMIN, modulos, resposta, Simulador } from './testes/simulador';

const POSTO = 'eeeeeeee-0000-0000-0000-000000000001';
const base = { pedidaPor: ADMIN.id, posto: POSTO };
const IMPRESSOES: Esquemas['Impressao'][] = [
  { ...base, id: 'i1', formato: 'TALAO', segundaVia: false, pedidaEm: '2027-01-15T09:00:00Z', resultado: 'FALHOU', motivo: 'SEM_PAPEL' },
  { ...base, id: 'i2', formato: 'TALAO', segundaVia: false, pedidaEm: '2027-01-15T09:01:00Z', resultado: 'IMPRESSA' },
  { ...base, id: 'i3', formato: 'A4', segundaVia: true, pedidaEm: '2027-01-15T09:02:00Z', pedidaPor: 'outro' },
  { ...base, id: 'i4', formato: 'TALAO', segundaVia: true, pedidaEm: '2027-01-15T09:03:00Z', resultado: 'FALHOU', motivo: 'O operador disse que não vai sair.' },
  { ...base, id: 'i5', formato: 'TALAO', segundaVia: true, pedidaEm: '2027-01-15T09:04:00Z', resultado: 'SEM_CONFIRMACAO' },
];

function servidor(factura: Esquemas['Fatura'] = FACTURA) {
  const simulador = new Simulador();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO' }));
  simulador.rotas['GET /faturas'] = () => resposta(200, { itens: [factura], total: 1 });
  simulador.rotas['GET /faturas/{id}'] = () => resposta(200, factura);
  simulador.rotas['GET /faturas/{id}/recebimentos'] = () => resposta(200, { itens: [] });
  simulador.rotas['GET /faturas/{id}/impressoes'] = () => resposta(200, { itens: IMPRESSOES, total: 5 });
  simulador.rotas['GET /postos'] = () =>
    resposta(200, { itens: [{ id: POSTO, nome: 'Balcão 1', activo: true, esteProprio: true, emparelhadoEm: '2027-01-01T00:00:00Z' }] } as never);
  comSessao(simulador, comPermissoes(['faturacao:ver', 'core_tenancy:ver']));
  return simulador;
}

async function abrirFactura(simulador: Simulador) {
  const utilizador = await abrirArea(simulador, 'Facturas');
  await utilizador.click(await screen.findByRole('link', { name: FACTURA.numero }));
  await screen.findByRole('heading', { level: 1, name: /Factura/ });
  return utilizador;
}

it('o registo só se pede quando se abre, e mostra as vias, as falhas e o porquê', async () => {
  const simulador = servidor();
  const utilizador = await abrirFactura(simulador);
  expect(simulador.pedidos.some((p) => p.caminho.endsWith('/impressoes'))).toBe(false);
  const botao = screen.getByRole('button', { name: 'Ver o registo de impressões' });
  expect(botao).toHaveAttribute('aria-expanded', 'false');
  await utilizador.click(botao);

  const linhas = within(await screen.findByRole('table', { name: 'Registo de impressões' })).getAllByRole('row');
  expect(linhas[1]).toHaveTextContent(/Talão.*1.ª via.*Falhou.*não tem papel/);
  expect(linhas[2]).toHaveTextContent(/1.ª via.*Impressa.*Ana Admin.*Balcão 1/);
  expect(linhas[3]).toHaveTextContent(/PDF.*2.ª via.*Entregue.*Outra pessoa/);
  expect(linhas[4]).toHaveTextContent(/Falhou.*O operador disse que não vai sair\./);
  expect(linhas[5]).toHaveTextContent(/2.ª via.*Sem confirmação/);

  await utilizador.click(screen.getByRole('button', { name: 'Fechar o registo de impressões' }));
  expect(screen.queryByRole('table', { name: 'Registo de impressões' })).not.toBeInTheDocument();
});

it('uma factura passada em papel não tem registo', async () => {
  await abrirFactura(servidor({ ...FACTURA, contingencia: true }));
  expect(screen.queryByRole('button', { name: /registo de impressões/ })).not.toBeInTheDocument();
});

const NOTA = {
  id: 'n1',
  numero: 'NC/2027/000001',
  fatura: FACTURA.id,
  faturaNumero: FACTURA.numero,
  cliente: FACTURA.cliente,
  clienteNome: FACTURA.clienteNome,
  clienteNuit: FACTURA.clienteNuit,
  dataEmissao: '2027-01-15T09:00:00Z',
  subtotal: '100.00',
  ivaTotal: '16.00',
  total: '116.00',
  motivo: 'Engano',
  hash: 'a',
  lancamento: 'l1',
  linhas: [],
};

it.each(['credito', 'debito'] as const)('uma nota de %s também tem registo e lançamento', async (especie) => {
  const simulador = servidor();
  const resumo = { ...NOTA, estado: 'LIQUIDADA' as const };
  simulador.rotas['GET /notas-credito'] = () => resposta(200, { itens: [resumo], total: 1 });
  simulador.rotas['GET /notas-debito'] = () => resposta(200, { itens: [{ ...resumo, natureza: 'JUROS_MORA' as never }], total: 1 });
  simulador.rotas['GET /notas-credito/{id}'] = () => resposta(200, { ...NOTA, estado: 'LIQUIDADA', liquidacoes: [] });
  simulador.rotas['GET /notas-debito/{id}'] = () => resposta(200, { ...NOTA, estado: 'LIQUIDADA', natureza: 'JUROS_MORA' as never, contaCredito: '78' });
  simulador.rotas['GET /notas-credito/{id}/impressoes'] = () => resposta(200, { itens: IMPRESSOES, total: 5 });
  simulador.rotas['GET /notas-debito/{id}/impressoes'] = () => resposta(200, { itens: IMPRESSOES, total: 5 });
  comSessao(simulador, comPermissoes(['faturacao:leitura', 'financas:ver']));
  const utilizador = await abrirArea(simulador, especie === 'credito' ? 'Notas de crédito' : 'Notas de débito');
  await utilizador.click(await screen.findByRole('link', { name: NOTA.numero }));
  expect(await screen.findByRole('link', { name: 'Ver o lançamento' })).toBeVisible();
  await utilizador.click(screen.getByRole('button', { name: 'Ver o registo de impressões' }));
  expect(await screen.findByRole('table', { name: 'Registo de impressões' })).toBeVisible();
  expect(simulador.pedidos.at(-1)?.caminho).toBe(`/notas-${especie}/n1/impressoes`);
});
