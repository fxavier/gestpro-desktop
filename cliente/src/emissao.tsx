import { useQueryClient } from '@tanstack/react-query';
import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { usePedir, useSessao } from './contexto';
import { decimalDigitado, PEDE_A_VIRGULA, pontoAmbiguo, taxaZero } from './dinheiro';
import { taxaNoDia } from './iva';
import { instanteNoDia, diaMais } from './maputo';
import { codigoDaFalha, MENSAGENS_ERRO, Recusa, type CodigoErro, type Esquemas } from './servidor';

export interface Linha {
  chave: string;
  produto?: Esquemas['Produto'];
  descricao: string;
  quantidade: string;
  precoUnitario: string;
  desconto: string;
  /** Vazio enquanto não se escolher: vale, no dia da emissão, a da categoria do produto ou, sem ele, a normal. */
  taxaIva: string;
  motivoIsencao: string;
}

export const linhaNova = (): Linha => ({
  chave: crypto.randomUUID(),
  descricao: '',
  quantidade: '',
  precoUnitario: '',
  desconto: '',
  taxaIva: '',
  motivoIsencao: '',
});

export interface Rascunho {
  /** Nasce com o formulário: repetir o pedido com o mesmo id não emite duas. */
  id: string;
  cliente?: Esquemas['Cliente'];
  /** null enquanto ninguém lhe mexer: vale o instante em que se pede a confirmação. */
  dataEmissao: string | null;
  /** O dia escolhido; null enquanto for o do prazo do cliente. */
  vencimento: string | null;
  linhas: Linha[];
  observacoes: string;
}

const rascunhoNovo = (): Rascunho => ({
  id: crypto.randomUUID(),
  dataEmissao: null,
  vencimento: null,
  linhas: [linhaNova()],
  observacoes: '',
});

export const diaDoVencimento = (r: Rascunho, emissao: string) =>
  r.vencimento ?? diaMais(emissao, r.cliente?.diasPagamento ?? 0);

type Tabela = Esquemas['Taxas']['iva'];

/** Vazia se nenhuma vigora nesse dia. */
export const taxaDaLinha = (linha: Linha, tabela: Tabela, emissao: string) =>
  linha.taxaIva || (taxaNoDia(tabela, linha.produto?.categoriaIva ?? 'NORMAL', diaMais(emissao, 0)) ?? '');

/** O pedido, ou uma recusa com o que a interface já sabe que está mal. */
export function pedidoDe(r: Rascunho, tabela: Tabela): Esquemas['PedidoDeFatura'] {
  const emissao = r.dataEmissao ?? new Date().toISOString();
  const dia = emissao ? diaDoVencimento(r, emissao) : '';
  const vencimento = emissao ? instanteNoDia(dia, emissao) : '';
  const faltam: Record<string, string> = {};
  if (!r.cliente) faltam.cliente = 'Escolha um cliente.';
  if (!emissao) faltam.dataEmissao = 'Indique a data e a hora.';
  else if (!vencimento) faltam.dataVencimento = 'Indique a data.';
  else if (dia < diaMais(emissao, 0)) faltam.dataVencimento = MENSAGENS_ERRO.VENCIMENTO_ANTERIOR_A_EMISSAO;
  r.linhas.forEach((linha, i) => {
    if (pontoAmbiguo(linha.quantidade)) faltam[`linhas[${i}].quantidade`] = PEDE_A_VIRGULA;
    const taxaIva = taxaDaLinha(linha, tabela, emissao);
    if (!taxaIva && tabela.length) faltam[`linhas[${i}].taxaIva`] = MENSAGENS_ERRO.TAXA_IVA_SEM_VIGENCIA;
    if (taxaZero(taxaIva) && !linha.motivoIsencao.trim()) {
      faltam[`linhas[${i}].motivoIsencao`] = 'Indique o motivo de isenção ou de não sujeição.';
    }
  });
  if (!r.cliente || Object.keys(faltam).length) throw new Recusa(400, 'PEDIDO_INVALIDO', faltam);
  return {
    id: r.id,
    cliente: r.cliente.id,
    dataEmissao: emissao,
    dataVencimento: vencimento,
    observacoes: r.observacoes.trim() || undefined,
    linhas: r.linhas.map((linha) => {
      const taxaIva = taxaDaLinha(linha, tabela, emissao);
      return {
        produto: linha.produto?.id,
        descricao: linha.descricao.trim(),
        quantidade: decimalDigitado(linha.quantidade),
        precoUnitario: decimalDigitado(linha.precoUnitario),
        desconto: decimalDigitado(linha.desconto) || undefined,
        taxaIva,
        motivoIsencao: taxaZero(taxaIva) ? linha.motivoIsencao.trim() || undefined : undefined,
      };
    }),
  };
}

/** Recusas que não olham para o id: não dizem se uma tentativa anterior ficou emitida. */
const NAO_DIZEM: CodigoErro[] = [
  'SESSAO_INVALIDA',
  'SEM_PERMISSAO',
  'INSTALACAO_EM_LEITURA',
  'RELOGIO_RECUADO',
  'MODULO_DESLIGADO',
  'MODULO_INDISPONIVEL',
  'MODULO_EM_LEITURA',
  'POSTO_NAO_EMPARELHADO',
  'EXIGE_PALAVRA_PASSE',
  'PIN_ERRADO',
  'PIN_BLOQUEADO',
  'APROVACAO_NECESSARIA',
  // Ao repetir, também sai do fim de um pedido já gravado, quando o Registo externo não bate certo.
  'SERIES_POR_CONFIRMAR',
];

