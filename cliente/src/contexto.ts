import { createContext, useContext } from 'react';
import type { Metodo } from './ligacao/contrato';
import type { Esquemas } from './servidor';

/** Todos os pedidos passam por aqui: é o único sítio que conhece o testemunho e trata a sessão expirada. */
export type Pedir = <T = void>(metodo: Metodo, caminho: string, corpo?: unknown) => Promise<T>;

export const ContextoPedir = createContext<Pedir | null>(null);

export function usePedir() {
  const pedir = useContext(ContextoPedir);
  if (!pedir) throw new Error('Falta o ContextoPedir');
  return pedir;
}

export interface Sessao {
  utilizador: Esquemas['UtilizadorAutenticado'];
  sair: () => void;
}

export const ContextoSessao = createContext<Sessao | null>(null);

export function useSessao() {
  const sessao = useContext(ContextoSessao);
  if (!sessao) throw new Error('Falta o ContextoSessao');
  // As permissões só servem para não mostrar o que o servidor iria recusar.
  return { ...sessao, pode: (permissao: string) => sessao.utilizador.permissoes.includes(permissao) };
}

/** Abre no programa de PDF do Posto o documento que está nesse caminho. */
export const ContextoAbrirPdf = createContext<((caminho: string) => Promise<void>) | null>(null);

export function useAbrirPdf() {
  const abrirPdf = useContext(ContextoAbrirPdf);
  if (!abrirPdf) throw new Error('Falta o ContextoAbrirPdf');
  return abrirPdf;
}
