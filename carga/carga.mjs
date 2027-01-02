// Enche um servidor GestPro de verdade por HTTPS, põe-no sob carga e confere que nada se perdeu. Ver LEIA-ME.md.
//   node carga/carga.mjs <preparar|volume|carga|conferir> --pasta <pasta de trabalho> [opções]
import { execFileSync } from 'node:child_process';
import { generateKeyPairSync, randomBytes, randomUUID, sign } from 'node:crypto';
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, statfsSync, statSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import process from 'node:process';
import { setTimeout as esperar } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { parseArgs } from 'node:util';
import { ligar } from './api.mjs';
import { abrirDiario, gravarJson, lerDiario } from './diario.mjs';
import { ePacoteDeTeste } from './jar.mjs';
import { aleatorio, centimos, comparar, confirmada, dinheiro, idDe, juntar, percentil, vigiaDeCortes } from './puro.mjs';

const { positionals, values: opcoes } = parseArgs({
  allowPositionals: true,
  options: Object.fromEntries(
    [
      ...['pasta', 'endereco', 'impressao', 'dados', 'codigo-arranque', 'jar', 'licenca', 'diario'],
      ...['vendas', 'produtos', 'clientes', 'postos', 'ritmo', 'duracao', 'semente'],
      ...['pico-postos', 'pico-ritmo', 'pico-min', 'pico-aos', 'pico-cada-h', 'amostra', 'devolucoes'],
    ]
      .map((nome) => [nome, { type: 'string' }])
      .concat(['com-cortes', 'so-ler', 'sem-conferir'].map((nome) => [nome, { type: 'boolean' }])),
  ),
});
const numero = (nome, omissao) => {
  const n = opcoes[nome] === undefined ? omissao : Number(opcoes[nome]);
  if (!(n >= 0)) throw new Error(`--${nome} não é um número: ${opcoes[nome]}`);
  return n;
};
const MAXIMO_DE_POSTOS = 8;
/** Recusas que não dizem se um pedido anterior, sem resposta, ficou feito: repete-se até haver resposta que o diga. */
const AINDA_NAO = new Set(['RELOGIO_RECUADO', 'INSTALACAO_EM_LEITURA', 'SERIES_POR_CONFIRMAR', 'REGISTO_DE_SERIES_INDISPONIVEL', 'BASE_DADOS_INDISPONIVEL']);

if (!opcoes.pasta) {
  console.error('Uso: node carga.mjs <preparar|volume|carga|conferir> --pasta <pasta de trabalho> [opções]; ver LEIA-ME.md');
  process.exit(3);
}
const pasta = path.resolve(opcoes.pasta);
const diarios = path.resolve(opcoes.diario ?? path.join(pasta, 'diario'));
const ficheiroDoEstado = path.join(pasta, 'estado.json');
mkdirSync(path.join(pasta, 'diario'), { recursive: true });
const estado = existsSync(ficheiroDoEstado)
  ? JSON.parse(readFileSync(ficheiroDoEstado, 'utf8'))
  : { marca: randomUUID(), segredoAdmin: novoSegredo(), postos: [], cadastros: {}, revisao: 0 };

function novoSegredo() {
  return randomBytes(32).toString('base64url');
}
const gravarEstado = () => gravarJson(ficheiroDoEstado, estado);

// ---------------------------------------------------------------- falar com o servidor

let pedir;
/** Só numa «carga» com cortes previstos: o que os Postos vêem das ligações. */
let vigia;
function ligacao() {
  if (opcoes.endereco) estado.endereco = opcoes.endereco;
  estado.endereco ??= 'https://127.0.0.1:8443';
  if (opcoes.impressao) estado.impressao = opcoes.impressao;
  else if (opcoes.dados) {
    const ficheiro = path.join(opcoes.dados, 'impressao-digital.txt');
    if (existsSync(ficheiro)) estado.impressao = readFileSync(ficheiro, 'utf8').trim();
  }
  if (!estado.impressao) return false;
  pedir = ligar(estado.endereco, estado.impressao);
  return true;
}

/** Quem fala: o segredo do Posto e a sessão, que se volta a abrir quando o servidor a dá por acabada. */
async function entrar(quem) {
  const r = await pedir('POST', '/sessao', { segredo: quem.segredo, corpo: { nomeUtilizador: quem.utilizador, palavraPasse: quem.palavraPasse } });
  if (r.estado !== 201) throw Object.assign(new Error(`Não se entra como ${quem.utilizador}: ${r.corpo?.codigo}`), { codigo: r.corpo?.codigo });
  quem.testemunho = r.corpo.testemunho;
}

/**
 * Um pedido que se repete, igual, até haver uma resposta que diga o que aconteceu.
 * @param desde quando o Posto o enviou pela primeira vez
 * @param semSaber já houve um envio sem resposta: uma recusa que não diz se ficou feito não é definitiva
 */
async function insistir(quem, metodo, caminho, corpo, { prazo, falhas = {}, cinco = {}, desde = Date.now(), semSaber = false } = {}) {
  let espera = 500;
  let internos = 0;
  const tentativas = [];
  for (;;) {
    let r;
    let antes;
    try {
      if (!quem.testemunho) await entrar(quem);
      antes = performance.now();
      r = await pedir(metodo, caminho, { segredo: quem.segredo, testemunho: quem.testemunho, corpo, prazo });
      vigia?.ligou(quem.n);
      if (r.estado < 300 && metodo === 'POST' && caminho === '/pos/vendas') vigia?.venda();
    } catch (erro) {
      if (erro.perdida) vigia?.perdida(quem.n);
      if (erro.message === 'Outro certificado') throw erro;
      if (erro.codigo && erro.codigo !== 'BASE_DADOS_INDISPONIVEL' && erro.codigo !== 'ERRO_INTERNO') throw erro;
      falhas.SEM_RESPOSTA = (falhas.SEM_RESPOSTA ?? 0) + 1;
      semSaber = true;
    }
    if (antes !== undefined) tentativas.push(Math.round(performance.now() - antes));
    if (r) {
      const codigo = r.estado < 300 ? null : (r.corpo?.codigo ?? `HTTP_${r.estado}`);
      if (codigo === 'SESSAO_INVALIDA') {
        quem.testemunho = undefined;
        continue;
      }
      if (r.estado >= 500) cinco[r.estado] = (cinco[r.estado] ?? 0) + 1;
      const repetir = r.estado >= 500 || (semSaber && AINDA_NAO.has(codigo));
      if (!repetir) return { ...r, codigo, esperou: Date.now() - desde, tentativas, falhas, cinco };
      falhas[codigo] = (falhas[codigo] ?? 0) + 1;
      semSaber = true;
      if (codigo === 'ERRO_INTERNO' && ++internos === 20) throw new Error(`${metodo} ${caminho}: 20 vezes ERRO_INTERNO`);
    }
    await esperar(espera);
    espera = Math.min(espera * 2, 3000);
  }
}

