import { invoke } from '@tauri-apps/api/core';
import type { ImpressoraNativa, LigacaoNativa } from './contrato';

export const ligacaoTauri: LigacaoNativa & ImpressoraNativa = {
  pedir: (pedido) => invoke('pedir', { pedido }),
  abrirPdf: (caminho, testemunho) => invoke('abrir_pdf', { caminho, testemunho }),
  guardarDiagnostico: (testemunho) => invoke('guardar_diagnostico', { testemunho }),
  guardarExportacao: (testemunho) => invoke('guardar_exportacao', { testemunho }),
  guardarDocumentosDoMes: (mes, testemunho) => invoke('guardar_documentos_do_mes', { testemunho, mes }),
  obterLigacao: () => invoke('obter_ligacao'),
  definirLigacao: (ligacao) => invoke('definir_ligacao', { ligacao }),
  listarImpressoras: () => invoke('listar_impressoras'),
  obterImpressora: () => invoke('obter_impressora'),
  definirImpressora: (impressora) => invoke('definir_impressora', { impressora }),
  estadoImpressora: () => invoke('estado_impressora'),
  imprimir: (conteudo) => invoke('imprimir', { conteudo }),
};
