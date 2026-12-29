import { useEffect, useState } from 'react';

/** O maior atraso que o setTimeout aceita. */
const MAIOR_ATRASO = 2 ** 31 - 1;

/**
 * Verdadeiro quando o instante passa depois de `desde`, a hora a que se recebeu. Um instante que já
 * tinha passado nessa altura mostra que o relógio do Posto não bate com o do servidor: não conta.
 */
export function useJaPassou(instante: string | undefined, desde: number | undefined) {
  const quando = instante ? Date.parse(instante) : NaN;
  const vigiar = desde !== undefined && quando > desde;
  const [, acordar] = useState(0);
  const passou = vigiar && Date.now() >= quando;
  useEffect(() => {
    if (!vigiar || passou) return;
    const relogio = setTimeout(() => acordar((n) => n + 1), Math.min(quando - Date.now(), MAIOR_ATRASO));
    return () => clearTimeout(relogio);
  });
  return passou;
}