/** Um pedido que tem de ser aceite (preparação e consultas). */
async function aceite(quem, metodo, caminho, corpo, extra) {
  const r = await insistir(quem, metodo, caminho, corpo, extra);
  if (r.codigo) throw Object.assign(new Error(`${metodo} ${caminho}: ${r.codigo} ${JSON.stringify(r.corpo)}`), { codigo: r.codigo });
  return r.corpo;
}

const admin = () => ({ segredo: estado.segredoAdmin, utilizador: estado.admin.nome, palavraPasse: estado.admin.palavraPasse });

// ---------------------------------------------------------------- preparar

/** O Licenciador desta corrida: a chave privada só existe neste processo. */
function licenciador() {
  const { publicKey, privateKey } = generateKeyPairSync('ed25519');
  const publica = publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
  const b64 = (texto) => Buffer.from(texto).toString('base64url');
  return {
    publica,
    licenca(instalacao, revisao) {
      const agora = new Date(Math.floor(Date.now() / 1000) * 1000);
      const conteudo = {
        versao: 1,
        licencaId: randomUUID(),
        revisao,
        tipo: 'DEMONSTRACAO',
        edicao: 'A_MEDIDA',
        periodicidade: 'ANUAL',
        cliente: { nome: 'Prova de carga', nuit: '400000000' },
        instalacao: { id: instalacao.id, chavePublica: instalacao.chavePublica },
        modulos: ['FATURACAO', 'INVENTARIO', 'CAIXA', 'VENDAS_POS'],
        limites: { utilizadores: 30, postos: 12, armazens: null },
        emitidaEm: agora.toISOString(),
        validaAte: new Date(agora.getTime() + 365 * 86_400_000).toISOString(),
      };
      const assinado = `${b64('{"alg":"Ed25519","kid":"carga-1","typ":"gestpro-licenca+jws"}')}.${b64(JSON.stringify(conteudo))}`;
      return `${assinado}.${sign(null, Buffer.from(assinado), privateKey).toString('base64url')}`;
    },
  };
}

function marcarJar(publica) {
  const chaves = path.join(pasta, 'chave-publica.json');
  writeFileSync(chaves, JSON.stringify({ 'carga-1': publica }));
  try {
    const programa = fileURLToPath(new URL('../instaladores/pacote-de-teste.mjs', import.meta.url));
    execFileSync(process.execPath, [programa, 'marcar', chaves, path.resolve(opcoes.jar)], { stdio: 'inherit' });
  } finally {
    rmSync(chaves, { force: true });
  }
}

