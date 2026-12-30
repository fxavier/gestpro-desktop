import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { BotaoDeGravar, Erro, Formulario, Titulo, useAccao } from './comum';
import { useIndisponivel } from './consultas';
import { usePedir, useSessao } from './contexto';
import { Paginas } from './Paginas';

/** Uma área de registos que se criam, alteram, activam e desactivam: Clientes e Produtos. */
export function Registos<T extends { id: string; nome: string; activo: boolean }>({
  titulo,
  singular,
  caminho,
  permissoes,
  colunas,
  campos,
  corpo,
}: {
  titulo: string;
  singular: string;
  caminho: string;
  permissoes: { criar: string; editar: string; activacao: string };
  colunas: [string, (registo: T) => ReactNode][];
  campos: (registo?: T) => ReactNode;
  corpo: (dados: (nome: string) => string) => unknown;
}) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { pode } = useSessao();
  const razao = useIndisponivel('gravar');
  const { aDecorrer, erro, executar } = useAccao();
  const [aAlterar, setAAlterar] = useState<T | null>(null);
  const edita = pode(permissoes.editar);
  const activa = pode(permissoes.activacao);
  const actualizar = () => consultas.invalidateQueries();

  return (
    <>
      <Titulo>{titulo}</Titulo>
      <Erro erro={erro} />
      <Paginas<T>
        caminho={caminho}
        tabela={(itens) => (
          <table>
            <thead>
              <tr>
                {colunas.map(([nome]) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
                <th scope="col">Situação</th>
                {(edita || activa) && <th scope="col">Acções</th>}
              </tr>
            </thead>
            <tbody>
              {itens.map((registo) => (
                <tr key={registo.id}>
                  {colunas.map(([nome, valor], i) =>
                    i === 0 ? (
                      <th key={nome} scope="row">
                        {valor(registo)}
                      </th>
                    ) : (
                      <td key={nome}>{valor(registo)}</td>
                    ),
                  )}
                  <td>{registo.activo ? 'Activo' : 'Desactivado'}</td>
                  {(edita || activa) && (
                    <td>
                      {edita && (
                        <BotaoDeGravar
                          className="secundario"
                          razao={razao}
                          aria-label={`Alterar ${registo.nome}`}
                          onClick={() => setAAlterar(registo)}
                        >
                          Alterar
                        </BotaoDeGravar>
                      )}{' '}
                      {activa && (
                        <BotaoDeGravar
                          className="secundario"
                          razao={razao}
                          disabled={aDecorrer}
                          aria-label={`${registo.activo ? 'Desactivar' : 'Activar'} ${registo.nome}`}
                          onClick={() =>
                            void executar(async () => {
                              await pedir(registo.activo ? 'DELETE' : 'PUT', `${caminho}/${registo.id}/activacao`);
                              await actualizar();
                            })
                          }
                        >
                          {registo.activo ? 'Desactivar' : 'Activar'}
                        </BotaoDeGravar>
                      )}
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
      {aAlterar ? (
        // A chave refaz o formulário, e o título recebe o foco, a cada registo que se abre.
        <section key={aAlterar.id} aria-label={`Alterar ${aAlterar.nome}`}>
          <SubTitulo focar>Alterar {aAlterar.nome}</SubTitulo>
          <Formulario
            botao="Gravar alterações"
            indisponivel={razao}
            desistir={{ botao: 'Cancelar', aoDesistir: () => setAAlterar(null) }}
            enviar={async (dados) => {
              await pedir('PUT', `${caminho}/${aAlterar.id}`, corpo(dados));
              // Entretanto pode estar aberto outro registo, que não é de fechar.
              setAAlterar((actual) => (actual?.id === aAlterar.id ? null : actual));
              await actualizar();
            }}
          >
            {campos(aAlterar)}
          </Formulario>
        </section>
      ) : (
        pode(permissoes.criar) && (
          <section key="novo" aria-label={`Novo ${singular}`}>
            <SubTitulo>Novo {singular}</SubTitulo>
            <Formulario
              botao={`Criar ${singular}`}
              indisponivel={razao}
              enviar={async (dados, formulario) => {
                await pedir('POST', caminho, corpo(dados));
                formulario.reset();
                await actualizar();
              }}
            >
              {campos()}
            </Formulario>
          </section>
        )
      )}
    </>
  );
}

function SubTitulo({ focar, children }: { focar?: boolean; children: ReactNode }) {
  const titulo = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    if (focar) titulo.current?.focus();
  }, [focar]);
  return (
    <h2 ref={titulo} tabIndex={-1}>
      {children}
    </h2>
  );
}
