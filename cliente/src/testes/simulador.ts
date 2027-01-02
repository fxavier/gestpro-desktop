import type { components, paths } from '../api/esquema';
import type {
  EstadoImpressora,
  Impressora,
  ImpressoraNativa,
  Ligacao,
  LigacaoNativa,
  Pedido,
  Resposta,
  ResultadoImpressao,
} from '../ligacao/contrato';

/** Uma rota do OpenAPI: um caminho errado nos testes não compila. */
export type Rota = `${Pedido['metodo']} ${keyof paths}`;

type Json<R> = R extends { content: { 'application/json': infer Corpo } } ? Corpo : null;

/** Os corpos que o OpenAPI dá a uma rota quando corre bem (e o 503 de /saude), ou um Erro. */
type CorpoDe<R> = R extends `${infer M} ${infer P}`
  ? P extends keyof paths
    ? paths[P][Lowercase<M> & keyof paths[P]] extends { responses: infer Respostas }
      ? Json<Respostas[Extract<keyof Respostas, 200 | 201 | 204 | 503>]> | components['schemas']['Erro']
      : never
    : never
  : never;

type Tratar<R> = (pedido: Pedido, parametro: string) => RespostaCom<CorpoDe<R>> | Promise<Resposta>;

interface RespostaCom<Corpo> extends Resposta {
  corpo: Corpo;
}

// NoInfer: o corpo é verificado contra a rota, em vez de ser ele a dizer o tipo.
export function resposta<Corpo>(estado: number, corpo?: NoInfer<Corpo>): RespostaCom<Corpo> {
  return { estado, corpo: (corpo ?? null) as Corpo };
}

/** O servidor simulado, visto pela interface através de uma LigacaoNativa. */
export class Simulador implements LigacaoNativa, ImpressoraNativa {
  impressora: Impressora | null = null;
  filas: string[] = [];
  estadoDaImpressora: EstadoImpressora = 'DESCONHECIDO';
  falhaNasFilas: string | null = null;
  falhaAoGuardarImpressora: string | null = null;
  /** O que foi à impressora, por ordem. */
  impressos: string[] = [];
  resultadoDaImpressora: ResultadoImpressao = 'IMPRESSA';
  falhaAoImprimir: string | null = null;
  ligacao: Ligacao | null = { endereco: 'https://192.168.1.10:8443', impressaoDigital: 'a'.repeat(64) };
  /** Enquanto definida, nenhum pedido chega ao servidor. */
  falha: string | null = null;
  falhaAoDefinir: string | null = null;
  pedidos: Pedido[] = [];
  rotas: { [R in Rota]?: Tratar<R> } = {
    'GET /saude': () => resposta(200, { servidor: 'OK', baseDados: 'OK', versao: '0.1.0' }),
    'GET /arranque': () => resposta(200, { faltaAdministrador: false }),
    'GET /sessao/operadores': () => resposta(200, { itens: [] }),
    'GET /avisos': (pedido) => this.avisosDaLicenca(pedido),
    'GET /series/registo': () => resposta(200, { situacao: 'EM_DIA', podeContinuar: false, series: [] }),
    'GET /faturas/integridade/ultima': () => resposta(200, {}),
    'GET /copias': () => resposta(200, { situacao: 'ACTIVAS', emCurso: false, atrasada: false, haChaveDoFornecedor: false }),
  };

  /** Os que o servidor tira da Licença que aqui estiver. Os das outras fontes, di-los o teste. */
  private async avisosDaLicenca(pedido: Pedido): Promise<Resposta> {
    const lida = await this.rotas['GET /licenca']?.(pedido, '');
    if (!lida || lida.estado !== 200) return lida ?? resposta(200, { itens: [] });
    const quem = (await this.rotas['GET /sessao']?.(pedido, ''))?.corpo as Partial<Esquemas['UtilizadorAutenticado']> | undefined;
    return resposta(200, { itens: avisosDa(lida.corpo as Esquemas['Licenca'], !!quem?.permissoes?.includes('core_tenancy:configurar')) });
  }

  async listarImpressoras() {
    if (this.falhaNasFilas) throw { codigo: this.falhaNasFilas };
    return this.filas;
  }

  async obterImpressora() {
    return this.impressora;
  }

  async definirImpressora(impressora: Impressora | null) {
    if (this.falhaAoGuardarImpressora) throw { codigo: this.falhaAoGuardarImpressora };
    this.impressora = structuredClone(impressora);
  }

  async estadoImpressora() {
    return this.estadoDaImpressora;
  }

  async imprimir(conteudo: string) {
    if (this.falhaAoImprimir) throw { codigo: this.falhaAoImprimir };
    this.impressos.push(conteudo);
    return this.resultadoDaImpressora;
  }

  async obterLigacao() {
    return this.ligacao;
  }

