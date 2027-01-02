import { useQuery } from '@tanstack/react-query';
import { useContext, useId, useState, type ReactNode } from 'react';
import { Campo, ContextoCampos, Espera, mudarEFocar } from './comum';
import { usePedir } from './contexto';
import { comPesquisa } from './Paginas';

/** Procurar e escolher um registo, pelo nome, ou um documento, pelo número. Mostra a primeira página; o resto afina-se na pesquisa. */
export function Escolher<T extends { id: string; activo?: boolean } & ({ nome: string } | { numero: string })>({
  rotulo,
  caminho,
  detalhe,
  escolher,
  foco,
  campo = '',
  desactivados,
}: {
  /** Para se lhe poder levar o foco. */
  foco: string;
  /** O campo do contrato que aqui se preenche: a recusa dele aparece na pesquisa. */
  campo?: string;
  rotulo: string;
  caminho: string;
  detalhe: (item: T) => string;
  escolher: (item: T) => void;
  /** Também se podem escolher os desactivados. */
  desactivados?: boolean;
}) {
  const pedir = usePedir();
  const erro = useContext(ContextoCampos)[campo];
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
        erro={erro}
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

/** O que já se escolheu. A recusa do campo fica ligada ao botão que o muda, e mudar leva o foco à pesquisa que reaparece. */
export function Escolhido({
  campo,
  foco,
  botao,
  focar,
  mudar,
  children,
}: {
  campo: string;
  /** O `foco` do Escolher que aparece a seguir. */
  foco: string;
  botao: string;
  /** Leva o foco ao botão quando aparece. */
  focar?: boolean;
  mudar: () => void;
  children: ReactNode;
}) {
  const id = useId();
  const erro = useContext(ContextoCampos)[campo];
  return (
    <>
      <p>
        {children}{' '}
        <button
          type="button"
          className="secundario"
          autoFocus={focar}
          aria-describedby={erro && id}
          onClick={() => mudarEFocar(mudar, `[data-foco="${foco}"]`)}
        >
          {botao}
        </button>
      </p>
      {erro && (
        <small id={id} className="erro-campo">
          {erro}
        </small>
      )}
    </>
  );
}

const nomeDe = (item: { nome: string } | { numero: string }) => ('nome' in item ? item.nome : item.numero);
