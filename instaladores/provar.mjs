// O que se faz com um Servidor acabado de instalar, pela API. Usa-se na prova de cada instalador, no CI.
//   provar.mjs chave                                   par de chaves efémero: a pública vai no servidor a compilar
//   provar.mjs primeira <impressão> <código> <estado>  administrador, licença, uma factura e o PDF
//   provar.mjs depois <impressão> <estado>             os mesmos dados, e a factura seguinte
//   provar.mjs destino <impressão> <estado> <pasta>    o servidor vê o destino das cópias; daí em diante, «depois» também o confere
//   provar.mjs sem-pen <impressão> <estado> [erro]     o destino saiu, e o servidor di-lo
//   provar.mjs copiar <impressão> <estado>             uma cópia que ele próprio repôs na base de prova
//   provar.mjs salvaguarda <impressão> <estado>        voltou tudo o que havia antes de repor, e as séries esperam decisão
//   provar.mjs reposta <impressão> <estado>            a base voltou à cópia e nada se emite até se decidirem as séries
import assert from 'node:assert/strict';
import { createHash, createPrivateKey, generateKeyPairSync, randomUUID, sign } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import https from 'node:https';
import path from 'node:path';
import process from 'node:process';
import { fileURLToPath } from 'node:url';

const raiz = fileURLToPath(new URL('..', import.meta.url));
const KID = 'efemera-1';
// Fora do repositório: só existe enquanto a máquina do CI existir.
const PRIVADA = path.join(process.env.RUNNER_TEMP ?? '', 'licencas-efemera.pem');
const DIA = 86_400_000;
const conta = { nomeUtilizador: 'dona.ana', palavraPasse: 'palavra-passe boa' };
// O segredo do Posto desta prova. O mesmo em cada execução: o servidor só conhece o que o emparelhou primeiro.
const POSTO = createHash('sha256').update('posto da prova dos instaladores').digest('base64url');
const [accao, impressao, ...resto] = process.argv.slice(2);
if (process.env.CI !== 'true') throw new Error('Só corre no CI: altera as chaves do servidor a compilar.');

/** Um pedido só ao servidor com a impressão digital esperada. */
function pedir(metodo, caminho, { testemunho, corpo } = {}) {
  return new Promise((resolver, rejeitar) => {
    const texto = corpo === undefined ? '' : JSON.stringify(corpo);
    const headers = { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(texto), 'X-GestPro-Posto': POSTO };
    if (testemunho) headers.Authorization = `Bearer ${testemunho}`;
    const pedido = https.request(
      `https://localhost:8443/api/v1${caminho}`,
      { method: metodo, agent: false, timeout: 30_000, rejectUnauthorized: false, headers },
      (resposta) => {
        const partes = [];
        resposta.on('data', (parte) => partes.push(parte));
        resposta.on('end', () => {
          const recebido = Buffer.concat(partes);
          const json = resposta.headers['content-type']?.includes('json');
          resolver({ estado: resposta.statusCode, corpo: json ? JSON.parse(recebido) : recebido });
        });
      },
    );
    pedido.on('socket', (ligacao) =>
      ligacao.once('secureConnect', () => {
        const chave = ligacao.getPeerX509Certificate().publicKey.export({ type: 'spki', format: 'der' });
        if (createHash('sha256').update(chave).digest('hex') !== impressao) pedido.destroy(new Error('Outro certificado'));
        else pedido.end(texto);
      }),
    );
    pedido.on('timeout', () => pedido.destroy(new Error(`Sem resposta: ${metodo} ${caminho}`)));
    pedido.on('error', rejeitar);
  });
}

/** Tem de ser recusado, e com este código. */
async function recusado(codigo, metodo, caminho, opcoes) {
  const { estado, corpo } = await pedir(metodo, caminho, opcoes);
  assert.equal(corpo.codigo, codigo, `${metodo} ${caminho}: ${estado} ${JSON.stringify(corpo)}`);
}

async function aceite(metodo, caminho, opcoes) {
  const { estado, corpo } = await pedir(metodo, caminho, opcoes);
  assert.ok(estado < 300, `${metodo} ${caminho}: ${estado} ${JSON.stringify(corpo)}`);
  return corpo;
}

function licenca(instalacao) {
  const agora = new Date();
  const conteudo = {
    versao: 1, licencaId: randomUUID(), revisao: 1, tipo: 'DEMONSTRACAO', edicao: 'A_MEDIDA', periodicidade: 'ANUAL',
    cliente: { nome: 'Exemplo, Lda.', nuit: '400000000' },
    instalacao: { id: instalacao.id, chavePublica: instalacao.chavePublica },
    modulos: ['FATURACAO'], limites: { utilizadores: 5, postos: 3, armazens: null },
    emitidaEm: agora.toISOString(), validaAte: new Date(agora.getTime() + 30 * DIA).toISOString(),
  };
  const b64 = (texto) => Buffer.from(texto).toString('base64url');
  const assinado = `${b64(`{"alg":"Ed25519","kid":"${KID}","typ":"gestpro-licenca+jws"}`)}.${b64(JSON.stringify(conteudo))}`;
  return `${assinado}.${sign(null, Buffer.from(assinado), createPrivateKey(readFileSync(PRIVADA))).toString('base64url')}`;
}

