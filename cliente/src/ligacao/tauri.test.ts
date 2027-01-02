import { clearMocks, mockIPC } from '@tauri-apps/api/mocks';
import { afterEach, expect, it } from 'vitest';
import { ligacaoTauri } from './tauri';

afterEach(clearMocks);

it('chama os oito comandos da ligação com os argumentos do contrato', async () => {
  const chamadas: unknown[] = [];
  mockIPC((comando, argumentos) => {
    chamadas.push([comando, argumentos]);
    return comando === 'pedir' ? { estado: 200, corpo: { ok: true } } : null;
  });
  const pedido = { metodo: 'GET', caminho: '/saude' } as const;
  const ligacao = { endereco: 'https://127.0.0.1:8443', impressaoDigital: 'a'.repeat(64) };

  expect(await ligacaoTauri.pedir(pedido)).toEqual({ estado: 200, corpo: { ok: true } });
  expect(await ligacaoTauri.obterLigacao()).toBeNull();
  await ligacaoTauri.definirLigacao(ligacao);
  await ligacaoTauri.abrirPdf('/faturas/1/pdf', 'segredo');
  await ligacaoTauri.guardarDiagnostico('segredo');
  await ligacaoTauri.guardarExportacao('segredo');
  await ligacaoTauri.guardarDocumentosDoMes('2027-01', 'segredo');
  await ligacaoTauri.guardarMapaDoIva('2027-01', 'segredo');

  expect(chamadas).toEqual([
    ['pedir', { pedido }],
    ['obter_ligacao', {}],
    ['definir_ligacao', { ligacao }],
    ['abrir_pdf', { caminho: '/faturas/1/pdf', testemunho: 'segredo' }],
    ['guardar_diagnostico', { testemunho: 'segredo' }],
    ['guardar_exportacao', { testemunho: 'segredo' }],
    ['guardar_documentos_do_mes', { testemunho: 'segredo', mes: '2027-01' }],
    ['guardar_mapa_do_iva', { testemunho: 'segredo', mes: '2027-01' }],
  ]);
});

it('chama os cinco comandos da impressora com os argumentos do contrato', async () => {
  const chamadas: unknown[] = [];
  const respostas: Record<string, unknown> = {
    listar_impressoras: ['Talões'],
    obter_impressora: null,
    estado_impressora: 'PRONTA',
    imprimir: 'SEM_CONFIRMACAO',
  };
  mockIPC((comando, argumentos) => {
    chamadas.push([comando, argumentos]);
    return respostas[comando];
  });
  const impressora = {
    ligacao: { tipo: 'REDE', endereco: '192.168.1.50', porta: 9100 },
    colunas: 42,
    paginaDeCodigo: { nome: 'windows-1252', numero: 16 },
  } as const;

  expect(await ligacaoTauri.listarImpressoras()).toEqual(['Talões']);
  expect(await ligacaoTauri.obterImpressora()).toBeNull();
  await ligacaoTauri.definirImpressora(impressora);
  await ligacaoTauri.definirImpressora(null);
  expect(await ligacaoTauri.estadoImpressora()).toBe('PRONTA');
  expect(await ligacaoTauri.imprimir('G0A=')).toBe('SEM_CONFIRMACAO');

  expect(chamadas).toEqual([
    ['listar_impressoras', {}],
    ['obter_impressora', {}],
    ['definir_impressora', { impressora }],
    ['definir_impressora', { impressora: null }],
    ['estado_impressora', {}],
    ['imprimir', { conteudo: 'G0A=' }],
  ]);
});
