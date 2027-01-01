// node --test carga/comando.test.mjs      o comando inteiro contra um servidor HTTPS falso, sem servidor verdadeiro
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createHash, generateKeyPairSync, sign } from 'node:crypto';
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import https from 'node:https';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { ligar } from './api.mjs';

/** Um certificado próprio, feito aqui: nenhuma chave entra no repositório. */
function certificado() {
  const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
  const der = (marca, ...partes) => {
    const corpo = Buffer.concat(partes);
    const n = corpo.length;
    return Buffer.concat([Buffer.from(n < 128 ? [marca, n] : n < 256 ? [marca, 0x81, n] : [marca, 0x82, n >> 8, n & 255]), corpo]);
  };
  const seq = (...p) => der(0x30, ...p);
  const algoritmo = seq(der(0x06, Buffer.from('2a8648ce3d040302', 'hex')));
  const nome = seq(der(0x31, seq(der(0x06, Buffer.from('550403', 'hex')), der(0x0c, Buffer.from('falso')))));
  const spki = publicKey.export({ type: 'spki', format: 'der' });
  const datas = seq(der(0x17, Buffer.from('250101000000Z')), der(0x17, Buffer.from('490101000000Z')));
  const corpo = seq(der(0x02, Buffer.from([1])), algoritmo, nome, datas, nome, spki);
  const cert = seq(corpo, algoritmo, der(0x03, Buffer.from([0]), sign('sha256', corpo, privateKey)));
  return {
    key: privateKey.export({ type: 'pkcs8', format: 'pem' }),
    cert: `-----BEGIN CERTIFICATE-----\n${cert.toString('base64').match(/.{1,64}/g).join('\n')}\n-----END CERTIFICATE-----\n`,
    impressao: createHash('sha256').update(spki).digest('hex'),
  };
}

const pagina = (itens) => [200, { itens, total: itens.length }];
const feita = (n, corpo) => ({
  id: corpo.id,
  numero: `VND/2027/${String(n).padStart(6, '0')}`,
  faturaNumero: `FR/2027/${String(n).padStart(6, '0')}`,
  total: corpo.pagamentos[0].valor,
  anulada: false,
  devolucoes: [],
});

/**
 * O que o comando pede, e pouco mais: vender com um id repetido dá o que já há, e um id que se perdeu volta a criar-se.
 * @param aoVender pode responder [estado, corpo] no lugar do normal
 */
async function comFalso({ vendas = [], faturasAMais = [], aoVender, aoPedir, postos = 1 } = {}, fazer) {
  const { key, cert, impressao } = certificado();
  const guardadas = new Map(vendas.map((v) => [v.id, v]));
  const pedidos = [];
  let emitidas = vendas.length;
  const responder = (metodo, caminho, corpo) => {
    const rota = `${metodo} ${caminho.split('?')[0].replace('/api/v1', '')}`;
    const lista = [...guardadas.values()];
    if (rota === 'POST /sessao') return [201, { testemunho: 't' }];
    if (rota === 'GET /saude') return [200, { baseDados: 'OK' }];
    if (rota === 'POST /pos/vendas') {
      const outra = aoVender?.(corpo);
      if (outra) return outra;
      if (!guardadas.has(corpo.id)) guardadas.set(corpo.id, feita(++emitidas, corpo));
      return [201, guardadas.get(corpo.id)];
    }
    if (rota === 'GET /pos/vendas') return pagina(lista);
    if (rota === 'GET /faturas') return pagina([...lista.map((v) => ({ numero: v.faturaNumero, total: v.total })), ...faturasAMais]);
    if (rota === 'GET /notas-credito') return pagina([]);
    if (rota === 'GET /faturas/integridade') return [200, { verificadas: lista.length, falhas: [] }];
    if (rota === 'GET /caixa/sessoes/cx') {
      return [200, { fundoInicial: '1000.00', esperado: (1000 + lista.reduce((s, v) => s + Number(v.total), 0)).toFixed(2) }];
    }
    if (rota === 'GET /caixa/sessoes') return pagina([{ id: 'cx' }]);
    if (rota === 'POST /pos/sessoes') return [201, { id: 'sp', sessaoCaixa: 'cx' }];
    if (rota === 'GET /produtos') return pagina([{ id: 'p1', sku: 'CRG-000001', precoVenda: '100.00' }]);
    if (rota === 'GET /clientes') return pagina([{ id: 'c1' }]);
    return [404, { codigo: 'NAO_ENCONTRADO' }];
  };
  const servidor = https.createServer({ key, cert }, (pedido, resposta) => {
    const partes = [];
    pedido.on('data', (p) => partes.push(p));
    pedido.on('end', () => {
      const corpo = partes.length ? JSON.parse(Buffer.concat(partes)) : undefined;
      pedidos.push(`${pedido.method} ${pedido.url}`);
      const atraso = aoPedir?.(`${pedido.method} ${pedido.url}`, cortar);
      const resposta_ = responder(pedido.method, pedido.url, corpo);
      if (resposta_ === 'CORTE') return void cortar(3000);
      const [estado, dado] = resposta_;
      const responderAgora = () => resposta.writeHead(estado, { 'Content-Type': 'application/json' }).end(JSON.stringify(dado));
      if (atraso) setTimeout(responderAgora, atraso);
      else responderAgora();
    });
  });
  await new Promise((pronto) => servidor.listen(0, '127.0.0.1', pronto));
  const porto = servidor.address().port;
  let volta;
  /** Como o servidor a ir abaixo: as ligações perdem-se e as novas são recusadas. */
  const cortar = (ms) => {
    servidor.close();
    servidor.closeAllConnections();
    volta = setTimeout(() => servidor.listen(porto, '127.0.0.1'), ms);
  };
  const pasta = mkdtempSync(path.join(os.tmpdir(), 'carga-'));
  mkdirSync(path.join(pasta, 'diario'));
  const estado = {
    marca: 'm',
    segredoAdmin: 's',
    admin: { nome: 'a', palavraPasse: 'p', criado: true },
    postos: Array.from({ length: postos }, (_, i) => ({ n: i + 1, segredo: `s${i + 1}`, utilizador: 'u', palavraPasse: 'p', terminal: 't1', id: `i${i + 1}` })),
    endereco: `https://127.0.0.1:${porto}`,
    impressao,
  };
  writeFileSync(path.join(pasta, 'estado.json'), JSON.stringify(estado));
  const diario = (linhas) => writeFileSync(path.join(pasta, 'diario', 'volume-posto-1.jsonl'), linhas.map((l, i) => `${JSON.stringify({ n: i + 1, ...l })}\n`).join(''));
  try {
    await fazer({ pasta, diario, pedidos, guardadas, correr: (...argumentos) => correr(pasta, argumentos) });
  } finally {
    clearTimeout(volta);
    servidor.closeAllConnections();
    servidor.close();
    rmSync(pasta, { recursive: true, force: true });
  }
}

