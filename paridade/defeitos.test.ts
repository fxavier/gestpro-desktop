/**
 * Defeitos suspeitos do gespro, reproduzidos pelos serviços reais. Não fazem parte da referência de paridade:
 * cada teste afirma o valor OBSERVADO e falha se o gespro se portar de outra maneira.
 */
import { beforeAll, expect, it, vi } from 'vitest';
import { montar } from './paridade-bancada';

vi.mock('@/lib/auth', () => ({ auth: vi.fn(async () => ({ user: { emailVerificado: true } })) }));

const HORA = '2026-05-04T08:00:00.000Z';
const prod = (precoVenda = '1000.00') => ({ nome: 'Artigo', categoria: 'Geral', precoVenda, taxaIva: '0.16' });
let b: Awaited<ReturnType<typeof montar>>;
const faz = async (op: string, p: object): Promise<any> => ({ ...(await b.executar(op, HORA, p)), ...(await b.oQueMudou()) });
const entrada = (produto: string, quantidade: number) => faz('entrada', { produto, armazem: 'L1', quantidade });

beforeAll(async () => {
  b = await montar({
    inicio: HORA, utilizadores: ['Operador'], categorias: { Geral: null }, armazens: { L1: { nome: 'Loja' } },
    empresa: { nome: 'Defeitos, Lda', nuit: '400123456', regimeIva: 'NORMAL' },
    terminais: { T1: { nome: '1' }, T2: { nome: '2' } },
    produtos: { D1: prod('10.00'), D1V: prod('10.00'), D3: prod(), D7: prod(), POS: prod() },
    clientes: { K: { nome: 'Cliente', tipo: 'JURIDICA', nuit: '400000011', email: 'k@cliente.example', telefone: '840000001', diasPagamento: 30 } },
  });
  await entrada('POS', 100);
}, 120_000);

it('D-1: saldo e movimento arredondam em separado', async () => {
  await entrada('D1', 10);
  const baixa = await faz('baixa', { produto: 'D1', armazem: 'L1', quantidade: 1.255 });
  expect(baixa.saldos).toEqual({ 'D1 em L1': '8.75' });
  expect(baixa.movimentosStock[0].quantidade).toBe('1.26');
  // Uma baixa de 0,004 grava um movimento de zero e não muda o saldo.
  const nada = await faz('baixa', { produto: 'D1', armazem: 'L1', quantidade: 0.004 });
  expect(nada.saldos).toBeUndefined();
  expect(nada.movimentosStock[0].quantidade).toBe('0.00');
});

it('D-3: vender entre abrir a contagem e contar tira o stock duas vezes', async () => {
  await entrada('D3', 100);
  await faz('abrirCaixa', { id: 'CX0', terminal: 'T1', fundo: 0 });
  await faz('abrirPos', { id: 'POS0', caixa: 'CX0' });
  await faz('abrirContagem', { id: 'C3', armazem: 'L1', cega: false });
  await faz('vender', { pos: 'POS0', linhas: [{ produto: 'D3', quantidade: 5 }], pagamentos: [{ tipo: 'CARTAO', valor: 5800 }] });
  await faz('contar', { contagem: 'C3', produto: 'D3', quantidade: '95' });
  for (const [produto, quantidade] of [['D1', '8.75'], ['POS', '100']]) await faz('contar', { contagem: 'C3', produto, quantidade });
  const r = await faz('reconciliar', { contagem: 'C3', aprovar: false });
  expect(r.saldos).toEqual({ 'D3 em L1': '90.00' }); // na prateleira estão 95
  await faz('fecharCaixa', { caixa: 'CX0', contado: 0 });
});

it('D-7: justificar uma falta de 50% passa sem aprovação e sem ajuste', async () => {
  await entrada('D7', 10);
  await faz('abrirContagem', { id: 'C7', armazem: 'L1', cega: false });
  for (const [produto, quantidade] of [['D1', '8.75'], ['D3', '90'], ['POS', '100'], ['D7', '5']]) await faz('contar', { contagem: 'C7', produto, quantidade });
  expect((await faz('reconciliar', { contagem: 'C7', aprovar: false })).recusa).toBe('DISCREPANCIA_SEM_APROVACAO');
  await faz('justificar', { contagem: 'C7', produto: 'D7', texto: 'Não sei' });
  const r = await faz('reconciliar', { contagem: 'C7', aprovar: false });
  expect(r).toMatchObject({ ajustesGerados: 0, contagens: [{ estado: 'RECONCILIADA' }] });
  expect(r.contagens[0].aprovadaPor).toBeUndefined(); // não mudou: continua sem aprovador
  expect(r.saldos).toBeUndefined();
  // E nem é preciso contar.
  await faz('abrirContagem', { id: 'C7B', armazem: 'L1', categoria: 'Geral', cega: false });
  for (const produto of ['D1', 'D3', 'POS', 'D7']) await faz('justificar', { contagem: 'C7B', produto, texto: 'Não contei' });
  expect(await faz('reconciliar', { contagem: 'C7B', aprovar: false })).toMatchObject({ ajustesGerados: 0 });
});