function factura({ cliente, produto }) {
  const agora = new Date();
  const linhas = [{ descricao: 'Cimento 50 kg', quantidade: '10', precoUnitario: '485.50', taxaIva: '0.16', produto }];
  return { id: randomUUID(), cliente, dataEmissao: agora, dataVencimento: new Date(agora.getTime() + 30 * DIA), linhas };
}

const entrar = async () => (await aceite('POST', '/sessao', { corpo: conta })).testemunho;

/**
 * Uma entrega do PDF. O servidor confere o ficheiro guardado com o SHA-256 que tem na base antes de o entregar, e recusa se faltar ou
 * tiver mudado. Só a primeira vai sem «2.ª via»: por isso o número de entregas também prova que o registo delas sobreviveu.
 */
async function entregar(testemunho, factura) {
  const entregas = () => aceite('GET', `/faturas/${factura.id}/impressoes`, { testemunho });
  assert.equal((await entregas()).total, factura.entregas, 'Perdeu-se o registo das entregas');
  const pdf = await aceite('GET', `/faturas/${factura.id}/pdf`, { testemunho });
  assert.equal(pdf.subarray(0, 5).toString(), '%PDF-');
  factura.entregas += 1;
  assert.deepEqual((await entregas()).itens.map((i) => i.segundaVia), Array.from({ length: factura.entregas }, (_, i) => i > 0));
}

const copias = (testemunho) => aceite('GET', '/copias', { testemunho });

/** Espera pelo que se quer ver em consultarCopias. */
async function esperarCopias(testemunho, segundos, pronto) {
  for (let s = 0; ; s++) {
    const visto = await copias(testemunho);
    if (pronto(visto)) return visto;
    assert.ok(s < segundos, `Não chegou a tempo: ${JSON.stringify(visto)}`);
    await new Promise((r) => setTimeout(r, 1000));
  }
}

/** Os mesmos dados, o mesmo destino e a factura seguinte. */
async function continuar(testemunho, estado) {
  assert.equal((await aceite('GET', '/instalacao', { testemunho })).id, estado.instalacao);
  if (estado.destino) {
    const { destino } = await copias(testemunho);
    assert.equal(destino?.pasta.normalize(), estado.destino.normalize()); // o macOS pode guardar os acentos separados das letras
    assert.equal(destino.erro, undefined, destino.erro);
  }
  for (const f of estado.facturas) await entregar(testemunho, f);
  const emitida = await aceite('POST', '/faturas', { testemunho, corpo: factura(estado) });
  // As que um restauro perdeu também gastaram número.
  const perdidas = estado.perdidas ?? 0;
  assert.ok(emitida.numero.endsWith(`/${String(estado.facturas.length + perdidas + 1).padStart(6, '0')}`), emitida.numero);
  const { verificadas, falhas, perdidos } = await aceite('GET', '/faturas/integridade', { testemunho });
  assert.deepEqual({ verificadas, falhas }, { verificadas: estado.facturas.length + 1, falhas: [] });
  assert.equal(perdidos !== undefined, perdidas > 0);
  estado.facturas.push({ id: emitida.id, entregas: 0 });
  await entregar(testemunho, estado.facturas.at(-1));
  return emitida.numero;
}