function correr(pasta, [comando, ...argumentos]) {
  const programa = fileURLToPath(new URL('carga.mjs', import.meta.url));
  const filho = spawn(process.execPath, [programa, comando, '--pasta', pasta, ...argumentos], { timeout: 90_000 });
  let saida = '';
  filho.stdout.on('data', (d) => (saida += d));
  filho.stderr.on('data', (d) => (saida += d));
  return new Promise((pronto) => filho.on('close', (codigo) => pronto({ codigo, saida })));
}

const corpoDe = (id) => ({ id, sessaoPos: 'sp', linhas: [{ produto: 'p1', quantidade: '1' }], pagamentos: [{ meio: 'DINHEIRO', valor: '116.00' }] });
const pede = (id) => ({ f: 'pede', id, tipo: 'venda', caminho: '/pos/vendas', meta: { sessaoCaixa: 'cx' }, corpo: corpoDe(id), em: Date.now() });
const resp = (id, n) => ({ f: 'resp', id, estado: 201, corpo: feita(n, corpoDe(id)), em: Date.now() });
const vendeu = (pedidos) => pedidos.filter((p) => p === 'POST /api/v1/pos/vendas').length;

test('uma venda confirmada que o servidor perdeu é 2, e não se repete nada que a recrie', () =>
  comFalso({ vendas: [feita(1, corpoDe('v1'))] }, async ({ diario, pedidos, correr }) => {
    diario([pede('v1'), resp('v1', 1), pede('v2'), resp('v2', 2), pede('v3')]);
    const { codigo, saida } = await correr('conferir');
    assert.equal(codigo, 2, saida);
    assert.match(saida, /v2: confirmada ao Posto e não existe/);
    assert.equal(vendeu(pedidos), 0);
  }));

test('o que ficou sem resposta repete-se, e depois tudo bate', () =>
  comFalso({ vendas: [feita(1, corpoDe('v1'))] }, async ({ diario, correr, guardadas }) => {
    diario([pede('v1'), resp('v1', 1), pede('v2')]);
    const { codigo, saida } = await correr('conferir');
    assert.equal(codigo, 0, saida);
    assert.equal(guardadas.size, 2);
  }));

test('uma factura sem venda é 2', () =>
  comFalso({ vendas: [feita(1, corpoDe('v1'))], faturasAMais: [{ numero: 'FR/2027/000002', total: '5.00' }] }, async ({ diario, correr }) => {
    diario([pede('v1'), resp('v1', 1)]);
    const { codigo, saida } = await correr('conferir');
    assert.equal(codigo, 2, saida);
    assert.match(saida, /há 2 facturas e 1 vendas/);
  }));

