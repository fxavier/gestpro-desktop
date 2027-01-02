/** Corre o cenário de Compras no gespro real e escreve o que ficou gravado. Ver `bancada-compras.ts`. */
import { readFileSync, writeFileSync } from 'node:fs';
import { expect, it, vi } from 'vitest';
import { montarCompras } from './paridade-bancada-compras';

vi.mock('@/lib/auth', () => ({ auth: vi.fn(async () => ({ user: { emailVerificado: true } })) }));

it('corre o cenário', async () => {
  const cenario = JSON.parse(readFileSync(process.env.PARIDADE_CENARIO!, 'utf8'));
  const b = await montarCompras(cenario);
  const passos: unknown[] = [];
  for (const { op, hora, nome, diferenca, esperado, rasto, ...p } of cenario.passos) {
    const resultado = await b.executar(op, hora, p);
    const mudou = await b.oQueMudou();
    // Uma operação recusada não deixa nada, salvo o que o cenário declara.
    if ('recusa' in resultado) {
      expect(esperado?.recusa, `${nome}: recusa por declarar, ${resultado.recusa}`).toBe(resultado.recusa);
      expect(mudou, nome).toEqual(rasto ?? {});
    }
    // As contas feitas à mão no cenário: a referência não é só o que saiu.
    if (esperado) expect({ ...resultado, ...mudou }, nome).toMatchObject(esperado);
    passos.push({ nome, op, hora, ...(diferenca && { diferenca }), ...resultado, ...mudou });
  }

  const fim = await b.fim(cenario.balancetes);
  const { contas, ...resto } = cenario.esperadoFim;
  expect(fim).toMatchObject(resto);
  expect(fim.saldosDosMovimentos).toEqual(fim.saldos);
  fim.balancetes.forEach((m: any, i: number) => {
    const comMovimento = m.contas.filter((x: any) => x.debitos !== '0.00' || x.creditos !== '0.00');
    expect(Object.fromEntries(comMovimento.map((x: any) => [x.codigo, [x.debitos, x.creditos]]))).toEqual(contas[i]);
  });
  // O que o cenário diz que o Java vai ter de outra maneira é mesmo o que o gespro tem.
  for (const x of cenario.diferencasFim) expect((fim as any)[x.onde[0]][x.onde[1]], x.onde.join(' ')).toBe(x.gespro);

  const texto = JSON.stringify({ commit: '4362766', passos, fim }, null, 1) + '\n';
  expect(texto).not.toMatch(/"c[a-z0-9]{24}|cparidade\d/); // nunca sai um id
  writeFileSync(process.env.PARIDADE_SAIDA!, texto);
}, 300_000);