async function preparar() {
  let emissor;
  if (opcoes.jar) {
    // Marcar um pacote normal deixava o servidor sem arrancar com a base dele, que pode ser a de uma loja.
    if (!ePacoteDeTeste(opcoes.jar)) throw new Error(`${opcoes.jar} não é de um pacote de teste: não se lhe toca. Ver LEIA-ME.md.`);
    emissor = licenciador();
    marcarJar(emissor.publica);
    console.log('Jar marcado como de teste. Arranque agora o servidor (se estava a correr, reinicie-o); fico à espera.');
  }
  for (let avisado = false; ; avisado = true) {
    try {
      if (ligacao() && (await pedir('GET', '/saude')).estado === 200) break;
    } catch (erro) {
      if (erro.message === 'Outro certificado') throw erro;
    }
    if (!avisado) console.log('À espera do servidor…');
    await esperar(2000);
  }

  if (!estado.admin?.criado) {
    estado.admin ??= { nome: 'carga.admin', palavraPasse: randomBytes(18).toString('base64url') };
    gravarEstado();
    const ficheiro = opcoes.dados && path.join(opcoes.dados, 'arranque', 'codigo-administrador.txt');
    const codigo = opcoes['codigo-arranque'] ?? (ficheiro && existsSync(ficheiro) ? readFileSync(ficheiro, 'utf8').trim() : undefined);
    if (codigo) {
      const corpo = { codigoArranque: codigo, nomeUtilizador: estado.admin.nome, nome: 'Administrador da carga', palavraPasse: estado.admin.palavraPasse };
      const r = await pedir('POST', '/arranque/administrador', { segredo: estado.segredoAdmin, corpo });
      if (r.estado !== 201 && r.corpo?.codigo !== 'ARRANQUE_JA_FEITO') throw new Error(`Não se cria o administrador: ${r.corpo?.codigo}`);
    }
  }
  const quem = admin();
  await entrar(quem);
  estado.admin.criado = true;
  gravarEstado();

  if (emissor || opcoes.licenca) {
    const ficheiro = emissor
      ? emissor.licenca(await aceite(quem, 'GET', '/instalacao'), ++estado.revisao)
      : readFileSync(opcoes.licenca, 'utf8');
    gravarEstado();
    await aceite(quem, 'PUT', '/licenca', { ficheiro });
  }
  const licenca = await aceite(quem, 'GET', '/licenca');
  if (licenca.situacao !== 'VALIDA') {
    const pedido = JSON.stringify(await aceite(quem, 'GET', '/instalacao'));
    throw new Error(`A Instalação está ${licenca.situacao}. Dê --jar (pacote de teste) ou --licenca. Pedido de licença: ${pedido}`);
  }

  await aceite(quem, 'PUT', '/empresa', { endereco: 'Av. 24 de Julho, 100', cidade: 'Maputo', provincia: 'Maputo', regimeIva: 'NORMAL' });
  const armazens = (await aceite(quem, 'GET', '/armazens')).itens;
  estado.armazem = (armazens.find((a) => a.codigo === 'CARGA') ?? (await aceite(quem, 'POST', '/armazens', { codigo: 'CARGA', nome: 'Armazém da carga' }))).id;
  const utilizadores = new Set((await aceite(quem, 'GET', '/utilizadores')).map((u) => u.nomeUtilizador));
  for (let n = 1; n <= MAXIMO_DE_POSTOS; n++) {
    const posto = (estado.postos[n - 1] ??= { n, segredo: novoSegredo(), utilizador: `carga.posto${n}`, palavraPasse: randomBytes(18).toString('base64url') });
    gravarEstado();
    if (!utilizadores.has(posto.utilizador)) {
      await aceite(quem, 'POST', '/utilizadores', { nomeUtilizador: posto.utilizador, nome: `Operador da carga ${n}`, palavraPasse: posto.palavraPasse, papeis: ['GESTOR'] });
    }
    if (!posto.id) {
      const { codigo } = await aceite(quem, 'POST', '/postos/codigos');
      const r = await pedir('POST', '/postos', { segredo: posto.segredo, corpo: { codigo, nome: `Posto de carga ${n}` } });
      if (r.estado !== 201) throw new Error(`Não se emparelha o Posto ${n}: ${r.corpo?.codigo}`);
      posto.id = r.corpo.id;
    }
    const terminais = (await aceite(quem, 'GET', '/terminais-pos')).itens;
    const codigo = `CG${n}`;
    posto.terminal = (terminais.find((t) => t.codigo === codigo) ?? (await aceite(quem, 'POST', '/terminais-pos', { codigo, nome: `Caixa de carga ${n}` }))).id;
    await aceite(quem, 'PUT', `/terminais-pos/${posto.terminal}/posto`, { posto: posto.id });
    await aceite(quem, 'PUT', `/pos/terminais/${posto.terminal}/armazem`, { armazem: estado.armazem });
    gravarEstado();
  }
  console.log(`Preparado: ${MAXIMO_DE_POSTOS} Postos emparelhados, cada um com terminal e operador, em ${pasta}.`);
}

// ---------------------------------------------------------------- cadastros

const TAMANHO_DA_IMPORTACAO = 10_000;
const sku = (i) => `CRG-${String(i).padStart(6, '0')}`;
/** Múltiplos de 0,25: com 16% o total dá cêntimos certos. */
const preco = (i) => dinheiro(25 * (1 + (Math.imul(i, 2_654_435_761) >>> 0) % 4000));

async function importar(quem, caminho, nome, cabecalho, linhas) {
  const conteudo = Buffer.from(`${cabecalho}\n${linhas.join('\n')}\n`).toString('base64');
  const r = await insistir(quem, 'POST', caminho, { nomeFicheiro: nome, conteudo, simular: false }, { prazo: 600_000 });
  if (r.codigo === 'IMPORTACAO_REPETIDA') return;
  if (r.codigo || r.corpo.erros.length) throw new Error(`${caminho}: ${r.codigo ?? JSON.stringify(r.corpo.erros.slice(0, 5))}`);
}

async function cadastros(quem) {
  const produtos = numero('produtos', 5000);
  const clientes = numero('clientes', 2000);
  const total = async (caminho) => (await aceite(quem, 'GET', caminho)).total;
  // Os produtos e o stock do mesmo lote: o que já está marcado no estado não se repete.
  for (let de = (estado.cadastros.produtos ?? 0) + 1; de <= produtos; de += TAMANHO_DA_IMPORTACAO) {
    const ate = Math.min(produtos, de + TAMANHO_DA_IMPORTACAO - 1);
    const indices = Array.from({ length: ate - de + 1 }, (_, i) => de + i);
    const jaExistiam = (await total('/produtos?pesquisa=CRG-')) >= ate;
    if (!jaExistiam) {
      await importar(quem, '/produtos/importacao', 'produtos.csv', 'codigo;nome;unidade;preco;iva', indices.map((i) => `${sku(i)};Produto de carga ${i};un;${preco(i)};normal`));
    }
    const r = await insistir(
      quem,
      'POST',
      '/stock/importacao',
      { nomeFicheiro: 'stock.csv', conteudo: Buffer.from(`codigo;armazem;quantidade\n${indices.map((i) => `${sku(i)};CARGA;1000000`).join('\n')}\n`).toString('base64'), simular: false },
      { prazo: 600_000 },
    );
    // Interrompido entre o stock e o estado: o servidor recusa todas as linhas, que já têm stock inicial.
    const jaTinha = r.codigo === 'IMPORTACAO_REPETIDA' || (jaExistiam && r.corpo.erros?.length === indices.length);
    if (!jaTinha && (r.codigo || r.corpo.erros.length)) throw new Error(`Stock inicial: ${r.codigo ?? JSON.stringify(r.corpo.erros.slice(0, 5))}`);
    estado.cadastros.produtos = ate;
    gravarEstado();
  }
  for (let de = (await total('/clientes?pesquisa=Cliente%20de%20carga')) + 1; de <= clientes; de += TAMANHO_DA_IMPORTACAO) {
    const ate = Math.min(clientes, de + TAMANHO_DA_IMPORTACAO - 1);
    const linhas = Array.from({ length: ate - de + 1 }, (_, i) => `Cliente de carga ${de + i};singular;${500_000_000 + de + i}`);
    await importar(quem, '/clientes/importacao', 'clientes.csv', 'nome;tipo;nuit', linhas);
  }
}

