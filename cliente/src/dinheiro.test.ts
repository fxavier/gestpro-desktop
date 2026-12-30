import { expect, it } from 'vitest';
import paridade from '../../servidor/src/test/resources/paridade/fatura-4362766.json?raw';
import { decimalDigitado, emDinheiro, emPercentagem, emQuantidade, estimar, pontoAmbiguo, somar } from './dinheiro';

interface Passo {
  nome: string;
  subtotal?: string;
  ivaTotal?: string;
  total?: string;
  linhas?: Record<'quantidade' | 'precoUnitario' | 'desconto' | 'taxaIva' | 'subtotal' | 'ivaItem' | 'total', string>[];
}

const emitidos = (JSON.parse(paridade) as { passos: Passo[] }).passos.filter((passo) => passo.linhas);

it('há passos emitidos para comparar', () => expect(emitidos.length).toBeGreaterThan(10));

it.each(emitidos.map((passo) => [passo.nome, passo] as const))('a estimativa dá o do servidor: %s', (_nome, passo) => {
  const linhas = (passo.linhas ?? []).map((linha) => {
    const estimativa = estimar(linha);
    expect(estimativa.excede).toEqual({});
    expect(texto(estimativa.valores)).toEqual({ subtotal: linha.subtotal, iva: linha.ivaItem, total: linha.total });
    if (!estimativa.valores) throw new Error(`Sem estimativa: ${linha.subtotal}`);
    return estimativa.valores;
  });
  expect(texto(somar(linhas))).toEqual({ subtotal: passo.subtotal, iva: passo.ivaTotal, total: passo.total });
});

/** Cêntimos na forma do contrato. */
function texto(valores?: { subtotal: bigint; iva: bigint; total: bigint }) {
  const um = (c: bigint) => `${c / 100n}.${String(c % 100n).padStart(2, '0')}`;
  return valores && { subtotal: um(valores.subtotal), iva: um(valores.iva), total: um(valores.total) };
}

const linha = { quantidade: '1', precoUnitario: '10', desconto: '', taxaIva: '0.16' };

it.each([
  ['quantidade a zero', { quantidade: '0' }, 'quantidade'],
  ['quantidade com 5 casas', { quantidade: '1.00001' }, 'quantidade'],
  ['quantidade com 11 algarismos', { quantidade: '10000000000' }, 'quantidade'],
  ['preço com 3 casas', { precoUnitario: '1.001' }, 'precoUnitario'],
  ['preço com 13 algarismos', { precoUnitario: '1000000000000' }, 'precoUnitario'],
  ['desconto que não é número', { desconto: 'x' }, 'desconto'],
  ['desconto maior do que a linha', { desconto: '10.01' }, 'desconto'],
  ['total a 10 biliões', { quantidade: '10', precoUnitario: '999999999999' }, 'quantidade'],
])('assinala o campo que passa os limites: %s', (_nome, mudanca, campo) => {
  const estimativa = estimar({ ...linha, ...mudanca });
  expect(Object.keys(estimativa.excede)).toEqual([campo]);
});

it('campos por preencher não são excesso, só não há estimativa', () => {
  expect(estimar({ ...linha, quantidade: '' })).toEqual({ excede: {} });
});

it('aceita vírgula ou ponto e apresenta em pt-PT sem perder cêntimos', () => {
  expect(decimalDigitado(' 1 234,50 ')).toBe('1234.50');
  expect(decimalDigitado('1\u00a0234.5')).toBe('1234.5');
  expect(emDinheiro('9999999999999999.99')).toBe(`${(9999999999999999n).toLocaleString('pt-PT')},99`);
  expect(emDinheiro(-5n)).toBe('-0,05');
  expect(emPercentagem('0.16')).toBe('16%');
  expect(emPercentagem('0.165')).toBe('16,5%');
  expect(emPercentagem('0')).toBe('0%');
  expect(emQuantidade('10.0000')).toBe('10');
  expect(emQuantidade('1.2340')).toBe('1,234');
});

it('um ponto seguido de três algarismos no fim não se sabe se é de milhares', () => {
  expect(['1.500', ' 1 234.500', '0.125'].map(pontoAmbiguo)).toEqual([true, true, true]);
  expect(['1,500', '1.5', '1.5000', '1500'].map(pontoAmbiguo)).toEqual([false, false, false, false]);
});
