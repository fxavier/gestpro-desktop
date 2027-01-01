// ENSAIO. Um Servidor falso: node servidor.mjs <pasta das versões> <pasta com chave.pem e cert.pem> <ensaio.json a criar>
// Anuncia a versão que estiver em <pasta>/actual.txt.
import { createHash, X509Certificate } from 'node:crypto';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import https from 'node:https';
import path from 'node:path';

const [versoes, tls, saida] = process.argv.slice(2);
const cert = readFileSync(path.join(tls, 'cert.pem'));
const spki = new X509Certificate(cert).publicKey.export({ type: 'spki', format: 'der' });
const servidor = https.createServer({ key: readFileSync(path.join(tls, 'chave.pem')), cert }, (pedido, resposta) => {
  console.log(new Date().toISOString(), pedido.method, pedido.url, pedido.headers['user-agent']);
  const versao = readFileSync(path.join(versoes, 'actual.txt'), 'utf8').trim();
  const ficheiro = ['exe', 'deb'].map((e) => path.join(versoes, versao, `pacote.${e}`)).find((f) => existsSync(f));
  if (pedido.url.startsWith('/api/v1/postos/actualizacao/pacote')) return void resposta.end(readFileSync(ficheiro));
  if (!pedido.url.startsWith('/api/v1/postos/actualizacao?')) return void resposta.writeHead(404).end();
  resposta.setHeader('Content-Type', 'application/json');
  resposta.end(JSON.stringify({
    version: versao,
    url: `https://127.0.0.1:${servidor.address().port}/api/v1/postos/actualizacao/pacote`,
    signature: readFileSync(`${ficheiro}.sig`, 'utf8').trim(),
  }));
});
servidor.listen(0, '127.0.0.1', () => {
  const impressaoDigital = createHash('sha256').update(spki).digest('hex');
  writeFileSync(saida, JSON.stringify({ endereco: `https://127.0.0.1:${servidor.address().port}`, impressaoDigital }));
});
