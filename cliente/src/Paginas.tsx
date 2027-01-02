import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { Campo, Espera } from './comum';
import { usePedir } from './contexto';

/** O que o contrato dá por página. */
const POR_PAGINA = 50;

interface Pagina<T> {
  itens: T[];
  /** Ausente nas listas que o contrato dá inteiras. */
  total?: number;
}

export const comPesquisa = (caminho: string, pesquisa: string, pagina = 0) => {
  const [base, filtros] = caminho.split('?');
  const consulta = new URLSearchParams(filtros);
  if (pesquisa) consulta.set('pesquisa', pesquisa);
  if (pagina) consulta.set('pagina', String(pagina));
  return consulta.size ? `${base}?${consulta}` : caminho;
};

/** O caminho de uma lista com os filtros que estão preenchidos. */
export function comFiltros(base: string, filtros: Record<string, string | undefined>) {
  const consulta = new URLSearchParams();
  for (const [nome, valor] of Object.entries(filtros)) if (valor) consulta.set(nome, valor);
  return consulta.size ? `${base}?${consulta}` : base;
}

/** Uma lista com páginas e, onde o contrato a tem, pesquisa; `tabela` desenha os itens da página. */
export function Paginas<T, R extends Pagina<T> = Pagina<T>>({
  caminho,
  tabela,
  pesquisavel = true,
  resumo,
}: {
  caminho: string;
  tabela: (itens: T[]) => ReactNode;
  pesquisavel?: boolean;
  /** O que a resposta traz além dos itens. */
  resumo?: (dados: R) => ReactNode;
}) {
  const pedir = usePedir();
  const [{ pesquisa, pagina }, mudar] = useState({ pesquisa: '', pagina: 0 });
  const { data, error, refetch } = useQuery({
    queryKey: [caminho, pesquisa, pagina],
    queryFn: () => pedir<R>('GET', comPesquisa(caminho, pesquisa, pagina)),
    placeholderData: keepPreviousData,
  });
  const paginas = Math.max(1, Math.ceil((data?.total ?? 0) / POR_PAGINA));
  return (
    <>
      {pesquisavel && (
        <Campo
          rotulo="Pesquisar"
          type="search"
          maxLength={100}
          value={pesquisa}
          onChange={(e) => mudar({ pesquisa: e.target.value, pagina: 0 })}
        />
      )}
      {data && !error && resumo?.(data)}
      {!data || error ? (
        <Espera erro={error} repetir={refetch} />
      ) : data.itens.length === 0 ? (
        <p role="status">Não há nada para mostrar.</p>
      ) : (
        <>
          <div className="tabela">{tabela(data.itens)}</div>
          {data.total !== undefined && (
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
          )}
        </>
      )}
    </>
  );
}
