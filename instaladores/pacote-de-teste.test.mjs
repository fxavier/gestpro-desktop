// node --test instaladores/pacote-de-teste.test.mjs      precisa de JAVA_HOME
import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { generateKeyPairSync } from 'node:crypto';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import process from 'node:process';
import { after, test } from 'node:test';
import { fileURLToPath } from 'node:url';

const programa = fileURLToPath(new URL('pacote-de-teste.mjs', import.meta.url));
const jarDoJava = path.join(process.env.JAVA_HOME ?? '', 'bin', 'jar');
const obra = mkdtempSync(path.join(os.tmpdir(), 'pacote-de-teste-'));
after(() => rmSync(obra, { recursive: true }));

const par = generateKeyPairSync('ed25519');
const publica = par.publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
const privada = par.privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64');
const CHAVES = 'BOOT-INF/classes/licenciamento/chaves-de-teste.json';
const PRODUCAO = 'BOOT-INF/classes/licenciamento/chaves-publicas.json';
const VERSAO = 'META-INF/build-info.properties';

function correr(accao, conteudo, ...resto) {
  const ficheiro = path.join(obra, 'chaves.json');
  writeFileSync(ficheiro, conteudo);
  const { status, stderr } = spawnSync(process.execPath, [programa, accao, ficheiro, ...resto], { encoding: 'utf8' });
  return { status, stderr };
}

test('aceita chaves públicas', () => {
  assert.equal(correr('conferir', JSON.stringify({ 'teste-2027': publica })).status, 0);
  assert.equal(correr('conferir', `\uFEFF${JSON.stringify({ 'teste-1': publica })}\r\n`).status, 0, 'com o BOM do Bloco de notas');
});

const rsa = generateKeyPairSync('rsa', { modulusLength: 2048 }).publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
for (const [caso, conteudo] of Object.entries({
  'texto que não é JSON': 'chave',
  'sem chaves': '{}',
  lista: JSON.stringify([publica]),
  'kid fora do contrato': JSON.stringify({ 'Teste 1': publica }),
  'valor que não é texto': JSON.stringify({ 'teste-1': { chave: publica } }),
  'chave cortada': JSON.stringify({ 'teste-1': publica.slice(0, 40) }),
  'chave de outro algoritmo': JSON.stringify({ 'teste-1': rsa }),
  'chave privada no lugar da pública': JSON.stringify({ 'teste-1': privada }),
  'chave privada ao lado da pública': JSON.stringify({ 'teste-1': publica, privada }),
  'chave privada escondida por um kid repetido': `{"teste-1":"${privada}","teste-1":"${publica}"}`,
  'chave privada em PEM': par.privateKey.export({ type: 'pkcs8', format: 'pem' }),
  'chave privada depois do JSON': `${JSON.stringify({ 'teste-1': publica })}\n${par.privateKey.export({ type: 'pkcs8', format: 'pem' })}`,
}))
  test(`recusa ${caso}, e não repete o que lá está`, () => {
    const { status, stderr } = correr('conferir', conteudo);
    assert.equal(status, 1);
    assert.match(stderr, /chaves/i);
    for (const segredo of [privada, privada.slice(-44)]) assert.ok(!stderr.includes(segredo));
  });

function servidor(producao = {}) {
  const pasta = mkdtempSync(path.join(obra, 'jar-'));
  for (const f of [PRODUCAO, VERSAO]) mkdirSync(path.join(pasta, path.dirname(f)), { recursive: true });
  writeFileSync(path.join(pasta, PRODUCAO), JSON.stringify(producao));
  writeFileSync(path.join(pasta, VERSAO), 'build.name=servidor\nbuild.version=0.1.0');
  const jar = path.join(pasta, 'servidor.jar');
  execFileSync(jarDoJava, ['--create', '--file', jar, '-C', pasta, 'BOOT-INF', '-C', pasta, 'META-INF/build-info.properties']);
  return jar;
}

function ler(jar, ficheiro) {
  const pasta = mkdtempSync(path.join(obra, 'ler-'));
  execFileSync(jarDoJava, ['--extract', '--file', jar, ficheiro], { cwd: pasta });
  return readFileSync(path.join(pasta, ficheiro), 'utf8');
}

test('põe as chaves e a marca no servidor, e não toca nas de produção nem no número da versão', () => {
  const jar = servidor();
  assert.equal(correr('marcar', JSON.stringify({ 'teste-1': publica }, null, 2), jar).status, 0);
  assert.deepEqual(JSON.parse(ler(jar, CHAVES)), { 'teste-1': publica });
  assert.equal(ler(jar, PRODUCAO), '{}');
  assert.deepEqual(ler(jar, VERSAO).trim().split('\n'), ['build.name=servidor', 'build.version=0.1.0', 'build.teste=true']);
});

test('uma chave de produção não serve de chave de teste', () => {
  const jar = servidor({ 'producao-1': publica });
  const antes = readFileSync(jar);
  const { status, stderr } = correr('marcar', JSON.stringify({ 'teste-1': publica }), jar);
  assert.equal(status, 1);
  assert.match(stderr, /produção/);
  assert.deepEqual(readFileSync(jar), antes);
});
