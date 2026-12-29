import { invoke } from '@tauri-apps/api/core';
import type { LigacaoNativa } from './contrato';

export const ligacaoTauri: LigacaoNativa = {
  pedir: (pedido) => invoke('pedir', { pedido }),
  obterLigacao: () => invoke('obter_ligacao'),
  definirLigacao: (ligacao) => invoke('definir_ligacao', { ligacao }),
};
