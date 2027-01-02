import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { aviso, Confirmar, Erro, Espera, mudarEFocar, Titulo } from './comum';
import { usePedir, useSessao } from './contexto';
import { diaEHora } from './maputo';
import { SubTitulo } from './Registos';
import { mensagemDe, Recusa, type Esquemas } from './servidor';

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

/** [agora, quando se detectou]: o segundo vale quando o registo já prova outra vez. */
const PORQUE: Record<NonNullable<Registo['motivo']>, [string, string]> = {
  REPOSICAO: [
    'Repôs-se uma cópia de segurança. Depois dessa cópia podem ter saído documentos que a base de dados já não conhece, e os números deles não podem voltar a ser usados.',
    'Quando se detectou, tinha-se reposto uma cópia de segurança. Depois dessa cópia podem ter saído documentos que a base de dados já não conhece, e os números deles não podem voltar a ser usados.',
  ],
  BASE_ATRASADA: [
    'A base de dados voltou atrás: conhece menos números do que o Registo externo.',
    'Quando se detectou, a base de dados tinha voltado atrás: conhecia menos números do que o Registo externo.',
  ],
  REGISTO_EM_FALTA: [
    'O ficheiro do Registo externo não existe ou não se consegue aproveitar (está estragado ou é de outra Instalação). Sem ele não há prova dos últimos números que saíram.',
    'Quando se detectou, o ficheiro do Registo externo faltava ou não se conseguia aproveitar. O que está agora na pasta de dados prova os últimos números.',
  ],
  REGISTO_DIVERGENTE: [
    'O Registo externo e a base de dados não são da mesma história. O registo não serve de prova, mesmo que os números pareçam certos.',
    'Quando se detectou, o Registo externo e a base de dados não eram da mesma história. O que está agora na pasta de dados serve de prova.',
  ],
};

/** Antes de encerrar, que não se desfaz: um ficheiro reposto pode voltar a provar os números. */
const SEM_PROVA_EM_FALTA =
  'Não se pode continuar: sem o registo não há prova. Se o ficheiro series/registo.json foi movido, reponha-o na pasta de dados antes de decidir e volte a abrir este ecrã. Só se não o conseguir recuperar é que resta encerrar.';
// Uma cópia antiga do ficheiro, na mesma história, passaria por prova e repetia números (servidor.md, «Limites»).
const SEM_PROVA =
  'Não se pode continuar: o registo que está na pasta de dados não prova os últimos números. Se tiver outro series/registo.json, o mais recente desta Instalação (por exemplo, do computador anterior), ponha-o na pasta de dados antes de decidir e volte a abrir este ecrã; nunca uma cópia antiga. Só se não o tiver é que resta encerrar.';

const DESMENTIDO =
  'O disco das cópias mostrou números mais recentes do que os do Registo externo deste Servidor: saíram documentos que ele não conhece.';
const SO_ENCERRAR =
  'Só se pode encerrar. Tirar o disco, ligar outro ou trocar o ficheiro do registo não muda isto: o que o disco mostrou já ficou escrito.';
const SEM_RESPOSTA =
  'Por agora não se pode continuar: o disco das cópias não responde, e é preciso ver primeiro o que lá está. Ligue-o ao computador do Servidor e volte a verificar. Só se já não o tiver é que resta encerrar.';

const OUTRA_NATUREZA =
  'Não se pode continuar: o Registo externo tem séries abertas que não condizem com esta base de dados. Umas são de ensaio, sem valor fiscal, e as outras são para trabalhar a sério, e não se podem juntar. Encerre as séries: as que vieram do registo ficam fechadas, e as novas ficam certas para esta base.';

/** Porque é que «Continuar» não aparece, e o que tentar antes de encerrar. */
function porqueNaoContinua({ motivo, soEncerrar }: Registo) {
  if (soEncerrar === 'DESMENTIDO') return SO_ENCERRAR;
  if (soEncerrar === 'OUTRA_NATUREZA') return OUTRA_NATUREZA;
  if (soEncerrar === 'DESTINO_SEM_RESPOSTA') return SEM_RESPOSTA;
  return motivo === 'REGISTO_EM_FALTA' ? SEM_PROVA_EM_FALTA : SEM_PROVA;
}

