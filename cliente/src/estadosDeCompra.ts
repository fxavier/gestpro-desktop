import type { Esquemas } from './servidor';

export const ESTADOS_DE_REQUISICAO: Record<Esquemas['Requisicao']['estado'], string> = {
  RASCUNHO: 'Rascunho',
  EM_APROVACAO: 'Em aprovação',
  APROVADA: 'Aprovada',
  REJEITADA: 'Rejeitada',
  CANCELADA: 'Cancelada',
  CONVERTIDA: 'Convertida em pedido',
};

export const ESTADOS_DE_COTACAO: Record<Esquemas['Cotacao']['estado'], string> = {
  RASCUNHO: 'Rascunho',
  ENVIADA: 'Enviada',
  RESPONDIDA: 'Com respostas',
  ADJUDICADA: 'Adjudicada',
  CANCELADA: 'Cancelada',
};

export const ESTADOS_DE_PEDIDO: Record<Esquemas['PedidoDeCompra']['estado'], string> = {
  RASCUNHO: 'Rascunho',
  ENVIADO: 'Enviado',
  CONFIRMADO: 'Confirmado',
  EM_TRANSITO: 'Em trânsito',
  RECEBIDO_PARCIAL: 'Recebido em parte',
  RECEBIDO_TOTAL: 'Recebido',
  FECHADO_EM_FALTA: 'Fechado em falta',
  CANCELADO: 'Cancelado',
};

const DOCUMENTOS: Record<string, { nome: string; estados: Record<string, string> }> = {
  REQUISICAO_COMPRA: { nome: 'Requisição', estados: ESTADOS_DE_REQUISICAO },
  COTACAO_RFQ: { nome: 'Cotação', estados: ESTADOS_DE_COTACAO },
  PEDIDO_COMPRA: { nome: 'Pedido de compra', estados: ESTADOS_DE_PEDIDO },
};

/** O que vem com DOCUMENTO_NOUTRO_ESTADO: numa conversão, diz qual dos dois documentos o impede. */
export function estadoDoDocumento({ documento = '', numero = '', estado = '' }: Record<string, string | undefined>) {
  const qual = DOCUMENTOS[documento];
  return qual && `${qual.nome} ${numero}: ${qual.estados[estado] ?? estado}.`;
}
