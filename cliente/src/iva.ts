import { emPercentagem } from './dinheiro';
import type { Esquemas } from './servidor';

type CategoriaIva = Esquemas['CategoriaIva'];
type Tabela = Esquemas['Taxas']['iva'];

export const CATEGORIAS_IVA: Record<CategoriaIva, string> = { NORMAL: 'Normal', REDUZIDA: 'Reduzida', ISENTA: 'Isenta' };

/** As categorias, pela ordem em que se oferecem: a primeira vale por omissão. */
export const ORDEM_IVA = Object.keys(CATEGORIAS_IVA) as CategoriaIva[];

/** A taxa de uma categoria num dia de Maputo, «AAAA-MM-DD». Os dois extremos contam. */
export const taxaNoDia = (tabela: Tabela, categoria: CategoriaIva, dia: string) =>
  tabela.find((t) => t.categoria === categoria && t.desde <= dia && (!t.ate || dia <= t.ate))?.taxa;

export const taxasNoDia = (tabela: Tabela, dia: string) => [
  ...new Set(ORDEM_IVA.flatMap((categoria) => taxaNoDia(tabela, categoria, dia) ?? [])),
];

export function rotuloDaCategoria(tabela: Tabela, categoria: CategoriaIva, dia: string) {
  const taxa = taxaNoDia(tabela, categoria, dia);
  return `${CATEGORIAS_IVA[categoria]} (${taxa === undefined ? 'sem taxa em vigor' : emPercentagem(taxa)})`;
}