/** Também se decide sem nada por confirmar, quando se encerrou com o relógio adiantado. */
const haQueDecidir = (r: Registo) => r.situacao === 'POR_CONFIRMAR' || r.soEncerrar !== undefined;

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
function explicar(falha: unknown, decisao: Decisao) {
  // A mensagem do código manda importar outra Licença, que aqui não resolve nada.
  if (falha instanceof Recusa && falha.codigo === 'NATUREZA_DIFERENTE' && decisao === 'CONTINUAR') {
    return aviso('Nada se decidiu: o Registo externo tem séries abertas que não condizem com esta base de dados. Só se pode encerrar.');
  }
  if (falha instanceof Recusa && falha.codigo === 'NAO_ENCONTRADO') {
    return aviso('Já não há nada por decidir: veja a situação actual.');
  }
  if (falha instanceof Recusa && falha.codigo === 'REGISTO_DE_SERIES_INDISPONIVEL') {
    const { decidido, repetir, falha: qual } = falha.detalhes;
    if (!decidido) return aviso(`Nada se decidiu. ${mensagemDe(falha)}`);
    const depois = repetir
      ? 'Trate do disco do servidor e repita a decisão.'
      : 'O registo acerta-se na próxima emissão: não é preciso decidir outra vez.';
    // REGISTO_ILEGIVEL manda repetir o pedido, que aqui já foi feito.
    const leitura =
      qual === 'leitura' ? ' O servidor não o consegue ler: veja se a conta do serviço o pode ler, e não apague o ficheiro.' : '';
    return aviso(`A decisão ficou tomada, mas o registo não se gravou. ${depois}${leitura}`);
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
  const [aVer, setAVer] = useState(false);
  const [deEnsaio, setDeEnsaio] = useState(false);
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
      setErro(explicar(falha, decisao));
    }
    // Sempre: só se volta a decidir depois de ver como ficou.
    await refetch();
    setADecidir(false);
  }

  /** O ecrã pode estar parado há muito: só se pergunta sobre a situação lida agora. */
  async function pedirConfirmacao(decisao: Decisao) {
    if (aVer) return;
    setAConfirmar(undefined);
    setErro(null);
    setFeito(false);
    setAVer(true);
    const { data: agora, isError: falhou } = await refetch();
    let falhaDaSaude: unknown = null;
    if (decisao === 'ENCERRAR') {
      // Lida agora: a da faixa pode ser de antes de se importar a Licença.
      try {
        setDeEnsaio((await pedir<Esquemas['Saude']>('GET', '/saude')).ensaio === true);
      } catch (falha) {
        falhaDaSaude = falha;
      }
    }
    setAVer(false);
    if (falhou || !agora) return;
    if (falhaDaSaude) {
      setErro(falhaDaSaude);
    } else if (!haQueDecidir(agora)) {
      setErro(aviso('A situação mudou: já não há nada por decidir. Não se decidiu nada.'));
    } else if (decisao === 'CONTINUAR' && !agora.podeContinuar) {
      setErro(aviso('A situação mudou: já não se pode continuar. Não se decidiu nada.'));
    } else {
      setAConfirmar(decisao);
    }
  }

  // Com a situação por reler, ou que não se conseguiu reler, não se decide nada. Na releitura a pedido de um botão,
  // os botões ficam, para o foco não se perder.
  const actual = (!isFetching || aVer) && !isError && !aDecidir;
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
      {aVer && <p role="status">A verificar a situação…</p>}
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          {isError && !isFetching && <Erro erro={error} />}
          <button
            type="button"
            className="secundario"
            onClick={() => {
              setAConfirmar(undefined);
              setErro(null);
              void refetch();
            }}
          >
            Voltar a verificar
          </button>
          {data.situacao === 'EM_DIA' && (
            <p>Em dia: em todas as séries abertas, a base de dados e o Registo externo de séries têm os mesmos últimos números.</p>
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
              {/* Uma cópia à frente do registo não é outra história: o texto do disco diz melhor o que se passou. */}
              {data.motivo && !(data.soEncerrar === 'DESMENTIDO' && data.motivo === 'REGISTO_DIVERGENTE') && (
                <p>{PORQUE[data.motivo][data.podeContinuar || data.soEncerrar === 'DESTINO_SEM_RESPOSTA' || data.soEncerrar === 'OUTRA_NATUREZA' ? 1 : 0]}</p>
              )}
              {data.soEncerrar === 'DESMENTIDO' && <p>{DESMENTIDO}</p>}
              {data.detectadoEm && <p>Detectado em {diaEHora(data.detectadoEm)}.</p>}
              {data.copiaDe && <p>A cópia reposta é de {diaEHora(data.copiaDe)}.</p>}
            </>
          )}
          {data.soEncerrar === 'RELOGIO_ADIANTADO' && (
            <p className="aviso urgente">
              As séries foram encerradas com o relógio do Servidor adiantado, e há uma que só aceita datas depois de hoje:
              até lá, recusa os documentos. Confirme primeiro que o relógio está certo; se estiver, encerre outra vez, e
              as séries novas aceitam a data de hoje. Um tipo de documento que já tenha saído com data futura é a excepção:
              só volta a emitir a partir dessa data.
            </p>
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
          {haQueDecidir(data) &&
            (!pode('core_tenancy:configurar') ? (
              <p>Quem pode configurar a empresa é que decide as séries.</p>
            ) : (
              <section aria-label="Decidir">
                <SubTitulo>Decidir</SubTitulo>
                {(['CONTINUAR', 'ENCERRAR'] as const).map((decisao) =>
                  decisao === 'CONTINUAR' && !data.podeContinuar ? (
                    data.soEncerrar !== 'RELOGIO_ADIANTADO' && <p key={decisao}>{porqueNaoContinua(data)}</p>
                  ) : (
                    <div key={decisao}>
                      <p>{DECISOES[decisao].efeito}</p>
                      {actual && (
                        <button type="button" name={decisao} onClick={() => void pedirConfirmacao(decisao)}>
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
                    {aConfirmar === 'ENCERRAR' && data.podeContinuar && <p>Atenção: já se pode continuar sem encerrar.</p>}
                    {aConfirmar === 'ENCERRAR' && deEnsaio && (
                      <p className="aviso urgente">
                        Esta base de dados fica de ensaio para sempre: o que aqui se emite não tem valor fiscal. Para
                        trabalhar a sério é preciso outra Instalação, com outra Licença.
                      </p>
                    )}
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
