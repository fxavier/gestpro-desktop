/**
 * Dinheiro, quantidades e taxas vêm e vão em texto. As contas fazem-se com BigInt: um number perde cêntimos.
 * O que fica nos documentos é o que o servidor calcula; isto é só a estimativa.
 */

/** O que se escreveu, com ponto decimal e sem os espaços dos milhares. */
export const decimalDigitado = (texto: string) => texto.replace(/\s/g, '').replace(',', '.');

/** «1.500» tanto é mil e quinhentos como um e meio: não se adivinha. */
export const pontoAmbiguo = (texto: string) => /\.\d{3}$/.test(texto.replace(/\s/g, ''));

export const PEDE_A_VIRGULA = 'Use a vírgula para as casas decimais.';

/** O valor multiplicado por 10^casas, ou undefined se não for um decimal com esses limites. */
function escalado(texto: string, inteiros: number, casas: number) {
  const [, inteira, decimal = ''] = /^(\d+)(?:\.(\d+))?$/.exec(texto) ?? [];
  if (inteira === undefined || inteira.length > inteiros || decimal.length > casas) return undefined;
  return BigInt(inteira + decimal.padEnd(casas, '0'));
}

export const taxaZero = (taxa: string) => /^0(\.0+)?$/.test(taxa);

/** Meio para cima; só para valores que não são negativos. */
const arredondar = (valor: bigint, divisor: bigint) => (valor + divisor / 2n) / divisor;

/** A partir daqui o servidor responde VALOR_DEMASIADO_GRANDE: 10 000 000 000 000, em cêntimos. */
export const MAXIMO_DO_DOCUMENTO = 10n ** 15n;

export interface Valores {
  /** Tudo em cêntimos. */
  subtotal: bigint;
  iva: bigint;
  total: bigint;
}

export type CampoDeConta = 'quantidade' | 'precoUnitario' | 'desconto';

export interface Estimativa {
  valores?: Valores;
  excede: Partial<Record<CampoDeConta, string>>;
}

/** Os textos já com ponto decimal. Um campo vazio não assinala nada. */
export function estimar(linha: Record<CampoDeConta | 'taxaIva', string>): Estimativa {
  const excede: Estimativa['excede'] = {};
  const quantidade = escalado(linha.quantidade, 10, 4);
  if (linha.quantidade && !quantidade) excede.quantidade = 'Maior do que zero, até 10 algarismos e 4 casas decimais.';
  const preco = escalado(linha.precoUnitario, 12, 2);
  if (linha.precoUnitario && preco === undefined) excede.precoUnitario = 'Até 12 algarismos e 2 casas decimais.';
  const desconto = escalado(linha.desconto || '0', 12, 2);
  if (desconto === undefined) excede.desconto = 'Até 12 algarismos e 2 casas decimais.';
  const taxa = escalado(linha.taxaIva, 1, 6);
  if (!quantidade || preco === undefined || desconto === undefined || taxa === undefined) return { excede };

  // Quantidade a 4 casas vezes preço a 2: a base tem 6.
  const base = quantidade * preco - desconto * 10_000n;
  if (base < 0n) return { excede: { desconto: 'O desconto não pode exceder o valor da linha.' } };
  const subtotal = arredondar(base, 10_000n);
  const iva = arredondar(subtotal * taxa, 1_000_000n);
  const total = subtotal + iva;
  if (total >= MAXIMO_DO_DOCUMENTO) return { excede: { quantidade: 'O valor da linha é demasiado grande.' } };
  return { valores: { subtotal, iva, total }, excede };
}

export const somar = (linhas: Valores[]) =>
  linhas.reduce(
    (soma, l) => ({ subtotal: soma.subtotal + l.subtotal, iva: soma.iva + l.iva, total: soma.total + l.total }),
    { subtotal: 0n, iva: 0n, total: 0n },
  );

/** Um valor do contrato que pode vir sem as duas casas, como o limite de crédito. */
export function com2Casas(valor: string) {
  const [inteira = '0', decimal = ''] = valor.split('.');
  return `${inteira}.${decimal.padEnd(2, '0')}`;
}

/** pt-PT, a partir do texto do contrato ou de cêntimos. */
export function emDinheiro(valor: string | bigint) {
  const centimos = typeof valor === 'bigint' ? valor : BigInt(valor.replace('.', ''));
  const positivo = centimos < 0n ? -centimos : centimos;
  return `${centimos < 0n ? '-' : ''}${(positivo / 100n).toLocaleString('pt-PT')},${String(positivo % 100n).padStart(2, '0')}`;
}

/** Sem os zeros a mais: «10.0000» é «10». */
export function emQuantidade(valor: string) {
  const [inteira = '0', decimal = ''] = valor.split('.');
  const casas = decimal.replace(/0+$/, '');
  return BigInt(inteira).toLocaleString('pt-PT') + (casas && `,${casas}`);
}

/** A fracção do contrato em percentagem: «0.165» é «16,5%». */
export function emPercentagem(taxa: string) {
  const [inteira = '0', decimal = ''] = taxa.split('.');
  const casas = decimal.padEnd(2, '0');
  return `${emQuantidade(`${inteira}${casas.slice(0, 2)}.${casas.slice(2)}`)}%`;
}

/** Os cêntimos do que se escreveu num campo de dinheiro; undefined se não for um valor. */
export const emCentimos = (texto: string) => escalado(decimalDigitado(texto), 12, 2);

/** Cêntimos na forma do contrato. */
export const deCentimos = (centimos: bigint) => `${centimos / 100n}.${String(centimos % 100n).padStart(2, '0')}`;

/** A quantidade do contrato ou do ecrã mais uma unidade; o que não se percebe conta como zero. */
export function maisUm(quantidade: string) {
  const soma = (escalado(decimalDigitado(quantidade), 10, 4) ?? 0n) + 10_000n;
  const casas = String(soma % 10_000n).padStart(4, '0').replace(/0+$/, '');
  return `${soma / 10_000n}${casas && `,${casas}`}`;
}

/** Se a quantidade pedida passa do disponível, que pode ser negativo. */
export function passaDe(quantidade: string, disponivel: string) {
  const pedida = escalado(decimalDigitado(quantidade), 10, 4);
  return pedida !== undefined && (disponivel.startsWith('-') || pedida > (escalado(disponivel, 14, 4) ?? 0n));
}

/** A quantidade do contrato ou do ecrã em décimas de milésimo; undefined se não for uma quantidade. */
export const quantidadeDigitada = (texto: string) => escalado(decimalDigitado(texto), 10, 4);