async function todasAsPaginas(quem, caminho, cada) {
  const itens = [];
  for (let pagina = 0; ; pagina++) {
    const r = await aceite(quem, 'GET', `${caminho}${caminho.includes('?') ? '&' : '?'}pagina=${pagina}`, undefined, { prazo: 300_000 });
    for (const item of r.itens) itens.push(cada(item));
    if (!r.itens.length || itens.length >= r.total) return itens;
  }
}

async function catalogo(quem) {
  const produtos = await todasAsPaginas(quem, '/produtos?pesquisa=CRG-', (p) => ({ id: p.id, sku: p.sku, preco: centimos(p.precoVenda) }));
  const clientes = await todasAsPaginas(quem, '/clientes?pesquisa=Cliente%20de%20carga', (c) => c.id);
  if (!produtos.length || !clientes.length) throw new Error('Não há produtos ou clientes de carga: corra primeiro «volume» (pode ser com --vendas 0).');
  // A ordem da API pode mudar com o volume: a semente escolhe sobre uma ordem fixa.
  return { produtos: produtos.sort((a, b) => a.sku.localeCompare(b.sku)), clientes: clientes.sort() };
}

// ---------------------------------------------------------------- um Posto a vender

const ficheiroDoDiario = (fase, n) => path.join(diarios, `${fase}-posto-${n}.jsonl`);
const resumoDaResposta = (c) =>
  c?.numero
    ? {
        ...{ id: c.id, numero: c.numero, faturaNumero: c.faturaNumero, total: c.total, anulada: c.anulada },
        devolucoes: c.devolucoes.map((d) => ({ id: d.id, notaCredito: d.notaCredito, total: d.total })),
      }
    : { codigo: c?.codigo, detalhes: c?.detalhes };

/** Escreve no diário, pede até saber, escreve a resposta. */
async function operar(posto, diario, { id, tipo, caminho, corpo, meta, desde = Date.now() }, { semSaber } = {}) {
  diario.escrever({ f: 'pede', id, tipo, caminho, meta, corpo, em: Date.now() });
  const r = await insistir(posto, 'POST', caminho, corpo, { desde, semSaber });
  const resumo = r.codigo ? { codigo: r.codigo, detalhes: r.corpo?.detalhes } : resumoDaResposta(r.corpo);
  diario.escrever({ f: 'resp', id, estado: r.estado, corpo: resumo, ms: r.esperou, tentativas: r.tentativas, falhas: r.falhas, cinco: r.cinco, em: Date.now() });
  return r;
}

/** Repete, com o mesmo id e os mesmos dados, o que ficou sem resposta. Devolve as operações do diário. */
async function retomar(posto, fase) {
  const operacoes = new Map();
  const diario = abrirDiario(ficheiroDoDiario(fase, posto.n), (l) => juntar(operacoes, l));
  for (const op of operacoes.values()) {
    if (op.estado !== undefined) continue;
    const r = await operar(posto, diario, op, { semSaber: true });
    juntar(operacoes, { f: 'resp', id: op.id, estado: r.estado, corpo: r.codigo ? { codigo: r.codigo } : resumoDaResposta(r.corpo) });
    console.log(`Posto ${posto.n}: o que ficou sem resposta foi repetido (${op.tipo} → ${r.codigo ?? r.corpo.numero}).`);
  }
  return { diario, operacoes };
}

async function abrirPosto(posto) {
  const abertas = (await aceite(posto, 'GET', `/caixa/sessoes?terminal=${posto.terminal}&estado=ABERTA`)).itens;
  if (!abertas.length) await aceite(posto, 'POST', '/caixa/sessoes', { id: randomUUID(), terminal: posto.terminal, fundoInicial: '1000' });
  const sessao = await aceite(posto, 'POST', '/pos/sessoes', { terminal: posto.terminal });
  Object.assign(posto, { sessaoPos: sessao.id, sessaoCaixa: sessao.sessaoCaixa, recentes: [] });
}

const MEIOS = [['DINHEIRO', 0.5], ['MPESA', 0.75], ['CARTAO', 0.9], ['CREDITO', 1]];

async function vender(posto, diario, catalogoDeCarga, fase, k, semente) {
  const sorte = aleatorio(semente, fase, posto.n, k);
  const escolher = (lista) => lista[Math.floor(sorte() * lista.length)];
  const artigos = new Map();
  for (let i = Math.floor(sorte() * 4); i >= 0; i--) artigos.set(escolher(catalogoDeCarga.produtos), 1 + Math.floor(sorte() * 3));
  const linhas = [...artigos];
  const total = linhas.reduce((s, [p, q]) => s + Math.round(p.preco * q * 1.16), 0);
  const dado = sorte();
  const meio = MEIOS.find(([, ate]) => dado < ate)[0];
  const id = idDe(estado.marca, fase, posto.n, k);
  const pagar = (valor) => [
    {
      meio,
      valor: dinheiro(valor),
      ...(meio === 'DINHEIRO' && { recebido: dinheiro(Math.ceil(valor / 5000) * 5000) }),
      ...(meio === 'MPESA' && { referencia: `MP-${id.slice(0, 8)}` }),
    },
  ];
  const op = {
    id,
    desde: Date.now(),
    tipo: 'venda',
    caminho: '/pos/vendas',
    meta: { sessaoCaixa: posto.sessaoCaixa },
    corpo: {
      id,
      sessaoPos: posto.sessaoPos,
      ...(meio === 'CREDITO' && { cliente: escolher(catalogoDeCarga.clientes) }),
      linhas: linhas.map(([p, q]) => ({ produto: p.id, quantidade: String(q) })),
      pagamentos: pagar(total),
    },
  };
  let r = await operar(posto, diario, op);
  // A taxa vem da tabela do servidor: se não for a que supus, ele diz o total.
  if (r.codigo === 'PAGAMENTOS_NAO_BATEM_TOTAL') {
    r = await operar(posto, diario, { ...op, corpo: { ...op.corpo, pagamentos: pagar(centimos(r.corpo.detalhes.total)) } });
  }
  if (!r.codigo) {
    posto.recentes.push({ id: r.corpo.id, meio, total: r.corpo.total, unidades: linhas.reduce((s, [, q]) => s + q, 0), primeiro: Math.round(linhas[0][0].preco * 1.16) });
    if (posto.recentes.length > 20) posto.recentes.shift();
  }
  return r;
}

