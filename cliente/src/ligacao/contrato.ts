/**
 * Contrato entre a interface (React) e a ligação nativa (Rust). Ver docs/contratos/ligacao-nativa.md.
 * Todo o HTTP passa por aqui: o fetch da janela não permite fixar o certificado do servidor.
 */

export type Metodo = 'GET' | 'POST' | 'PUT' | 'DELETE';

export interface Pedido {
  metodo: Metodo;
  /** Relativo a /api/v1, por exemplo «/sessao». */
  caminho: string;
  testemunho?: string;
  corpo?: unknown;
  /** Quem aprova este pedido, com o seu PIN. Só numa operação com `x-aprovavel`. */
  aprovacao?: { utilizador: string; pin: string };
}

/** Qualquer resposta HTTP, incluindo as recusas do servidor. `corpo` é null sem conteúdo. */
export interface Resposta {
  estado: number;
  corpo: unknown;
}

export interface Ligacao {
  /** Origem HTTPS, por exemplo «https://192.168.1.10:8443». */
  endereco: string;
  /** SHA-256 do SubjectPublicKeyInfo do certificado: 64 algarismos hexadecimais minúsculos. */
  impressaoDigital: string;
}

export type CodigoFalhaLigacao =
  | 'SEM_LIGACAO'
  | 'LIGACAO_INVALIDA'
  | 'SERVIDOR_INACESSIVEL'
  | 'CERTIFICADO_INESPERADO'
  | 'RESPOSTA_INVALIDA'
  | 'PEDIDO_RECUSADO'
  | 'DOCUMENTO_NAO_ABERTO'
  | 'LIGACAO_NAO_GUARDADA'
  | 'POSTO_NAO_GUARDADO';

/** Com que as promessas falham quando não chega a haver resposta HTTP. */
export interface FalhaLigacao {
  codigo: CodigoFalhaLigacao;
}

export interface LigacaoNativa {
  pedir(pedido: Pedido): Promise<Resposta>;
  /** Descarrega e abre no programa de PDF do sistema. Uma recusa do servidor volta em `corpo`, como em `pedir`. */
  abrirPdf(caminho: string, testemunho: string): Promise<Resposta>;
  obterLigacao(): Promise<Ligacao | null>;
  /** Só guarda depois de falar com o servidor e confirmar o certificado. */
  definirLigacao(ligacao: Ligacao): Promise<void>;
}
