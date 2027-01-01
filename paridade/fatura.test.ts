/**
 * Bancada de paridade: corre os serviços reais do gespro (commit congelado) sobre o cenário fixo e
 * escreve o que eles gravaram. Não é código do produto: `gerar.sh` copia-o para uma cópia
 * descartável do gespro e corre-o contra um PostgreSQL efémero.
 */
import { readFileSync, writeFileSync } from 'node:fs';
import { expect, it, vi } from 'vitest';

vi.mock('@/lib/auth', () => ({ auth: vi.fn(async () => ({ user: { emailVerificado: true } })) }));

it('emite o cenário', async () => {
  const { prismaBase: db } = (await import('@/server/db/client')) as any;
  const { runWithTenantContext } = (await import('@/server/db/tenant-extension')) as any;
  const fat = (await import('@/server/services/financas/faturacao.service')) as any;
  const cont = (await import('@/server/services/financas/contabilidade.service')) as any;
  const { EmitirFaturaSchema, EmitirNotaDebitoSchema } = await import('@/lib/validations/faturacao');
  const { FiltroBalanceteSchema } = await import('@/lib/validations/contabilidade');
  const { serializarDocumentoParaHash } = await import('@/lib/documents/fatura-model');
  const { obterModeloFatura } = (await import('@/server/services/plataforma/documentos.service')) as any;
  const { bootstrapContabilidade, bootstrapSeriesDocumento } = await import('@/server/provisioning/tenant-bootstrap');

  const c = JSON.parse(readFileSync(process.env.PARIDADE_CENARIO!, 'utf8'));
  const T = 'tenant-paridade';
  const ctx = { tenantId: T, userId: 'user-paridade', permissions: new Set<string>() };
  const no = <R>(fn: () => Promise<R>): Promise<R> => runWithTenantContext(ctx, fn);
  const { nome, nuit, ...fiscal } = c.empresa;
  await db.tenant.create({ data: { id: T, nome, nuit, slug: 'paridade' } });
  await db.configuracaoFiscal.create({ data: { tenantId: T, ...fiscal } });
  await db.user.create({ data: { id: ctx.userId, tenantId: T, email: 'op@paridade.example', nome: 'Operador', keycloakSub: 'kc-paridade' } });
  await db.$transaction((tx: any) => bootstrapContabilidade(tx, T), { timeout: 60_000 });
  // Só as séries de 2026 e 2027. Em Dezembro o bootstrap junta a do ano seguinte: sem isto, o resultado mudava com o mês.
  for (const ano of [2026, 2027]) await db.$transaction((tx: any) => bootstrapSeriesDocumento(tx, T, ano));
  await db.serieDocumento.deleteMany({ where: { tenantId: T, ano: { notIn: [2026, 2027] } } });

  const clientes: Record<string, string> = {};
  for (const [k, { endereco, inactivo, ...v }] of Object.entries<any>(c.clientes)) {
    const r = await db.cliente.create({
      data: {
        tenantId: T, codigo: `CLI-${k}`, ...v, status: inactivo ? 'INATIVO' : 'ATIVO',
        ...(endereco && { enderecos: { create: { tenantId: T, tipo: 'FACTURACAO', ...endereco } } }),
      },
    });
    clientes[k] = r.id;
  }
  const categoria = await db.categoriaProduto.create({ data: { tenantId: T, nome: 'Geral' } });
  const produtos: Record<string, string> = {};
  for (const [sku, v] of Object.entries<any>(c.produtos)) {
    const r = await db.produto.create({ data: { tenantId: T, sku, categoriaId: categoria.id, unidadeMedida: 'UN', precoCompra: 1, margemLucro: 0, ...v } });
    produtos[sku] = r.id;
  }

  const contas = new Map((await db.contaPGC.findMany({ where: { tenantId: T } })).map((x: any) => [x.id, x.codigo]));
  const idDaConta = new Map([...contas].map(([id, codigo]) => [codigo, id]));
  const lancamento = async (id: string) => {
    const l = await db.lancamento.findFirstOrThrow({ where: { id }, include: { diario: true, partidas: true } });
    const partidas = l.partidas.map((x: any) => ({ conta: contas.get(x.contaId), tipo: x.tipo, valor: x.valor.toFixed(2), historico: x.historico }));
    partidas.sort((a: any, b: any) => (a.tipo + a.conta < b.tipo + b.conta ? 1 : -1));
    return {
      diario: l.diario.codigo, numero: l.numero, periodo: l.periodoFiscal, data: l.data.toISOString(), origem: l.origem,
      tipo: l.tipo, status: l.status, historico: l.historico, valorTotal: l.valorTotal.toFixed(2), partidas,
    };
  };
  const linhaGravada = (x: any) => ({
    ordem: x.ordemLinha, descricao: x.descricao, quantidade: x.quantidade.toFixed(4), taxaIva: x.taxaIva.toFixed(4),
    precoUnitario: x.precoUnitario.toFixed(2), desconto: x.desconto.toFixed(2), subtotal: x.subtotal.toFixed(2),
    ivaItem: x.ivaItem.toFixed(2), total: x.total.toFixed(2), motivoIsencao: x.motivoIsencao, contaVendas: x.contaVendasCodigo,
  });

  const faturas: Record<string, string> = {}; // por nome do passo
  const passos: unknown[] = [];
  for (const p of c.passos) {
    if (p.fecharPeriodo) {
      const { count } = await db.periodoContabil.updateMany({ where: { tenantId: T, codigo: p.fecharPeriodo }, data: { estado: 'FECHADO' } });
      expect(count, p.nome).toBe(1);
      continue;
    }
    const { cliente, linhas, ...resto } = p.fatura;
    const pedido = EmitirFaturaSchema.safeParse({
      ...resto,
      clienteId: clientes[cliente],
      linhas: linhas.map(({ produto, ...l }: any) => ({ ...l, ...(produto && { produtoId: produtos[produto] }) })),
    });
    if (!pedido.success) {
      passos.push({ nome: p.nome, recusa: 'VALIDACAO', campos: pedido.error.issues.map((i) => i.path.join('.')) });
      continue;
    }
    let f: any;
    try {
      f = await no(() => fat.emitirFatura(pedido.data, ctx));
    } catch (e: any) {
      if (!e?.code) throw e;
      passos.push({ nome: p.nome, recusa: e.code });
      continue;
    }
    f = await no(() => fat.obterFatura(f.id, ctx));
    faturas[p.nome] = f.id;
    passos.push({
      nome: p.nome,
      numero: f.numero,
      dataEmissao: f.dataEmissao.toISOString(),
      status: f.status,
      nuitEmitente: f.nuitEmitente,
      nuitCliente: f.nuitCliente,
      subtotal: f.subtotal.toFixed(2),
      ivaTotal: f.ivaTotal.toFixed(2),
      total: f.total.toFixed(2),
      linhas: f.linhas.map(linhaGravada),
      serializacao: serializarDocumentoParaHash({ ...f, serieTipo: 'FATURA' }, { nuitEmitente: f.nuitEmitente, nuitAdquirente: f.nuitCliente }),
      hash: f.hashValidacao,
      lancamento: await lancamento(f.lancamentoId),
      documento: await no(() => obterModeloFatura(f.id, ctx)),
    });
  }

  const balancete = async (dataInicio: string, dataFim: string) => {
    const b = await no(() => cont.gerarBalancete(FiltroBalanceteSchema.parse({ dataInicio, dataFim, comSaldoAnterior: true }), ctx)) as any;
    return {
      dataInicio, dataFim, totalDebitos: b.totalDebitos.toFixed(2), totalCreditos: b.totalCreditos.toFixed(2),
      contas: b.contas.map((x: any) => ({
        codigo: x.conta.codigo, nome: x.conta.nome, saldoAnterior: x.saldoAnterior.toFixed(2),
        debitos: x.debitos.toFixed(2), creditos: x.creditos.toFixed(2), saldoAtual: x.saldoAtual.toFixed(2),
      })),
    };
  };
  const seriesDe = async (tipo: string) => (await db.serieDocumento.findMany({ where: { tenantId: T, tipo }, orderBy: { ano: 'asc' } }))
    .map((s: any) => ({ prefixo: s.prefixo, ano: s.ano, proximoNumero: s.proximoNumero }));
  const series = await seriesDe('FATURA');
  const balancetes = [await balancete('2026-03-01', '2026-03-31'), await balancete('2026-07-01', '2026-07-31'), await balancete('2026-01-01', '2027-12-31')];

  // As notas de débito vêm depois dos balancetes de cima, que são só das faturas.
  const notas: unknown[] = [];
  for (const p of c.notasDebito) {
    const { cliente, fatura, conta, ...resto } = p.notaDebito;
    const pedido = EmitirNotaDebitoSchema.safeParse({
      ...resto, clienteId: clientes[cliente], ...(fatura && { faturaReferenciaId: faturas[fatura] }), ...(conta && { contaCreditoId: idDaConta.get(conta) }),
    });
    if (!pedido.success) {
      notas.push({ nome: p.nome, recusa: 'VALIDACAO', campos: pedido.error.issues.map((i) => i.path.join('.')) });
      continue;
    }
    let n: any;
    try {
      n = await no(() => fat.emitirNotaDebito(pedido.data, ctx));
    } catch (e: any) {
      if (!e?.code) throw e;
      notas.push({ nome: p.nome, recusa: e.code });
      continue;
    }
    n = await no(() => fat.obterNotaDebito(n.id, ctx));
    notas.push({
      nome: p.nome, numero: n.numero, fatura: n.faturaReferencia?.numero ?? null, natureza: n.natureza, motivo: n.motivo,
      dataEmissao: n.dataEmissao.toISOString(), status: n.status, nuitEmitente: n.nuitEmitente, nuitCliente: n.nuitCliente,
      subtotal: n.subtotal.toFixed(2), ivaTotal: n.ivaTotal.toFixed(2), total: n.total.toFixed(2), linhas: n.linhas.map(linhaGravada),
      serializacao: serializarDocumentoParaHash({ ...n, serieTipo: 'NOTA_DEBITO' }, { nuitEmitente: n.nuitEmitente, nuitAdquirente: n.nuitCliente, extras: [n.faturaReferencia?.numero ?? '', n.motivo] }),
      hash: n.hashValidacao, lancamento: await lancamento(n.lancamentoId),
    });
  }
  const notasDebito = { passos: notas, series: await seriesDe('NOTA_DEBITO'), balancete: await balancete('2027-01-01', '2027-01-31') };
  writeFileSync(process.env.PARIDADE_SAIDA!, JSON.stringify({ commit: '4362766', passos, series, balancetes, notasDebito }, null, 1) + '\n');
}, 120_000);