/** Devolve um artigo, ou anula a venda inteira. Só as suas, uma vez cada. */
async function devolver(posto, diario, anular, sorte) {
  const candidatas = posto.recentes.filter((v) => anular || v.unidades > 1);
  if (!candidatas.length) return null;
  const venda = candidatas[Math.floor(sorte() * candidatas.length)];
  posto.recentes.splice(posto.recentes.indexOf(venda), 1);
  const id = idDe(venda.id, 'devolucao');
  const meios = (valor) => (venda.meio === 'CREDITO' ? [] : [{ meio: venda.meio, valor }]);
  const op = {
    id,
    desde: Date.now(),
    tipo: 'devolucao',
    caminho: `/pos/vendas/${venda.id}/devolucoes`,
    meta: { sessaoCaixa: posto.sessaoCaixa, venda: venda.id },
    corpo: {
      id,
      motivo: anular ? 'Anulação na prova de carga' : 'Devolução na prova de carga',
      ...(!anular && { linhas: [{ ordem: 0, quantidade: '1' }] }),
      devolucao: meios(anular ? venda.total : dinheiro(venda.primeiro)),
    },
  };
  let r = await operar(posto, diario, op);
  if (r.codigo === 'PAGAMENTOS_NAO_BATEM_TOTAL') r = await operar(posto, diario, { ...op, corpo: { ...op.corpo, devolucao: meios(r.corpo.detalhes.aDevolver) } });
  return r;
}

const vendasDe = (operacoes) => [...operacoes.values()].filter((o) => o.tipo === 'venda');

/** Os Postos prontos a vender, já com o que ficara sem resposta repetido. */
async function postosProntos(quantos, fase) {
  if (quantos > estado.postos.length) throw new Error(`Há ${estado.postos.length} Postos preparados e pedem-se ${quantos}.`);
  return Promise.all(
    estado.postos.slice(0, quantos).map(async (p) => {
      const posto = { ...p };
      const { diario, operacoes } = await retomar(posto, fase);
      await abrirPosto(posto);
      const vendas = vendasDe(operacoes);
      return Object.assign(posto, { diario, feitas: vendas.filter(confirmada).length, k: vendas.length });
    }),
  );
}

// ---------------------------------------------------------------- volume

async function volume() {
  const quem = admin();
  await cadastros(quem);
  const alvo = numero('vendas', 300_000);
  console.log(`Cadastros prontos (${numero('produtos', 5000)} produtos, ${numero('clientes', 2000)} clientes). Vendas pedidas: ${alvo}.`);
  if (!alvo) return;
  const catalogoDeCarga = await catalogo(quem);
  const postos = await postosProntos(numero('postos', MAXIMO_DE_POSTOS), 'volume');
  const semente = opcoes.semente ?? '1';
  let feitas = postos.reduce((s, p) => s + p.feitas, 0);
  let emCurso = 0;
  const jaHavia = feitas;
  const inicio = Date.now();
  const relatar = () => {
    const ritmo = (feitas - jaHavia) / ((Date.now() - inicio) / 1000);
    const horas = (n) => (ritmo ? (n / ritmo / 3600).toFixed(1) : '?');
    console.log(`${feitas}/${alvo} vendas; ${ritmo.toFixed(1)}/s; as ${alvo} inteiras levariam ${horas(alvo)} h a este ritmo, faltam ${horas(alvo - feitas)} h`);
  };
  const relogio = setInterval(relatar, 30_000);
  try {
    await Promise.all(
      postos.map(async (posto) => {
        while (feitas + emCurso < alvo) {
          emCurso++;
          const r = await vender(posto, posto.diario, catalogoDeCarga, 'volume', posto.k++, semente);
          emCurso--;
          if (r.codigo) throw new Error(`Posto ${posto.n}: venda recusada com ${r.codigo} ${JSON.stringify(r.corpo)}`);
          feitas++;
        }
      }),
    );
  } finally {
    clearInterval(relogio);
  }
  relatar();
}

// ---------------------------------------------------------------- carga

function duracao(texto) {
  const m = /^(\d+(?:\.\d+)?)(s|m|h)$/.exec(texto);
  if (!m) throw new Error(`Duração como 90s, 5m ou 72h, e não «${texto}»`);
  return Number(m[1]) * { s: 1000, m: 60_000, h: 3_600_000 }[m[2]];
}

function espaco() {
  if (!opcoes.dados) return 'disco do servidor: não medido (sem --dados)';
  const tamanho = (p) => readdirSync(p, { withFileTypes: true }).reduce((s, e) => {
    const inteiro = path.join(p, e.name);
    try {
      return s + (e.isDirectory() ? tamanho(inteiro) : statSync(inteiro).size);
    } catch {
      return s; // apagado entretanto, ou sem permissão
    }
  }, 0);
  const { bavail, bsize } = statfsSync(opcoes.dados);
  return `disco: ${((bavail * bsize) / 1e9).toFixed(1)} GB livres; pasta de dados ${(tamanho(opcoes.dados) / 1e6).toFixed(2)} MB`;
}