/**
 * Se, depois desta falha, a factura pode ter ficado emitida. Na primeira tentativa, só sem uma resposta que se
 * perceba ou com um erro do servidor; numa repetição, a dúvida só se desfaz quando o servidor responde sobre o id.
 */
export function ficaEmDuvida(erro: unknown, repeticao: boolean) {
  if (erro instanceof Recusa) {
    return erro.estado >= 500 || (repeticao && (!erro.codigo || NAO_DIZEM.includes(erro.codigo)));
  }
  const codigo = codigoDaFalha(erro);
  return repeticao || codigo === 'SERVIDOR_INACESSIVEL' || codigo === 'RESPOSTA_INVALIDA';
}

/** Uma emissão a caminho ou em dúvida, com o pedido tal como seguiu. */
interface Guardada {
  rascunho: Rascunho;
  pedido: Esquemas['PedidoDeFatura'];
}

/** Por nome de utilizador, só em memória e acima da sessão: sair e voltar a entrar não perde o id. */
export const ContextoGuardadas = createContext(new Map<string, Guardada>());

function useEstado() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { utilizador } = useSessao();
  const guardadas = useContext(ContextoGuardadas);
  const [anterior] = useState(() => guardadas.get(utilizador.nomeUtilizador));
  const [rascunho, setRascunho] = useState<Rascunho | null>(anterior?.rascunho ?? null);
  /** O pedido a caminho ou em dúvida; repete-se este, sem o refazer. */
  const [pendente, setPendente] = useState(anterior?.pedido ?? null);
  const [{ aEmitir, erro, jaEmitida }, setSituacao] = useState<{ aEmitir: boolean; erro: unknown; jaEmitida: boolean }>({
    aEmitir: false,
    erro: null,
    jaEmitida: false,
  });
  const [emitida, setEmitida] = useState<Esquemas['Fatura'] | null>(null);
  // O ecrã só se redesenha depois: sem isto, dois cliques seguidos davam dois pedidos.
  const aCaminho = useRef(false);
  const montado = useRef(true);
  useEffect(() => {
    montado.current = true;
    return () => void (montado.current = false);
  }, []);

  const abrir = () => setRascunho((actual) => actual ?? rascunhoNovo());
  const mudar = (mudanca: Partial<Rascunho>) => setRascunho((actual) => actual && { ...actual, ...mudanca });
  const falhar = (erro: unknown) => setSituacao((actual) => ({ ...actual, aEmitir: false, erro }));
  const esquecerErro = () => falhar(null);
  const emitirOutra = () => {
    mudar({ id: crypto.randomUUID() });
    setSituacao({ aEmitir: false, erro: null, jaEmitida: false });
  };

  function resolvida() {
    guardadas.delete(utilizador.nomeUtilizador);
    setPendente(null);
  }

  async function emitir(pedido: Esquemas['PedidoDeFatura']) {
    if (aCaminho.current || !rascunho) return null;
    aCaminho.current = true;
    const repeticao = pendente !== null;
    guardadas.set(utilizador.nomeUtilizador, { rascunho, pedido });
    setPendente(pedido);
    setSituacao({ aEmitir: true, erro: null, jaEmitida: false });
    setEmitida(null);
    try {
      const fatura = await pedir<Esquemas['Fatura']>('POST', '/faturas', pedido);
      // Se a sessão acabou, ninguém viu a resposta: fica guardada, e repeti-la devolve esta mesma factura.
      if (!montado.current) return null;
      consultas.setQueryData(['fatura', fatura.id], fatura);
      setEmitida(fatura);
      setRascunho(null);
      resolvida();
      setSituacao({ aEmitir: false, erro: null, jaEmitida: false });
      return fatura;
    } catch (falha) {
      if (!montado.current) return null;
      const jaEmitida = falha instanceof Recusa && falha.codigo === 'FATURA_JA_EMITIDA';
      if (jaEmitida || !ficaEmDuvida(falha, repeticao)) resolvida();
      // Outro Posto importou um pacote com este rascunho aberto.
      if (falha instanceof Recusa && falha.codigo === 'TAXA_IVA_SEM_VIGENCIA') await consultas.invalidateQueries({ queryKey: ['taxas'] });
      setSituacao({ aEmitir: false, erro: falha, jaEmitida });
      return null;
    } finally {
      aCaminho.current = false;
    }
  }

  return { rascunho, pendente, abrir, mudar, emitir, emitirOutra, falhar, esquecerErro, aEmitir, erro, jaEmitida, emitida };
}

const ContextoEmissao = createContext<ReturnType<typeof useEstado> | null>(null);

/** O rascunho vive com a sessão, e não com o ecrã: sair e voltar não dá outro id à mesma factura. */
export function ProvedorDeEmissao({ children }: { children: ReactNode }) {
  return <ContextoEmissao value={useEstado()}>{children}</ContextoEmissao>;
}

export function useEmissao() {
  const emissao = useContext(ContextoEmissao);
  if (!emissao) throw new Error('Falta o ContextoEmissao');
  return emissao;
}
