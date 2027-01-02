import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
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
  const mudou = semTolerancia ? data?.toleranciaAte : semPeriodo ? data?.periodoProvisorio?.ate : semValidade ? data?.validaAte : undefined;
  return {
    ...consulta,
    data: data && situacaoAgora(data, semValidade, semTolerancia || semPeriodo),
    /** Desde quando se sabe que é esta a situação. */
    desde: mudou ? Date.parse(mudou) : dataUpdatedAt,
  };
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
 * O que precisa de atenção, e que o servidor já filtrou para quem pergunta. «static»: nem cada ecrã nem cada venda o volta
 * a pedir; quem o pede está em Avisos.tsx.
 */
export function useAvisos() {
  const pedir = usePedir();
  return useQuery({ queryKey: ['avisos'], queryFn: () => pedir<Esquemas['Avisos']>('GET', '/avisos'), staleTime: 'static' });
}

/**
 * Um ecrã aberto o dia todo não pode ficar em «tudo bem». Relê-se quando alguém lá mexe, e nunca sozinho: cada pedido
 * conta como uso, e uma sessão abandonada não acabava.
 */
const PARADO_MS = 15 * 60_000;

export function useReleituraPorUso(chave: string, refetch: (opcoes: { cancelRefetch: boolean }) => unknown, activa = true) {
  const cache = useQueryClient();
  useEffect(() => {
    if (!activa) return;
    const mexeu = () => {
      const lida = cache.getQueryState([chave]);
      if (lida && Date.now() - Math.max(lida.dataUpdatedAt, lida.errorUpdatedAt) >= PARADO_MS) void refetch({ cancelRefetch: false });
    };
    const usos = ['keydown', 'pointerdown', 'pointermove'];
    usos.forEach((uso) => window.addEventListener(uso, mexeu, true));
    return () => usos.forEach((uso) => window.removeEventListener(uso, mexeu, true));
  }, [activa, cache, chave, refetch]);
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