async function carga() {
  const quem = admin();
  const catalogoDeCarga = await catalogo(quem);
  const normal = { postos: numero('postos', 5), ritmo: numero('ritmo', 300) };
  const pico = { postos: numero('pico-postos', 8), ritmo: numero('pico-ritmo', 1200), ms: numero('pico-min', 15) * 60_000 };
  const total = duracao(opcoes.duracao ?? '72h');
  // Sem --pico-aos, só há pico numa corrida de mais de duas horas, e começa na primeira hora.
  const picoAos = opcoes['pico-aos'] !== undefined ? numero('pico-aos', 0) * 60_000 : total > 7_200_000 ? 3_600_000 : Infinity;
  const picoCada = numero('pico-cada-h', 24) * 3_600_000;
  const semente = opcoes.semente ?? '1';
  // Em cada 100 vendas, quantas são devolvidas; uma em cada quatro é anulada por inteiro.
  const aDevolver = numero('devolucoes', 4) / 100;
  const postos = await postosProntos(Math.max(normal.postos, Number.isFinite(picoAos) ? pico.postos : 0), 'carga');
  console.log(espaco());
  const inicio = Date.now();
  const fim = inicio + total;
  const noPico = (agora) => {
    const t = agora - inicio - picoAos;
    return t >= 0 && (picoCada ? t % picoCada : t) < pico.ms;
  };
  if (opcoes['com-cortes']) vigia = vigiaDeCortes(() => postos.slice(0, (noPico(Date.now()) ? pico : normal).postos).filter((p) => !p.parou).map((p) => p.n));
  const consultas = [];
  const falhasDeConsulta = {};
  const cincoDasConsultas = {};
  let esperadas = 0;
  for (let t = inicio; t < fim; t += 1000) esperadas += ((noPico(t) ? pico.ritmo : normal.ritmo) * Math.min(1000, fim - t)) / 3_600_000;

  let feitas = 0;
  const relogio = setInterval(() => console.log(`${Math.round((Date.now() - inicio) / 60_000)} min: ${feitas} vendas${noPico(Date.now()) ? ' (pico)' : ''}; ${espaco()}`), 60_000);
  try {
    await Promise.all(
      postos.map(async (posto, i) => {
        const sorte = aleatorio(semente, 'ritmo', posto.n, posto.k);
        let proxima = inicio + sorte() * 5000;
        let sonda = inicio;
        while (proxima < fim) {
          await esperar(Math.max(0, Math.min(proxima - Date.now(), 1000)));
          // Ao ritmo normal um Posto vende de minuto a minuto, e não veria um corte curto: pergunta de 5 em 5 s.
          if (vigia && Date.now() >= sonda && i < (noPico(Date.now()) ? pico : normal).postos) {
            sonda = Date.now() + 5000;
            await pedir('GET', '/saude', { segredo: posto.segredo, prazo: 10_000 }).then(
              () => vigia.ligou(posto.n),
              (erro) => erro.perdida && vigia.perdida(posto.n),
            );
          }
          if (Date.now() < proxima) continue;
          const agora = noPico(Date.now()) ? pico : normal;
          if (i >= agora.postos) {
            proxima = Date.now() + 1000;
            continue;
          }
          const r = await vender(posto, posto.diario, catalogoDeCarga, 'carga', posto.k++, semente);
          if (!r.codigo) feitas++;
          const dado = sorte();
          if (dado < aDevolver) await devolver(posto, posto.diario, dado < aDevolver / 4, sorte);
          if (dado > 0.95) {
            const caminho = dado > 0.975 ? '/pos/vendas?pagina=0' : `/pos/produtos?terminal=${posto.terminal}&pesquisa=${catalogoDeCarga.produtos[Math.floor(sorte() * catalogoDeCarga.produtos.length)].sku}`;
            const c = await insistir(posto, 'GET', caminho, undefined, { falhas: falhasDeConsulta, cinco: cincoDasConsultas });
            if (c.codigo) falhasDeConsulta[c.codigo] = (falhasDeConsulta[c.codigo] ?? 0) + 1;
            else consultas.push(c.esperou);
          }
          // Depois de o servidor ter estado em baixo não se vende em rajada o atraso todo.
          proxima = Math.max(proxima + ((3_600_000 * agora.postos) / agora.ritmo) * (0.5 + sorte()), Date.now() - 60_000);
        }
        posto.parou = true; // já não dá notícias: não conta para os cortes
        posto.diario.fechar();
      }),
    );
  } finally {
    clearInterval(relogio);
  }
  const metas = relatorio({ inicio, minutos: total / 60_000, esperadas, consultas, falhasDeConsulta, cincoDasConsultas, cortes: vigia?.janelas() ?? [] });
  console.log(espaco());
  console.log('Memória e ligações do servidor: a ferramenta não as mede; ver LEIA-ME.md.');
  return metas;
}

