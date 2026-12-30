import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { Campo, Espera } from './comum';
import { usePedir } from './contexto';

/** O que o contrato dá por página. */
const POR_PAGINA = 50;

interface Pagina<T> {
  itens: T[];
  total: number;
}

export const comPesquisa = (caminho: string, pesquisa: string, pagina = 0) => {
  const consulta = new URLSearchParams();
  if (pesquisa) consulta.set('pesquisa', pesquisa);
  if (pagina) consulta.set('pagina', String(pagina));
  return consulta.size ? `${caminho}?${consulta}` : caminho;
};

/** Uma lista com pesquisa e páginas; `tabela` desenha os itens da página. */
export function Paginas<T>({ caminho, tabela }: { caminho: string; tabela: (itens: T[]) => ReactNode }) {
  const pedir = usePedir();
  const [{ pesquisa, pagina }, mudar] = useState({ pesquisa: '', pagina: 0 });
  const { data, error, refetch } = useQuery({
    queryKey: [caminho, pesquisa, pagina],
    queryFn: () => pedir<Pagina<T>>('GET', comPesquisa(caminho, pesquisa, pagina)),
    placeholderData: keepPreviousData,
  });
  const paginas = Math.max(1, Math.ceil((data?.total ?? 0) / POR_PAGINA));
  return (
    <>
      <Campo
        rotulo="Pesquisar"
        type="search"
        maxLength={100}
        value={pesquisa}
        onChange={(e) => mudar({ pesquisa: e.target.value, pagina: 0 })}
      />
      {!data || error ? (
        <Espera erro={error} repetir={refetch} />
      ) : data.itens.length === 0 ? (
        <p role="status">Não há nada para mostrar.</p>
      ) : (
        <>
          <div className="tabela">{tabela(data.itens)}</div>
          <div className="paginas">
            <button
              type="button"
              className="secundario"
              aria-label="Página anterior"
              disabled={pagina === 0}
              onClick={() => mudar({ pesquisa, pagina: pagina - 1 })}
            >
              Anterior
            </button>
            <span>
              Página {pagina + 1} de {paginas} ({data.total} no total)
            </span>
            <button
              type="button"
              className="secundario"
              aria-label="Página seguinte"
              disabled={pagina + 1 >= paginas}
              onClick={() => mudar({ pesquisa, pagina: pagina + 1 })}
            >
              Seguinte
            </button>
          </div>
        </>
      )}
    </>
  );
}
