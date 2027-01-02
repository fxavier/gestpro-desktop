import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Campo, Espera } from './comum';
import { usePedir } from './contexto';
import { comPesquisa } from './Paginas';

/** Procurar e escolher um registo, pelo nome, ou um documento, pelo número. Mostra a primeira página; o resto afina-se na pesquisa. */
export function Escolher<T extends { id: string; activo?: boolean } & ({ nome: string } | { numero: string })>({
  rotulo,
  caminho,
  detalhe,
  escolher,
  foco,
  desactivados,
}: {
  /** Para se lhe poder levar o foco. */
  foco: string;
  rotulo: string;
  caminho: string;
  detalhe: (item: T) => string;
  escolher: (item: T) => void;
  /** Também se podem escolher os desactivados. */
  desactivados?: boolean;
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
                  disabled={item.activo === false && !desactivados}
                  aria-label={`Escolher ${nomeDe(item)}`}
                  onClick={() => {
                    setPesquisa('');
                    escolher(item);
                  }}
                >
                  {nomeDe(item)} — {detalhe(item)}
                  {item.activo === false && ' (desactivado)'}
                </button>
              </li>
            ))}
          </ul>
        ))}
    </>
  );
}

const nomeDe = (item: { nome: string } | { numero: string }) => ('nome' in item ? item.nome : item.numero);
