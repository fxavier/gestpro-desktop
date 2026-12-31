import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { aviso, Confirmar, Erro, Espera, mudarEFocar, Titulo } from './comum';
import { usePedir, useSessao } from './contexto';
import { diaEHora } from './maputo';
import { SubTitulo } from './Registos';
import { mensagemDe, Recusa, REGISTO_ILEGIVEL, type Esquemas } from './servidor';

type Registo = Esquemas['RegistoDeSeries'];
type Decisao = Esquemas['DecisaoDasSeries']['decisao'];

/** Só se consulta ao abrir um ecrã: nada de sondagens, nem ao voltar à janela. */
export function useRegisto(activa = true) {
  const pedir = usePedir();
  return useQuery({
    queryKey: ['series-registo'],
    queryFn: () => pedir<Registo>('GET', '/series/registo'),
    enabled: activa,
    refetchOnWindowFocus: false,
  });
}

const PORQUE: Record<NonNullable<Registo['motivo']>, string> = {
  REPOSICAO:
    'Repôs-se uma cópia de segurança. Depois dessa cópia podem ter saído documentos que a base de dados já não conhece, e os números deles não podem voltar a ser usados.',
  BASE_ATRASADA: 'A base de dados voltou atrás: conhece menos números do que o Registo externo.',
  REGISTO_EM_FALTA:
    'O ficheiro do Registo externo não existe ou não se consegue aproveitar (está estragado ou é de outra Instalação). Sem ele não há prova dos últimos números que saíram.',
  REGISTO_DIVERGENTE:
    'O Registo externo e a base de dados não são da mesma história. O registo não serve de prova, mesmo que os números pareçam certos.',
};

const DECISOES: Record<Decisao, { nome: string; efeito: string }> = {
  CONTINUAR: {
    nome: 'Continuar',
    efeito:
      'Segue do último número que o registo prova. Os números que a base de dados perdeu ficam marcados como perdidos e não voltam a ser usados. Os documentos deles não são recuperados.',
  },
  ENCERRAR: {
    nome: 'Encerrar as séries e abrir outras',
    efeito:
      'Fecha todas as séries abertas e abre outras com quatro caracteres ao acaso no nome (por exemplo FAT-7F3K). Os anos seguintes ficam também com esses caracteres.',
  },
};

/** O que dizer de uma decisão que não respondeu com sucesso. */
function explicar(falha: unknown) {
  if (falha instanceof Recusa && falha.codigo === 'NAO_ENCONTRADO') {
    return aviso('Já não há nada por decidir: outra pessoa decidiu entretanto.');
  }
  if (falha instanceof Recusa && falha.codigo === 'REGISTO_DE_SERIES_INDISPONIVEL') {
    const { decidido, repetir, falha: qual } = falha.detalhes;
    if (!decidido) return aviso(`Nada se decidiu. ${mensagemDe(falha)}`);
    const depois = repetir
      ? 'Trate do disco do servidor e repita a decisão.'
      : 'O registo acerta-se na próxima emissão: não é preciso decidir outra vez.';
    return aviso(
      `A decisão ficou tomada, mas o registo não se gravou. ${depois}${qual === 'leitura' ? ` ${REGISTO_ILEGIVEL}` : ''}`,
    );
  }
  if (!(falha instanceof Recusa) || falha.estado >= 500) {
    return aviso(`Não se sabe se a decisão ficou tomada. Veja a situação antes de repetir. ${mensagemDe(falha)}`);
  }
  return falha;
}

