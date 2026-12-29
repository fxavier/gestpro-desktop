import type { paths } from '../api/esquema';
import type { Ligacao, LigacaoNativa, Pedido, Resposta } from '../ligacao/contrato';

/** Uma rota do OpenAPI: um caminho errado nos testes não compila. */
export type Rota = `${Pedido['metodo']} ${keyof paths}`;

type Tratar = (pedido: Pedido, parametro: string) => Resposta;

export const resposta = (estado: number, corpo: unknown = null): Resposta => ({ estado, corpo });

/** O servidor simulado, visto pela interface através de uma LigacaoNativa. */
export class Simulador implements LigacaoNativa {
  ligacao: Ligacao | null = { endereco: 'https://192.168.1.10:8443', impressaoDigital: 'a'.repeat(64) };
  /** Enquanto definida, nenhum pedido chega ao servidor. */
  falha: string | null = null;
  falhaAoDefinir: string | null = null;
  pedidos: Pedido[] = [];
  rotas: Partial<Record<Rota, Tratar>> = {
    'GET /saude': () => resposta(200, { servidor: 'OK', baseDados: 'OK', versao: '0.1.0' }),
    'GET /arranque': () => resposta(200, { faltaAdministrador: false }),
  };

  async obterLigacao() {
    return this.ligacao;
  }

  async definirLigacao(ligacao: Ligacao) {
    if (this.falhaAoDefinir) throw { codigo: this.falhaAoDefinir };
    this.falha = null;
    this.ligacao = ligacao;
  }

  async pedir(pedido: Pedido): Promise<Resposta> {
    this.pedidos.push(structuredClone(pedido));
    if (this.falha) throw { codigo: this.falha };
    for (const [rota, tratar] of Object.entries(this.rotas)) {
      const [metodo, caminho = ''] = rota.split(' ');
      const padrao = new RegExp(`^${caminho.replace(/\{\w+\}/, '([^/]+)')}$`);
      const encontrado = padrao.exec(pedido.caminho);
      if (metodo === pedido.metodo && encontrado) return tratar(pedido, encontrado[1] ?? '');
    }
    throw new Error(`Rota não simulada: ${pedido.metodo} ${pedido.caminho}`);
  }
}
