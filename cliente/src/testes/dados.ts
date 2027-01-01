import type { Esquemas } from '../servidor';
import { ADMIN, LICENCA_VALIDA } from './simulador';

export const comPermissoes = (permissoes: string[]) => ({ ...ADMIN, permissoes });

export const JOSE: Esquemas['Cliente'] = {
  id: 'aaaaaaaa-0000-0000-0000-000000000001',
  codigo: 'CLI-1',
  activo: true,
  nome: 'José & Filhos «Obras»',
  tipo: 'JURIDICA',
  nuit: '400000011',
  endereco: 'Rua da Sé, 12',
  cidade: 'Beira',
  diasPagamento: 30,
};

export const CIMENTO: Esquemas['Produto'] = {
  id: 'bbbbbbbb-0000-0000-0000-000000000001',
  activo: true,
  sku: 'CIM50',
  nome: 'Cimento 50 kg',
  unidadeMedida: 'saco',
  precoVenda: '485.50',
  categoriaIva: 'NORMAL',
  taxaIva: '0.16',
  stockMinimo: '0.0000',
  controlaStock: true,
};

/** As que vêm com o programa. */
export const TAXAS: Esquemas['Taxas'] = {
  numero: 0,
  emitidoEm: '2026-12-30T00:00:00Z',
  iva: [
    { categoria: 'NORMAL', taxa: '0.17', desde: '2008-01-01', ate: '2022-12-31' },
    { categoria: 'NORMAL', taxa: '0.16', desde: '2023-01-01' },
    { categoria: 'REDUZIDA', taxa: '0.05', desde: '2023-01-01' },
    { categoria: 'ISENTA', taxa: '0', desde: '2008-01-01' },
  ],
};

export const LICENCA_EM_LEITURA: Esquemas['Licenca'] = {
  ...LICENCA_VALIDA,
  situacao: 'LEITURA',
  diasRestantes: undefined,
};

export const FACTURA: Esquemas['Fatura'] = {
  id: 'cccccccc-0000-0000-0000-000000000001',
  tipo: 'FATURA',
  emAberto: '0.00',
  numero: 'FAT/2026/000001',
  cliente: JOSE.id,
  clienteNome: JOSE.nome,
  clienteNuit: JOSE.nuit,
  dataEmissao: '2026-03-10T22:30:00.000Z',
  dataVencimento: '2026-04-09T22:30:00.000Z',
  vencida: true,
  subtotal: '5605.00',
  ivaTotal: '776.80',
  total: '6381.80',
  hash: 'ccf4db1a4f7938c7bdc44fa9c9c137c53353f7a1b9731cd5ddd7a9228ffd6526',
  lancamento: 'dddddddd-0000-0000-0000-000000000001',
  observacoes: 'Entrega na obra',
  linhas: [
    {
      produto: CIMENTO.id,
      descricao: 'Cimento 50 kg',
      quantidade: '10.0000',
      precoUnitario: '485.50',
      desconto: '0.00',
      taxaIva: '0.16',
      subtotal: '4855.00',
      iva: '776.80',
      total: '5631.80',
    },
    {
      descricao: 'Livro escolar',
      quantidade: '3.0000',
      precoUnitario: '250.00',
      desconto: '0.00',
      taxaIva: '0',
      motivoIsencao: 'Isento nos termos do Código do IVA',
      subtotal: '750.00',
      iva: '0.00',
      total: '750.00',
    },
  ],
};

export const IMPRESSORA = {
  ligacao: { tipo: 'REDE' as const, endereco: '192.168.1.50', porta: 9100 },
  colunas: 42 as const,
  paginaDeCodigo: { nome: 'IBM860' as const, numero: 3 },
};
