import { useQuery } from '@tanstack/react-query';
import { Escolha, Espera } from './comum';
import { usePedir } from './contexto';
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

/** Um armazém activo, para um formulário. */
export function EscolhaDeArmazem({ rotulo, name, inicial = 0 }: { rotulo: string; name: string; inicial?: number }) {
  const { activos, erro, repetir } = useArmazens();
  if (erro) return <Espera erro={erro} repetir={repetir} />;
  return (
    // A chave repõe a escolha quando os armazéns chegam depois do formulário.
    <Escolha key={activos.length} rotulo={rotulo} name={name} defaultValue={activos[inicial]?.id}>
      {activos.map((a) => (
        <option key={a.id} value={a.id}>
          {a.nome}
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
      <button type="button" className="secundario" onClick={() => escolher(undefined)}>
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
