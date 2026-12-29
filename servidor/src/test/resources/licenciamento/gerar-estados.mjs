// Corre o estadoModulos do gespro e escreve estados-4362766.json. Uso, com Node 24:
//   git -C <gespro> show 4362766:apps/erp/src/lib/modulos.ts > /tmp/modulos.ts
//   node gerar-estados.mjs /tmp/modulos.ts > estados-4362766.json
// EstadoDosModulosTest percorre os mesmos casos pela mesma ordem.
import { createHash } from 'node:crypto';
import { pathToFileURL } from 'node:url';

const { MODULOS, estadoModulos } = await import(pathToFileURL(process.argv[2]).href);
const TODOS = Object.keys(MODULOS);
const LIGADOS_ENTRE_SI = ['FATURACAO', 'INVENTARIO', 'ATIVOS', 'CAIXA', 'VENDAS_POS', 'COMPRAS', 'PRODUCAO'];
const INDEPENDENTES = ['SERVICOS', 'TESOURARIA', 'RH', 'PROJETOS', 'TRANSPORTE', 'TICKETS', 'ANALYTICS'];
const VENDIDOS = TODOS.slice(1);

const linha = (e) => { const r = estadoModulos(e); return TODOS.map((m) => r[m][0]).join(''); };
const mascara = (n) => new Set(VENDIDOS.filter((_, i) => (n >> i) & 1));

function dependencias() {
  const h = createHash('sha256');
  for (let caso = 0; caso < 8 ** 7; caso++) {
    const conjuntos = [0, 1, 2].map((bit) => {
      const s = new Set();
      for (let i = 0; i < 7; i++) if ((caso >> (3 * i + bit)) & 1) s.add(LIGADOS_ENTRE_SI[i]).add(INDEPENDENTES[i]);
      return s;
    });
    h.update(linha({ direito: conjuntos[0], desligados: conjuntos[1], jaUsados: conjuntos[2] }));
  }
  return h.digest('hex');
}

function licencas() {
  const h = createHash('sha256');
  let x = 1;
  for (let licenca = 0; licenca < 2 ** 14; licenca++)
    for (let v = 0; v < 16; v++) {
      x = (Math.imul(x, 1664525) + 1013904223) | 0;
      h.update(linha({ direito: mascara(licenca), desligados: mascara((x >>> 4) & 16383), jaUsados: mascara(x >>> 18) }));
    }
  return h.digest('hex');
}

console.log(JSON.stringify({ dependencias: dependencias(), licencas: licencas() }, null, 1));