export function Numeracao() {
  const pedir = usePedir();
  const { pode } = useSessao();
  const { data, error, isError, isFetching, refetch } = useRegisto();
  const [aConfirmar, setAConfirmar] = useState<Decisao>();
  const [aDecidir, setADecidir] = useState(false);
  const [erro, setErro] = useState<unknown>(null);
  const [feito, setFeito] = useState(false);

  async function decidir(decisao: Decisao) {
    setAConfirmar(undefined);
    setADecidir(true);
    setErro(null);
    setFeito(false);
    try {
      await pedir('POST', '/series/decisao', { decisao } satisfies Esquemas['DecisaoDasSeries']);
      setFeito(true);
    } catch (falha) {
      setErro(explicar(falha));
    }
    // Sempre: só se volta a decidir depois de ver como ficou.
    await refetch();
    setADecidir(false);
  }

  // Com a situação por reler, ou que não se conseguiu reler, não se decide nada.
  const actual = !isFetching && !isError && !aDecidir;
  return (
    <>
      <Titulo>Numeração</Titulo>
      {feito && (
        <div role="status">
          <SubTitulo focar>Decisão registada.</SubTitulo>
        </div>
      )}
      <Erro erro={erro} />
      {aDecidir && <p role="status">A tratar das séries…</p>}
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          {isError && !isFetching && (
            <>
              <Erro erro={error} />
              <button type="button" onClick={() => void refetch()}>
                Reler a situação
              </button>
            </>
          )}
          {data.situacao === 'EM_DIA' && (
            <p>Em dia: a base de dados e o Registo externo de séries têm os mesmos últimos números.</p>
          )}
          {data.situacao === 'ATRASADO' && (
            <p className="aviso">
              O Registo externo está atrasado em relação à base de dados: acerta-se sozinho na emissão seguinte. Se
              continuar assim, veja se o disco do servidor tem espaço.
            </p>
          )}
          {data.situacao === 'POR_CONFIRMAR' && (
            <>
              <p className="aviso urgente">
                Por confirmar: não se emite nem se numera nada até se decidir. Entretanto as cópias de segurança e as
                consultas continuam a funcionar.
              </p>
              {data.motivo && <p>{PORQUE[data.motivo]}</p>}
              {data.detectadoEm && <p>Detectado em {diaEHora(data.detectadoEm)}.</p>}
              {data.copiaDe && <p>A cópia reposta é de {diaEHora(data.copiaDe)}.</p>}
            </>
          )}
          {data.series.length === 0 ? (
            <p>Ainda não há séries.</p>
          ) : (
            <div className="tabela">
              <table aria-label="Séries">
                <thead>
                  <tr>
                    <th scope="col">Série</th>
                    <th scope="col">Último número na base</th>
                    <th scope="col">Último número no registo</th>
                    <th scope="col">Estado</th>
                  </tr>
                </thead>
                <tbody>
                  {data.series.map((s) => (
                    <tr key={s.serie}>
                      <th scope="row">{s.serie}</th>
                      <td className="numero">{s.base ?? '—'}</td>
                      <td className="numero">{s.registo ?? '—'}</td>
                      <td>{s.encerrada ? 'Encerrada' : 'Aberta'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {data.situacao === 'POR_CONFIRMAR' &&
            (!pode('core_tenancy:configurar') ? (
              <p>Quem pode configurar a empresa é que decide as séries.</p>
            ) : (
              <section aria-label="Decidir">
                <SubTitulo>Decidir</SubTitulo>
                {(['CONTINUAR', 'ENCERRAR'] as const).map((decisao) =>
                  decisao === 'CONTINUAR' && !data.podeContinuar ? (
                    <p key={decisao}>
                      Não se pode continuar: o registo não prova os últimos números. Só resta encerrar as séries.
                    </p>
                  ) : (
                    <div key={decisao}>
                      <p>{DECISOES[decisao].efeito}</p>
                      {actual && (
                        <button type="button" name={decisao} onClick={() => setAConfirmar(decisao)}>
                          {DECISOES[decisao].nome}
                        </button>
                      )}
                    </div>
                  ),
                )}
                {aConfirmar && actual && (
                  <Confirmar
                    key={aConfirmar}
                    titulo={`${DECISOES[aConfirmar].nome}?`}
                    botao={`Sim: ${DECISOES[aConfirmar].nome.toLowerCase()}`}
                    aDecorrer={aDecidir}
                    confirmar={() => void decidir(aConfirmar)}
                    voltar={() => mudarEFocar(() => setAConfirmar(undefined), `button[name="${aConfirmar}"]`)}
                  >
                    <p>Isto não se desfaz.</p>
                  </Confirmar>
                )}
              </section>
            ))}
        </>
      )}
    </>
  );
}
