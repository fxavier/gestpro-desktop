import { useQuery } from '@tanstack/react-query';
import { usePedir } from './contexto';
import type { Esquemas } from './servidor';

export function useModulos() {
  const pedir = usePedir();
  return useQuery({ queryKey: ['modulos'], queryFn: () => pedir<Esquemas['Modulo'][]>('GET', '/modulos') });
}

export function useLicenca() {
  const pedir = usePedir();
  return useQuery({ queryKey: ['licenca'], queryFn: () => pedir<Esquemas['Licenca']>('GET', '/licenca') });
}