/** Calcula do diário o que esta corrida fez. Devolve as metas falhadas. */
function relatorio({ inicio, minutos, esperadas, consultas, falhasDeConsulta, cincoDasConsultas, cortes }) {
  const tempos = { venda: [], devolucao: [] };
  const tentativas = [];
  // As metas de tempo só largam as vendas que caíram numa janela de corte observada.
  const paraAMeta = [];
  let interrompidas = 0;
  const cinco = { ...cincoDasConsultas };
  const porMinuto = new Map();
  const erros = { ...falhasDeConsulta };
  const recusas = [];
  let vendas = 0;
  for (const nome of readdirSync(diarios).filter((n) => n.startsWith('carga-'))) {
    const tipos = new Map();
    lerDiario(path.join(diarios, nome), (l) => {
      if (l.f === 'pede') return void tipos.set(l.id, l.tipo);
      if (l.em < inicio) return;
      const tipo = tipos.get(l.id);
      const minuto = Math.floor((l.em - inicio) / 60_000);
      const m = porMinuto.get(minuto) ?? porMinuto.set(minuto, { tempos: [], erros: 0 }).get(minuto);
      for (const [estadoHttp, n] of Object.entries(l.cinco ?? {})) cinco[estadoHttp] = (cinco[estadoHttp] ?? 0) + n;
      for (const [codigo, n] of Object.entries(l.falhas ?? {})) {
        erros[codigo] = (erros[codigo] ?? 0) + n;
        m.erros += n;
      }
      if (l.estado >= 300) {
        erros[l.corpo.codigo] = (erros[l.corpo.codigo] ?? 0) + 1;
        m.erros++;
        if (l.corpo.codigo !== 'PAGAMENTOS_NAO_BATEM_TOTAL') recusas.push(l.corpo.codigo);
        return;
      }
      tempos[tipo].push(l.ms);
      if (tipo === 'venda') {
        tentativas.push(...l.tentativas);
        if (cortes.some((c) => l.em - l.ms <= c.fim && l.em >= c.inicio)) interrompidas++;
        else paraAMeta.push(l.ms);
        vendas++;
        m.tempos.push(l.ms);
      }
    });
  }
  const resumir = (v) => ({ n: v.length, p50: percentil(v, 50), p95: percentil(v, 95), p99: percentil(v, 99) });
  const resultado = {
    inicio: new Date(inicio).toISOString(),
    minutos,
    vendas,
    vendasPorHora: Math.round((vendas * 60) / minutos),
    ms: { venda: resumir(tempos.venda), tentativaDeVenda: resumir(tentativas), devolucao: resumir(tempos.devolucao), consulta: resumir(consultas) },
    interrompidas,
    cortes: cortes.map((c) => ({ inicio: new Date(c.inicio).toISOString(), segundos: Number.isFinite(c.fim) ? Math.round((c.fim - c.inicio) / 1000) : null })),
    erros,
    porMinuto: [...porMinuto].sort((a, b) => a[0] - b[0]).map(([minuto, m]) => ({ minuto, ...resumir(m.tempos), erros: m.erros })),
  };
  const ficheiro = path.join(pasta, `relatorio-${resultado.inicio.replaceAll(':', '-')}.json`);
  writeFileSync(ficheiro, JSON.stringify(resultado, null, 1));
  console.log(`\nVendas: ${vendas} (${resultado.vendasPorHora}/h; pedidas ${Math.round(esperadas)} no total)`);
  for (const [tipo, t] of Object.entries(resultado.ms)) console.log(`  ${tipo}: n=${t.n} p50=${t.p50} ms p95=${t.p95} ms p99=${t.p99} ms`);
  for (const c of resultado.cortes) console.log(`  janela de corte: ${c.inicio}, ${c.segundos === null ? 'sem fim à vista' : `${c.segundos} s`}`);
  if (opcoes['com-cortes'] && !resultado.cortes.length) console.log('  nenhuma janela de corte observada');
  if (interrompidas) console.log(`  ${interrompidas} vendas apanhadas por cortes: contam nos tempos acima e não nas metas de tempo`);
  console.log(`  erros por código: ${JSON.stringify(erros)}`);
  console.log(`  por minuto e o resto em ${ficheiro}`);

  const metas = [];
  const { p95, p99 } = resumir(paraAMeta);
  if (p95 === null) metas.push('nenhuma venda confirmada para medir');
  // Um corte previsto só explica um 503 (a base ainda por levantar).
  const inesperados = Object.entries(cinco).filter(([estadoHttp]) => !opcoes['com-cortes'] || estadoHttp !== '503');
  if (inesperados.length) metas.push(`respostas 5xx: ${inesperados.map(([e, n]) => `${n}× ${e}`).join(', ')}`);
  if (p95 > 1000) metas.push(`p95 de confirmar uma venda: ${p95} ms (meta ≤ 1000)`);
  if (p99 > 2000) metas.push(`p99 de confirmar uma venda: ${p99} ms (meta ≤ 2000)`);
  // Não é coisa de um corte: o servidor está de pé e não consegue emitir.
  if (erros.REGISTO_DE_SERIES_INDISPONIVEL) metas.push(`${erros.REGISTO_DE_SERIES_INDISPONIVEL}× REGISTO_DE_SERIES_INDISPONIVEL`);
  if (recusas.length) metas.push(`${recusas.length} pedidos recusados: ${[...new Set(recusas)].join(', ')}`);
  if (!opcoes['com-cortes']) {
    if (vendas < 0.9 * esperadas) metas.push(`ritmo: ${vendas} vendas e pediam-se ${Math.round(esperadas)}`);
    if (erros.SEM_RESPOSTA) metas.push(`${erros.SEM_RESPOSTA} tentativas sem resposta numa corrida sem cortes`);
  }
  return metas;
}

// ---------------------------------------------------------------- conferir

function lerOsDiarios() {
  const nomes = readdirSync(diarios).filter((n) => /^(volume|carga)-posto-\d+\.jsonl$/.test(n));
  if (!nomes.length) throw new Error(`Não há diários em ${diarios}.`);
  const operacoes = new Map();
  const erros = [];
  for (const nome of nomes) {
    const [, fase, n] = /^(volume|carga)-posto-(\d+)/.exec(nome);
    const dele = new Map();
    erros.push(...lerDiario(path.join(diarios, nome), (l) => juntar(dele, l)).erros);
    for (const [id, op] of dele) {
      if (operacoes.has(id)) erros.push(`a operação ${id} está em dois diários`);
      operacoes.set(id, { ...op, fase, posto: Number(n) });
    }
  }
  return { operacoes, erros };
}

/** Nulo se o servidor não o tem: é um erro a relatar, e não uma razão para parar. */
const seHouver = (quem, caminho) =>
  aceite(quem, 'GET', caminho).catch((erro) => {
    if (erro.codigo === 'NAO_ENCONTRADO') return null;
    throw erro;
  });

