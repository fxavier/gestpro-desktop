// A lógica sem rede nem disco: percentis, numeração, dinheiro e a comparação dos diários com o servidor.
import { createHash } from 'node:crypto';

/** Pela posição mais próxima: um valor que aconteceu mesmo, e não uma interpolação. */
export function percentil(valores, p) {
  if (!valores.length) return null;
  const ordenados = [...valores].sort((a, b) => a - b);
  return ordenados[Math.max(0, Math.ceil((p / 100) * ordenados.length) - 1)];
}

export function centimos(texto) {
  const [, sinal, inteiros, casas = ''] = /^(-?)(\d+)(?:\.(\d{1,2}))?$/.exec(texto);
  return (sinal ? -1 : 1) * (Number(inteiros) * 100 + Number(casas.padEnd(2, '0')));
}
export const dinheiro = (c) => `${c < 0 ? '-' : ''}${Math.trunc(Math.abs(c) / 100)}.${String(Math.abs(c) % 100).padStart(2, '0')}`;

const resumo = (partes) => createHash('sha256').update(partes.join('|')).digest();

/** Gerador com semente (mulberry32): a mesma semente dá a mesma corrida. */
export function aleatorio(...semente) {
  let a = resumo(semente).readUInt32LE(0);
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

export function idDe(...partes) {
  const h = resumo(partes).toString('hex');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-4${h.slice(13, 16)}-8${h.slice(17, 20)}-${h.slice(20, 32)}`;
}

/** Cada série (o número sem a sua parte final) vai de 1 ao maior, sem falhas nem repetidos. */
export function falhasDeNumeracao(numeros) {
  const series = new Map();
  const falhas = [];
  for (const numero of numeros) {
    const [, serie, parte] = /^(.+)\/(\d+)$/.exec(numero) ?? [];
    if (!serie) {
      falhas.push(`número ilegível: ${numero}`);
      continue;
    }
    if (!series.has(serie)) series.set(serie, new Map());
    const n = Number(parte);
    series.get(serie).set(n, (series.get(serie).get(n) ?? 0) + 1);
  }
  for (const [serie, vistos] of series) {
    let maior = 0;
    for (const n of vistos.keys()) maior = Math.max(maior, n);
    for (let n = 1; n <= maior; n++) {
      if (!vistos.has(n)) falhas.push(`${serie}: falta o ${n}`);
      else if (vistos.get(n) > 1) falhas.push(`${serie}: o ${n} está repetido`);
    }
  }
  return falhas;
}

const DEPOIS_DE_VOLTAR = 10 * 60_000;
/** Um Posto em baixo dá notícias pelo menos de 33 em 33 s (o prazo de um pedido e a pausa até o repetir). */
const SEM_NOTICIAS = 45_000;

/**
 * As janelas de corte que os Postos viram: começa quando a ligação se perde em metade dos activos (em todos, se forem um
 * ou dois) e acaba na primeira venda confirmada, ou 10 minutos depois de o servidor voltar a aceitar ligações. Um 503 ou
 * um pedido lento com a ligação aberta não é um corte: o servidor está lá.
 *
 * Só conta o que é recente e de quem está a vender: uma perda antiga que ficasse na memória fazia a janela seguinte
 * começar nela, e escondia tudo o que houve no meio.
 * @param activos os Postos que estão a vender neste momento
 */
export function vigiaDeCortes(activos) {
  const emBaixo = new Map(); // posto → { desde, ultima }
  const fechadas = [];
  let aberta = null;
  const fechar = (fim) => {
    fechadas.push({ inicio: aberta.inicio, fim });
    aberta = null;
    emBaixo.clear();
  };
  const passouOPrazo = (t) => aberta?.voltou !== undefined && t > aberta.voltou + DEPOIS_DE_VOLTAR && fechar(aberta.voltou + DEPOIS_DE_VOLTAR);
  /** O que o tempo e as saídas mudam, antes de se olhar para o que chegou. Devolve os Postos activos. */
  const acertar = (t) => {
    passouOPrazo(t);
    const lista = activos();
    for (const [posto, perda] of emBaixo) if (!lista.includes(posto) || t - perda.ultima > SEM_NOTICIAS) emBaixo.delete(posto);
    return lista;
  };
  return {
    perdida(posto, t = Date.now()) {
      const lista = acertar(t);
      if (!lista.includes(posto)) return;
      emBaixo.set(posto, { desde: emBaixo.get(posto)?.desde ?? t, ultima: t });
      if (emBaixo.size < (lista.length <= 2 ? lista.length : Math.ceil(lista.length / 2))) return;
      aberta ??= { inicio: Math.min(...[...emBaixo.values()].map((p) => p.desde)) };
      aberta.voltou = undefined; // caiu outra vez antes de haver uma venda
    },
    ligou(posto, t = Date.now()) {
      acertar(t);
      emBaixo.delete(posto);
      if (aberta) aberta.voltou ??= t;
    },
    venda(t = Date.now()) {
      acertar(t);
      // Uma venda confirmada prova o servidor de pé: o que se perdeu antes dela não é do corte que vier.
      if (aberta) fechar(t);
      else emBaixo.clear();
    },
    janelas(agora = Date.now()) {
      passouOPrazo(agora);
      return aberta ? [...fechadas, { inicio: aberta.inicio, fim: Infinity }] : [...fechadas];
    },
  };
}

/** Junta uma linha de um diário ao que se sabe de cada operação. Um pedido novo com o mesmo id apaga a resposta anterior. */
export function juntar(operacoes, linha) {
  const op = operacoes.get(linha.id) ?? { id: linha.id };
  if (linha.f === 'pede') {
    // O primeiro envio: é daí que o Posto está à espera, mesmo que se repita noutro processo.
    op.desde ??= linha.em;
    Object.assign(op, { tipo: linha.tipo, caminho: linha.caminho, meta: linha.meta, corpo: linha.corpo, estado: undefined, resposta: undefined });
  } else {
    Object.assign(op, { estado: linha.estado, resposta: linha.corpo });
  }
  operacoes.set(linha.id, op);
}

export const confirmada = (op) => op.estado >= 200 && op.estado < 300;
const emNumerario = (meios = []) => meios.filter((m) => m.meio === 'DINHEIRO').reduce((s, m) => s + centimos(m.valor), 0);

/**
 * O que está errado nos dados; vazio se nada se perdeu.
 * @param operacoes o que os diários contam (ver juntar)
 * @param servidor { vendas, faturas, notas, devolucoes: Map(venda → []), caixas: Map(id → {fundoInicial, esperado} ou null), integridade }
 * @param parcial há operações sem resposta, que o servidor pode ter feito: só se exige o confirmado, e não se estranha o resto
 */
export function comparar(operacoes, servidor, { parcial = false } = {}) {
  const erros = [];
  const noServidor = new Map();
  for (const v of servidor.vendas) {
    if (noServidor.has(v.id)) erros.push(`a venda ${v.numero} aparece duas vezes no servidor`);
    noServidor.set(v.id, v);
  }
  const vistas = new Set();
  const anuladas = new Set();
  const devolvidas = new Set();
  const gaveta = new Map();
  const mexer = (caixa, valor) => gaveta.set(caixa, (gaveta.get(caixa) ?? 0) + valor);
  const faturas = new Map();
  for (const f of servidor.faturas) faturas.set(f.numero, f);
  const notas = new Map(servidor.notas.map((n) => [n.numero, n]));

  for (const op of operacoes.values()) {
    if (op.estado === undefined && !parcial) erros.push(`${op.tipo} ${op.id}: sem resposta (corra «conferir» com o servidor de pé)`);
    if (!confirmada(op)) continue;
    const r = op.resposta;
    if (op.tipo === 'venda') {
      if (vistas.has(r.id)) erros.push(`venda ${r.id}: duas operações receberam a mesma venda`);
      vistas.add(r.id);
      mexer(op.meta.sessaoCaixa, emNumerario(op.corpo.pagamentos));
      const pedido = op.corpo.pagamentos.reduce((s, m) => s + centimos(m.valor), 0);
      if (pedido !== centimos(r.total)) erros.push(`venda ${r.id}: os pagamentos pedidos somam ${dinheiro(pedido)} e a resposta diz ${r.total}`);
      const s = noServidor.get(r.id);
      if (!s) {
        erros.push(`venda ${r.numero} ${r.id}: confirmada ao Posto e não existe no servidor`);
        continue;
      }
      for (const campo of ['numero', 'faturaNumero', 'total']) {
        if (s[campo] !== r[campo]) erros.push(`venda ${r.id}: ${campo} ${r[campo]} no diário e ${s[campo]} no servidor`);
      }
    } else {
      devolvidas.add(op.id);
      if (r.anulada) anuladas.add(r.id);
      mexer(op.meta.sessaoCaixa, -emNumerario(op.corpo.devolucao));
      const dita = r.devolucoes.find((d) => d.id === op.id);
      if (r.id !== op.meta.venda) erros.push(`devolução ${op.id}: pedida para a venda ${op.meta.venda} e respondida para a ${r.id}`);
      const achadas = (servidor.devolucoes.get(op.meta.venda) ?? []).filter((d) => d.id === op.id);
      if (achadas.length !== 1) {
        erros.push(`devolução ${op.id}: confirmada ao Posto e aparece ${achadas.length} vezes no servidor`);
        continue;
      }
      const [achada] = achadas;
      if (achada.total !== dita?.total) erros.push(`devolução ${op.id}: total ${dita?.total} no diário e ${achada.total} no servidor`);
      if (achada.notaCredito !== dita?.notaCredito) erros.push(`devolução ${op.id}: nota ${dita?.notaCredito} no diário e ${achada.notaCredito} no servidor`);
      const nota = notas.get(dita?.notaCredito);
      if (!nota) erros.push(`devolução ${op.id}: a nota ${dita?.notaCredito} não está na lista de notas de crédito`);
      else if (nota.total !== dita.total) erros.push(`devolução ${op.id}: a nota ${nota.numero} na lista tem ${nota.total} e a devolução ${dita.total}`);
    }
  }

  // Cada venda do POS tem a sua factura, e esta Instalação não emite outras.
  if (servidor.faturas.length !== servidor.vendas.length) erros.push(`há ${servidor.faturas.length} facturas e ${servidor.vendas.length} vendas`);
  const usadas = new Set();
  for (const v of noServidor.values()) {
    if (usadas.has(v.faturaNumero)) erros.push(`a factura ${v.faturaNumero} é de duas vendas`);
    usadas.add(v.faturaNumero);
    const f = faturas.get(v.faturaNumero);
    if (!f) erros.push(`venda ${v.numero}: a factura ${v.faturaNumero} não está na lista de facturas`);
    else if (f.total !== v.total) erros.push(`factura ${f.numero}: total ${f.total} e a venda diz ${v.total}`);
    if (anuladas.has(v.id) && !v.anulada) erros.push(`venda ${v.numero}: anulada para o Posto e não no servidor`);
    if (parcial) continue;
    if (!vistas.has(v.id)) erros.push(`a venda ${v.numero} do servidor não está em nenhum diário`);
    else if (v.anulada && !anuladas.has(v.id)) erros.push(`venda ${v.numero}: anulada no servidor e nenhum diário a anulou`);
  }
  if (!parcial) {
    for (const lista of servidor.devolucoes.values()) {
      for (const d of lista) if (!devolvidas.has(d.id)) erros.push(`a devolução ${d.id} do servidor não está em nenhum diário`);
    }
    if (servidor.notas.length !== devolvidas.size) erros.push(`há ${servidor.notas.length} notas de crédito e ${devolvidas.size} devoluções confirmadas`);
  }
  erros.push(...falhasDeNumeracao(servidor.vendas.map((v) => v.numero)));
  erros.push(...falhasDeNumeracao(servidor.faturas.map((f) => f.numero)));
  erros.push(...falhasDeNumeracao(servidor.notas.map((n) => n.numero)));
  for (const [id, caixa] of servidor.caixas) {
    if (!caixa) erros.push(`caixa ${id}: não existe no servidor`);
    if (!caixa || parcial) continue;
    const devia = centimos(caixa.fundoInicial) + (gaveta.get(id) ?? 0);
    if (centimos(caixa.esperado) !== devia) erros.push(`caixa ${id}: o servidor espera ${caixa.esperado} e os diários dão ${dinheiro(devia)}`);
  }
  for (const f of servidor.integridade.falhas) erros.push(`integridade: ${f.numero} ${f.motivo}`);
  return erros;
}
