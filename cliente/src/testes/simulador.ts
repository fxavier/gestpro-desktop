import type { components, paths } from '../api/esquema';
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

type Esquemas = components['schemas'];

export const recusa = (codigo: Esquemas['CodigoErro'], estado = 400, campos?: Record<string, string>): Resposta =>
  resposta(estado, { type: 'about:blank', title: codigo, status: estado, codigo, campos } satisfies Esquemas['Erro']);

export const ADMIN: Esquemas['UtilizadorAutenticado'] = {
  id: '11111111-1111-1111-1111-111111111111',
  nomeUtilizador: 'ana',
  nome: 'Ana Admin',
  papeis: ['ADMIN'],
  permissoes: [
    'admin:ver_utilizadores',
    'admin:gerir_utilizadores',
    'core_tenancy:ver',
    'core_tenancy:configurar',
    'core_tenancy:modulos:configurar',
  ],
};

export const OPERADOR: Esquemas['UtilizadorAutenticado'] = {
  id: '22222222-2222-2222-2222-222222222222',
  nomeUtilizador: 'rui',
  nome: 'Rui Caixa',
  papeis: ['OPERADOR'],
  permissoes: [],
};

const CATALOGO: Record<Esquemas['CodigoModulo'], string> = {
  NUCLEO: 'Núcleo',
  FATURACAO: 'Faturação',
  INVENTARIO: 'Inventário',
  ATIVOS: 'Activos',
  CAIXA: 'Caixa',
  VENDAS_POS: 'Vendas e POS',
  COMPRAS: 'Compras',
  SERVICOS: 'Serviços',
  TESOURARIA: 'Tesouraria',
  RH: 'Recursos Humanos',
  PROJETOS: 'Projectos',
  PRODUCAO: 'Produção',
  TRANSPORTE: 'Transporte',
  TICKETS: 'Tickets',
  ANALYTICS: 'Analytics',
};

/** Os 15 módulos; o que não for indicado está Indisponível, e o Núcleo está sempre Activo. */
export function modulos(
  estados: Partial<Record<Esquemas['CodigoModulo'], Esquemas['Modulo']['estado']>> = {},
): Esquemas['Modulo'][] {
  return (Object.keys(CATALOGO) as Esquemas['CodigoModulo'][]).map((codigo) => {
    const estado = codigo === 'NUCLEO' ? 'ACTIVO' : (estados[codigo] ?? 'INDISPONIVEL');
    return {
      codigo,
      nome: CATALOGO[codigo],
      estado,
      licenciado: estado === 'ACTIVO' || estado === 'DESLIGADO',
      dependeDe: codigo === 'NUCLEO' ? [] : ['NUCLEO'],
    };
  });
}

export const LICENCA_VALIDA: Esquemas['Licenca'] = {
  situacao: 'VALIDA',
  relogioRecuado: false,
  excedida: false,
  revisao: 3,
  cliente: 'Exemplo, Lda.',
  validaAte: '2027-07-15T21:59:59Z',
  toleranciaAte: '2027-07-30T21:59:59Z',
  diasRestantes: 198,
  limites: { utilizadores: 5, postos: 3, armazens: null },
};
