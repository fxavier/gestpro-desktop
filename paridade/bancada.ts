/**
 * Bancada de paridade de stock, caixa e POS: monta uma empresa no gespro congelado, executa operações
 * pelos serviços reais e diz o que cada uma mudou na base. Não é código do produto: `gerar.sh` copia-a
 * para uma cópia descartável do gespro.
 *
 * O relógio é o do passo (só o `Date` é falso), por isso o resultado não depende do dia em que se corre.
 * Os ids nunca saem: cada um troca-se pelo nome do cenário ou pelo número do documento.
 */
import { createHash } from 'node:crypto';
import { expect, vi } from 'vitest';

type Reg = Record<string, any>;
type Retrato = Record<string, Map<string, any>>;

const d = (v: any, casas = 2) => (v == null ? null : v.toFixed(casas));
const iso = (v: Date | null) => v?.toISOString() ?? null;
const texto = (v: unknown) => JSON.stringify(v);

export async function montar(c: Reg) {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date(c.inicio) });
  const { prismaBase: db } = (await import('@/server/db/client')) as any;
  const { runWithTenantContext } = (await import('@/server/db/tenant-extension')) as any;
  const { bootstrapContabilidade, bootstrapSeriesDocumento } = await import('@/server/provisioning/tenant-bootstrap');
  const stock = (await import('@/server/services/inventario/stock.service')) as any;
  const contagem = (await import('@/server/services/inventario/contagem-stock.service')) as any;
  const caixa = (await import('@/server/services/financas/caixa.service')) as any;
  const contas = (await import('@/server/services/financas/conta-vendas.service')) as any;
  const cont = (await import('@/server/services/financas/contabilidade.service')) as any;
  const { vendaService, sessaoPOSService } = (await import('@/server/services/comercial')) as any;
  const { obterModeloFatura } = (await import('@/server/services/plataforma/documentos.service')) as any;
  const { verificarIntegridadeFiscal } = (await import('@/server/services/financas/integridade-fiscal.service')) as any;
  const { serializarDocumentoParaHash } = await import('@/lib/documents/fatura-model');
  const { calcularTotaisVendaPOS } = await import('@/lib/vendas-totais');
  const { resolverPagamentosPOS } = await import('@/lib/pos-pagamentos');
  const vs = (await import('@/lib/validations/stock')) as any;
  const vct = (await import('@/lib/validations/inventario-contagem')) as any;
  const vcx = (await import('@/lib/validations/caixa')) as any;
  const vv = (await import('@/lib/validations/vendas')) as any;
  const { FiltroBalanceteSchema } = await import('@/lib/validations/contabilidade');

  const T = 'tenant-paridade';
  const de = { tenantId: T };
  // Nome do cenário → id, por espécie; e id → nome, para nunca sair um id.
  const ids: Record<string, Record<string, string>> = {};
  const nomes = new Map<string, string>();
  const registar = (especie: string, nome: string, id: string) => {
    (ids[especie] ??= {})[nome] = id;
    nomes.set(id, nome);
  };
  // Um nome que o cenário não criou vira um id bem formado que não existe na base.
  const id = (especie: string, nome?: string) => (nome === undefined ? undefined : (ids[especie]?.[nome] ?? 'cinexistente0000000000000'));
  const nomeDe = (v: string | null) => {
    if (v == null) return null;
    if (!nomes.has(v)) throw new Error(`id sem nome: ${v}`);
    return nomes.get(v)!;
  };

  const { nome, nuit, ...fiscal } = c.empresa;
  await db.tenant.create({ data: { id: T, nome, nuit, slug: 'paridade' } });
  await db.configuracaoFiscal.create({ data: { ...de, ...fiscal } });
  for (const [i, u] of (c.utilizadores as string[]).entries()) {
    const r = await db.user.create({ data: { id: `cparidade${i}`, ...de, email: `u${i}@paridade.example`, nome: u, keycloakSub: `kc-${i}` } });
    registar('utilizador', u, r.id);
  }
  await db.$transaction((tx: any) => bootstrapContabilidade(tx, T), { timeout: 60_000 });
  // Só as séries de 2026 e 2027, como na bancada da fatura.
  for (const ano of [2026, 2027]) await db.$transaction((tx: any) => bootstrapSeriesDocumento(tx, T, ano));
  await db.serieDocumento.deleteMany({ where: { ...de, ano: { notIn: [2026, 2027] } } });
  const contasPgc = new Map<string, string>((await db.contaPGC.findMany({ where: de })).map((x: any) => [x.id, x.codigo]));
  const idDaConta = new Map([...contasPgc].map(([k, v]) => [v, k]));

  for (const [k, conta] of Object.entries<any>(c.categorias)) {
    const r = await db.categoriaProduto.create({ data: { ...de, nome: k } });
    registar('categoria', k, r.id);
    if (conta) await db.contaVendasCategoria.create({ data: { ...de, categoriaProdutoId: r.id, contaId: idDaConta.get(conta)! } });
  }
  for (const [sku, { categoria, ...v }] of Object.entries<any>(c.produtos)) {
    const r = await db.produto.create({
      data: { ...de, sku, categoriaId: id('categoria', categoria), unidadeMedida: 'UN', precoCompra: 1, margemLucro: 0, ...v },
    });
    registar('produto', sku, r.id);
  }
  // O armazém por omissão da venda é o activo mais antigo: um segundo entre cada um.
  for (const [i, [k, v]] of Object.entries<any>(c.armazens).entries()) {
    const r = await db.localizacao.create({ data: { ...de, codigo: k, tipo: 'ARMAZEM', ...v, createdAt: new Date(Date.now() + i * 1000) } });
    registar('armazem', k, r.id);
  }
  for (const [k, v] of Object.entries<any>(c.terminais)) registar('terminal', k, (await db.terminalPOS.create({ data: { ...de, codigo: k, ...v } })).id);
  for (const [k, { inactivo, ...v }] of Object.entries<any>(c.clientes)) {
    const r = await db.cliente.create({ data: { ...de, codigo: `CLI-${k}`, ...v, status: inactivo ? 'INATIVO' : 'ATIVO' } });
    registar('cliente', k, r.id);
  }
  nomes.set((await db.cliente.findFirstOrThrow({ where: { ...de, codigo: 'CF-000000' } })).id, 'CONSUMIDOR_FINAL');

  // ─── O que está na base ──────────────────────────────────────────────────
  const hashes = new Map<string, string>(); // por documento, para confirmar a cadeia

  async function lancamentos() {
    const linhas = await db.lancamento.findMany({ where: de, include: { diario: true, partidas: true } });
    return new Map<string, any>(linhas.map((l: any) => [l.id, {
      diario: l.diario.codigo, numero: l.numero, periodo: l.periodoFiscal, data: iso(l.data), origem: l.origem,
      documento: l.documentoOrigemId && nomeDe(l.documentoOrigemId), historico: l.historico, valorTotal: d(l.valorTotal),
      partidas: l.partidas
        .map((x: any) => ({ conta: contasPgc.get(x.contaId), tipo: x.tipo, valor: d(x.valor), historico: x.historico }))
        .sort((a: any, b: any) => (a.tipo === b.tipo ? (texto(a) < texto(b) ? -1 : 1) : a.tipo > b.tipo ? -1 : 1)),
    }]));
  }

  /** O hash gravado tem de ser o da serialização mais o anterior da série; devolve o que o Java precisa para o refazer. */
  function selo(numero: string, hash: string, serializacao: string) {
    hashes.set(numero, hash);
    const anteriorNumero = numero.replace(/\d+$/, (n) => String(Number(n) - 1).padStart(n.length, '0'));
    const anterior = hashes.get(anteriorNumero) ?? '';
    expect(createHash('sha256').update(serializacao + anterior).digest('hex'), `hash de ${numero}`).toBe(hash);
    return { serializacao, hashAnterior: anterior, hash };
  }

  const linhaDoc = (x: any) => ({
    ordem: x.ordemLinha, produto: nomeDe(x.produtoId), descricao: x.descricao, quantidade: d(x.quantidade, 4), precoUnitario: d(x.precoUnitario),
    desconto: d(x.desconto), taxaIva: d(x.taxaIva, 4), subtotal: d(x.subtotal), ivaItem: d(x.ivaItem), total: d(x.total),
    motivoIsencao: x.motivoIsencao, ...('contaVendasCodigo' in x && { contaVendas: x.contaVendasCodigo }),
  });

  async function retrato(): Promise<Retrato> {
    const mapa = (linhas: any[], chave: (x: any) => string, valor: (x: any) => any) => new Map(linhas.map((x) => [chave(x), valor(x)]));
    const porNumero = { include: { serieDocumento: true, linhas: { orderBy: { ordemLinha: 'asc' } } }, orderBy: { numero: 'asc' }, where: de };
    const [vendas, faturas, notas, sessoes, sessoesPos, contagens] = await Promise.all([
      db.venda.findMany({ where: de, include: { itens: true, pagamentos: true }, orderBy: { numero: 'asc' } }),
      db.fatura.findMany(porNumero),
      db.notaCredito.findMany({ ...porNumero, include: { ...porNumero.include, faturaOriginal: true } }),
      db.sessaoCaixa.findMany({ where: de, orderBy: { numero: 'asc' } }),
      db.sessaoPOS.findMany({ where: de }),
      db.contagemStock.findMany({ where: de, include: { itens: true }, orderBy: { numero: 'asc' } }),
    ]);
    for (const x of [...vendas, ...faturas, ...notas, ...sessoes, ...contagens]) nomes.set(x.id, x.numero);
    const lancs = await lancamentos();
    const ref = (l: string | null) => l && `${lancs.get(l).diario} ${lancs.get(l).periodo} ${lancs.get(l).numero}`;
    return {
      series: mapa(await db.serieDocumento.findMany({ where: de, orderBy: [{ tipo: 'asc' }, { ano: 'asc' }] }), (s) => `${s.prefixo}/${s.ano}`, (s) => s.proximoNumero),
      saldos: mapa(
        (await db.saldoStock.findMany({ where: de })).sort((a: any, b: any) => (nomeDe(a.produtoId)! + nomeDe(a.localizacaoId) < nomeDe(b.produtoId)! + nomeDe(b.localizacaoId) ? -1 : 1)),
        (s) => `${nomeDe(s.produtoId)} em ${nomeDe(s.localizacaoId)}`, (s) => d(s.saldo)),
      contagens: mapa(contagens, (x) => x.id, (x) => ({
        numero: x.numero, armazem: nomeDe(x.localizacaoId), categoria: nomeDe(x.categoriaId), cega: x.cega, estado: x.status,
        responsavel: nomeDe(x.responsavelId), aprovadaPor: nomeDe(x.aprovadoPorId), abertaEm: iso(x.dataAbertura), concluidaEm: iso(x.dataConclusao),
        observacoes: x.observacoes,
        itens: x.itens.map((i: any) => ({
          produto: nomeDe(i.produtoId), armazem: nomeDe(i.localizacaoId), saldoSistema: d(i.saldoSistema, 6), contada: d(i.quantidadeContada, 6),
          diferenca: d(i.diferenca, 6), estado: i.status, justificacao: i.justificativa, ajustado: i.movimentoStockId != null,
        })).sort((a: any, b: any) => (a.produto + a.armazem < b.produto + b.armazem ? -1 : 1)),
      })),
      caixas: mapa(sessoes, (x) => x.id, (x) => ({
        numero: x.numero, terminal: nomeDe(x.terminalId), responsavel: nomeDe(x.responsavelId), estado: x.status, abertaEm: iso(x.dataAbertura),
        fechadaEm: iso(x.dataFechamento), fundoInicial: d(x.fundoInicial), contado: d(x.fundoFinal), totalEntradas: d(x.totalEntradas),
        totalSaidas: d(x.totalSaidas), diferenca: d(x.diferenca), observacoes: x.observacoes,
      })),
      sessoesPos: mapa(sessoesPos.sort((a: any, b: any) => (nomeDe(a.id)! < nomeDe(b.id)! ? -1 : 1)), (x) => x.id, (x) => ({
        sessao: nomeDe(x.id), caixa: nomeDe(x.sessaoCaixaId), operador: nomeDe(x.vendedorId), estado: x.status, abertaEm: iso(x.abertoEm), fechadaEm: iso(x.fechadoEm),
      })),
      vendas: mapa(vendas, (x) => x.id, (x) => ({
        numero: x.numero, estado: x.status, cliente: nomeDe(x.clienteId), documento: nomeDe(x.faturaId), caixa: nomeDe(x.sessaoCaixaId), sessao: nomeDe(x.sessaoPOSId), operador: nomeDe(x.vendedorId), data: iso(x.dataVenda),
        subtotal: d(x.subtotal), ivaTotal: d(x.ivaTotal), total: d(x.total),
        // O gespro não numera as linhas da venda; a ordem oficial é a do documento.
        linhas: x.itens.map((i: any) => ({
          produto: nomeDe(i.produtoId), quantidade: d(i.quantidade), precoUnitario: d(i.precoUnitario), descontoPercentagem: d(i.desconto), taxaIva: d(i.taxaIva, 4),
          subtotal: d(i.subtotal), ivaItem: d(i.ivaItem), total: d(i.total),
        })).sort((a: any, b: any) => (texto(a) < texto(b) ? -1 : 1)),
        pagamentos: x.pagamentos.map((p: any) => ({ tipo: p.tipo, valor: d(p.valor), troco: d(p.troco) })).sort((a: any, b: any) => (texto(a) < texto(b) ? -1 : 1)),
      })),
      documentos: mapa(faturas, (x) => x.id, (x) => ({
        numero: x.numero, tipo: x.serieDocumento.tipo, estado: x.status, venda: nomeDe(x.vendaId), cliente: nomeDe(x.clienteId), nuitEmitente: x.nuitEmitente,
        nuitCliente: x.nuitCliente, dataEmissao: iso(x.dataEmissao), dataVencimento: iso(x.dataVencimento), subtotal: d(x.subtotal), ivaTotal: d(x.ivaTotal),
        total: d(x.total), totalPago: d(x.totalPago), dataPagamento: iso(x.dataPagamento), linhas: x.linhas.map(linhaDoc),
        ...selo(x.numero, x.hashValidacao, serializarDocumentoParaHash({ ...x, serieTipo: x.serieDocumento.tipo }, { nuitEmitente: x.nuitEmitente, nuitAdquirente: x.nuitCliente })),
        lancamento: ref(x.lancamentoId),
      })),
      notasCredito: mapa(notas, (x) => x.id, (x) => ({
        numero: x.numero, estado: x.status, documento: x.faturaOriginal.numero, motivo: x.motivo, nuitEmitente: x.nuitEmitente, dataEmissao: iso(x.dataEmissao),
        subtotal: d(x.subtotal), ivaTotal: d(x.ivaTotal), total: d(x.total), linhas: x.linhas.map(linhaDoc),
        ...selo(x.numero, x.hashValidacao, serializarDocumentoParaHash({ ...x, serieTipo: 'NOTA_CREDITO' }, { nuitEmitente: x.nuitEmitente, nuitAdquirente: x.faturaOriginal.nuitCliente, extras: [x.faturaOriginal.numero, x.motivo] })),
        lancamento: ref(x.lancamentoId), formaLiquidacao: x.formaLiquidacao, dataLiquidacao: iso(x.dataLiquidacao), lancamentoLiquidacao: ref(x.lancamentoLiquidacaoId),
      })),
      lancamentos: new Map([...lancs].sort(([, a], [, b]) => (a.diario + String(a.numero).padStart(12) < b.diario + String(b.numero).padStart(12) ? -1 : 1))),
      movimentosCaixa: mapa(await db.movimentoCaixa.findMany({ where: de }), (x) => x.id, (x) => ({
        caixa: nomeDe(x.sessaoCaixaId), tipo: x.tipo, valor: d(x.valor), descricao: x.descricao, documento: nomeDe(x.documentoOrigemId), autor: nomeDe(x.responsavelId), data: iso(x.dataMovimento),
      })),
      movimentosStock: mapa(await db.movimentoStock.findMany({ where: de }), (x) => x.id, (x) => ({
        tipo: x.tipo, produto: nomeDe(x.produtoId), quantidade: d(x.quantidade), de: nomeDe(x.localizacaoOrigemId), para: nomeDe(x.localizacaoDestinoId),
        documentoTipo: x.documentoReferenciaTipo, documento: nomeDe(x.documentoReferenciaId), motivo: x.motivo, autor: nomeDe(x.criadoPor), data: iso(x.createdAt),
      })),
    };
  }

  let antes = await retrato();

  /** O que é novo sai inteiro; do que mudou sai a chave e os campos que mudaram. A ordem dentro de um passo não tem significado. */
  async function oQueMudou() {
    const agora = await retrato();
    const mudou: Reg = {};
    for (const tabela of Object.keys(agora)) {
      const era = antes[tabela]!, e = agora[tabela]!;
      for (const k of era.keys()) if (!e.has(k)) throw new Error(`${tabela}: desapareceu uma linha`);
      if (tabela === 'series' || tabela === 'saldos') {
        const o = Object.fromEntries([...e].filter(([k, v]) => era.get(k) !== v));
        if (Object.keys(o).length) mudou[tabela] = o;
        continue;
      }
      const lista = [...e].filter(([k, v]) => texto(era.get(k)) !== texto(v)).map(([k, v]) => {
        const a = era.get(k);
        if (!a) return v;
        const [chave] = Object.entries(v)[0]!;
        return Object.fromEntries(Object.entries(v).filter(([campo, x]) => campo === chave || texto(a[campo]) !== texto(x)));
      });
      if (tabela.startsWith('movimentos')) lista.sort((a, b) => (texto(a) < texto(b) ? -1 : 1));
      if (lista.length) mudou[tabela] = lista;
    }
    antes = agora;
    return mudou;
  }

  // ─── Operações ───────────────────────────────────────────────────────────
  const op: Record<string, (p: Reg, ctx: any) => Promise<any>> = {
    entrada: async (p, ctx) => {
      const v = vs.EntradaStockSchema.parse({ produtoId: id('produto', p.produto), localizacaoDestinoId: id('armazem', p.armazem), quantidade: p.quantidade, documentoReferenciaTipo: p.documento ?? 'Manual', motivo: p.motivo });
      await stock.registarEntradaStockDirecta(v, ctx);
    },
    baixa: async (p, ctx) => {
      const v = vs.BaixaStockSchema.parse({ produtoId: id('produto', p.produto), localizacaoOrigemId: id('armazem', p.armazem), quantidade: p.quantidade, documentoReferenciaTipo: p.documento ?? 'Manual', motivo: p.motivo });
      await stock.registarBaixaStockDirecta(v, ctx);
    },
    transferencia: async (p, ctx) => {
      const v = vs.TransferenciaStockSchema.parse({ produtoId: id('produto', p.produto), localizacaoOrigemId: id('armazem', p.de), localizacaoDestinoId: id('armazem', p.para), quantidade: p.quantidade, motivo: p.motivo });
      const r = await stock.registarTransferencia(v, ctx);
      expect(r.movimentoSaida.transferenciaRefId).toBe(r.movimentoEntrada.transferenciaRefId);
    },
    abrirContagem: async (p, ctx) => {
      const r = await contagem.abrirContagem(vct.AbrirContagemSchema.parse({ localizacaoId: id('armazem', p.armazem), categoriaId: id('categoria', p.categoria), cega: p.cega, responsavelId: ctx.userId }), ctx);
      registar('contagem', p.id, r.id);
    },
    contar: async (p, ctx) => contagem.registarContagemItem(vct.RegistarItemSchema.parse({ ...(await item(p)), quantidadeContada: p.quantidade }), ctx),
    justificar: async (p, ctx) => contagem.justificar(vct.JustificarItemSchema.parse({ ...(await item(p)), justificativa: p.texto }), ctx),
    reconciliar: async (p, ctx) => {
      const { contagemId, ...r } = await contagem.reconciliar(id('contagem', p.contagem), { podeAprovarDiscrepancia: p.aprovar }, ctx);
      return r;
    },
    concluirContagem: async (p, ctx) => contagem.concluir(id('contagem', p.contagem), undefined, ctx),
    cancelarContagem: async (p, ctx) => {
      const v = vct.CancelarContagemSchema.parse({ contagemId: id('contagem', p.contagem), motivo: p.motivo });
      await contagem.cancelar(v.contagemId, v.motivo, ctx);
    },
    definirContaVendas: async (p, ctx) => {
      await contas.definirContaVendasCategoria({ categoriaProdutoId: id('categoria', p.categoria), contaId: p.conta && idDaConta.get(p.conta) }, ctx);
    },
    abrirCaixa: async (p, ctx) => {
      const r = await caixa.abrirSessao(vcx.AbrirSessaoCaixaSchema.parse({ fundoInicial: p.fundo, terminalId: id('terminal', p.terminal) }), ctx);
      registar('caixa', p.id, r.id);
    },
    reforco: async (p, ctx) => void (await caixa.registarReforco(vcx.ReforcoSchema.parse({ sessaoCaixaId: id('caixa', p.caixa), valor: p.valor, motivo: p.motivo }), ctx)),
    sangria: async (p, ctx) => void (await caixa.registarSangria(vcx.SangriaSchema.parse({ sessaoCaixaId: id('caixa', p.caixa), valor: p.valor, motivo: p.motivo }), ctx)),
    fecharCaixa: async (p, ctx) => void (await caixa.fecharSessao(vcx.FecharSessaoCaixaSchema.parse({ sessaoCaixaId: id('caixa', p.caixa), fundoFinal: p.contado }), ctx)),
    cancelarCaixa: async (p, ctx) => {
      const v = vcx.CancelarSessaoCaixaSchema.parse({ sessaoCaixaId: id('caixa', p.caixa), motivo: p.motivo });
      await caixa.cancelarSessao(v.sessaoCaixaId, v.motivo, ctx);
    },
    abrirPos: async (p, ctx) => {
      const r = await sessaoPOSService.abrir(vv.AbrirSessaoPOSSchema.parse({ sessaoCaixaId: id('caixa', p.caixa) }), ctx);
      registar('pos', p.id, r.id);
      caixaDoPos.set(p.id, p.caixa);
    },
    vender: async (p, ctx) => {
      const itens = p.linhas.map((l: any) => {
        const prod = c.produtos[l.produto];
        return { produtoId: id('produto', l.produto), nomeProduto: prod.nome, sku: l.produto, quantidade: l.quantidade, precoUnitario: l.preco ?? Number(prod.precoVenda), desconto: l.desconto ?? 0, taxaIva: l.taxaIva ?? Number(prod.taxaIva) };
      });
      // `recebido` é o que o operador escreve: o troco e os valores líquidos são os do terminal do gespro.
      let pagamentos = p.pagamentos;
      if (p.recebido) {
        const r = resolverPagamentosPOS(calcularTotaisVendaPOS(itens).total, p.recebido);
        if (!r.ok) return { recusa: 'TERMINAL', detalhes: { motivo: r.motivo, emFalta: r.emFalta } };
        pagamentos = r.pagamentos;
      }
      const v = vv.CreateVendaSchema.parse({
        origem: 'POS', clienteId: id('cliente', p.cliente), vendedorId: ctx.userId, sessaoPOSId: id('pos', p.pos), sessaoCaixaId: id('caixa', caixaDoPos.get(p.pos)),
        localizacaoOrigemId: id('armazem', p.armazem), itens, pagamentos, chaveIdempotencia: p.chave,
      });
      const r = await vendaService.criar(v, ctx);
      if (p.id) registar('venda', p.id, r.id);
      return { venda: r.numero, ...(r.avisos && { avisos: r.avisos }) };
    },
    anular: async (p, ctx) => {
      const v = vv.AnularVendaSchema.parse({ vendaId: id('venda', p.venda), motivo: p.motivo });
      await vendaService.anular(v.vendaId, { motivo: v.motivo }, ctx);
    },
  };
  const caixaDoPos = new Map<string, string>();
  async function item(p: Reg) {
    const contagemId = id('contagem', p.contagem);
    const i = await db.itemContagemStock.findFirst({ where: { ...de, contagemId, produtoId: id('produto', p.produto) } });
    return { contagemId, itemId: i?.id ?? 'cinexistente0000000000000' };
  }

  /** Detalhes de um erro: os ids conhecidos trocam-se pelos nomes. */
  const semIds = (v: any): any =>
    typeof v === 'string' ? (nomes.get(v) ?? v) : Array.isArray(v) ? v.map(semIds) : v && typeof v === 'object' ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k, semIds(x)])) : v;

  const contexto = (utilizador: string) => ({ tenantId: T, userId: id('utilizador', utilizador)!, permissions: new Set<string>() });

  async function executar(nomeOp: string, hora: string, { utilizador = c.utilizadores[0], ...p }: Reg): Promise<Reg> {
    vi.setSystemTime(new Date(hora));
    const ctx = contexto(utilizador);
    try {
      return (await runWithTenantContext(ctx, () => op[nomeOp]!(p, ctx))) ?? {};
    } catch (e: any) {
      if (e?.name === 'ZodError') return { recusa: 'VALIDACAO', campos: e.issues.map((i: any) => i.path.join('.')) };
      if (!e?.code || /^P\d/.test(e.code)) throw e;
      return { recusa: e.code, ...(e.details && { detalhes: semIds(e.details) }) };
    }
  }

  async function balancete(dataInicio: string, dataFim: string) {
    const ctx = contexto(c.utilizadores[0]);
    const b = (await runWithTenantContext(ctx, () => cont.gerarBalancete(FiltroBalanceteSchema.parse({ dataInicio, dataFim, comSaldoAnterior: true }), ctx))) as any;
    return {
      dataInicio, dataFim, totalDebitos: d(b.totalDebitos), totalCreditos: d(b.totalCreditos),
      contas: b.contas.map((x: any) => ({
        codigo: x.conta.codigo, nome: x.conta.nome, saldoAnterior: d(x.saldoAnterior), debitos: d(x.debitos), creditos: d(x.creditos), saldoAtual: d(x.saldoAtual),
      })),
    };
  }

  async function fim(balancetes: [string, string][]) {
    const r = await retrato();
    const ctx = contexto(c.utilizadores[0]);
    // Σ(destino) − Σ(origem) dos movimentos contra o saldo gravado.
    const { Prisma } = (await import('@prisma/client')) as any;
    const soma = new Map<string, any>();
    for (const m of r.movimentosStock!.values())
      for (const [a, s] of [[m.para, 1], [m.de, -1]] as const)
        if (a) soma.set(`${m.produto} em ${a}`, (soma.get(`${m.produto} em ${a}`) ?? new Prisma.Decimal(0)).plus(new Prisma.Decimal(m.quantidade).times(s)));
    const resumos = [];
    for (const [k, x] of r.caixas!) {
      const s = await runWithTenantContext(ctx, () => caixa.resumoSessao(k, ctx));
      resumos.push({ numero: x.numero, estado: x.estado, fundoInicial: d(s.fundoInicial), totalEntradas: d(s.totalEntradas), totalSaidas: d(s.totalSaidas), saldoEsperado: d(s.saldoEsperado), contado: d(s.fundoFinal), diferenca: d(s.diferenca) });
    }
    const documentosPdf = [];
    for (const k of r.documentos!.keys()) documentosPdf.push(await runWithTenantContext(ctx, () => obterModeloFatura(k, ctx)));
    const mapas = [];
    for (const [a, b] of balancetes) mapas.push(await balancete(a, b));
    return {
      series: Object.fromEntries([...r.series!].filter(([k]) => /^(VND|FR|FAT|NC|CXS|CTG)\//.test(k))), saldos: Object.fromEntries(r.saldos!),
      saldosDosMovimentos: Object.fromEntries([...r.saldos!.keys()].map((k) => [k, d(soma.get(k) ?? new Prisma.Decimal(0))])),
      caixas: resumos, integridade: await verificarIntegridadeFiscal(T, db), documentosPdf, balancetes: mapas,
    };
  }

  return { db, executar, oQueMudou, retrato, fim, balancete, id, ctx: contexto, no: runWithTenantContext, nomeDe };
}
