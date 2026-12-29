import { useQuery } from '@tanstack/react-query';
import { usePedir } from './contexto';
import { useJaPassou } from './tempo';
import type { Esquemas } from './servidor';

export function useModulos() {
  const pedir = usePedir();
  return useQuery({ queryKey: ['modulos'], queryFn: () => pedir<Esquemas['Modulo'][]>('GET', '/modulos') });
}

export function useLicenca() {
  const pedir = usePedir();
  const consulta = useQuery({ queryKey: ['licenca'], queryFn: () => pedir<Esquemas['Licenca']>('GET', '/licenca') });
  const { data, dataUpdatedAt } = consulta;
  // Com o ecrã parado, as datas que já vieram dizem quando a situação muda, sem pedir nada.
  const semValidade = useJaPassou(data?.validaAte, dataUpdatedAt);
  const semTolerancia = useJaPassou(data?.toleranciaAte, dataUpdatedAt);
  return { ...consulta, data: data && situacaoAgora(data, semValidade, semTolerancia) };
}

function situacaoAgora(
  licenca: Esquemas['Licenca'],
  semValidade: boolean,
  semTolerancia: boolean,
): Esquemas['Licenca'] {
  if (semTolerancia) return { ...licenca, situacao: 'LEITURA', diasRestantes: undefined };
  if (semValidade && licenca.situacao === 'VALIDA') {
    const resta = Date.parse(licenca.toleranciaAte ?? '') - Date.now();
    return { ...licenca, situacao: 'TOLERANCIA', diasRestantes: Math.ceil(resta / 86_400_000) };
  }
  return licenca;
}
