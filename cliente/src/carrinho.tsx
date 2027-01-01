import { useQueryClient } from '@tanstack/react-query';
import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { usePedir, useSessao } from './contexto';
import { maisUm } from './dinheiro';
import { ficaEmDuvida } from './emissao';
import { useImprimirTalao } from './Impressao';
import { Recusa, type Esquemas } from './servidor';

export type Meio = Esquemas['PagamentoDeVenda']['meio'];

export interface Linha {
  produto: Esquemas['ProdutoPos'];
  quantidade: string;
  /** Deixou de aparecer na pesquisa: já não está activo. */
  inactivo?: boolean;
}

export interface Carrinho {
  /** Nasce com o carrinho: repetir o pedido com o mesmo id não vende duas vezes. */
  id: string;
  linhas: Linha[];
  cliente?: Esquemas['Cliente'];
  /** O que se escreveu em cada meio; no dinheiro, o entregue. */
  valores: Partial<Record<Meio, string>>;
  referencias: Partial<Record<Meio, string>>;
  /** O total que o servidor disse, enquanto as linhas não mudarem. */
  totalDoServidor?: string;
}

const carrinhoNovo = (): Carrinho => ({ id: crypto.randomUUID(), linhas: [], valores: {}, referencias: {} });

export interface EstadoDoPos {
  sessao?: Esquemas['SessaoPos'];
  carrinho: Carrinho;
  /** A venda a caminho ou em dúvida, tal como seguiu: repete-se esta, sem a refazer. */
  pendente?: Esquemas['NovaVenda'];
}

/** Por nome de utilizador, só em memória e acima da sessão: cada operador volta a ver o seu carrinho, e só o seu. */
export const ContextoPos = createContext(new Map<string, EstadoDoPos>());

function useEstado() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { utilizador, pode } = useSessao();
  const { imprimir: imprimirTalao } = useImprimirTalao();
  const guardados = useContext(ContextoPos);
  const chave = utilizador.nomeUtilizador;
  const [estado, setEstado] = useState<EstadoDoPos>(() => guardados.get(chave) ?? { carrinho: carrinhoNovo() });
  const [aVender, setAVender] = useState(false);
  const [erro, setErro] = useState<unknown>(null);
  const [jaRegistada, setJaRegistada] = useState(false);
  const [vendida, setVendida] = useState<Esquemas['Venda']>();
  // Aqui, e não no ecrã: um produto ainda por chegar impede a cobrança mesmo depois de se sair e voltar.
  const [aProcurar, setAProcurar] = useState(0);
  const procuras = useRef(0);
  // O ecrã só se redesenha depois: sem isto, dois Enter seguidos davam dois pedidos.
  const aCaminho = useRef(false);
  const montado = useRef(true);
  useEffect(() => {
    montado.current = true;
    return () => void (montado.current = false);
  }, []);

  const mudar = (mudanca: (actual: EstadoDoPos) => EstadoDoPos) => {
    const novo = mudanca(guardados.get(chave) ?? estado);
    guardados.set(chave, novo);
    setEstado(novo);
  };
  const mudarCarrinho = (mudanca: (actual: Carrinho) => Carrinho) =>
    mudar((e) => (e.pendente ? e : { ...e, carrinho: mudanca(e.carrinho) }));
  /** Mudar as linhas esquece o total que o servidor tinha dito. */
  const mudarLinhas = (mudanca: (linhas: Linha[]) => Linha[]) =>
    mudarCarrinho((c) => ({ ...c, linhas: mudanca(c.linhas), totalDoServidor: undefined }));

  function acrescentar(produto: Esquemas['ProdutoPos']) {
    setVendida(undefined);
    mudarLinhas((linhas) =>
      linhas.some((l) => l.produto.id === produto.id)
        ? linhas.map((l) => (l.produto.id === produto.id ? { produto, quantidade: maisUm(l.quantidade) } : l))
        : [...linhas, { produto, quantidade: '1' }],
    );
  }

  const recomecar = () => {
    mudar((e) => ({ sessao: e.sessao, carrinho: carrinhoNovo() }));
    setErro(null);
    setJaRegistada(false);
  };

  /** O mesmo carrinho como outra venda, quando o servidor já gastou o id deste. */
  const comoNovaVenda = () => {
    mudarCarrinho((c) => ({ ...c, id: crypto.randomUUID() }));
    setErro(null);
    setJaRegistada(false);
  };

  async function vender(pedido: Esquemas['NovaVenda']) {
    if (aCaminho.current) return;
    aCaminho.current = true;
    const repeticao = !!estado.pendente;
    mudar((e) => ({ ...e, pendente: pedido }));
    setAVender(true);
    setErro(null);
    setJaRegistada(false);
    try {
      const venda = await pedir<Esquemas['Venda']>('POST', '/pos/vendas', pedido);
      // Se a sessão acabou, ninguém viu a resposta: fica guardada, e repeti-la devolve esta mesma venda.
      if (!montado.current) return;
      recomecar();
      setVendida(venda);
      // Só aqui, quando a venda passa a confirmada: nunca ao montar um ecrã. A gaveta vai no talão.
      if (pode('faturacao:ver')) void imprimirTalao(`/faturas/${venda.fatura}`, venda, true);
      await consultas.invalidateQueries();
    } catch (falha) {
      if (!montado.current) return;
      const codigo = falha instanceof Recusa ? falha.codigo : undefined;
      // Numa repetição, um PEDIDO_INVALIDO vem antes de o servidor procurar o id.
      const duvida =
        codigo !== 'OPERACAO_JA_REGISTADA' &&
        (ficaEmDuvida(falha, repeticao) || (repeticao && codigo === 'PEDIDO_INVALIDO'));
      if (!duvida) mudar((e) => ({ ...e, pendente: undefined }));
      setJaRegistada(codigo === 'OPERACAO_JA_REGISTADA');
      setErro(falha);
      if (codigo === 'SESSAO_POS_FECHADA' || codigo === 'SESSAO_CAIXA_FECHADA') {
        mudar((e) => ({ ...e, sessao: undefined }));
        await consultas.invalidateQueries();
      }
      return falha;
    } finally {
      aCaminho.current = false;
      setAVender(false);
    }
  }

  async function aEsperar<T>(consulta: () => Promise<T>) {
    setAProcurar(++procuras.current);
    try {
      return await consulta();
    } finally {
      setAProcurar(--procuras.current);
    }
  }

  return {
    ...estado,
    aVender,
    aProcurar,
    aEsperar,
    /** Consulta-se antes de o ecrã se redesenhar. */
    procurando: () => procuras.current > 0,
    /** Consulta-se antes de o ecrã se redesenhar. */
    congelado: () => aCaminho.current || !!guardados.get(chave)?.pendente,
    erro,
    setErro,
    jaRegistada,
    vendida,
    fecharVendida: () => setVendida(undefined),
    mudar,
    mudarCarrinho,
    mudarLinhas,
    acrescentar,
    recomecar,
    comoNovaVenda,
    vender,
  };
}

const Contexto = createContext<ReturnType<typeof useEstado> | null>(null);

/** Vive com a sessão, e não com o ecrã: a resposta de uma venda chega mesmo que se mude de ecrã. */
export function ProvedorDeVenda({ children }: { children: ReactNode }) {
  return <Contexto value={useEstado()}>{children}</Contexto>;
}

export function useVenda() {
  const venda = useContext(Contexto);
  if (!venda) throw new Error('Falta o ProvedorDeVenda');
  return venda;
}
