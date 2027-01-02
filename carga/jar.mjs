// Lê de um .jar o que diz se é de um pacote de teste, sem o alterar e sem precisar do JDK.
import fs from 'node:fs';
import { inflateRawSync } from 'node:zlib';

function lerEntradas(ficheiro, nomes) {
  const zip = fs.readFileSync(ficheiro);
  const fim = zip.lastIndexOf(Buffer.from('PK\x05\x06'));
  if (fim < 0) throw new Error(`${ficheiro} não é um .jar`);
  const achadas = new Map();
  for (let i = zip.readUInt32LE(fim + 16); i < fim && zip.readUInt32LE(i) === 0x02014b50; ) {
    const tamanho = zip.readUInt16LE(i + 28);
    const nome = zip.toString('utf8', i + 46, i + 46 + tamanho);
    if (nomes.includes(nome)) {
      const local = zip.readUInt32LE(i + 42);
      const inicio = local + 30 + zip.readUInt16LE(local + 26) + zip.readUInt16LE(local + 28);
      const dado = zip.subarray(inicio, inicio + zip.readUInt32LE(i + 20));
      achadas.set(nome, (zip.readUInt16LE(i + 10) === 8 ? inflateRawSync(dado) : dado).toString('utf8'));
    }
    i += 46 + tamanho + zip.readUInt16LE(i + 30) + zip.readUInt16LE(i + 32);
  }
  return achadas;
}

/** As duas marcas que o instaladores/pacote-de-teste.mjs deixa. */
export function ePacoteDeTeste(ficheiro) {
  const versao = 'META-INF/build-info.properties';
  const chaves = 'BOOT-INF/classes/licenciamento/chaves-de-teste.json';
  const entradas = lerEntradas(ficheiro, [versao, chaves]);
  return entradas.has(chaves) && /^build\.teste=true\r?$/m.test(entradas.get(versao) ?? '');
}