  async definirLigacao(ligacao: Ligacao) {
    if (this.falhaAoDefinir) throw { codigo: this.falhaAoDefinir };
    this.falha = null;
    this.ligacao = ligacao;
  }

  /** Passa pela mesma rota: o teste vê o pedido e pode recusá-lo. */
  async abrirPdf(caminho: string, testemunho: string) {
    return this.pedir({ metodo: 'GET', caminho, testemunho });
  }

  async guardarDiagnostico(testemunho: string) {
    return this.pedir({ metodo: 'GET', caminho: '/diagnostico', testemunho });
  }

  async guardarExportacao(testemunho: string) {
    return this.pedir({ metodo: 'GET', caminho: '/exportacao', testemunho });
  }

  async guardarDocumentosDoMes(mes: string, testemunho: string) {
    return this.pedir({ metodo: 'GET', caminho: `/faturacao/documentos-do-mes/csv?mes=${mes}`, testemunho });
  }

  async guardarMapaDoIva(mes: string, testemunho: string) {
    return this.pedir({ metodo: 'GET', caminho: `/contabilidade/periodos/${mes}/iva/mapa`, testemunho });
  }

  async pedir(pedido: Pedido): Promise<Resposta> {
    this.pedidos.push(structuredClone(pedido));
    if (this.falha) throw { codigo: this.falha };
    for (const [rota, tratar] of Object.entries(this.rotas) as [Rota, Tratar<Rota>][]) {
      const [metodo, caminho = ''] = rota.split(' ');
      const padrao = new RegExp(`^${caminho.replace(/\{\w+\}/g, '([^/]+)')}$`);
      const encontrado = padrao.exec(pedido.caminho.split('?')[0] ?? '');
      if (metodo === pedido.metodo && encontrado) return tratar(pedido, encontrado[1] ?? '');
    }
    throw new Error(`Rota não simulada: ${pedido.metodo} ${pedido.caminho}`);
  }
}

type Esquemas = components['schemas'];

function avisosDa(l: Esquemas['Licenca'], configura: boolean) {
  const itens: Esquemas['Aviso'][] = [];
  const juntar = (codigo: string, gravidade: Esquemas['Aviso']['gravidade'], dados: Esquemas['Aviso']['dados'] = {}) => itens.push({ codigo, gravidade, dados });
  const { situacao, motivo, periodoProvisorio: periodo, diasRestantes: dias = 0, validaAte = '' } = l;
  if (situacao === 'LEITURA') {
    const doPeriodo = Date.parse(periodo?.ate ?? '') <= Date.now() ? 'PROVISORIO_TERMINADO' : 'PROVISORIO_PARADO';
    juntar('INSTALACAO_EM_LEITURA', 'URGENTE', { motivo: periodo && !periodo.porIniciar ? doPeriodo : (motivo ?? 'LICENCA_TERMINADA') });
  }
  if (l.relogioRecuado) juntar('RELOGIO_RECUADO', 'URGENTE');
  if (!configura) return itens;
  if (situacao === 'TOLERANCIA') juntar('LICENCA_EM_TOLERANCIA', 'URGENTE', { dias, validaAte });
  if (situacao === 'PROVISORIA') juntar('PERIODO_PROVISORIO', 'URGENTE', { dias, ate: periodo?.ate ?? '' });
  if (situacao === 'VALIDA' && dias <= 30) juntar('LICENCA_A_ACABAR', dias <= 7 ? 'URGENTE' : dias <= 15 ? 'FORTE' : 'AVISO', { dias, validaAte });
  if (l.excedida) juntar('LIMITE_EXCEDIDO', 'FORTE', { limite: 'UTILIZADORES', tem: 6, permite: 5 });
  return itens;
}

export const recusa = (codigo: Esquemas['CodigoErro'], estado = 400, campos?: Record<string, string>) =>
  resposta<Esquemas['Erro']>(estado, { type: 'about:blank', title: codigo, status: estado, codigo, campos });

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

const DEPENDENCIAS: Partial<Record<Esquemas['CodigoModulo'], Esquemas['CodigoModulo'][]>> = {
  ATIVOS: ['INVENTARIO'],
  VENDAS_POS: ['CAIXA', 'FATURACAO', 'INVENTARIO'],
  COMPRAS: ['INVENTARIO'],
  PRODUCAO: ['INVENTARIO'],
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
      dependeDe: codigo === 'NUCLEO' ? [] : (DEPENDENCIAS[codigo] ?? ['NUCLEO']),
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

/** Uma resposta que o teste entrega quando quiser. */
export function adiada() {
  let entregar!: (valor: Resposta) => void;
  let falhar!: (erro: unknown) => void;
  const promessa = new Promise<Resposta>((sim, nao) => {
    entregar = sim;
    falhar = nao;
  });
  return { promessa, entregar, falhar };
}

/** Daqui a tantas horas, na forma do contrato. */
export const daqui = (horas: number) => new Date(Date.now() + horas * 3_600_000).toISOString();
