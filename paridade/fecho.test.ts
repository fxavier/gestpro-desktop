/**
 * Corre um cenário do fecho do mês no gespro real e escreve o que ficou gravado. Usa a bancada dos outros
 * cenários (`bancada.ts`) e acrescenta o que ela não tem: faturas, notas, devoluções, IVA e períodos.
 * Só chama serviços reais. Nenhum id sai: cada um troca-se pelo número do documento ou pelo mês.
 */
import { readFileSync, writeFileSync } from 'node:fs';
import { expect, it, vi } from 'vitest';
import { montar } from './paridade-bancada-fecho';

type Reg = Record<string, any>;
vi.mock('@/lib/auth', () => ({ auth: vi.fn(async () => ({ user: { emailVerificado: true } })) }));

const d = (v: any, casas = 2) => (v == null ? null : v.toFixed(casas));
const iso = (v: Date | null) => v?.toISOString() ?? null;
const texto = (v: unknown) => JSON.stringify(v);

it('corre o cenário', async () => {
  const c = JSON.parse(readFileSync(process.env.PARIDADE_CENARIO!, 'utf8'));
  const b = (await montar(c)) as any;
  const { db, op, id, registar, nomes, nomeDe } = b;
  const fat = (await import('@/server/services/financas/faturacao.service')) as any;
  const cont = (await import('@/server/services/financas/contabilidade.service')) as any;
  const iva = (await import('@/server/services/financas/apuramento-iva.service')) as any;
  const reg = (await import('@/server/services/financas/regularizacao-inventario.service')) as any;
  const { devolucaoService } = (await import('@/server/services/comercial')) as any;
  const { verificarIntegridadeFiscal } = (await import('@/server/services/financas/integridade-fiscal.service')) as any;
  const { serializarDocumentoParaHash } = (await import('@/lib/documents/fatura-model')) as any;
  const vf = (await import('@/lib/validations/faturacao')) as any;
  const vc = (await import('@/lib/validations/contabilidade')) as any;
  const vi_ = (await import('@/lib/validations/apuramento-iva')) as any;
  const vr = (await import('@/lib/validations/regularizacao-inventario')) as any;
  const vv = (await import('@/lib/validations/vendas')) as any;
  const de = { tenantId: 'tenant-paridade' };

  const periodo = async (codigo: string) => (await db.periodoContabil.findFirstOrThrow({ where: { ...de, codigo } })).id as string;
  // O apuramento mais recente do mês, seja qual for o estado: é o que o ecrã do gespro mostra.
  const apuramento = async (codigo: string) =>
    (await db.apuramentoIva.findFirstOrThrow({ where: { ...de, periodoId: await periodo(codigo) }, orderBy: { versao: 'desc' } })).id as string;
  const linhas = (ls: Reg[]) => ls.map((l, i) => {
    const p = c.produtos[l.produto];
    const taxaIva = Number(p.taxaIva);
    return {
      produtoId: id('produto', l.produto), descricao: p.nome, quantidade: l.quantidade, precoUnitario: l.preco ?? Number(p.precoVenda), taxaIva,
      ...(taxaIva === 0 && { motivoIsencao: 'Isento nos termos do Código do IVA' }), ordemLinha: i,
    };
  });

  Object.assign(op, {
    fatura: async (p: Reg, ctx: any) => {
      const r = await fat.emitirFatura(vf.EmitirFaturaSchema.parse({ clienteId: id('cliente', p.cliente), dataEmissao: p.data, dataVencimento: p.vencimento, linhas: linhas(p.linhas) }), ctx);
      if (p.id) registar('fatura', p.id, r.id);
    },
    notaCredito: async (p: Reg, ctx: any) => {
      const r = await fat.emitirNotaCredito(vf.EmitirNotaCreditoSchema.parse({ faturaOriginalId: id('fatura', p.fatura), motivo: p.motivo, dataEmissao: p.data, linhas: linhas(p.linhas) }), ctx);
      if (p.id) registar('notaCredito', p.id, r.id);
    },
    notaDebito: async (p: Reg, ctx: any) => {
      const r = await fat.emitirNotaDebito(vf.EmitirNotaDebitoSchema.parse({ clienteId: id('cliente', p.cliente), faturaReferenciaId: id('fatura', p.fatura), motivo: p.motivo, dataEmissao: p.data, linhas: linhas(p.linhas) }), ctx);
      if (p.id) registar('notaDebito', p.id, r.id);
    },
    cancelarNotaCredito: async (p: Reg, ctx: any) => void (await fat.cancelarNotaCredito(id('notaCredito', p.nota), p.motivo, ctx)),
    cancelarNotaDebito: async (p: Reg, ctx: any) => void (await fat.cancelarNotaDebito(id('notaDebito', p.nota), p.motivo, ctx)),
    receber: async (p: Reg, ctx: any) => {
      const v = vf.RegistarPagamentoFaturaSchema.parse({ faturaId: id('fatura', p.fatura), valor: p.valor, dataPagamento: p.data, formaPagamento: 'NUMERARIO' });
      await fat.registarPagamento(v, { ...ctx, permissions: new Set(['caixa:operar']) });
    },
    // No gespro uma devolução pede-se e aprova-se antes de se processar; só o último passo mexe nas contas.
    pedirDevolucao: async (p: Reg, ctx: any) => {
      const cliente = await db.cliente.findFirstOrThrow({ where: { ...de, codigo: 'CF-000000' } });
      const r = await devolucaoService.criar(vv.CreateDevolucaoSchema.parse({
        clienteId: cliente.id, vendaId: id('venda', p.venda), motivo: 'DEFEITO', reembolso: true,
        itens: p.linhas.map((l: Reg) => ({ produtoId: id('produto', l.produto), nomeProduto: c.produtos[l.produto].nome, quantidade: l.quantidade, valorUnitario: Number(c.produtos[l.produto].precoVenda), taxaIva: Number(c.produtos[l.produto].taxaIva) })),
      }), ctx);
      registar('devolucao', p.id, r.id);
      await devolucaoService.aprovar(r.id, ctx);
    },
    processarDevolucao: async (p: Reg, ctx: any) => void (await devolucaoService.processar(id('devolucao', p.devolucao), ctx, { sessaoCaixaId: id('caixa', p.caixa), localizacaoId: id('armazem', p.armazem) })),
    lancarAMao: async (p: Reg, ctx: any) => {
      const diario = await db.diario.findFirstOrThrow({ where: { ...de, codigo: p.diario } });
      const contas = await db.contaPGC.findMany({ where: { ...de, codigo: { in: p.partidas.map((x: Reg) => x.conta) } } });
      const partidas = p.partidas.map(({ conta, ...x }: Reg) => ({ ...x, contaId: contas.find((k: any) => k.codigo === conta)?.id }));
      const r = await cont.criarLancamento(vc.CriarLancamentoSchema.parse({ data: p.data, diarioId: diario.id, historico: p.historico, partidas }), ctx);
      await cont.confirmarLancamento(r.id, ctx);
    },
    abrirExercicio: async (p: Reg, ctx: any) => void (await cont.abrirExercicio(vc.AbrirExercicioSchema.parse({ ano: p.ano }), ctx)),
    definirInventario: async (p: Reg, ctx: any) => void (await reg.definirSistemaInventario(vr.DefinirSistemaInventarioSchema.parse({ sistema: p.sistema }), ctx)),
    regularizarInventario: async (p: Reg, ctx: any) => {
      const custos = Object.fromEntries(Object.entries(p.custos ?? {}).map(([k, v]) => [id('produto', k), v]));
      await reg.regularizarInventario(vr.RegularizarInventarioSchema.parse({ periodoId: await periodo(p.mes), custosDeclarados: custos }), ctx);
    },
    apurar: async (p: Reg, ctx: any) => void (await iva.apurarIva(vi_.ApurarIvaSchema.parse({ periodoId: await periodo(p.mes) }), ctx)),
    estornarApuramento: async (p: Reg, ctx: any) => void (await iva.estornarApuramentoIva(vi_.EstornarApuramentoSchema.parse({ apuramentoId: await apuramento(p.mes), motivo: p.motivo }), ctx)),
    declarar: async (p: Reg, ctx: any) => void (await iva.marcarDeclarado(vi_.MarcarDeclaradoSchema.parse({ apuramentoId: await apuramento(p.mes), declaradoEm: p.data, referenciaEntrega: p.referencia }), ctx)),
    fechar: async (p: Reg, ctx: any) => {
      const r = await cont.fecharPeriodo(vc.FecharPeriodoSchema.parse({ id: await periodo(p.mes) }), ctx);
      // Aqui o gespro não dá um código: devolve a lista. O nome da recusa é só deste ficheiro.
      if (!r.ok) return { recusa: 'IMPEDIMENTOS', impedimentos: r.impedimentos };
    },
    reabrir: async (p: Reg, ctx: any) => void (await cont.reabrirPeriodo(vc.ReabrirPeriodoSchema.parse({ id: await periodo(p.mes), motivo: p.motivo }), ctx)),
  });

  /** O que a bancada não vê. Cada linha leva uma chave e o que se mostra; dá também nome a tudo o que um lançamento pode citar. */
  async function retrato(): Promise<Record<string, Map<string, Reg>>> {
    const mapa = (ls: any[], chave: string[], valor: (x: any) => Reg) => new Map(ls.map((x) => {
      const v = valor(x);
      return [x.id, { chave: Object.fromEntries(chave.map((k) => [k, v[k]])), ...v }] as [string, Reg];
    }));
    const periodos = await db.periodoContabil.findMany({ where: de, orderBy: { codigo: 'asc' } });
    for (const x of periodos) nomes.set(x.id, x.codigo);
    const lancs = await db.lancamento.findMany({ where: de, include: { diario: true } });
    for (const x of lancs) nomes.set(x.id, `${x.diario.codigo} ${x.periodoFiscal} ${x.numero}`);
    const debitos = await db.notaDebito.findMany({ where: de, orderBy: { numero: 'asc' }, include: { faturaReferencia: true, linhas: { orderBy: { ordemLinha: 'asc' } } } });
    const devolucoes = await db.devolucao.findMany({ where: de, orderBy: { numero: 'asc' } });
    for (const x of [...debitos, ...devolucoes]) nomes.set(x.id, x.numero);
    for (const x of await db.notaCredito.findMany({ where: de })) nomes.set(x.id, x.numero);
    for (const x of await db.venda.findMany({ where: de })) nomes.set(x.id, x.numero);
    const porPeriodo = { where: de, include: { periodo: true }, orderBy: [{ periodo: { codigo: 'asc' } }, { versao: 'asc' }] };
    const ordem = (a: Reg, z: Reg) => (a.tipo + a.conta < z.tipo + z.conta ? -1 : 1);
    return {
      notasDebito: mapa(debitos, ['numero'], (x) => ({
        numero: x.numero, estado: x.status, fatura: x.faturaReferencia?.numero ?? null, natureza: x.natureza, motivo: x.motivo, dataEmissao: iso(x.dataEmissao),
        nuitEmitente: x.nuitEmitente, nuitCliente: x.nuitCliente, subtotal: d(x.subtotal), ivaTotal: d(x.ivaTotal), total: d(x.total),
        linhas: x.linhas.map((l: any) => ({
          ordem: l.ordemLinha, produto: nomeDe(l.produtoId), descricao: l.descricao, quantidade: d(l.quantidade, 4), precoUnitario: d(l.precoUnitario), desconto: d(l.desconto),
          taxaIva: d(l.taxaIva, 4), subtotal: d(l.subtotal), ivaItem: d(l.ivaItem), total: d(l.total), motivoIsencao: l.motivoIsencao,
        })),
        serializacao: serializarDocumentoParaHash({ ...x, serieTipo: 'NOTA_DEBITO' }, { nuitEmitente: x.nuitEmitente, nuitAdquirente: x.nuitCliente, extras: [x.faturaReferencia?.numero ?? '', x.motivo] }),
        hash: x.hashValidacao, lancamento: nomeDe(x.lancamentoId),
      })),
      devolucoes: mapa(devolucoes, ['numero'], (x) => ({
        numero: x.numero, estado: x.status, venda: nomeDe(x.vendaId), total: d(x.valorTotal), reembolso: x.reembolso, notaCredito: nomeDe(x.notaCreditoId),
      })),
      estornos: mapa(lancs.filter((x: any) => x.lancamentoEstornoId), ['lancamento'], (x) => ({
        lancamento: nomeDe(x.lancamentoEstornoId), estornadoPor: nomeDe(x.id), motivo: x.observacoes,
      })),
      periodos: mapa(periodos, ['periodo'], (x) => ({ periodo: x.codigo, estado: x.estado, fechadoEm: iso(x.fechadoEm), fechadoPor: nomeDe(x.fechadoPorId) })),
      apuramentos: mapa(await db.apuramentoIva.findMany({ ...porPeriodo, include: { periodo: true, linhas: true } }), ['periodo', 'versao'], (x) => ({
        periodo: x.periodo.codigo, versao: x.versao, estado: x.estado, lancamento: nomeDe(x.lancamentoId), liquidado: d(x.totalIvaLiquidado), dedutivel: d(x.totalIvaDedutivel),
        regularizacoes: d(x.totalRegularizacoes), creditoAnterior: d(x.creditoReportado), saldo: d(x.saldoApuramento), por: nomeDe(x.apuradoPorId),
        declaradoEm: iso(x.declaradoEm), declaradoPor: nomeDe(x.declaradoPorId), referencia: x.referenciaEntrega,
        // O gespro não numera as linhas do apuramento: a ordem daqui é débito, depois crédito, por conta.
        linhas: x.linhas.map((l: any) => ({
          conta: l.contaCodigo, nome: l.contaNome, tipo: l.tipoMovimento, base: d(l.baseImponivel), taxa: d(l.taxaAplicada, 4), imposto: d(l.valorImposto), divergencia: d(l.divergenciaBase),
        })).sort((a: Reg, z: Reg) => (a.tipo === z.tipo ? ordem(a, z) : a.tipo > z.tipo ? -1 : 1)),
      })),
      fechos: mapa(await db.fechoPeriodo.findMany({ where: de, include: { periodo: true }, orderBy: { fechadoEm: 'asc' } }), ['periodo', 'em'], (x) => ({
        periodo: x.periodo.codigo, em: iso(x.fechadoEm), por: nomeDe(x.fechadoPorId), balancete: x.fotografia.map(({ contaId: _, ...l }: Reg) => l),
      })),
      reaberturas: mapa(await db.reaberturaPeriodo.findMany({ where: de, include: { periodo: true }, orderBy: { createdAt: 'asc' } }), ['periodo', 'em'], (x) => ({
        periodo: x.periodo.codigo, em: iso(x.createdAt), por: nomeDe(x.reabertoPorId), motivo: x.motivo,
      })),
      configuracao: mapa(await db.configuracaoFiscal.findMany({ where: de }), [], (x) => ({ sistemaInventario: x.sistemaInventario })),
      regularizacoesInventario: mapa(await db.regularizacaoInventario.findMany(porPeriodo), ['periodo', 'versao'], (x) => ({
        periodo: x.periodo.codigo, versao: x.versao, estado: x.estado, inicial: x.inicial, inventarioInicial: d(x.valorEi), compras: d(x.valorCompras),
        inventarioFinal: d(x.valorEf), custoDasVendas: d(x.cmv), lancamento: nomeDe(x.lancamentoId),
      })),
    };
  }

  // O estado de cada lançamento, à parte: a bancada não o mostra. Um estorno muda o do original.
  const estados = async () => {
    const ls = await db.lancamento.findMany({ where: de, include: { diario: true } });
    return new Map<string, string>(ls.map((x: any) => [`${x.diario.codigo} ${x.periodoFiscal} ${x.numero}`, x.status] as [string, string]).sort());
  };
  let estadosAntes = await estados();
  let antes = await retrato();
  /** Como na bancada: o novo sai inteiro; do que mudou, a chave e os campos que mudaram. */
  async function oQueMudou(): Promise<Reg> {
    const agora = await retrato(); // primeiro: a bancada precisa dos nomes
    const mudou: Reg = await b.oQueMudou();
    for (const [tabela, e] of Object.entries(agora)) {
      const era = antes[tabela]!;
      for (const k of era.keys()) if (!e.has(k)) throw new Error(`${tabela}: desapareceu uma linha`);
      // Os 13 períodos nascem juntos, com o exercício: só o mês e o estado.
      if (tabela === 'periodos') {
        const novos = [...e].filter(([k]) => !era.has(k)).map(([, v]) => [v.periodo, v.estado]);
        if (novos.length) mudou.periodosCriados = Object.fromEntries(novos);
      }
      const lista = [...e].filter(([k, v]) => texto(era.get(k)) !== texto(v) && (tabela !== 'periodos' || era.has(k))).map(([k, { chave, ...v }]) => {
        const a = era.get(k);
        return a ? { ...chave, ...Object.fromEntries(Object.entries(v).filter(([campo, x]) => texto(a[campo]) !== texto(x))) } : v;
      });
      if (lista.length) mudou[tabela] = lista;
    }
    const estadosAgora = await estados();
    const mudados = [...estadosAgora].filter(([k, v]) => estadosAntes.get(k) !== v);
    if (mudados.length) mudou.estadosDosLancamentos = Object.fromEntries(mudados);
    estadosAntes = estadosAgora;
    antes = agora;
    return mudou;
  }

  const passos: unknown[] = [];
  for (const { op: nomeOp, hora, nome, diferenca, ...p } of c.passos) {
    const resultado = await b.executar(nomeOp, hora, p);
    const mudou = await oQueMudou();
    // Uma operação recusada não deixa nada.
    if ('recusa' in resultado) expect(mudou, nome).toEqual({});
    passos.push({ nome, op: nomeOp, hora, ...(diferenca && { diferenca }), ...resultado, ...mudou });
  }

  const r = await b.retrato();
  const balancetes = [];
  for (const [a, z, diferenca] of c.balancetes) balancetes.push({ ...(diferenca && { diferenca }), ...(await b.balancete(a, z)) });
  const fim = {
    diferenca: c.diferencaNoFim,
    series: Object.fromEntries([...r.series].filter(([k]: [string]) => /^(VND|FR|FAT|NC|ND|CXS)\//.test(k))),
    periodos: Object.fromEntries([...antes.periodos!.values()].filter((x) => x.estado !== 'ABERTO').map((x) => [x.periodo, x.estado])),
    integridade: await verificarIntegridadeFiscal(de.tenantId, db),
    balancetes,
  };
  writeFileSync(process.env.PARIDADE_SAIDA!, JSON.stringify({ commit: '4362766', passos, fim }, null, 1) + '\n');
}, 300_000);
