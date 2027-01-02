// A API por HTTPS, só ao servidor com a impressão digital fixada, como em cliente/e2e/janela.mjs (que não a exporta).
import { createHash } from 'node:crypto';
import https from 'node:https';

export function ligar(endereco, impressao) {
  // Sem sessões TLS guardadas: uma ligação retomada não traz o certificado para conferir.
  const agente = new https.Agent({ keepAlive: true, maxCachedSessions: 0 });
  return function pedir(metodo, caminho, { segredo, testemunho, corpo, prazo = 30_000 } = {}) {
    return new Promise((resolver, rejeitar) => {
      const texto = corpo === undefined ? undefined : JSON.stringify(corpo);
      const pedido = https.request(
        `${endereco}/api/v1${caminho}`,
        {
          method: metodo,
          agent: agente,
          rejectUnauthorized: false, // confirma-se a impressão digital antes de enviar seja o que for
          headers: {
            'Content-Type': 'application/json',
            'Content-Length': Buffer.byteLength(texto ?? ''),
            ...(segredo && { 'X-GestPro-Posto': segredo }),
            ...(testemunho && { Authorization: `Bearer ${testemunho}` }),
          },
        },
        (resposta) => {
          const partes = [];
          resposta.on('error', falhou);
          resposta.on('data', (parte) => partes.push(parte));
          resposta.on('end', () => {
            try {
              const recebido = Buffer.concat(partes).toString('utf8');
              resolver({ estado: resposta.statusCode, corpo: recebido ? JSON.parse(recebido) : null });
            } catch (erro) {
              rejeitar(erro);
            }
          });
        },
      );
      // Perdida: recusada, cortada, ou que não se chegou a fazer. Um prazo com a ligação feita não é: o servidor está lá.
      let ligada = false;
      const falhou = (erro) => {
        if (!(erro.prazo && ligada)) erro.perdida = true;
        rejeitar(erro);
      };
      const prazoDoPedido = setTimeout(() => pedido.destroy(Object.assign(new Error(`Sem resposta: ${metodo} ${caminho}`), { prazo: true })), prazo);
      pedido.on('close', () => clearTimeout(prazoDoPedido));
      pedido.on('error', falhou);
      pedido.on('socket', (ligacao) => {
        if (ligacao.conferida) {
          ligada = true;
          return void pedido.end(texto);
        }
        ligacao.once('secureConnect', () => {
          const chave = ligacao.getPeerX509Certificate().publicKey.export({ type: 'spki', format: 'der' });
          if (createHash('sha256').update(chave).digest('hex') !== impressao) return void pedido.destroy(new Error('Outro certificado'));
          ligacao.conferida = ligada = true;
          pedido.end(texto);
        });
      });
    });
  };
}
