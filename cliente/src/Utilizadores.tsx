import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Campo, CamposDePalavraPasse, Erro, Espera, Formulario, palavraPasseRepetida, Titulo, useAccao } from './comum';
import { usePedir, useSessao } from './contexto';
import type { Esquemas } from './servidor';

type Papel = Esquemas['Papeis'][number];

const PAPEIS: Record<Papel, string> = {
  ADMIN: 'Administrador',
  GESTOR: 'Gestor',
  FINANCEIRO: 'Financeiro',
  OPERADOR: 'Operador',
  LEITURA: 'Só leitura',
};

export function Utilizadores() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { pode } = useSessao();
  const { data, error, refetch } = useQuery({
    queryKey: ['utilizadores'],
    queryFn: () => pedir<Esquemas['Utilizador'][]>('GET', '/utilizadores'),
  });
  const { aDecorrer, erro, executar } = useAccao();
  const gere = pode('admin:gerir_utilizadores');
  const actualizar = () => consultas.invalidateQueries();
  const [pinApagado, setPinApagado] = useState('');

  return (
    <>
      <Titulo>Utilizadores</Titulo>
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          <Erro erro={erro} />
          {pinApagado && <p role="status">PIN de {pinApagado} apagado.</p>}
          <table>
            <thead>
              <tr>
                <th scope="col">Nome de utilizador</th>
                <th scope="col">Nome</th>
                <th scope="col">Papéis</th>
                <th scope="col">Situação</th>
                {gere && <th scope="col">Acção</th>}
              </tr>
            </thead>
            <tbody>
              {data.map((u) => (
                <tr key={u.id}>
                  <th scope="row">{u.nomeUtilizador}</th>
                  <td>{u.nome}</td>
                  <td>{u.papeis.map((papel) => PAPEIS[papel]).join(', ')}</td>
                  <td>
                    {u.activo ? 'Activo' : 'Desactivado'}
                    {u.bloqueado && ', Bloqueado'}
                  </td>
                  {gere && (
                    <td>
                      <button
                        type="button"
                        className="secundario"
                        disabled={aDecorrer}
                        aria-label={`${u.activo ? 'Desactivar' : 'Activar'} ${u.nomeUtilizador}`}
                        onClick={() =>
                          void executar(async () => {
                            await pedir(u.activo ? 'DELETE' : 'PUT', `/utilizadores/${u.id}/activacao`);
                            await actualizar();
                          })
                        }
                      >
                        {u.activo ? 'Desactivar' : 'Activar'}
                      </button>{' '}
                      <button
                        type="button"
                        className="secundario"
                        disabled={aDecorrer}
                        aria-label={`Apagar o PIN de ${u.nomeUtilizador}`}
                        onClick={() =>
                          void executar(async () => {
                            setPinApagado('');
                            await pedir('DELETE', `/utilizadores/${u.id}/pin`);
                            setPinApagado(u.nomeUtilizador);
                          })
                        }
                      >
                        Apagar PIN
                      </button>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </>
      )}
      {gere && (
        <>
          <h2>Novo utilizador</h2>
          <Formulario
            botao="Criar utilizador"
            enviar={async (dados, formulario) => {
              await pedir('POST', '/utilizadores', {
                nomeUtilizador: dados('nomeUtilizador'),
                nome: dados('nome'),
                palavraPasse: palavraPasseRepetida(dados),
                papeis: new FormData(formulario).getAll('papeis'),
              });
              formulario.reset();
              await actualizar();
            }}
          >
            <Campo rotulo="Nome de utilizador" name="nomeUtilizador" ajuda="3 a 64 letras minúsculas, números, . _ -" />
            <Campo rotulo="Nome" name="nome" />
            <CamposDePalavraPasse />
            <fieldset>
              <legend>Papéis</legend>
              {Object.entries(PAPEIS).map(([papel, nome]) => (
                <label key={papel} className="opcao">
                  <input type="checkbox" name="papeis" value={papel} />
                  {nome}
                </label>
              ))}
            </fieldset>
          </Formulario>
        </>
      )}
    </>
  );
}