it('Caixa D-7: a sangria não olha ao que há na gaveta', async () => {
  await faz('abrirCaixa', { id: 'CXS', terminal: 'T1', fundo: 100 });
  expect((await faz('sangria', { caixa: 'CXS', valor: 500, motivo: 'Mais do que há' })).recusa).toBeUndefined();
  const { caixas } = await faz('fecharCaixa', { caixa: 'CXS', contado: 0 });
  expect(caixas[0]).toMatchObject({ totalSaidas: '500.00', contado: '0.00', diferenca: '400.00' }); // esperado: −400
});

it('Caixa D-3: com dois caixas abertos, a anulação tira o dinheiro de um que não é o da venda', async () => {
  await faz('abrirCaixa', { id: 'CXA', terminal: 'T1', fundo: 100 });
  await faz('abrirCaixa', { id: 'CXB', terminal: 'T2', fundo: 100 });
  await faz('abrirPos', { id: 'POSA', caixa: 'CXA' });
  await faz('abrirPos', { id: 'POSB', caixa: 'CXB' });
  const linhas = [{ produto: 'POS', quantidade: 1 }], pagamentos = [{ tipo: 'DINHEIRO', valor: 1160 }];
  const saiuDe: string[][] = [];
  for (const [venda, pos] of [['VA', 'POSA'], ['VB', 'POSB']]) {
    const v = await faz('vender', { id: venda, pos, linhas, pagamentos });
    const a = await faz('anular', { venda, motivo: 'Teste' });
    saiuDe.push([v.movimentosCaixa[0].caixa, a.movimentosCaixa[0].caixa]);
  }
  // As duas anulações saem do primeiro caixa. A consulta não tem ordem: é o que a base calhou devolver.
  expect(saiuDe).toEqual([['CXS/2026/000003', 'CXS/2026/000003'], ['CXS/2026/000004', 'CXS/2026/000003']]);
  // Com 1160,00 trocados entre gavetas: num a contagem certa dá a mais, no outro a menos.
  for (const [caixa, contado, diferenca] of [['CXA', 100, '1160.00'], ['CXB', 100, '-1160.00']])
    expect((await faz('fecharCaixa', { caixa, contado })).caixas[0].diferenca).toBe(diferenca);
});

it('Caixa D-10: o servidor aceita o preço, a taxa e o desconto que o cliente mandar', async () => {
  await faz('abrirCaixa', { id: 'CXP', terminal: 'T1', fundo: 0 });
  await faz('abrirPos', { id: 'POSP', caixa: 'CXP' });
  // O produto custa 1000,00 a 16%.
  const preco = await faz('vender', { pos: 'POSP', linhas: [{ produto: 'POS', quantidade: 1, preco: 1 }], pagamentos: [{ tipo: 'CARTAO', valor: 1.16 }] });
  expect(preco.documentos[0]).toMatchObject({ tipo: 'FATURA_RECIBO', subtotal: '1.00', ivaTotal: '0.16', total: '1.16' });
  const taxa = await faz('vender', { pos: 'POSP', linhas: [{ produto: 'POS', quantidade: 1, taxaIva: 0 }], pagamentos: [{ tipo: 'CARTAO', valor: 1000 }] });
  expect(taxa.documentos[0]).toMatchObject({ ivaTotal: '0.00', total: '1000.00' });
  await faz('fecharCaixa', { caixa: 'CXP', contado: 0 });
});

it('Caixa D-14: devolver em dinheiro uma venda a crédito por pagar', async () => {
  const { devolucaoService } = (await import('@/server/services/comercial')) as any;
  const { CreateDevolucaoSchema } = await import('@/lib/validations/vendas');
  await faz('abrirCaixa', { id: 'CXD', terminal: 'T1', fundo: 2000 });
  await faz('abrirPos', { id: 'POSD', caixa: 'CXD' });
  await faz('vender', { id: 'VD', pos: 'POSD', cliente: 'K', linhas: [{ produto: 'POS', quantidade: 1 }], pagamentos: [{ tipo: 'CREDITO', valor: 1160 }] });
  const ctx = b.ctx('Operador');
  const pedido = CreateDevolucaoSchema.parse({
    clienteId: b.id('cliente', 'K'), vendaId: b.id('venda', 'VD'), motivo: 'DEFEITO', reembolso: true,
    itens: [{ produtoId: b.id('produto', 'POS'), nomeProduto: 'Artigo', quantidade: 1, valorUnitario: 1000, taxaIva: 0.16 }],
  });
  await b.no(ctx, async () => {
    const dev = await devolucaoService.criar(pedido, ctx);
    await devolucaoService.aprovar(dev.id, ctx);
    await devolucaoService.processar(dev.id, ctx, { sessaoCaixaId: b.id('caixa', 'CXD'), localizacaoId: b.id('armazem', 'L1') });
  });
  const fatura = await b.db.fatura.findFirstOrThrow({ where: { vendaId: b.id('venda', 'VD') } });
  const saida = await b.db.movimentoCaixa.findFirstOrThrow({ where: { sessaoCaixaId: b.id('caixa', 'CXD'), tipo: 'DEVOLUCAO' } });
  const cliente = (await b.balancete('2026-05-01', '2026-05-31')).contas.find((x: any) => x.codigo === '411');
  expect(saida.valor.toFixed(2)).toBe('1160.00'); // sai dinheiro que nunca entrou
  expect({ estado: fatura.status, pago: fatura.totalPago.toFixed(2) }).toEqual({ estado: 'EMITIDA', pago: '0.00' });
  expect(cliente.saldoAtual).toBe('1160.00'); // e o cliente continua a dever tudo
});