test('ao retomar, uma recusa que não diz se ficou feita não é definitiva', () => {
  let recusas = 1;
  return comFalso({ vendas: [feita(1, corpoDe('v1'))], aoVender: () => (recusas-- > 0 ? [409, { codigo: 'RELOGIO_RECUADO' }] : null) }, async ({ diario, correr }) => {
    diario([pede('v1')]); // ficou feita, e a resposta perdeu-se
    const { codigo, saida } = await correr('conferir');
    assert.equal(codigo, 0, saida);
  });
});

test('o tempo de uma venda é o que o Posto esperou, e um 5xx sem cortes previstos falha a meta', () => {
  let falhas = 1;
  return comFalso({ aoVender: () => (falhas-- > 0 ? [503, { codigo: 'BASE_DADOS_INDISPONIVEL' }] : null) }, async ({ pasta, correr }) => {
    const { codigo, saida } = await correr('carga', '--postos', '1', '--ritmo', '3600', '--duracao', '7s', '--devolucoes', '0', '--sem-conferir');
    assert.equal(codigo, 1, saida);
    assert.match(saida, /respostas 5xx/);
    const relatorio = JSON.parse(readFileSync(path.join(pasta, readdirSync(pasta).find((n) => n.startsWith('relatorio-'))), 'utf8'));
    assert.ok(relatorio.ms.venda.p99 >= 500, `esperou-se a repetição: ${relatorio.ms.venda.p99} ms`);
    assert.ok(relatorio.ms.tentativaDeVenda.p99 < 500, JSON.stringify(relatorio.ms.tentativaDeVenda));
  });
});

/** Um zip sem compressão, o bastante para fazer de .jar. */
function jar(entradas) {
  const locais = [];
  const centrais = [];
  let posicao = 0;
  for (const [nome, texto] of Object.entries(entradas)) {
    const n = Buffer.from(nome);
    const dado = Buffer.from(texto);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt32LE(dado.length, 18);
    local.writeUInt32LE(dado.length, 22);
    local.writeUInt16LE(n.length, 26);
    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt32LE(dado.length, 20);
    central.writeUInt32LE(dado.length, 24);
    central.writeUInt16LE(n.length, 28);
    central.writeUInt32LE(posicao, 42);
    locais.push(local, n, dado);
    centrais.push(central, n);
    posicao += 30 + n.length + dado.length;
  }
  const directorio = Buffer.concat(centrais);
  const fim = Buffer.alloc(22);
  fim.writeUInt32LE(0x06054b50, 0);
  fim.writeUInt16LE(Object.keys(entradas).length, 10);
  fim.writeUInt32LE(directorio.length, 12);
  fim.writeUInt32LE(posicao, 16);
  return Buffer.concat([...locais, directorio, fim]);
}

test('preparar --jar recusa um pacote normal sem lhe tocar', () =>
  comFalso({}, async ({ pasta, correr }) => {
    const ficheiro = path.join(pasta, 'servidor.jar');
    writeFileSync(ficheiro, jar({ 'META-INF/build-info.properties': 'build.version=0.1.0\n', 'BOOT-INF/classes/licenciamento/chaves-publicas.json': '{}' }));
    const resumo = () => createHash('sha256').update(readFileSync(ficheiro)).digest('hex');
    const antes = resumo();
    const { codigo, saida } = await correr('preparar', '--jar', ficheiro);
    assert.equal(codigo, 3, saida);
    assert.match(saida, /não é de um pacote de teste/);
    assert.equal(resumo(), antes);
  }));

const relatorioDe = (pasta) => JSON.parse(readFileSync(path.join(pasta, readdirSync(pasta).find((n) => n.startsWith('relatorio-'))), 'utf8'));
const cargaComCortes = (correr, segundos) =>
  correr('carga', '--postos', '1', '--ritmo', '3600', '--duracao', `${segundos}s`, '--devolucoes', '0', '--com-cortes', '--sem-conferir');

test('com cortes previstos, uma lentidão com o servidor de pé continua a falhar a meta', () => {
  let recusas = 2; // a primeira venda espera 1,5 s, sem a ligação cair
  return comFalso({ aoVender: () => (recusas-- > 0 ? [503, { codigo: 'BASE_DADOS_INDISPONIVEL' }] : null) }, async ({ pasta, correr }) => {
    const { codigo, saida } = await cargaComCortes(correr, 8);
    assert.equal(codigo, 1, saida);
    assert.match(saida, /p95 de confirmar uma venda/);
    assert.deepEqual(relatorioDe(pasta).cortes, []);
  });
});

