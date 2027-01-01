/** Corre um cenário de stock, caixa e POS no gespro real e escreve o que ficou gravado. Ver `bancada.ts`. */
import { readFileSync, writeFileSync } from 'node:fs';
import { expect, it, vi } from 'vitest';
import { montar } from './paridade-bancada';

vi.mock('@/lib/auth', () => ({ auth: vi.fn(async () => ({ user: { emailVerificado: true } })) }));

it('corre o cenário', async () => {
  const cenario = JSON.parse(readFileSync(process.env.PARIDADE_CENARIO!, 'utf8'));
  const b = await montar(cenario);
  const passos: unknown[] = [];
  for (const { op, hora, nome, diferenca, ...p } of cenario.passos) {
    const resultado = await b.executar(op, hora, p);
    const mudou = await b.oQueMudou();
    // Uma operação recusada não deixa nada: nem número, nem stock, nem dinheiro.
    if ('recusa' in resultado) expect(mudou, nome).toEqual({});
    passos.push({ nome, op, hora, ...(diferenca && { diferenca }), ...resultado, ...mudou });
  }
  writeFileSync(process.env.PARIDADE_SAIDA!, JSON.stringify({ commit: '4362766', passos, fim: await b.fim(cenario.balancetes) }, null, 1) + '\n');
}, 300_000);
