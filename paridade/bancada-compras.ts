/**
 * Bancada de paridade de Compras: assenta na de stock, caixa e POS (`bancada.ts`), que monta a empresa,
 * e acrescenta as operações e o retrato do que Compras e as contas a pagar gravam.
 *
 * O gespro não numera as linhas dos documentos nem as partidas dos lançamentos: não há coluna de ordem.
 * Aqui saem pela ordem em que foram inseridas, que é a dos ids (com o relógio parado, só o contador do
 * cuid cresce).
 */
import { vi } from 'vitest';
import { z } from 'zod';
import { montar } from './paridade-bancada';

type Reg = Record<string, any>;

const d = (v: any, casas = 2) => (v == null ? null : v.toFixed(casas));
const iso = (v: Date | null) => v?.toISOString() ?? null;
const texto = (v: unknown) => JSON.stringify(v);
const inseridos = (linhas: any[]) => [...linhas].sort((a, b) => (a.id < b.id ? -1 : 1));
const INEXISTENTE = 'cinexistente0000000000000';

export async function montarCompras(c: Reg) {
  const b = await montar(c);
  const { db } = b;
  const { comprasService: compras } = (await import('@/server/services/compras/compras.service')) as any;
  const { contaPagarService: dividas } = (await import('@/server/services/compras/conta-pagar.service')) as any;
  const { fornecedorService } = (await import('@/server/services/compras/fornecedor.service')) as any;
  const { criarContaBancaria } = (await import('@/server/services/financas/contabilidade.service')) as any;
  const v = (await import('@/lib/validations/compras')) as any;
  const { CreateFornecedorSchema } = (await import('@/lib/validations/fornecedores')) as any;
  const { CriarContaBancariaSchema } = (await import('@/lib/validations/contabilidade')) as any;

  const ctx = (utilizador: string) => ({ ...b.ctx(utilizador), permissions: new Set<string>(c.permissoes[utilizador] ?? []) });
  const de = { tenantId: b.ctx(c.utilizadores[0]).tenantId };
  const contas = new Map<string, string>((await db.contaPGC.findMany({ where: de })).map((x: any) => [x.id, x.codigo]));
  const idDaConta = new Map([...contas].map(([k, x]) => [x, k]));

  // Nome do cenário → id, só do que esta bancada cria; e id → nome ou número, para nunca sair um id.
  const ids = new Map<string, string>();
  const nomes = new Map<string, string>();
  const id = (nome?: string | null) => (nome == null ? undefined : (ids.get(nome) ?? INEXISTENTE));
  const nomeDe = (x: string | null) => (x == null ? null : (nomes.get(x) ?? b.nomeDe(x)));

  await b.no(ctx(c.utilizadores[0]), async () => {
    const quem = ctx(c.utilizadores[0]);
    for (const [k, f] of Object.entries<any>(c.fornecedores)) {
      const r = await fornecedorService.criar(CreateFornecedorSchema.parse({ codigo: k, tipo: 'PESSOA_JURIDICA', ...f }), quem);
      ids.set(k, r.id);
      nomes.set(r.id, k);
    }
    for (const [k, { conta, ...x }] of Object.entries<any>(c.contasBancarias)) {
      ids.set(k, (await criarContaBancaria(CriarContaBancariaSchema.parse({ ...x, contaContabilId: idDaConta.get(conta) }), quem)).id);
    }
  });

  // ─── O que está na base ──────────────────────────────────────────────────
  async function retrato(): Promise<Record<string, Map<string, any>>> {
    const ler = async (tabela: string, include?: Reg) => inseridos(await db[tabela].findMany({ where: de, ...(include && { include }) }));
    const circuitos = await ler('configuracaoWorkflow', { niveis: { include: { aprovadores: true } } });
    const requisicoes = await ler('requisicaoCompra', { itens: true, aprovacoes: true });
    const cotacoes = await ler('cotacao', { itens: true, fornecedores: { include: { respostas: true } } });
    const pedidos = await ler('pedidoCompra', { itens: true, aprovacoes: true });
    const recepcoes = await ler('recebimentoCompra', { itens: true });
    const contasPagar = await ler('contaPagar');
    const pagamentos = await ler('pagamento');
    const caixas = await ler('sessaoCaixa');
    const lancamentos = await ler('lancamento', { diario: true, partidas: true });
    const movimentosStock = await ler('movimentoStock');
    const movimentosCaixa = await ler('movimentoCaixa');
    const saldos = await db.saldoStock.findMany({ where: de });
    const series = await db.serieDocumento.findMany({ where: de, orderBy: [{ prefixo: 'asc' }, { ano: 'asc' }] });

    for (const x of [...requisicoes, ...cotacoes, ...pedidos, ...contasPagar, ...pagamentos, ...caixas]) nomes.set(x.id, x.numero);
    for (const x of contasPagar) ids.set(x.numero, x.id); // a dívida de uma recepção só se conhece pelo número
    const porPedido = new Map<string, number>();
    for (const r of recepcoes) {
      porPedido.set(r.pedidoCompraId, (porPedido.get(r.pedidoCompraId) ?? 0) + 1);
      nomes.set(r.id, `${nomeDe(r.pedidoCompraId)} recepção ${porPedido.get(r.pedidoCompraId)}`);
    }
    for (const l of lancamentos) nomes.set(l.id, `${l.diario.codigo} ${l.periodoFiscal} ${l.numero}`);

    const mapa = (linhas: any[], valor: (x: any) => any) => new Map<string, any>(linhas.map((x) => [x.id, valor(x)]));
    const descricoes = new Map<string, string>([...cotacoes, ...pedidos].flatMap((x) => x.itens.map((i: any) => [i.id, i.descricao])));
    // Duas aprovações iguais só se distinguem pelo id: a ordem é a do conteúdo.
    const aprovacoes = (x: any) => x.aprovacoes
      .map((a: any) => ({ nivel: a.nivel, aprovador: nomeDe(a.aprovadorId), estado: a.status, data: iso(a.data), observacoes: a.observacoes }))
      .sort((a: any, e: any) => (texto(a) < texto(e) ? -1 : 1));
    return {
      series: new Map(series.map((s: any) => [`${s.prefixo}/${s.ano}`, s.proximoNumero])),
      saldos: new Map(saldos.map((s: any) => [`${nomeDe(s.produtoId)} em ${nomeDe(s.localizacaoId)}`, d(s.saldo)] as [string, any]).sort()),
      circuitos: mapa(circuitos, (x) => ({
        nome: x.nome, tipo: x.tipo, activo: x.ativo,
        niveis: [...x.niveis].sort((a, e) => a.nivel - e.nivel).map((n: any) => ({
          nivel: n.nivel, nome: n.nome, valorMinimo: d(n.valorMinimo), valorMaximo: d(n.valorMaximo), quorum: n.tipoAprovacao,
          aprovadores: n.aprovadores.map((a: any) => nomeDe(a.usuarioId)).sort(),
        })),
      })),
      requisicoes: mapa(requisicoes, (x) => ({
        numero: x.numero, estado: x.status, data: iso(x.data), solicitante: nomeDe(x.solicitanteId), solicitanteNome: x.solicitanteNome, departamento: x.departamento,
        prioridade: x.prioridade, justificativa: x.justificativa, observacoes: x.observacoes, total: d(x.valorTotal),
        itens: inseridos(x.itens).map((i) => ({
          produto: nomeDe(i.produtoId), descricao: i.descricao, quantidade: d(i.quantidade, 4), precoEstimado: d(i.precoEstimado), subtotal: d(i.subtotal),
        })),
        aprovacoes: aprovacoes(x),
      })),
      cotacoes: mapa(cotacoes, (x) => ({
        numero: x.numero, estado: x.status, data: iso(x.data), validade: iso(x.dataValidade), requisicao: nomeDe(x.requisicaoCompraId), vencedor: nomeDe(x.vencedorFornecedorId),
        observacoes: x.observacoes,
        itens: inseridos(x.itens).map((i) => ({ produto: nomeDe(i.produtoId), descricao: i.descricao, quantidade: d(i.quantidade, 4) })),
        fornecedores: inseridos(x.fornecedores).map((f) => ({
          fornecedor: nomeDe(f.fornecedorId), estado: f.status, respondeuEm: iso(f.dataResposta), valorTotal: d(f.valorTotal), prazoEntregaDias: f.prazoEntregaDias,
          condicoesPagamento: f.condicoesPagamento,
          respostas: inseridos(f.respostas).map((r) => ({
            descricao: descricoes.get(r.itemCotacaoId), precoUnitario: d(r.precoUnitario), subtotal: d(r.subtotal), prazoEntregaDias: r.prazoEntregaDias, marca: r.marca,
          })),
        })),
      })),
      pedidos: mapa(pedidos, (x) => ({
        numero: x.numero, estado: x.status, data: iso(x.data), fornecedor: nomeDe(x.fornecedorId), requisicao: nomeDe(x.requisicaoCompraId), cotacao: nomeDe(x.cotacaoId),
        subtotal: d(x.valorSubtotal), desconto: d(x.valorDesconto), iva: d(x.valorIva), total: d(x.valorTotal), condicoesPagamento: x.condicoesPagamento,
        prazoEntregaDias: x.prazoEntregaDias, entregaPrevista: iso(x.dataEntregaPrevista), entregaReal: iso(x.dataEntregaReal), enderecoEntrega: x.enderecoEntrega,
        observacoes: x.observacoes, motivoFecho: x.motivoFecho,
        linhas: inseridos(x.itens).map((i) => ({
          produto: nomeDe(i.produtoId), descricao: i.descricao, quantidade: d(i.quantidade, 4), recebida: d(i.quantidadeRecebida, 4), precoUnitario: d(i.precoUnitario),
          desconto: d(i.desconto), taxaIva: d(i.taxaIva, 6), subtotal: d(i.subtotal),
        })),
        aprovacoes: aprovacoes(x),
      })),
      recepcoes: mapa(recepcoes, (x) => ({
        recepcao: nomeDe(x.id), estado: x.status, data: iso(x.data), guia: x.numeroDocumento, responsavel: nomeDe(x.responsavelId), responsavelNome: x.responsavelNome, observacoes: x.observacoes,
        itens: inseridos(x.itens).map((i) => ({
          descricao: descricoes.get(i.itemPedidoCompraId), recebida: d(i.quantidadeRecebida, 4), aceite: d(i.quantidadeAceita, 4), rejeitada: d(i.quantidadeRejeitada, 4),
          motivoRejeicao: i.motivoRejeicao,
        })),
      })),
      contasPagar: mapa(contasPagar, (x) => ({
        numero: x.numero, estado: x.status, fornecedor: nomeDe(x.fornecedorId), pedido: nomeDe(x.pedidoCompraId), recepcao: nomeDe(x.recebimentoCompraId), descricao: x.descricao,
        dataEmissao: iso(x.dataEmissao), dataVencimento: iso(x.dataVencimento), valorOriginal: d(x.valorOriginal), valorPago: d(x.valorPago), valorRestante: d(x.valorRestante),
        contaGasto: x.contaContabilId && contas.get(x.contaContabilId), nuitFornecedor: x.nuitFornecedor, numeroDocumento: x.numeroDocumento, dataDocumento: iso(x.dataDocumento),
        baseIva: d(x.baseIva), taxaIva: d(x.taxaIva, 6), valorIva: d(x.valorIva), tipoAquisicao: x.tipoAquisicao, tipoDocumento: x.tipoDocumento, observacoes: x.observacoes, motivoCancelamento: x.motivoCancelamento,
        lancamento: nomeDe(x.lancamentoId),
      })),
      pagamentos: mapa(pagamentos, (x) => ({
        numero: x.numero, estado: x.status, contaPagar: nomeDe(x.contaPagarId), data: iso(x.dataPagamento), valor: d(x.valor), forma: x.formaPagamento, referencia: x.referencia, observacoes: x.observacoes,
        lancamento: nomeDe(x.lancamentoId),
      })),
      lancamentos: mapa(lancamentos, (x) => ({
        lancamento: nomeDe(x.id), diario: x.diario.codigo, numero: x.numero, periodo: x.periodoFiscal, data: iso(x.data), tipo: x.tipo, estado: x.status, origem: x.origem,
        documentoTipo: x.documentoOrigemTipo, documento: nomeDe(x.documentoOrigemId), estorna: nomeDe(x.lancamentoEstornoId), historico: x.historico, observacoes: x.observacoes,
        valorTotal: d(x.valorTotal),
        partidas: inseridos(x.partidas).map((p) => ({ conta: contas.get(p.contaId), tipo: p.tipo, valor: d(p.valor), historico: p.historico })),
      })),
      caixas: mapa(caixas, (x) => ({
        numero: x.numero, responsavel: nomeDe(x.responsavelId), estado: x.status, fundoInicial: d(x.fundoInicial), contado: d(x.fundoFinal), totalEntradas: d(x.totalEntradas),
        totalSaidas: d(x.totalSaidas), diferenca: d(x.diferenca),
      })),
      movimentosCaixa: mapa(movimentosCaixa, (x) => ({
        caixa: nomeDe(x.sessaoCaixaId), tipo: x.tipo, valor: d(x.valor), descricao: x.descricao, documento: nomeDe(x.documentoOrigemId), autor: nomeDe(x.responsavelId), data: iso(x.dataMovimento),
      })),
      movimentosStock: mapa(movimentosStock, (x) => ({
        tipo: x.tipo, produto: nomeDe(x.produtoId), quantidade: d(x.quantidade), de: nomeDe(x.localizacaoOrigemId), para: nomeDe(x.localizacaoDestinoId),
        documentoTipo: x.documentoReferenciaTipo, documento: nomeDe(x.documentoReferenciaId), motivo: x.motivo, autor: nomeDe(x.criadoPor), data: iso(x.createdAt),
      })),
    };
  }

  let antes = await retrato();

  /** O que é novo sai inteiro; do que mudou sai o primeiro campo, que o identifica, e os campos que mudaram. */
  async function oQueMudou() {
    const agora = await retrato();
    const mudou: Reg = {};
    for (const [tabela, e] of Object.entries(agora)) {
      const era = antes[tabela]!;
      for (const k of era.keys()) if (!e.has(k)) throw new Error(`${tabela}: desapareceu uma linha`);
      const novas = [...e].filter(([k, x]) => texto(era.get(k)) !== texto(x));
      if (!novas.length) continue;
      mudou[tabela] = tabela === 'series' || tabela === 'saldos' ? Object.fromEntries(novas) : novas.map(([k, x]) => {
        const a = era.get(k);
        return a ? Object.fromEntries(Object.entries(x).filter(([campo, y], i) => i === 0 || texto(a[campo]) !== texto(y))) : x;
      });
    }
    antes = agora;
    return mudou;
  }

  // ─── Operações: o schema e o serviço que a acção do gespro usa ───────────
  const motivo = (m: unknown) => z.object({ motivo: z.string().min(1).max(500) }).parse({ motivo: m }).motivo;
  const itens = (linhas: Reg[]) => linhas.map(({ produto, ...x }) => ({ produtoId: b.id('produto', produto), unidadeMedida: 'UN', ...x }));
  const circuito = (p: Reg) => v.CreateConfiguracaoWorkflowSchema.parse({
    nome: p.nomeCircuito, tipo: p.tipo,
    niveis: p.niveis.map((n: Reg) => ({ ...n, aprovadores: n.aprovadores.map((a: string) => ({ usuarioId: b.id('utilizador', a), email: `u${c.utilizadores.indexOf(a)}@paridade.example` })) })),
  });
  /** As linhas de um documento dizem-se pela descrição, que no cenário não se repete dentro dele. */
  async function idsDosItens(tabela: 'itemCotacao' | 'itemPedidoCompra', dono: Reg) {
    const linhas = await db[tabela].findMany({ where: { ...de, ...dono } });
    return (descricao: string) => linhas.find((x: any) => x.descricao === descricao)?.id ?? INEXISTENTE;
  }
  const op: Record<string, (p: Reg, ctx: any, hora: string) => Promise<any>> = {
    criarCircuito: async (p, x) => ids.set(p.id, (await compras.criarConfiguracaoWorkflow(circuito(p), x)).id),
    editarCircuito: async (p, x) => compras.actualizarConfiguracaoWorkflow(id(p.circuito), circuito(p), x),
    desactivarCircuito: async (p, x) => compras.desactivarConfiguracaoWorkflow(id(p.circuito), x),
    criarRequisicao: async (p, x, hora) => {
      const r = v.CreateRequisicaoCompraSchema.parse({ data: hora, departamento: 'Obras', justificativa: p.justificativa, observacoes: p.observacoes, itens: itens(p.itens) });
      ids.set(p.id, (await compras.criarRequisicao(r, x)).id);
    },
    submeterRequisicao: async (p, x) => compras.submeterRequisicao(id(p.requisicao), x),
    cancelarRequisicao: async (p, x) => compras.cancelarRequisicao(id(p.requisicao), motivo(p.motivo), x),
    decidir: async (p, x) => compras.decidirAprovacao(v.AprovarDocumentoSchema.parse({ documentoId: id(p.requisicao), nivel: p.nivel, status: p.decisao, observacoes: p.observacoes }), x),
    criarCotacao: async (p, x) => {
      const r = v.CreateCotacaoSchema.parse({ requisicaoCompraId: id(p.requisicao), dataValidade: p.validade, itens: itens(p.itens), fornecedoresIds: p.fornecedores.map(id) });
      ids.set(p.id, (await compras.criarCotacao(r, x)).id);
    },
    enviarCotacao: async (p, x) => compras.enviarCotacao(id(p.cotacao), x),
    responderCotacao: async (p, x) => {
      const doItem = await idsDosItens('itemCotacao', { cotacaoId: id(p.cotacao) });
      await compras.registarResposta(v.RegistarRespostaCotacaoSchema.parse({
        cotacaoId: id(p.cotacao), fornecedorId: id(p.fornecedor), prazoEntregaDias: p.prazo, condicoesPagamento: p.condicoes,
        respostas: p.respostas.map(({ descricao, ...r }: Reg) => ({ itemCotacaoId: doItem(descricao), prazoEntregaDias: p.prazo, ...r })),
      }), x);
    },
    adjudicar: async (p, x) => compras.adjudicarCotacao(v.AdjudicarCotacaoSchema.parse({ cotacaoId: id(p.cotacao), fornecedorVencedorId: id(p.fornecedor) }), x),
    cancelarCotacao: async (p, x) => compras.cancelarCotacao(id(p.cotacao), motivo(p.motivo), x),
    converter: async (p, x) => {
      const r = v.ConverterRequisicaoEmPedidoSchema.parse({ requisicaoId: id(p.requisicao), cotacaoId: id(p.cotacao) });
      ids.set(p.id, (await compras.converterRequisicaoEmPedido(r.requisicaoId, r.cotacaoId, x)).id);
    },
    criarPedido: async (p, x, hora) => {
      const r = v.CreatePedidoCompraSchema.parse({
        fornecedorId: id(p.fornecedor), data: hora, condicoesPagamento: p.condicoes, prazoEntregaDias: p.prazo,
        dataEntregaPrevista: new Date(Date.parse(hora) + p.prazo * 86_400_000), enderecoEntrega: 'Estaleiro da Matola', observacoes: p.observacoes, itens: itens(p.linhas),
      });
      ids.set(p.id, (await compras.criarPedido(r, x)).id);
    },
    enviarPedido: async (p, x) => compras.enviarPedido(id(p.pedido), x),
    confirmarPedido: async (p, x) => compras.confirmarPedido(id(p.pedido), x),
    pedidoEmTransito: async (p, x) => compras.marcarPedidoEmTransito(id(p.pedido), x),
    cancelarPedido: async (p, x) => {
      const r = v.CancelarPedidoCompraSchema.parse({ id: id(p.pedido), motivo: p.motivo });
      await compras.cancelarPedido(r.id, r.motivo, x);
    },
    fecharEmFalta: async (p, x) => {
      const r = v.FecharPedidoCompraEmFaltaSchema.parse({ id: id(p.pedido), motivo: p.motivo });
      await compras.fecharPedidoEmFalta(r.id, r.motivo, x);
    },
    receber: async (p, x, hora) => {
      const doItem = await idsDosItens('itemPedidoCompra', { pedidoCompraId: id(p.pedido) });
      await compras.registarRecebimento(v.CreateRecebimentoCompraSchema.parse({
        pedidoCompraId: id(p.pedido), data: hora, numeroDocumento: p.guia, observacoes: p.observacoes,
        itens: p.linhas.map((l: Reg) => ({
          itemPedidoCompraId: doItem(l.descricao), localizacaoDestinoId: b.id('armazem', l.armazem), quantidadeRecebida: l.recebida, quantidadeAceita: l.aceite,
          quantidadeRejeitada: l.rejeitada, motivoRejeicao: l.motivo,
        })),
      }), x);
    },
    criarContaPagar: async (p, x, hora) => {
      const r = v.CreateContaPagarSchema.parse({
        fornecedorId: id(p.fornecedor), pedidoCompraId: id(p.pedido), descricao: p.descricao, valorOriginal: p.valor, dataEmissao: hora, dataVencimento: p.vencimento,
        contaContabilId: p.conta ? idDaConta.get(p.conta) : undefined, numeroDocumento: p.documento, dataDocumento: p.dataDocumento, baseIva: p.base, taxaIva: p.taxa,
        valorIva: p.iva, tipoAquisicao: p.tipoAquisicao, observacoes: p.observacoes,
      });
      ids.set(p.id, (await dividas.criar(r, x)).id);
    },
    cancelarContaPagar: async (p, x) => dividas.cancelar(id(p.contaPagar), motivo(p.motivo), x),
    pagar: async (p, x, hora) => dividas.registarPagamento(v.CreatePagamentoSchema.parse({
      contaPagarId: id(p.contaPagar), dataPagamento: hora, valor: p.valor, formaPagamento: p.forma, contaBancariaId: id(p.contaBancaria), referencia: p.referencia, observacoes: p.observacoes,
    }), x),
  };

  async function executar(nomeOp: string, hora: string, p: Reg): Promise<Reg> {
    if (!op[nomeOp]) return b.executar(nomeOp, hora, p); // as do caixa
    vi.setSystemTime(new Date(hora));
    const quem = ctx(p.utilizador ?? c.utilizadores[0]);
    try {
      await b.no(quem, () => op[nomeOp]!(p, quem, hora));
      return {};
    } catch (e: any) {
      if (e?.name === 'ZodError') return { recusa: 'VALIDACAO', campos: e.issues.map((i: any) => i.path.join('.')) };
      if (e?.code === 'P2003') return { recusa: 'ERRO_INTERNO' }; // uma chave estrangeira: o gespro não a traduz
      if (!e?.code || /^P\d/.test(e.code)) throw e;
      return { recusa: e.code };
    }
  }

  async function fim(balancetes: [string, string][]) {
    const r = await retrato();
    const { Prisma } = (await import('@prisma/client')) as any;
    // Σ(destino) − Σ(origem) dos movimentos, para confrontar com o saldo gravado.
    const soma = new Map<string, any>();
    for (const m of r.movimentosStock!.values())
      for (const [a, s] of [[m.para, 1], [m.de, -1]] as const)
        if (a) soma.set(`${m.produto} em ${a}`, (soma.get(`${m.produto} em ${a}`) ?? new Prisma.Decimal(0)).plus(new Prisma.Decimal(m.quantidade).times(s)));
    const mapas: any[] = [];
    for (const [a, e] of balancetes) mapas.push(await b.balancete(a, e));
    return {
      series: Object.fromEntries([...r.series!].filter(([k]) => /^(REQ|RFQ|PC|CP|PAG|CXS)\//.test(k))),
      saldos: Object.fromEntries(r.saldos!),
      saldosDosMovimentos: Object.fromEntries([...r.saldos!.keys()].map((k) => [k, d(soma.get(k))])),
      balancetes: mapas,
    };
  }

  return { executar, oQueMudou, fim };
}