if (accao === 'chave') {
  const { publicKey, privateKey } = generateKeyPairSync('ed25519');
  writeFileSync(PRIVADA, privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600 });
  const publica = publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
  writeFileSync(path.join(raiz, 'servidor/src/main/resources/licenciamento/chaves-publicas.json'), JSON.stringify({ [KID]: publica }));
} else if (accao === 'primeira') {
  const [codigoArranque, ficheiro] = resto;
  const { codigoRecuperacao } = await aceite('POST', '/arranque/administrador', { corpo: { ...conta, codigoArranque, nome: 'Ana' } });
  const testemunho = await entrar();
  const instalacao = await aceite('GET', '/instalacao', { testemunho });
  await aceite('PUT', '/licenca', { testemunho, corpo: { ficheiro: licenca(instalacao) } });
  await aceite('PUT', '/empresa', { testemunho, corpo: { endereco: 'Av. 24 de Julho, 100', cidade: 'Maputo', provincia: 'Maputo', regimeIva: 'NORMAL' } });
  const cliente = await aceite('POST', '/clientes', { testemunho, corpo: { nome: 'Mercearia da Prova', tipo: 'JURIDICA', nuit: '400000011', diasPagamento: 30 } });
  const produto = await aceite('POST', '/produtos', { testemunho, corpo: { sku: 'CIM-50', nome: 'Cimento 50 kg', unidadeMedida: 'un', precoVenda: '485.50', categoriaIva: 'NORMAL' } });
  const estado = { instalacao: instalacao.id, cliente: cliente.id, produto: produto.id, facturas: [], codigoRecuperacao };
  const emitida = await aceite('POST', '/faturas', { testemunho, corpo: factura(estado) });
  assert.match(emitida.numero, /\/000001$/);
  assert.equal(emitida.total, '5631.80');
  estado.facturas.push({ id: emitida.id, entregas: 0 });
  await entregar(testemunho, estado.facturas.at(-1));
  writeFileSync(ficheiro, JSON.stringify(estado));
  console.log(`✓ Administrador, licença, factura ${emitida.numero} e PDF`);
} else {
  const [ficheiro, pasta] = resto; // ou o erro que se espera
  const estado = JSON.parse(readFileSync(ficheiro, 'utf8'));
  const testemunho = await entrar();
  if (accao === 'depois') {
    console.log(`✓ Os mesmos dados, e a factura seguinte: ${await continuar(testemunho, estado)}`);
  } else if (accao === 'destino') {
    estado.destino = pasta;
    console.log(`✓ O servidor chega ao destino, e a factura seguinte: ${await continuar(testemunho, estado)}`);
  } else if (accao === 'sem-pen') {
    assert.equal((await copias(testemunho)).destino.erro, pasta ?? 'DESTINO_EM_FALTA');
    console.log('✓ O servidor não chega ao destino, e di-lo');
  } else if (accao === 'copiar') {
    await aceite('PUT', '/copias/chave-do-fornecedor', { testemunho, corpo: { autorizar: false } });
    // O servidor também começa cópias sozinho: espera-se por essa e faz-se outra.
    for (let vez = 1; ; vez++) {
      await esperarCopias(testemunho, 120, (c) => !c.emCurso);
      const { estado: codigo, corpo } = await pedir('POST', '/copias', { testemunho });
      if (codigo === 202) break;
      assert.ok(corpo.codigo === 'COPIA_EM_CURSO' && vez < 5, JSON.stringify(corpo));
    }
    const { ultimaTentativa } = await esperarCopias(testemunho, 120, (c) => !c.emCurso && c.ultimaTentativa);
    assert.equal(ultimaTentativa.erro, undefined, ultimaTentativa.erro);
    assert.equal(ultimaTentativa.documentosEmFalta, 0);
    // Um minuto depois de arrancar, repõe-a sozinho na base de prova, que é a instalação que cria.
    const { ultimoTeste } = await esperarCopias(testemunho, 150, (c) => c.ultimoTeste);
    assert.equal(ultimoTeste.erro, undefined, ultimoTeste.erro);
    estado.copia = { nome: ultimaTentativa.pasta, facturas: structuredClone(estado.facturas) };
    console.log(`✓ Cópia ${ultimaTentativa.pasta}, reposta na base de prova`);
  } else if (accao === 'salvaguarda') {
    assert.ok(estado.facturas.length > estado.copia.facturas.length, 'Nada mudou depois da cópia: a prova não vale');
    assert.equal((await aceite('GET', '/series/registo', { testemunho })).situacao, 'POR_CONFIRMAR');
    for (const f of estado.facturas) {
      assert.equal((await aceite('GET', `/faturas/${f.id}`, { testemunho })).id, f.id);
      assert.equal((await aceite('GET', `/faturas/${f.id}/impressoes`, { testemunho })).total, f.entregas, 'Perdeu-se o registo das entregas');
    }
    const { verificadas, falhas } = await aceite('GET', '/faturas/integridade', { testemunho });
    assert.deepEqual({ verificadas, falhas }, { verificadas: estado.facturas.length, falhas: [] });
    console.log(`✓ A salvaguarda devolveu as ${verificadas} facturas que havia antes de repor`);
  } else if (accao === 'reposta') {
    const { copia } = estado;
    const perdida = estado.facturas.at(-1).id;
    const gastos = estado.facturas.length + (estado.perdidas ?? 0);
    assert.ok(estado.facturas.length > copia.facturas.length, 'Nada mudou depois da cópia: a prova não vale');
    const registo = await aceite('GET', '/series/registo', { testemunho });
    assert.deepEqual([registo.situacao, registo.motivo, registo.podeContinuar], ['POR_CONFIRMAR', 'REPOSICAO', true]);
    await recusado('NAO_ENCONTRADO', 'GET', `/faturas/${perdida}`, { testemunho });
    await recusado('SERIES_POR_CONFIRMAR', 'POST', '/faturas', { testemunho, corpo: factura(estado) });
    await aceite('POST', '/series/decisao', { testemunho, corpo: { decisao: 'CONTINUAR' } });
    estado.facturas = structuredClone(copia.facturas);
    estado.perdidas = gastos - copia.facturas.length;
    console.log(`✓ Os dados voltaram à cópia, nada se emitiu até se decidir, e a factura seguinte: ${await continuar(testemunho, estado)}`);
  } else throw new Error(`Acção desconhecida: ${accao}`);
  writeFileSync(ficheiro, JSON.stringify(estado));
}
