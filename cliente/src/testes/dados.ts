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
  taxaIva: '0.16',
};

export const LICENCA_EM_LEITURA: Esquemas['Licenca'] = {
  ...LICENCA_VALIDA,
  situacao: 'LEITURA',
  diasRestantes: undefined,
};
