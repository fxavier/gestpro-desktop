import { useQuery } from '@tanstack/react-query';
import { usePedir } from './contexto';
import type { Esquemas } from './servidor';

export function useTerminais(activa = true) {
  const pedir = usePedir();
  return useQuery({
    queryKey: ['terminais'],
    queryFn: () => pedir<Esquemas['TerminaisPos']>('GET', '/terminais-pos'),
    enabled: activa,
  });
}
