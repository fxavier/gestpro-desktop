import { createContext, useContext } from 'react';
import type { Metodo, Pedido } from './ligacao/contrato';
import type { Esquemas } from './servidor';

/** Todos os pedidos passam por aqui: é o único sítio que conhece o testemunho e trata a sessão expirada. */
export type Pedir = <T = void>(
  metodo: Metodo,
  caminho: string,
  corpo?: unknown,
  aprovacao?: Pedido['aprovacao'],
) => Promise<T>;

export const ContextoPedir = createContext<Pedir | null>(null);

export function usePedir() {
  const pedir = useContext(ContextoPedir);
  if (!pedir) throw new Error('Falta o ContextoPedir');
  return pedir;
}

export interface Sessao {
  utilizador: Esquemas['UtilizadorAutenticado'];
  sair: () => void;
  /** Aberta por PIN: o servidor só a deixa passar no que é do POS, e o ecrã só mostra isso. */
  porPin: boolean;
}

export const ContextoSessao = createContext<Sessao | null>(null);

export function useSessao() {
  const sessao = useContext(ContextoSessao);
  if (!sessao) throw new Error('Falta o ContextoSessao');
  // As permissões só servem para não mostrar o que o servidor iria recusar.
  const { papeis, permissoes } = sessao.utilizador;
  return {
    ...sessao,
    pode: (permissao: string) => permissoes.includes(permissao),
    /** O papel de operador traz permissões de consulta que não são do seu dia-a-dia: só encurta o menu. */
    soVende: papeis.length > 0 && papeis.every((papel) => papel === 'OPERADOR'),
  };
}

/** Abre no programa de PDF do Posto o documento que está nesse caminho. */
export const ContextoAbrirPdf = createContext<((caminho: string) => Promise<void>) | null>(null);

export function useAbrirPdf() {
  const abrirPdf = useContext(ContextoAbrirPdf);
  if (!abrirPdf) throw new Error('Falta o ContextoAbrirPdf');
  return abrirPdf;
}

/** Grava nas Transferências do Posto o pacote do suporte e devolve o caminho do ficheiro. */
export const ContextoDiagnostico = createContext<(() => Promise<string>) | null>(null);

export function useGuardarDiagnostico() {
  const guardar = useContext(ContextoDiagnostico);
  if (!guardar) throw new Error('Falta o ContextoDiagnostico');
  return guardar;
}
