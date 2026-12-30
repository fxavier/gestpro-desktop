import { Recusa } from './servidor';

/** Os campos opcionais por preencher não seguem: o contrato recusa um e-mail vazio. */
export const opcionais = (dados: (nome: string) => string, ...nomes: string[]) =>
  Object.fromEntries(nomes.map((nome) => [nome, dados(nome).trim()]).filter(([, valor]) => valor));

/** Uma recusa vista pela própria interface, mostrada no campo como as do servidor. */
export const recusaDoCampo = (campo: string, mensagem: string) =>
  new Recusa(400, 'PEDIDO_INVALIDO', { [campo]: mensagem });
