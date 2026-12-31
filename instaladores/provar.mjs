// O que se faz com um Servidor acabado de instalar, pela API. Usa-se na prova de cada instalador, no CI.
//   provar.mjs chave                                   par de chaves efémero: a pública vai no servidor a compilar
//   provar.mjs primeira <impressão> <código> <estado>  administrador, licença, uma factura e o PDF
//   provar.mjs depois <impressão> <estado>             os mesmos dados, e a factura seguinte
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

if (accao === 'chave') {
  const { publicKey, privateKey } = generateKeyPairSync('ed25519');
  writeFileSync(PRIVADA, privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600 });
  const publica = publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
  writeFileSync(path.join(raiz, 'servidor/src/main/resources/licenciamento/chaves-publicas.json'), JSON.stringify({ [KID]: publica }));
} else if (accao === 'primeira') {
  const [codigoArranque, ficheiro] = resto;
  await aceite('POST', '/arranque/administrador', { corpo: { ...conta, codigoArranque, nome: 'Ana' } });
  const testemunho = await entrar();
  const instalacao = await aceite('GET', '/instalacao', { testemunho });
  await aceite('PUT', '/licenca', { testemunho, corpo: { ficheiro: licenca(instalacao) } });
  await aceite('PUT', '/empresa', { testemunho, corpo: { endereco: 'Av. 24 de Julho, 100', cidade: 'Maputo', provincia: 'Maputo', regimeIva: 'NORMAL' } });
  const cliente = await aceite('POST', '/clientes', { testemunho, corpo: { nome: 'Mercearia da Prova', tipo: 'JURIDICA', nuit: '400000011', diasPagamento: 30 } });
  const produto = await aceite('POST', '/produtos', { testemunho, corpo: { sku: 'CIM-50', nome: 'Cimento 50 kg', unidadeMedida: 'un', precoVenda: '485.50', categoriaIva: 'NORMAL' } });
  const estado = { instalacao: instalacao.id, cliente: cliente.id, produto: produto.id, facturas: [] };
  const emitida = await aceite('POST', '/faturas', { testemunho, corpo: factura(estado) });
  assert.match(emitida.numero, /\/000001$/);
  assert.equal(emitida.total, '5631.80');
  estado.facturas.push({ id: emitida.id, entregas: 0 });
  await entregar(testemunho, estado.facturas.at(-1));
  writeFileSync(ficheiro, JSON.stringify(estado));
  console.log(`✓ Administrador, licença, factura ${emitida.numero} e PDF`);
} else if (accao === 'depois') {
  const [ficheiro] = resto;
  const estado = JSON.parse(readFileSync(ficheiro, 'utf8'));
  const testemunho = await entrar();
  assert.equal((await aceite('GET', '/instalacao', { testemunho })).id, estado.instalacao);
  for (const f of estado.facturas) await entregar(testemunho, f);
  const emitida = await aceite('POST', '/faturas', { testemunho, corpo: factura(estado) });
  assert.ok(emitida.numero.endsWith(`/${String(estado.facturas.length + 1).padStart(6, '0')}`), emitida.numero);
  const verificacao = await aceite('GET', '/faturas/integridade', { testemunho });
  assert.deepEqual(verificacao, { verificadas: estado.facturas.length + 1, falhas: [] });
  estado.facturas.push({ id: emitida.id, entregas: 0 });
  await entregar(testemunho, estado.facturas.at(-1));
  writeFileSync(ficheiro, JSON.stringify(estado));
  console.log(`✓ Os mesmos dados, e a factura seguinte: ${emitida.numero}`);
} else throw new Error(`Acção desconhecida: ${accao}`);
