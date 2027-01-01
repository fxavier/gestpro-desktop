// O diário de um Posto: uma linha JSON por facto, numerada, no disco antes de se seguir.
import { closeSync, existsSync, fsyncSync, openSync, readSync, truncateSync, writeSync } from 'node:fs';

/**
 * Lê aos pedaços: o do volume passa do maior texto que o Node aceita. Uma última linha cortada a meio (ou lixo no fim,
 * depois de um corte) não conta; no meio do ficheiro, ou uma linha em falta, é um erro.
 */
export function lerDiario(ficheiro, linha) {
  const lido = { n: 0, bytes: 0, erros: [] };
  if (!existsSync(ficheiro)) return lido;
  const descritor = openSync(ficheiro, 'r');
  const pedaco = Buffer.alloc(1 << 20);
  let resto = Buffer.alloc(0);
  let estragada = false;
  try {
    for (let quantos; (quantos = readSync(descritor, pedaco)) > 0; ) {
      const tudo = Buffer.concat([resto, pedaco.subarray(0, quantos)]);
      let inicio = 0;
      for (let fim; (fim = tudo.indexOf(10, inicio)) >= 0; inicio = fim + 1) {
        let facto;
        try {
          facto = JSON.parse(tudo.toString('utf8', inicio, fim));
        } catch {
          estragada = true;
          continue;
        }
        if (estragada) lido.erros.push(`${ficheiro}: há uma linha ilegível antes da linha ${facto.n}`);
        estragada = false;
        if (facto.n !== lido.n + 1) lido.erros.push(`${ficheiro}: falta a linha ${lido.n + 1} (vem a ${facto.n})`);
        lido.n = facto.n;
        lido.bytes += fim + 1 - inicio;
        linha?.(facto);
      }
      resto = Buffer.from(tudo.subarray(inicio));
    }
  } finally {
    closeSync(descritor);
  }
  return lido;
}

/** Abre para continuar, sem a linha que tenha ficado a meio. Recusa um diário com erros: acrescentar escondia-os. */
export function abrirDiario(ficheiro, linha) {
  const lido = lerDiario(ficheiro, linha);
  if (lido.erros.length) throw new Error(lido.erros.join('\n'));
  if (existsSync(ficheiro)) truncateSync(ficheiro, lido.bytes);
  const descritor = openSync(ficheiro, 'a');
  let n = lido.n;
  return {
    escrever(facto) {
      writeSync(descritor, `${JSON.stringify({ n: ++n, ...facto })}\n`);
      fsyncSync(descritor);
    },
    fechar: () => closeSync(descritor),
  };
}
