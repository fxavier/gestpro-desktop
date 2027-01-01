import { useQuery } from '@tanstack/react-query';
import { usePedir, useSessao } from './contexto';
import { useJaPassou } from './tempo';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';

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
  const semPeriodo = useJaPassou(data?.situacao === 'PROVISORIA' ? data.periodoProvisorio?.ate : undefined, dataUpdatedAt);
  return { ...consulta, data: data && situacaoAgora(data, semValidade, semTolerancia || semPeriodo) };
}

function situacaoAgora(
  licenca: Esquemas['Licenca'],
  semValidade: boolean,
  terminou: boolean,
): Esquemas['Licenca'] {
  if (terminou) return { ...licenca, situacao: 'LEITURA', diasRestantes: undefined };
  if (semValidade && licenca.situacao === 'VALIDA') {
    const resta = Date.parse(licenca.toleranciaAte ?? '') - Date.now();
    return { ...licenca, situacao: 'TOLERANCIA', diasRestantes: Math.ceil(resta / 86_400_000) };
  }
  return licenca;
}

/**
 * Porque é que agora não se grava (ou não se emite uma factura), se for o caso. O servidor volta a verificar:
 * isto só evita oferecer o que ele recusaria.
 */
export function useIndisponivel(
  operacao: 'gravar' | 'emitir',
  modulo: CodigoModulo | undefined = operacao === 'emitir' ? 'FATURACAO' : undefined,
) {
  const licenca = useLicenca().data;
  const emLeitura = useEmLeitura(modulo);
  if (licenca?.situacao === 'LEITURA') return MENSAGENS_ERRO.INSTALACAO_EM_LEITURA;
  if (emLeitura) return MENSAGENS_ERRO.MODULO_EM_LEITURA;
  return operacao === 'emitir' && licenca?.relogioRecuado ? MENSAGENS_ERRO.RELOGIO_RECUADO : undefined;
}

type CodigoModulo = Esquemas['CodigoModulo'];

export function useEmLeitura(modulo?: CodigoModulo) {
  return useModulos().data?.find((m) => m.codigo === modulo)?.estado === 'LEITURA';
}

/**
 * Se uma acção de escrita se mostra. Num módulo em Leitura o servidor tira a permissão: mostra-se indisponível,
 * com a razão, em vez de desaparecer.
 */
export function useOferece(modulo?: CodigoModulo) {
  const { pode } = useSessao();
  const emLeitura = useEmLeitura(modulo);
  return (permissao: string) => pode(permissao) || emLeitura;
}

export function useTaxas() {
  const pedir = usePedir();
  const { data, error, refetch, isFetchedAfterMount } = useQuery({ queryKey: ['taxas'], queryFn: () => pedir<Esquemas['Taxas']>('GET', '/taxas') });
  return { taxas: data, erro: error, repetir: refetch, chegaram: isFetchedAfterMount };
}

export function useTerminais(activa = true) {
  const pedir = usePedir();
  return useQuery({
    queryKey: ['/terminais-pos'],
    queryFn: () => pedir<Esquemas['TerminaisPos']>('GET', '/terminais-pos'),
    enabled: activa,
  });
}
