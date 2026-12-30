import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Campo, Espera } from './comum';
import { usePedir } from './contexto';
import { comPesquisa } from './Paginas';

/** Procurar e escolher um cliente ou um produto. Mostra a primeira página; o resto afina-se na pesquisa. */
export function Escolher<T extends { id: string; nome: string; activo: boolean }>({
  rotulo,
  caminho,
  detalhe,
  escolher,
  foco,
}: {
  /** Para se lhe poder levar o foco. */
  foco: string;
  rotulo: string;
  caminho: string;
  detalhe: (item: T) => string;
  escolher: (item: T) => void;
}) {
  const pedir = usePedir();
  const [pesquisa, setPesquisa] = useState('');
  const { data, error, refetch } = useQuery({
    queryKey: [caminho, pesquisa, 0],
    queryFn: () => pedir<{ itens: T[]; total: number }>('GET', comPesquisa(caminho, pesquisa)),
    enabled: pesquisa !== '',
  });
  return (
    <>
      <Campo
        rotulo={rotulo}
        data-foco={foco}
        type="search"
        maxLength={100}
        value={pesquisa}
        onChange={(e) => setPesquisa(e.target.value)}
        // Enter aqui não é para emitir a factura.
        onKeyDown={(e) => e.key === 'Enter' && e.preventDefault()}
      />
      {pesquisa &&
        (!data ? (
          <Espera erro={error} repetir={refetch} />
        ) : data.itens.length === 0 ? (
          <p role="status">Nada encontrado.</p>
        ) : (
          <ul className="escolhas">
            {data.itens.map((item) => (
              <li key={item.id}>
                <button
                  type="button"
                  className="secundario"
                  disabled={!item.activo}
                  aria-label={`Escolher ${item.nome}`}
                  onClick={() => {
                    setPesquisa('');
                    escolher(item);
                  }}
                >
                  {item.nome} — {detalhe(item)}
                  {!item.activo && ' (desactivado)'}
                </button>
              </li>
            ))}
          </ul>
        ))}
    </>
  );
}
