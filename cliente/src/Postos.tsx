import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Confirmar, Dados, Erro, Escolha, Espera, Formulario, Titulo, useAccao } from './comum';
import { useModulos, useOferece, useTerminais } from './consultas';
import { usePedir, useSessao } from './contexto';
import { diaEHora } from './maputo';
import { SubTitulo } from './Registos';
import type { Esquemas } from './servidor';
import { useJaPassou } from './tempo';

type Posto = Esquemas['Posto'];

export function Postos() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { pode } = useSessao();
  // Emparelhar e desactivar passam em Leitura: não dependem de módulo nenhum.
  const configura = pode('core_tenancy:configurar');
  const oferece = useOferece('CAIXA');
  const caixa = useModulos().data?.find((m) => m.codigo === 'CAIXA')?.estado;
  const vePos = (caixa === 'ACTIVO' || caixa === 'LEITURA') && pode('caixa:leitura');
  // O que fica por baixo espera pela lista desta visita: a guardada pode crescer, e um clique caía na linha de um Posto. Uma falha também conta.
  const { data, error, refetch, isFetchedAfterMount: postosConhecidos } = useQuery({
    queryKey: ['postos'],
    queryFn: () => pedir<Esquemas['Postos']>('GET', '/postos'),
  });
  const terminais = useTerminais(vePos);
  const listaConhecida = postosConhecidos && (!vePos || terminais.isFetchedAfterMount); // a coluna deles pode dar mais altura às linhas
  const { aDecorrer, erro, executar } = useAccao();
  const [aDesactivar, setADesactivar] = useState<Posto>();
  const [feito, setFeito] = useState('');
  const activos = data?.itens.filter((p) => p.activo) ?? [];
  const terminalDe = (posto: string) => terminais.data?.itens.find((t) => t.posto === posto);

  return (
    <>
      <Titulo>Postos</Titulo>
      <Erro erro={erro} />
      {feito && <p role="status">{feito}</p>}
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          <p>
            {activos.length === 1 ? '1 Posto activo' : `${activos.length} Postos activos`}
            {data.limite === undefined ? '.' : ` de ${data.limite} que a Licença permite.`}
          </p>
          {data.itens.length === 0 ? (
            <p>Ainda não há Postos.</p>
          ) : (
            <div className="tabela">
              <table aria-label="Postos">
                <thead>
                  <tr>
                    <th scope="col">Nome</th>
                    <th scope="col">Emparelhado em</th>
                    <th scope="col">Último uso</th>
                    <th scope="col">Terminal POS</th>
                    <th scope="col">Situação</th>
                    {configura && <th scope="col">Acções</th>}
                  </tr>
                </thead>
                <tbody>
                  {data.itens.map((posto) => {
                    const terminal = terminalDe(posto.id);
                    return (
                      <tr key={posto.id}>
                        <th scope="row">
                          {posto.nome}
                          {posto.esteProprio && ' (este computador)'}
                        </th>
                        <td>{diaEHora(posto.emparelhadoEm)}</td>
                        <td>
                          {posto.ultimoUsoEm === posto.emparelhadoEm && !posto.esteProprio
                            ? 'Nunca usado'
                            : diaEHora(posto.ultimoUsoEm)}
                        </td>
                        <td>{terminal && `${terminal.codigo} — ${terminal.nome}`}</td>
                        <td>{posto.activo ? 'Activo' : 'Desactivado'}</td>
                        {configura && (
                          <td>
                            {posto.activo && !posto.esteProprio && (
                              <button
                                type="button"
                                className="secundario"
                                aria-label={`Desactivar ${posto.nome}`}
                                onClick={() => {
                                  setFeito('');
                                  setADesactivar(posto);
                                }}
                              >
                                Desactivar
                              </button>
                            )}
                          </td>
                        )}
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </>
      )}
      {aDesactivar && (
        <Confirmar
          key={aDesactivar.id}
          titulo={`Desactivar o Posto «${aDesactivar.nome}»?`}
          botao="Desactivar"
          aDecorrer={aDecorrer}
          voltar={() => setADesactivar(undefined)}
          confirmar={() =>
            void executar(async () => {
              await pedir('DELETE', `/postos/${aDesactivar.id}/activacao`);
              setFeito(`Posto «${aDesactivar.nome}» desactivado.`);
              setADesactivar(undefined);
              await consultas.invalidateQueries();
            })
          }
        >
          <p>A sessão que lá esteja termina. Não se reactiva: para voltar, emparelha-se de novo.</p>
        </Confirmar>
      )}
      {listaConhecida && configura && <Convidar />}
      {listaConhecida && vePos && oferece('caixa:configurar') && data && !!terminais.data?.itens.length && (
        <Ligar terminais={terminais.data.itens} postos={activos} />
      )}
    </>
  );
}

function Convidar() {
  const pedir = usePedir();
  const { aDecorrer, erro, executar } = useAccao();
  const [convite, setConvite] = useState<Esquemas['Convite'] & { desde: number }>();
  const expirou = useJaPassou(convite?.expiraEm, convite?.desde);
  return (
    <section aria-label="Emparelhar outro computador">
      <h2>Emparelhar outro computador</h2>
      <Erro erro={erro} />
      <button
        type="button"
        disabled={aDecorrer}
        onClick={() =>
          void executar(async () => {
            setConvite(undefined);
            const novo = await pedir<Esquemas['Convite']>('POST', '/postos/codigos');
            setConvite({ ...novo, desde: Date.now() });
          })
        }
      >
        Gerar código de emparelhamento
      </button>
      {convite && expirou && <p role="status">O código passou do prazo. Gere outro.</p>}
      {convite && !expirou && (
        <section aria-label="Convite de emparelhamento">
          <p>
            No computador novo, ligue ao servidor com o endereço e a impressão digital e escreva o código. Vale uma só
            vez, até {diaEHora(convite.expiraEm)}.
          </p>
          <p className="codigo">{convite.codigo}</p>
          <Dados
            linhas={[
              ['Endereços do servidor', convite.enderecos.map((e) => <div key={e}>{e}</div>)],
              ['Impressão digital', <span className="hash">{convite.impressaoDigital}</span>],
            ]}
          />
        </section>
      )}
    </section>
  );
}

function Ligar({ terminais, postos }: { terminais: Esquemas['TerminalPos'][]; postos: Posto[] }) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const [terminal, setTerminal] = useState('');
  const [feito, setFeito] = useState(false);
  const escolhido = terminais.find((t) => t.id === terminal) ?? terminais[0];
  return (
    <>
      <SubTitulo>Onde funciona cada Terminal POS</SubTitulo>
      {feito && <p role="status">Terminal POS ligado.</p>}
      <Formulario
        botao="Ligar o Terminal POS"
        enviar={async (dados) => {
          setFeito(false);
          await pedir('PUT', `/terminais-pos/${dados('terminal')}/posto`, (dados('posto') ? { posto: dados('posto') } : {}) satisfies Esquemas['PostoDoTerminal']);
          await consultas.invalidateQueries();
          setFeito(true);
        }}
      >
        <Escolha
          rotulo="Terminal POS"
          name="terminal"
          value={escolhido?.id}
          onChange={(e) => setTerminal(e.target.value)}
          ajuda="Um Posto fica com um só Terminal POS. Pode mudar-se com o caixa aberto."
        >
          {terminais.map((t) => (
            <option key={t.id} value={t.id}>
              {t.codigo} — {t.nome}
            </option>
          ))}
        </Escolha>
        <Escolha
          // Refaz-se com o que o servidor tem para o Terminal escolhido.
          key={`${escolhido?.id} ${escolhido?.posto}`}
          rotulo="Passa a funcionar em"
          name="posto"
          defaultValue={escolhido?.posto ?? ''}
        >
          <option value="">Nenhum Posto</option>
          {postos.map((p) => (
            <option key={p.id} value={p.id}>
              {p.nome}
            </option>
          ))}
        </Escolha>
      </Formulario>
    </>
  );
}
