// Faz do servidor um de teste: aceita Licenças assinadas pelas chaves de GESTPRO_CHAVES_PUBLICAS e diz-se de teste.
//   node instaladores/pacote-de-teste.mjs conferir <chaves.json>
//   node instaladores/pacote-de-teste.mjs marcar <chaves.json> <servidor.jar>     precisa de JAVA_HOME
// O ficheiro tem só chaves públicas: {"teste-1": "<SPKI Ed25519 em base64>"}. Nunca se mostra o que lá está.
import { execFileSync } from 'node:child_process';
import { appendFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import process from 'node:process';

const RECURSOS = 'BOOT-INF/classes/licenciamento';
const VERSAO = 'META-INF/build-info.properties'; // na raiz, e não em classes: é onde o bootJar o põe
// Uma chave pública Ed25519 em SPKI é sempre isto e 32 octetos; uma privada tem outro começo e outro tamanho.
const INICIO_SPKI = Buffer.from('302a300506032b6570032100', 'hex');

class Recusado extends Error {}

function lerChaves(ficheiro) {
  let texto, chaves;
  try {
    texto = readFileSync(ficheiro, 'utf8').replace(/^\uFEFF/, '');
  } catch {
    throw new Recusado('Não se consegue ler o ficheiro das chaves públicas.');
  }
  try {
    chaves = JSON.parse(texto);
  } catch {
    throw new Recusado('O ficheiro das chaves públicas não é JSON. Se tem uma chave privada, não a use aqui.');
  }
  if (!chaves || typeof chaves !== 'object' || Array.isArray(chaves) || !Object.keys(chaves).length)
    throw new Recusado('O ficheiro das chaves públicas tem de ser {"<kid>": "<chave pública em base64>"}.');
  for (const [kid, chave] of Object.entries(chaves)) {
    if (!/^[a-z0-9-]{1,32}$/.test(kid))
      throw new Recusado('Nas chaves públicas, cada nome só leva minúsculas, algarismos e hífenes, até 32.');
    const octetos = typeof chave === 'string' ? Buffer.from(chave, 'base64') : Buffer.alloc(0);
    if (octetos.length !== 44 || !octetos.subarray(0, 12).equals(INICIO_SPKI) || octetos.toString('base64') !== chave)
      throw new Recusado(`«${kid}», no ficheiro das chaves, não é uma chave pública Ed25519. Nunca entregue uma chave privada.`);
  }
  // O JSON.parse cala os nomes repetidos: o que ele deita fora podia ser uma chave privada.
  if (texto.replace(/\s/g, '') !== JSON.stringify(chaves)) throw new Recusado('O ficheiro das chaves públicas tem nomes repetidos.');
  return chaves;
}

function marcar(chaves, jar) {
  const jarDoJava = path.join(process.env.JAVA_HOME ?? '', 'bin', 'jar');
  const pasta = mkdtempSync(path.join(os.tmpdir(), 'gestpro-teste-'));
  try {
    execFileSync(jarDoJava, ['--extract', '--file', path.resolve(jar), `${RECURSOS}/chaves-publicas.json`, VERSAO], { cwd: pasta });
    const producao = JSON.parse(readFileSync(path.join(pasta, RECURSOS, 'chaves-publicas.json'), 'utf8'));
    for (const [kid, chave] of Object.entries(chaves))
      if (kid in producao || Object.values(producao).includes(chave))
        throw new Recusado(`«${kid}», no ficheiro das chaves, é uma chave de produção: um pacote de teste tem a sua.`);
    mkdirSync(path.join(pasta, RECURSOS), { recursive: true });
    writeFileSync(path.join(pasta, RECURSOS, 'chaves-de-teste.json'), JSON.stringify(chaves));
    appendFileSync(path.join(pasta, VERSAO), '\nbuild.teste=true\n');
    execFileSync(jarDoJava, ['--update', '--file', path.resolve(jar), '-C', pasta, `${RECURSOS}/chaves-de-teste.json`, '-C', pasta, VERSAO]);
  } finally {
    rmSync(pasta, { recursive: true });
  }
}

const [accao, ficheiro, jar] = process.argv.slice(2);
try {
  if (!ficheiro || !(accao === 'conferir' || (accao === 'marcar' && jar)))
    throw new Recusado('Uso: pacote-de-teste.mjs conferir <chaves.json> | marcar <chaves.json> <servidor.jar>');
  const chaves = lerChaves(ficheiro);
  if (accao === 'marcar') marcar(chaves, jar);
} catch (erro) {
  if (!(erro instanceof Recusado)) throw erro;
  console.error(erro.message);
  process.exit(1);
}
