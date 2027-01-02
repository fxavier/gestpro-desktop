import { useQuery } from '@tanstack/react-query';
import { Escolha, Espera } from './comum';
import { usePedir, useSessao } from './contexto';
import { Escolher } from './Escolher';
import type { Esquemas } from './servidor';

export function useArmazens() {
  const pedir = usePedir();
  const { data, error, refetch } = useQuery({
    queryKey: ['/armazens', '', 0],
    queryFn: () => pedir<Esquemas['Armazens']>('GET', '/armazens'),
  });
  const armazens = data?.itens ?? [];
  return {
    armazens,
    activos: armazens.filter((a) => a.activo),
    nomeDe: (id: string) => armazens.find((a) => a.id === id)?.nome,
    erro: error,
    repetir: refetch,
  };
}

interface ArmazemAEscolher {
  rotulo: string;
  name: string;
  inicial?: number;
  desactivados?: boolean;
}

/**
 * Um armazém para um formulário; os desactivados só onde se tira ou conta o que lá ficou. Sem permissão para os
 * consultar, diz porque não se escolhe.
 */
export function EscolhaDeArmazem(props: ArmazemAEscolher) {
  const { pode } = useSessao();
  if (!pode('inventario:ver')) return <p className="aviso">Não tem permissão para consultar armazéns.</p>;
  return <ListaDeArmazens {...props} />;
}

function ListaDeArmazens({ rotulo, name, inicial = 0, desactivados }: ArmazemAEscolher) {
  const { armazens, activos, erro, repetir } = useArmazens();
  const lista = desactivados ? [...activos, ...armazens.filter((a) => !a.activo)] : activos;
  if (erro) return <Espera erro={erro} repetir={repetir} />;
  return (
    // A chave repõe a escolha quando os armazéns chegam depois do formulário.
    <Escolha key={lista.length} rotulo={rotulo} name={name} defaultValue={lista[inicial]?.id}>
      {lista.map((a) => (
        <option key={a.id} value={a.id}>
          {a.nome}
          {!a.activo && ' (desactivado)'}
        </option>
      ))}
    </Escolha>
  );
}

export function EscolhaDeProduto({
  rotulo = 'Pesquisar produto',
  produto,
  escolher,
}: {
  rotulo?: string;
  produto?: Esquemas['Produto'];
  escolher: (produto?: Esquemas['Produto']) => void;
}) {
  return produto ? (
    <p>
      Produto: {produto.sku} — {produto.nome}{' '}
      <button type="button" className="secundario" autoFocus onClick={() => escolher(undefined)}>
        Mudar de produto
      </button>
    </p>
  ) : (
    <Escolher<Esquemas['Produto']>
      rotulo={rotulo}
      foco={rotulo}
      caminho="/produtos"
      detalhe={(p) => p.sku}
      escolher={escolher}
    />
  );
}

/** Um fornecedor para um formulário ou um filtro. Sem permissão para os consultar, diz porque não se escolhe. */
export function EscolhaDeFornecedor({
  rotulo = 'Fornecedor',
  fornecedor,
  escolher,
  desactivados,
}: {
  rotulo?: string;
  fornecedor?: Esquemas['Fornecedor'];
  escolher: (fornecedor?: Esquemas['Fornecedor']) => void;
  desactivados?: boolean;
}) {
  const { pode } = useSessao();
  if (!pode('fornecedores:ver')) return <p className="aviso">Não tem permissão para consultar fornecedores.</p>;
  return fornecedor ? (
    <p>
      Fornecedor: {fornecedor.nome}{' '}
      <button type="button" className="secundario" autoFocus onClick={() => escolher(undefined)}>
        Mudar de fornecedor
      </button>
    </p>
  ) : (
    <Escolher<Esquemas['Fornecedor']>
      rotulo={rotulo}
      foco={rotulo}
      caminho="/fornecedores"
      detalhe={(f) => `NUIT ${f.nuit}`}
      escolher={escolher}
      desactivados={desactivados}
    />
  );
}
