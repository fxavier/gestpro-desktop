import { useQueryClient } from '@tanstack/react-query';
import { createContext, useContext, useRef, useState, type ReactNode } from 'react';
import { usePedir } from './contexto';
import { decimalDigitado, taxaZero } from './dinheiro';
import { instanteNoDia, diaMais } from './maputo';
import { codigoDaFalha, Recusa, type Esquemas } from './servidor';

export interface Linha {
  chave: string;
  produto?: Esquemas['Produto'];
  descricao: string;
  quantidade: string;
  precoUnitario: string;
  desconto: string;
  /** Vazio enquanto não se escolher: vale a primeira taxa em vigor. */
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
  dataEmissao: string;
  /** O dia escolhido; null enquanto for o do prazo do cliente. */
  vencimento: string | null;
  linhas: Linha[];
  observacoes: string;
}

const rascunhoNovo = (): Rascunho => ({
  id: crypto.randomUUID(),
  dataEmissao: new Date().toISOString(),
  vencimento: null,
  linhas: [linhaNova()],
  observacoes: '',
});

export const diaDoVencimento = (r: Rascunho) => r.vencimento ?? diaMais(r.dataEmissao, r.cliente?.diasPagamento ?? 0);

export const taxaDaLinha = (linha: Linha, taxas: string[]) => linha.taxaIva || (taxas[0] ?? '');

/** O pedido, ou uma recusa com o que a interface já sabe que falta. O mesmo rascunho dá sempre o mesmo pedido. */
export function pedidoDe(r: Rascunho, taxas: string[]): Esquemas['PedidoDeFatura'] {
  const vencimento = r.dataEmissao ? instanteNoDia(diaDoVencimento(r), r.dataEmissao) : '';
  const faltam: Record<string, string> = {};
  if (!r.cliente) faltam.cliente = 'Escolha um cliente.';
  if (!r.dataEmissao) faltam.dataEmissao = 'Indique a data e a hora.';
  else if (!vencimento) faltam.dataVencimento = 'Indique a data.';
  if (!r.cliente || Object.keys(faltam).length) throw new Recusa(400, 'PEDIDO_INVALIDO', faltam);
  return {
    id: r.id,
    cliente: r.cliente.id,
    dataEmissao: r.dataEmissao,
    dataVencimento: vencimento,
    observacoes: r.observacoes.trim() || undefined,
    linhas: r.linhas.map((linha) => {
      const taxaIva = taxaDaLinha(linha, taxas);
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

/** Sem resposta que se perceba, ou com um erro do servidor, a factura pode ter ficado emitida. */
function semSaberSeEmitiu(erro: unknown) {
  if (erro instanceof Recusa) return erro.estado >= 500;
  const codigo = codigoDaFalha(erro);
  return codigo === 'SERVIDOR_INACESSIVEL' || codigo === 'RESPOSTA_INVALIDA';
}

function useEstado() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const [rascunho, setRascunho] = useState<Rascunho | null>(null);
  const [situacao, setSituacao] = useState<{ aEmitir: boolean; erro: unknown; incerto: boolean }>({
    aEmitir: false,
    erro: null,
    incerto: false,
  });
  const [emitida, setEmitida] = useState<Esquemas['Fatura'] | null>(null);
  // O ecrã só se redesenha depois: sem isto, dois cliques seguidos davam dois pedidos.
  const aCaminho = useRef(false);

  const abrir = () => setRascunho((actual) => actual ?? rascunhoNovo());
  const mudar = (mudanca: Partial<Rascunho>) => setRascunho((actual) => actual && { ...actual, ...mudanca });
  // A dúvida só se desfaz quando o servidor responde sobre este id: uma recusa da licença ou do relógio não diz.
  const falhar = (erro: unknown) =>
    setSituacao(({ incerto }) => ({ aEmitir: false, erro, incerto: incerto || semSaberSeEmitiu(erro) }));
  const esquecerErro = () => setSituacao((actual) => ({ ...actual, erro: null }));

  async function emitir(pedido: Esquemas['PedidoDeFatura']) {
    if (aCaminho.current) return null;
    aCaminho.current = true;
    setSituacao((actual) => ({ ...actual, aEmitir: true, erro: null }));
    setEmitida(null);
    try {
      const fatura = await pedir<Esquemas['Fatura']>('POST', '/faturas', pedido);
      consultas.setQueryData(['fatura', fatura.id], fatura);
      setEmitida(fatura);
      setRascunho(null);
      setSituacao({ aEmitir: false, erro: null, incerto: false });
      return fatura;
    } catch (erro) {
      // Essa factura já existe: o que se emitir a seguir é outra.
      if (erro instanceof Recusa && erro.codigo === 'FATURA_JA_EMITIDA') {
        mudar({ id: crypto.randomUUID() });
        setSituacao({ aEmitir: false, erro, incerto: false });
      } else falhar(erro);
      return null;
    } finally {
      aCaminho.current = false;
    }
  }

  return { rascunho, abrir, mudar, emitir, falhar, esquecerErro, emitida, ...situacao };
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