/** Só consultas. */
async function lerOServidor(quem, operacoes) {
  const vendas = await todasAsPaginas(quem, '/pos/vendas', (v) => v);
  const faturas = await todasAsPaginas(quem, '/faturas', (f) => ({ numero: f.numero, total: f.total }));
  const notas = await todasAsPaginas(quem, '/notas-credito', (n) => ({ numero: n.numero, total: n.total }));
  const devolucoes = new Map();
  const caixas = new Map();
  for (const op of operacoes.values()) {
    if (op.tipo === 'devolucao' && !devolucoes.has(op.meta.venda)) devolucoes.set(op.meta.venda, (await seHouver(quem, `/pos/vendas/${op.meta.venda}`))?.devolucoes ?? []);
    if (!caixas.has(op.meta.sessaoCaixa)) caixas.set(op.meta.sessaoCaixa, await seHouver(quem, `/caixa/sessoes/${op.meta.sessaoCaixa}`));
  }
  const integridade = await aceite(quem, 'GET', '/faturas/integridade', undefined, { prazo: 3_600_000 });
  return { vendas, faturas, notas, devolucoes, caixas, integridade };
}

const postoDe = (postos, n) => postos.get(n) ?? postos.set(n, { ...estado.postos[n - 1] }).get(n);

/** Repete o que ficou sem resposta (duas vezes) e uma amostra do confirmado: tem de dar sempre a mesma coisa. */
async function repetir(operacoes, pendentes, amostra) {
  const erros = [];
  const postos = new Map();
  const porDiario = new Set(pendentes.map((op) => `${op.fase} ${op.posto}`));
  for (const chave of porDiario) {
    const [fase, n] = chave.split(' ');
    const posto = postoDe(postos, Number(n));
    await abrirPosto(posto);
    const retomado = await retomar(posto, fase);
    retomado.diario.fechar();
    for (const op of pendentes.filter((p) => p.fase === fase && p.posto === Number(n))) {
      const feita = retomado.operacoes.get(op.id);
      if (!confirmada(feita)) continue;
      const outra = await insistir(posto, 'POST', op.caminho, op.corpo, { semSaber: true });
      if (outra.codigo || outra.corpo.id !== feita.resposta.id) erros.push(`${op.tipo} ${op.id}: repetir outra vez não deu a mesma coisa (${outra.codigo ?? outra.corpo.id})`);
    }
  }
  const confirmadas = [...operacoes.values()].filter(confirmada);
  for (let i = 0; i < amostra; i++) {
    const op = confirmadas[Math.floor((i * confirmadas.length) / amostra)];
    const r = await insistir(postoDe(postos, op.posto), 'POST', op.caminho, op.corpo, { semSaber: true });
    if (r.codigo) erros.push(`${op.tipo} ${op.id}: repetir o pedido confirmado deu ${r.codigo}`);
    else if (r.corpo.id !== op.resposta.id || r.corpo.numero !== op.resposta.numero || r.corpo.total !== op.resposta.total) erros.push(`${op.tipo} ${op.id}: repetir o pedido deu outra coisa`);
  }
  return erros;
}

async function conferir() {
  const quem = admin();
  const soLer = opcoes['so-ler'];
  let { operacoes, erros } = lerOsDiarios();
  const pendentes = [...operacoes.values()].filter((o) => o.estado === undefined);
  const inicio = Date.now();
  console.log(`${operacoes.size} operações nos diários, ${pendentes.length} sem resposta; a ler o servidor…`);
  // Primeiro lê-se e compara-se: um pedido repetido antes disto recriava o que se tivesse perdido.
  let servidor = await lerOServidor(quem, operacoes);
  erros.push(...comparar(operacoes, servidor, { parcial: !soLer && pendentes.length > 0 }));
  let repetidos = 0;
  if (erros.length) {
    if (!soLer) console.log('Não se repetiu pedido nenhum: repetir podia recriar o que falta e apagar a prova.');
  } else if (!soLer) {
    const confirmadas = [...operacoes.values()].filter(confirmada).length;
    const amostra = Math.min(numero('amostra', 100), confirmadas);
    repetidos = amostra + pendentes.length;
    erros = await repetir(operacoes, pendentes, amostra);
    const depois = lerOsDiarios();
    operacoes = depois.operacoes;
    servidor = await lerOServidor(quem, operacoes);
    erros.push(...depois.erros, ...comparar(operacoes, servidor));
  }
  console.log(
    `Conferidas em ${Math.round((Date.now() - inicio) / 1000)} s: ${servidor.vendas.length} vendas, ${servidor.faturas.length} facturas, ${servidor.notas.length} notas de crédito, ` +
      `${servidor.caixas.size} caixas, ${servidor.integridade.verificadas} hashes; ${repetidos} pedidos repetidos.`,
  );
  return erros;
}

// ---------------------------------------------------------------- o comando

function concluir(metas, erros) {
  if (metas.length) console.log(`\nMETA FALHADA (os dados podem estar certos):\n  ${metas.join('\n  ')}`);
  if (erros.length) console.log(`\nDADOS ERRADOS (${erros.length}):\n  ${erros.slice(0, 50).join('\n  ')}`);
  else if (erros.conferidos) console.log('\nDADOS CERTOS: tudo o que os Postos viram confirmado existe uma vez só.');
  process.exitCode = erros.length ? 2 : metas.length ? 1 : 0;
}

try {
  const comando = positionals[0];
  if (comando === 'preparar') await preparar();
  else if (['volume', 'carga', 'conferir'].includes(comando)) {
    if (!estado.admin?.criado || !ligacao()) throw new Error('Corra primeiro «preparar» nesta pasta de trabalho.');
    gravarEstado();
    if (comando === 'volume') await volume();
    else {
      const metas = comando === 'carga' ? await carga() : [];
      if (comando === 'conferir' || !opcoes['sem-conferir']) {
        const erros = await conferir();
        erros.conferidos = true;
        concluir(metas, erros);
      } else concluir(metas, []);
    }
  } else throw new Error('Comandos: preparar, volume, carga, conferir.');
} catch (erro) {
  console.error(`NÃO SE CONSEGUIU CORRER: ${erro.stack ?? erro}`);
  process.exit(3);
}
