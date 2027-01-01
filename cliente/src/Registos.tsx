import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { BotaoDeGravar, Campo, Confirmar, Erro, Formulario, mudarEFocar, Titulo, useAccao } from './comum';
import { useIndisponivel, useOferece } from './consultas';
import { usePedir } from './contexto';
import { Paginas } from './Paginas';
import type { Esquemas } from './servidor';

/** Uma área de registos que se criam, alteram, activam e desactivam: Clientes, Produtos, Armazéns, etc. */
export function Registos<T extends { id: string; nome: string; activo?: boolean; activa?: boolean }>({
  titulo,
  singular,
  caminho,
  permissoes,
  colunas,
  campos,
  corpo,
  modulo,
  lista,
  novo = 'Novo',
  acoes,
  comMotivo,
  nota,
}: {
  titulo: string;
  singular: string;
  caminho: string;
  permissoes: { criar: string; editar: string; activacao: string };
  colunas: [string, (registo: T) => ReactNode][];
  campos: (registo?: T) => ReactNode;
  corpo: (dados: (nome: string) => string, registo?: T) => unknown;
  modulo?: Esquemas['CodigoModulo'];
  /** Como a lista se consulta, quando não é a lista com pesquisa e páginas. */
  lista?: { pesquisavel: boolean };
  novo?: 'Novo' | 'Nova';
  /** Mais acções em cada linha, só de consulta. */
  acoes?: (registo: T) => ReactNode;
  /** O contrato aceita um motivo, opcional, ao desactivar. */
  comMotivo?: boolean;
  /** O que se diz por cima da lista. */
  nota?: ReactNode;
}) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const pode = useOferece(modulo);
  const razao = useIndisponivel('gravar', modulo);
  const { aDecorrer, erro, executar } = useAccao();
  const [aAlterar, setAAlterar] = useState<T | null>(null);
  const edita = pode(permissoes.editar);
  const activa = pode(permissoes.activacao);
  const actualizar = () => consultas.invalidateQueries();
  const [aDesactivar, setADesactivar] = useState<T | null>(null);
  const [motivo, setMotivo] = useState('');
  // Só depois de tudo: enquanto se grava, o botão da linha está indisponível e não recebe o foco.
  const [mudado, setMudado] = useState<{ id: string }>();
  useEffect(() => {
    // Quem entretanto já escreve noutro sítio fica lá.
    if (mudado && document.activeElement === document.body) document.querySelector<HTMLElement>(`[data-situacao="${mudado.id}"]`)?.focus();
  }, [mudado]);
  async function mudarSituacao(registo: T, porque?: string) {
    let feito = false;
    await executar(async () => {
      await pedir(
        estaActivo(registo) ? 'DELETE' : 'PUT',
        `${caminho}/${registo.id}/activacao`,
        porque ? { motivo: porque } : undefined,
      );
      await actualizar();
      feito = true;
    });
    if (!feito) return;
    setADesactivar((aberto) => (aberto?.id === registo.id ? null : aberto));
    setMudado({ id: registo.id });
  }

  return (
    <>
      <Titulo>{titulo}</Titulo>
      {nota}
      <Erro erro={erro} />
      {razao && <p className="aviso">{razao}</p>}
      <Paginas<T>
        caminho={caminho}
        pesquisavel={lista?.pesquisavel}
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
                {(edita || activa || acoes) && <th scope="col">Acções</th>}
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
                  <td>{estaActivo(registo) ? 'Activo' : 'Desactivado'}</td>
                  {(edita || activa || acoes) && (
                    <td>
                      {acoes?.(registo)}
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
                          aria-label={`${estaActivo(registo) ? 'Desactivar' : 'Activar'} ${registo.nome}`}
                          data-situacao={registo.id}
                          onClick={() => {
                            if (!comMotivo || !estaActivo(registo)) return void mudarSituacao(registo);
                            setMotivo('');
                            setADesactivar(registo);
                          }}
                        >
                          {estaActivo(registo) ? 'Desactivar' : 'Activar'}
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
      {aDesactivar && (
        <Confirmar
          key={aDesactivar.id}
          titulo={`Desactivar ${aDesactivar.nome}?`}
          botao="Desactivar"
          aDecorrer={aDecorrer}
          confirmar={() => void mudarSituacao(aDesactivar, motivo.trim())}
          voltar={() => mudarEFocar(() => setADesactivar(null), `[data-situacao="${aDesactivar.id}"]`)}
        >
          <Campo rotulo="Motivo (opcional)" value={motivo} maxLength={500} onChange={(e) => setMotivo(e.target.value)} />
        </Confirmar>
      )}
      {aAlterar ? (
        // A chave refaz o formulário, e o título recebe o foco, a cada registo que se abre.
        <section key={aAlterar.id} aria-label={`Alterar ${aAlterar.nome}`}>
          <SubTitulo focar>Alterar {aAlterar.nome}</SubTitulo>
          <Formulario
            botao="Gravar alterações"
            indisponivel={razao}
            desistir={{ botao: 'Cancelar', aoDesistir: () => setAAlterar(null) }}
            enviar={async (dados) => {
              await pedir('PUT', `${caminho}/${aAlterar.id}`, corpo(dados, aAlterar));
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
          <section key="novo" aria-label={`${novo} ${singular}`}>
            <SubTitulo>
              {novo} {singular}
            </SubTitulo>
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

const estaActivo = (registo: { activo?: boolean; activa?: boolean }) => registo.activo ?? registo.activa;

export function SubTitulo({ focar, children }: { focar?: boolean; children: ReactNode }) {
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