test('um corte observado tira das metas de tempo só o que lá caiu, e mostra-se a janela', () => {
  let pedidos = 0;
  return comFalso({ aoVender: () => (++pedidos === 2 ? 'CORTE' : null) }, async ({ pasta, correr }) => {
    const { codigo, saida } = await cargaComCortes(correr, 12);
    assert.equal(codigo, 0, saida);
    assert.match(saida, /janela de corte: \d{4}-\d\d-\d\dT[\d:.]+Z, \d+ s/);
    const relatorio = relatorioDe(pasta);
    assert.equal(relatorio.cortes.length, 1);
    assert.equal(relatorio.interrompidas, 1);
    assert.ok(relatorio.ms.venda.p99 >= 2000, 'a espera continua à vista');
  });
});

test('o registo de séries indisponível falha sempre', () => {
  let recusas = 1;
  return comFalso({ aoVender: () => (recusas-- > 0 ? [503, { codigo: 'REGISTO_DE_SERIES_INDISPONIVEL' }] : null) }, async ({ correr }) => {
    const { codigo, saida } = await cargaComCortes(correr, 7);
    assert.equal(codigo, 1, saida);
    assert.match(saida, /REGISTO_DE_SERIES_INDISPONIVEL/);
    assert.match(saida, /meta|META/);
  });
});

test('um relógio recuado de passagem não faz a amostra do conferir dar dados errados', () => {
  let recusas = 1;
  return comFalso({ vendas: [feita(1, corpoDe('v1'))], aoVender: () => (recusas-- > 0 ? [409, { codigo: 'RELOGIO_RECUADO' }] : null) }, async ({ diario, correr }) => {
    diario([pede('v1'), resp('v1', 1)]);
    const { codigo, saida } = await correr('conferir');
    assert.equal(codigo, 0, saida);
  });
});

test('só a ligação recusada, perdida ou que não se chega a fazer conta como perdida', async () => {
  const { key, cert, impressao } = certificado();
  const porLigar = (servidor) => new Promise((pronto) => servidor.listen(0, '127.0.0.1', () => pronto(servidor.address().port)));
  const falha = (porto) => ligar(`https://127.0.0.1:${porto}`, impressao)('GET', '/saude', { prazo: 500 }).then(() => assert.fail('respondeu'), (erro) => erro.perdida === true);
  const mudo = https.createServer({ key, cert }, () => {}); // liga-se e nunca responde
  const surdo = net.createServer(() => {}); // o TCP abre e o TLS nunca chega
  const ligacoes = [];
  surdo.on('connection', (l) => ligacoes.push(l));
  const [comLigacao, semTls] = [await porLigar(mudo), await porLigar(surdo)];
  try {
    assert.equal(await falha(comLigacao), false, 'um prazo com a ligação aberta não é um corte');
    assert.equal(await falha(semTls), true);
    assert.equal(await falha(1), true);
  } finally {
    mudo.closeAllConnections();
    mudo.close();
    ligacoes.forEach((l) => l.destroy());
    surdo.close();
  }
});

test('um corte que apanha o fim do pico não esconde o que vem entre ele e o corte seguinte', () => {
  let inicio;
  const agendados = [];
  // A primeira sondagem marca o começo da corrida. Cortes dos 4 aos 8,5 s e dos 32 aos 35 s; entre eles, vendas lentas.
  const aoPedir = (pedido, cortar) => {
    if (!inicio && pedido.startsWith('GET /api/v1/saude')) {
      inicio = Date.now();
      agendados.push(setTimeout(cortar, 4000, 4500), setTimeout(cortar, 32_000, 3000));
    }
    return inicio && Date.now() - inicio > 9000 && pedido.startsWith('POST /api/v1/pos/vendas') ? 1700 : 0;
  };
  // O segundo Posto só existe no pico (os primeiros 7,5 s), e vende de 15 em 15 s: sai sem voltar a dar notícias.
  return comFalso({ aoPedir, postos: 2 }, async ({ pasta, correr }) => {
    const { codigo, saida } = await correr(
      ...['carga', '--postos', '1', '--ritmo', '3600', '--pico-postos', '2', '--pico-ritmo', '480', '--pico-aos', '0', '--pico-min', '0.125'],
      ...['--duracao', '40s', '--devolucoes', '0', '--com-cortes', '--sem-conferir'],
    );
    agendados.forEach(clearTimeout);
    const { cortes, ms } = relatorioDe(pasta);
    assert.equal(cortes.length, 2, saida);
    assert.ok(cortes.every((c) => c.segundos < 25), JSON.stringify(cortes));
    assert.equal(codigo, 1, `${saida}\n${JSON.stringify(ms)}`);
    assert.match(saida, /p95 de confirmar uma venda/);
  });
});
