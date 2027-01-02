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
  | 'DOCUMENTO_NAO_GUARDADO'
  | 'LIGACAO_NAO_GUARDADA'
  | 'SEM_IMPRESSORA'
  | 'IMPRESSORA_INVALIDA'
  | 'IMPRESSORA_INACESSIVEL'
  | 'IMPRESSORA_NAO_GUARDADA'
  | 'SEM_PAPEL'
  | 'TAMPA_ABERTA'
  | 'CONTEUDO_INVALIDO'
  | 'POSTO_NAO_GUARDADO';

/** Com que as promessas falham quando não chega a haver resposta HTTP. */
export interface FalhaLigacao {
  codigo: CodigoFalhaLigacao;
}

export interface LigacaoNativa {
  pedir(pedido: Pedido): Promise<Resposta>;
  /** Descarrega e abre no programa de PDF do sistema. Uma recusa do servidor volta em `corpo`, como em `pedir`. */
  abrirPdf(caminho: string, testemunho: string): Promise<Resposta>;
  /** Grava o pacote do suporte nas Transferências: com 200, `corpo` é `{ ficheiro }`, o caminho completo. */
  guardarDiagnostico(testemunho: string): Promise<Resposta>;
  /** O mesmo com todos os dados da empresa. Pode demorar horas; a promessa só acaba com o ficheiro inteiro. */
  guardarExportacao(testemunho: string): Promise<Resposta>;
  /** O mesmo com o CSV dos documentos de um mês, AAAA-MM. */
  guardarDocumentosDoMes(mes: string, testemunho: string): Promise<Resposta>;
  /** O mesmo com o mapa do IVA apurado de um mês, AAAA-MM. */
  guardarMapaDoIva(mes: string, testemunho: string): Promise<Resposta>;
  obterLigacao(): Promise<Ligacao | null>;
  /** Só guarda depois de falar com o servidor e confirmar o certificado. */
  definirLigacao(ligacao: Ligacao): Promise<void>;
}

/** A impressora de talões deste Posto. A interface envia `colunas` e `paginaDeCodigo` ao servidor em cada impressão. */
export interface Impressora {
  ligacao: { tipo: 'REDE'; endereco: string; porta: number } | { tipo: 'FILA'; nome: string };
  colunas: 32 | 42 | 48;
  /** `numero` é o que esta impressora espera em `ESC t`, de 0 a 255. */
  paginaDeCodigo: { nome: 'windows-1252' | 'IBM00858' | 'IBM860' | 'IBM850'; numero: number };
}

export type EstadoImpressora = 'PRONTA' | 'SEM_PAPEL' | 'TAMPA_ABERTA' | 'INACESSIVEL' | 'DESCONHECIDO';

/** `SEM_CONFIRMACAO`: pode ter saído papel, mas não se sabe. Numa fila do sistema é sempre assim. */
export type ResultadoImpressao = 'IMPRESSA' | 'SEM_CONFIRMACAO';

/** As promessas falham com `FalhaLigacao`, como as de `LigacaoNativa`. */
export interface ImpressoraNativa {
  /** As filas do sistema. */
  listarImpressoras(): Promise<string[]>;
  obterImpressora(): Promise<Impressora | null>;
  definirImpressora(impressora: Impressora | null): Promise<void>;
  estadoImpressora(): Promise<EstadoImpressora>;
  /** Octetos ESC/POS em base64, compostos pelo servidor. */
  imprimir(conteudo: string): Promise<ResultadoImpressao>;
}
