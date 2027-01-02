import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useEffect, useId, useState, type ReactNode } from 'react';
import { aviso, BotaoDeGravar, Campo, Dados, Erro, Espera, Formulario, mudarEFocar, Titulo } from './comum';
import { useIndisponivel, useModulos } from './consultas';
import { VerLancamento } from './Contabilidade';
import { useDescargas, usePedir, useSessao } from './contexto';
import { emDinheiro, emPercentagem } from './dinheiro';
import { ParaOContabilista } from './DocumentosDoMes';
import { recusaDoCampo } from './formularios';
import { Impedimentos } from './Impedimentos';
import { diaEHora, mesPorExtenso, paraCampo, porExtenso, ultimoDia } from './maputo';
import { useOperacao } from './operacao';
import { SubTitulo } from './Registos';
import { MENSAGENS_ERRO, Recusa, type Esquemas } from './servidor';

type Periodo = Esquemas['Periodo'];
type Detalhe = Esquemas['PeriodoComImpedimentos'];

const ESTADOS: Record<Periodo['estado'], string> = { ABERTO: 'Aberto', IVA_APURADO: 'IVA apurado', FECHADO: 'Fechado' };

/** Porque é que um mês está fechado sem ninguém o ter fechado a ele. */
function porqueFechado({ estado, saltado, fecho }: Periodo) {
  if (saltado) {
    return 'Mês saltado: o IVA de um mês mais recente já está apurado. Não aceita lançamentos, não se apura nem se fecha.';
  }
  return estado === 'FECHADO' && !fecho ? 'Ficou fechado com o fecho de um mês mais recente.' : undefined;
}

const mesDeHoje = () => paraCampo(new Date().toISOString()).slice(0, 7);

const tituloDoMes = (mes: string) => mesPorExtenso(mes).replace(/^./, (letra) => letra.toUpperCase());

export function Periodos() {
  const pedir = usePedir();
  const navegar = useNavigate();
  const { data, error, refetch } = useQuery({
    queryKey: ['periodos'],
    queryFn: () => pedir<Periodo[]>('GET', '/contabilidade/periodos'),
  });
  return (
    <>
      <Titulo>IVA e fecho do mês</Titulo>
      <p>
        Depois de um mês acabar, apura-se o IVA das vendas e fecha-se o mês. É o fecho do IVA e das receitas, não um
        resultado.
      </p>
      {!data || error ? (
        <Espera erro={error} repetir={refetch} />
      ) : !data.length ? (
        <p role="status">Ainda não há nenhum mês com movimentos.</p>
      ) : (
        <div className="tabela">
          <table aria-label="Meses">
            <thead>
              <tr>
                {['Mês', 'Estado', 'Declaração do IVA'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {data.map((p) => (
                <tr key={p.mes}>
                  <th scope="row">
                    <Link to="/periodos/$mes" params={{ mes: p.mes }}>
                      {tituloDoMes(p.mes)}
                    </Link>
                  </th>
                  <td>
                    {ESTADOS[p.estado]} <small>{porqueFechado(p)}</small>
                  </td>
                  <td>
                    {p.apuramento &&
                      (p.apuramento.declaracao
                        ? `Declarado, entregue em ${porExtenso(p.apuramento.declaracao.entregueEm)}`
                        : 'Por declarar')}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <section aria-label="Abrir outro mês">
        <h2>Abrir outro mês</h2>
        <p>Um mês sem movimentos não aparece na lista, mas também se apura e se fecha.</p>
        <Formulario
          botao="Abrir o mês"
          enviar={async (dados) => {
            const mes = dados('mes');
            if (!/^20\d\d-(0[1-9]|1[0-2])$/.test(mes)) throw recusaDoCampo('mes', 'Indique o mês (AAAA-MM).');
            await navegar({ to: '/periodos/$mes', params: { mes } });
          }}
        >
          <Campo rotulo="Mês" name="mes" type="month" defaultValue={mesDeHoje()} />
        </Formulario>
      </section>
    </>
  );
}

/** De um mês para outro é outro ecrã: nada do que se estava a fazer passa para ele. */
export function Mes() {
  const { mes } = useParams({ strict: false }) as { mes: string };
  return <DetalheDoMes key={mes} mes={mes} />;
}

const FECHADO = 'Mês fechado. O balancete ficou guardado.';

/** Um aviso que se dá na página, porque o formulário já não tem razão de ser. */
class NaPagina extends Error {
  override name = 'Aviso';
}
const naPagina = (mensagem: string) => new NaPagina(mensagem);

/** Estas deixam o formulário aberto: corrige-se ou repete-se. As outras falam do estado do mês, e ele muda com elas. */
const ficaNoFormulario = (falha: unknown) =>
  !(falha instanceof NaPagina) && (!(falha instanceof Recusa) || falha.codigo === 'PEDIDO_INVALIDO' || falha.estado >= 500);

type Acto = 'estornar' | 'declarar' | 'fechar' | 'reabrir';
/** O que se confirma é o que se leu agora, e não muda enquanto a pergunta estiver aberta. */
type Pergunta = { acto: Acto; visto: Detalhe; mudou: boolean };

const MUDOU = 'Este mês mudou desde o que estava a ver.';

const assinatura = ({ estado, apuramento, fecho }: Detalhe) =>
  [estado, apuramento?.id, apuramento?.declaracao?.em, fecho?.id].join();

function DetalheDoMes({ mes }: { mes: string }) {
  const pedir = usePedir();
  const { pode } = useSessao();
  const consultas = useQueryClient();
  const { mapaDoIva } = useDescargas();
  const razao = useIndisponivel('gravar');
  // Apurar e fechar dependem de que dia é: com o relógio atrasado o servidor recusa.
  const razaoComRelogio = useIndisponivel('emitir', 'NUCLEO');
  const { data, error, refetch } = useQuery({
    queryKey: ['periodos', mes],
    queryFn: () => pedir<Detalhe>('GET', `/contabilidade/periodos/${mes}`),
  });
  const [pergunta, setPergunta] = useState<Pergunta>();
  const [motivoDoFecho, setMotivoDoFecho] = useState('');
  const [aDecorrer, setADecorrer] = useState(false);
  const [aVerificar, setAVerificar] = useState(false);
  const [erro, setErro] = useState<unknown>(null);
  const [feito, setFeito] = useState('');

  /**
   * Aceite ou recusado, o que se mostra a seguir é o que o servidor disser agora.
   *
   * @param explicar o que dizer de uma recusa em vez do geral, com o mês já pedido outra vez. Um aviso fica no formulário
   */
  async function fazer(
    pedido: () => Promise<unknown>,
    mensagem: string,
    noFormulario = false,
    explicar: (recusa: Recusa, agora?: Detalhe) => unknown = (recusa) => recusa,
  ) {
    setErro(null);
    setFeito('');
    setADecorrer(true);
    let falha: unknown;
    let resultado: unknown;
    try {
      resultado = await pedido();
    } catch (recusa) {
      falha = recusa;
      // Os que vêm na recusa são os verdadeiros, mesmo que a seguir não se consiga pedir o mês outra vez.
      if (recusa instanceof Recusa && recusa.impedimentos.length) {
        const { impedimentos } = recusa;
        consultas.setQueryData<Detalhe>(['periodos', mes], (antes) => antes && { ...antes, impedimentos });
      }
    }
    await consultas.invalidateQueries();
    setADecorrer(false);
    if (falha instanceof Recusa) {
      const lido = consultas.getQueryState<Detalhe>(['periodos', mes]);
      falha = explicar(falha, lido?.status === 'success' ? lido.data : undefined);
    }
    if (falha && noFormulario && ficaNoFormulario(falha)) throw falha;
    if (falha) {
      setPergunta(undefined);
      setErro(falha);
      return;
    }
    mudarEFocar(() => {
      setPergunta(undefined);
      setFeito(typeof resultado === 'string' ? `${mensagem} ${resultado}` : mensagem);
    }, '[data-foco="feito"]');
  }
  const accao = (caminho: string, corpo?: unknown) => () => pedir('POST', `/contabilidade/periodos/${mes}${caminho}`, corpo);
  // Uma verificação em falha é a única coisa que se pode aceitar, e só por quem também pode reabrir.
  const falta = (d: Detalhe) => d.impedimentos.some((i) => i.codigo !== 'INTEGRIDADE_FALHADA' || !pode('financas:periodo:reabrir'));
  const podeSer: Record<Acto, (d: Detalhe) => boolean> = {
    estornar: (d) => d.estado === 'IVA_APURADO' && !d.apuramento?.declaracao,
    declarar: (d) => !!d.apuramento && !d.apuramento.declaracao,
    fechar: (d) => d.estado !== 'FECHADO' && !falta(d),
    reabrir: (d) => !!d.fecho && !d.apuramento?.declaracao,
  };
  /** Antes de perguntar, pede o mês outra vez: entretanto outro Posto pode ter mexido nele. */
  async function abrir(acto: Acto) {
    setErro(null);
    setFeito('');
    setPergunta(undefined);
    setADecorrer(true);
    const { data: visto, error: falha } = await refetch();
    setADecorrer(false);
    if (falha || !visto) {
      setErro(aviso('Não se conseguiu ver como está este mês agora, e por isso não se pode confirmar nada. Tente outra vez.'));
    } else if (!podeSer[acto](visto)) {
      setErro(aviso(`${MUDOU} Veja como está agora.`));
    } else {
      setPergunta({ acto, visto, mudou: !data || assinatura(visto) !== assinatura(data) });
    }
  }
  const fechar = (foco: string) => mudarEFocar(() => setPergunta(undefined), `[data-foco="${foco}"]`);

  async function verificar() {
    setAVerificar(true);
    await fazer(() => pedir('GET', '/faturas/integridade'), 'Verificação feita. O que falta para fechar já está actualizado.');
    setAVerificar(false);
  }

  const declarar = (apuramento: string, entregueEm: string, referencia: string) => {
    const corpo: Esquemas['NovaDeclaracaoDoIva'] = { apuramento, entregueEm, referencia };
    return fazer(accao('/iva/declaracao', corpo), 'Declaração registada.', true, (recusa, agora) => {
      if (recusa.codigo !== 'PERIODO_NAO_APURADO' || !agora) return recusa;
      if (!agora.apuramento) return naPagina('O apuramento que viu foi estornado, e o IVA deste mês está por apurar. A declaração não ficou registada.');
      if (agora.apuramento.declaracao) return naPagina('O IVA deste mês foi apurado outra vez, e já está declarado. A sua declaração não ficou registada.');
      setPergunta({ acto: 'declarar', visto: agora, mudou: true });
      return aviso('O IVA deste mês foi apurado outra vez. A declaração não ficou registada: confira os valores novos antes de confirmar.');
    });
  };

  const fecho = useOperacao(`fecho ${mes}`);
  const ficouFechado = fecho.emDuvida && data?.fecho?.id === fecho.id();
  useEffect(() => {
    // A resposta perdeu-se, mas o fecho é o nosso. Com o mesmo id, o fecho depois de uma reabertura era recusado.
    if (!ficouFechado) return;
    fecho.recomecar();
    setPergunta(undefined);
    setFeito(FECHADO);
  });

  const porAcabar = mes >= mesDeHoje();
  const faturacao = useModulos().data?.find((m) => m.codigo === 'FATURACAO')?.estado;
  const comFaturacao = faturacao === 'ACTIVO' || faturacao === 'LEITURA';
  const declaracao = data?.apuramento?.declaracao;
  const nome = mesPorExtenso(mes);
  return (
    <>
      <Titulo>{tituloDoMes(mes)}</Titulo>
      <p>
        <Link to="/periodos">Ver todos os meses</Link>
      </p>
      <Erro erro={erro} />
      {feito && (
        <p role="status" tabIndex={-1} data-foco="feito">
          {feito}
        </p>
      )}
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          <Erro erro={error} semFoco />
          <Dados linhas={[['Estado', <strong>{ESTADOS[data.estado]}</strong>]]} />
          {porqueFechado(data) && <p className="aviso">{porqueFechado(data)}</p>}
          {/* Só se diz: o relógio deste Posto pode estar errado, e quem decide é o servidor. */}
          {data.estado !== 'FECHADO' && porAcabar && (
            <p className="aviso">Este mês ainda não acabou: só se apura e se fecha depois de {porExtenso(ultimoDia(mes))}.</p>
          )}
          <Seccao titulo="Apuramento do IVA">
            {data.apuramento ? <Apuramento apuramento={data.apuramento} /> : <p>O IVA deste mês não está apurado.</p>}
            {data.estado === 'ABERTO' && pode('financas:iva:apurar') && (
              <>
                <p>
                  Registe primeiro as facturas em papel com data deste mês. Depois de apurar, já não entram documentos
                  com data deste mês nem dos anteriores, a não ser que se estorne o apuramento. Um mês anterior sem
                  apuramento fica saltado: já não se apura nem se fecha.
                </p>
                <BotaoDeGravar razao={razaoComRelogio} disabled={aDecorrer} onClick={() => void fazer(accao('/iva'), 'IVA apurado. Confira as linhas e o saldo.')}>
                  Apurar o IVA
                </BotaoDeGravar>
              </>
            )}
            <div className="accoes">
              {data.apuramento && (
                <button type="button" className="secundario" disabled={aDecorrer} onClick={() => void fazer(() => mapaDoIva(mes), 'Ficheiro guardado em')}>
                  Guardar o mapa do IVA (CSV)
                </button>
              )}
              {data.apuramento && !declaracao && pode('financas:iva:declarar') && (
                <BotaoDeGravar razao={razao} disabled={aDecorrer} data-foco="declarar" onClick={() => void abrir('declarar')}>
                  Registar a declaração
                </BotaoDeGravar>
              )}
              {data.estado === 'IVA_APURADO' && pode('financas:iva:apurar') && (
                <BotaoDeGravar
                  className="secundario"
                  razao={razao ?? (declaracao && MENSAGENS_ERRO.IVA_JA_DECLARADO)}
                  disabled={aDecorrer}
                  data-foco="estornar"
                  onClick={() => void abrir('estornar')}
                >
                  Estornar o apuramento
                </BotaoDeGravar>
              )}
            </div>
            {pergunta?.acto === 'declarar' && data.apuramento && !declaracao && (
              <section aria-label="Registar a declaração">
                <SubTitulo focar>Registar a declaração do IVA de {nome}?</SubTitulo>
                <p>
                  O GestPro não entrega nada à AT: isto só regista que a declaração já foi entregue, por fora.{' '}
                  <strong>É definitivo.</strong> Depois não se altera nem se apaga, o apuramento já não se estorna e o mês,
                  depois de fechado, já não se reabre.
                </p>
                <Conferir {...pergunta} />
                <Formulario
                  botao="Confirmar a declaração"
                  indisponivel={razao}
                  desistir={{ botao: 'Voltar', aoDesistir: () => fechar('declarar') }}
                  enviar={async (dados) => {
                    const entregueEm = dados('entregueEm');
                    const referencia = dados('referencia').trim();
                    const foraDoPrazo = recusaDoCampo('entregueEm', `Indique um dia entre ${porExtenso(ultimoDia(mes))} e hoje.`);
                    if (!/^\d{4}-\d\d-\d\d$/.test(entregueEm) || entregueEm < ultimoDia(mes)) throw foraDoPrazo;
                    if (!referencia) throw recusaDoCampo('referencia', 'Indique a referência da entrega.');
                    try {
                      await declarar(pergunta.visto.apuramento?.id ?? '', entregueEm, referencia);
                    } catch (falha) {
                      // Um dia futuro: o servidor recusa-o sem dizer o campo.
                      const semCampos = falha instanceof Recusa && falha.codigo === 'PEDIDO_INVALIDO' && !Object.keys(falha.campos).length;
                      throw semCampos ? foraDoPrazo : falha;
                    }
                  }}
                >
                  <Campo rotulo="Entregue em" name="entregueEm" type="date" min={ultimoDia(mes)} />
                  <Campo rotulo="Referência" name="referencia" maxLength={100} ajuda="O número ou código do comprovativo da entrega." />
                </Formulario>
              </section>
            )}
            {pergunta?.acto === 'estornar' && data.estado === 'IVA_APURADO' && !declaracao && (
              <section aria-label="Estornar o apuramento">
                <SubTitulo focar>Estornar o apuramento de {nome}?</SubTitulo>
                <p>
                  Desfaz o apuramento com um lançamento contrário, e deixa emitir e registar outra vez documentos com data
                  deste mês. Para o fechar é preciso apurar de novo. Só se estorna o do último mês apurado.
                </p>
                <Conferir {...pergunta} />
                <ComMotivo
                  botao="Confirmar o estorno"
                  razao={razao}
                  voltar={() => fechar('estornar')}
                  enviar={(motivo) => fazer(accao('/iva/estorno', { motivo }), 'Apuramento estornado. O mês voltou a estar aberto.', true)}
                />
              </section>
            )}
          </Seccao>
          {/* Fechado sem fecho próprio, não há aqui nada a dizer: a razão está em cima. */}
          {(data.fecho || data.estado !== 'FECHADO') && (
            <Seccao titulo="Fecho do mês">
              {data.fecho ? <Fecho fecho={data.fecho} /> : <p>Este mês não está fechado.</p>}
              {data.reabertura && (
                <Dados
                  linhas={[
                    ['Última reabertura', quemEQuando(data.reabertura)],
                    ['Motivo da reabertura', data.reabertura.motivo],
                  ]}
                />
              )}
              {data.estado !== 'FECHADO' && (
                <section aria-labelledby="falta">
                  <h3 id="falta">O que falta para fechar</h3>
                  <Impedimentos
                    mes={mes}
                    impedimentos={data.impedimentos}
                    verificar={() => void verificar()}
                    aDecorrer={aDecorrer}
                    aVerificar={aVerificar}
                    porAcabar={porAcabar}
                  />
                  {/* Um caixa fecha-se noutro Posto, e este ecrã não dá por isso. */}
                  <button type="button" className="secundario" onClick={() => void refetch()}>
                    Ver outra vez o que falta
                  </button>
                </section>
              )}
              <div className="accoes">
                {data.estado !== 'FECHADO' && pode('financas:fechar_periodo') && (
                  <BotaoDeGravar
                    razao={razaoComRelogio ?? (falta(data) ? 'Ainda não se pode fechar. Veja em «O que falta para fechar».' : undefined)}
                    disabled={aDecorrer}
                    data-foco="fechar"
                    onClick={() => void abrir('fechar')}
                  >
                    Fechar o mês
                  </BotaoDeGravar>
                )}
                {data.fecho && pode('financas:periodo:reabrir') && (
                  <BotaoDeGravar
                    className="secundario"
                    razao={razao ?? (declaracao && MENSAGENS_ERRO.IVA_JA_DECLARADO)}
                    disabled={aDecorrer}
                    data-foco="reabrir"
                    onClick={() => void abrir('reabrir')}
                  >
                    Reabrir o mês
                  </BotaoDeGravar>
                )}
              </div>
              {pergunta?.acto === 'fechar' && data.estado !== 'FECHADO' && (
                <Fechar
                  nome={nome}
                  conferir={<Conferir {...pergunta} />}
                  motivo={motivoDoFecho}
                  escrever={setMotivoDoFecho}
                  declarado={!!declaracao}
                  falhada={data.impedimentos.some((i) => i.codigo === 'INTEGRIDADE_FALHADA')}
                  comContingencia={comFaturacao && pode('faturacao:contingencia:registar')}
                  emDuvida={fecho.emDuvida}
                  razao={razaoComRelogio}
                  voltar={() => fechar('fechar')}
                  enviar={(integridadeAceite) =>
                    fazer(
                      async () => {
                        const corpo: Esquemas['NovoFecho'] = { id: fecho.id(), ...(integridadeAceite !== undefined && { integridadeAceite }) };
                        await fecho.fazer(() => pedir<Detalhe>('POST', `/contabilidade/periodos/${mes}/fecho`, corpo));
                        setMotivoDoFecho('');
                      },
                      FECHADO,
                      true,
                      (recusa, agora) => {
                        if (recusa.codigo !== 'OPERACAO_JA_REGISTADA') return recusa;
                        // O id só serve para um fecho, e esse desfez-se: o próximo leva outro.
                        fecho.recomecar();
                        return (agora?.estado === 'FECHADO' ? naPagina : aviso)(
                          'O seu pedido tinha fechado este mês, mas entretanto foi reaberto. Veja porquê antes de o fechar outra vez.',
                        );
                      },
                    )
                  }
                />
              )}
              {pergunta?.acto === 'reabrir' && data.fecho && !declaracao && (
                <section aria-label="Reabrir o mês">
                  <SubTitulo focar>Reabrir {nome}?</SubTitulo>
                  <p>
                    Volta a aceitar recebimentos com data deste mês, e o balancete guardado deixa de valer. O IVA continua
                    apurado: para emitir ou registar documentos com data deste mês é preciso também estornar o apuramento. Só
                    se reabre o último mês fechado.
                  </p>
                  <Conferir {...pergunta} />
                  <ComMotivo
                    botao="Confirmar a reabertura"
                    razao={razao}
                    voltar={() => fechar('reabrir')}
                    enviar={(motivo) => fazer(accao('/reabertura', { motivo }), 'Mês reaberto. O IVA continua apurado.', true)}
                  />
                </section>
              )}
            </Seccao>
          )}
          {comFaturacao && pode('faturacao:exportar') && (
            <Seccao titulo="Documentos do mês">
              <ParaOContabilista mes={mes} fechado={data.estado === 'FECHADO'} />
            </Seccao>
          )}
        </>
      )}
    </>
  );
}

function Conferir({ visto: { apuramento: a }, mudou }: Pergunta) {
  return (
    <>
      {mudou && <p className="aviso urgente">{MUDOU} Confira os valores de agora.</p>}
      {a && (
        <Dados
          linhas={[
            ['Apuramento', `Versão ${a.versao}, de ${quemEQuando(a)}`],
            ['Saldo', saldoPorExtenso(a.saldo)],
            ['Declaração', declaradoEm(a)],
          ]}
        />
      )}
    </>
  );
}

function Fechar(props: {
  nome: string;
  conferir: ReactNode;
  /** O motivo escrito numa tentativa anterior: uma recusa não o apaga. */
  motivo: string;
  escrever: (motivo: string) => void;
  declarado: boolean;
  falhada: boolean;
  comContingencia: boolean;
  emDuvida: boolean;
  razao?: string;
  voltar: () => void;
  /** @param integridadeAceite o motivo de fechar com a verificação em falha, só se alguém o aceitou */
  enviar: (integridadeAceite?: string) => Promise<void>;
}) {
  const [papeis, setPapeis] = useState<boolean>();
  const [semEles, setSemEles] = useState(false);
  const [aceite, setAceite] = useState(false);
  const porResponder =
    papeis === undefined
      ? 'Responda primeiro se há facturas em papel por registar.'
      : papeis && !semEles
        ? 'Há facturas em papel por registar.'
        : props.falhada && !aceite
          ? 'Falta aceitar os documentos que não batem certo.'
          : undefined;
  return (
    <section aria-label="Fechar o mês">
      <SubTitulo focar>Fechar {props.nome}?</SubTitulo>
      <p>
        Depois de fechado, não entra nenhum lançamento com data deste mês nem dos anteriores, e o balancete fica guardado.{' '}
        {props.declarado
          ? 'O IVA deste mês já está declarado: depois de fechado, o mês já não se reabre.'
          : 'Só um administrador o reabre, com um motivo, e só enquanto o IVA não for declarado.'}
      </p>
      {props.conferir}
      <div className="aviso">
        <p>É o fecho do IVA e das receitas, não um resultado:</p>
        <ul>
          <li>Não tem o custo das vendas: os resultados aparecem maiores do que são.</li>
          <li>Falta o IVA das compras, que o contabilista desconta fora do GestPro.</li>
        </ul>
      </div>
      <Formulario
        botao="Confirmar o fecho"
        indisponivel={props.razao ?? porResponder}
        desistir={{ botao: 'Voltar', aoDesistir: props.voltar }}
        enviar={(dados) => props.enviar(props.falhada && aceite ? dados('integridadeAceite').trim() : undefined)}
      >
        <fieldset>
          <legend>Há facturas em papel, com data deste mês, por registar?</legend>
          {[false, true].map((ha) => (
            <label key={String(ha)} className="opcao">
              <input type="radio" name="papeisPorRegistar" checked={papeis === ha} onChange={() => setPapeis(ha)} />
              {ha ? 'Sim' : 'Não'}
            </label>
          ))}
        </fieldset>
        {papeis && (
          <>
            <p className="aviso">
              {props.declarado ? (
                'O IVA já está declarado, e por isso já não se podem registar com data deste mês. Fale com o contabilista.'
              ) : (
                <>
                  Depois de fechar já não entram. Volte atrás, estorne o apuramento, registe-as e apure outra vez.{' '}
                  {props.comContingencia && <Link to="/facturas/contingencia">Registar factura de contingência</Link>}
                </>
              )}
            </p>
            <label className="opcao">
              <input type="checkbox" checked={semEles} onChange={(e) => setSemEles(e.target.checked)} />
              Fechar sem elas: o contabilista já sabe
            </label>
          </>
        )}
        {props.falhada && (
          <>
            <label className="opcao">
              <input type="checkbox" checked={aceite} onChange={(e) => setAceite(e.target.checked)} />
              Aceito fechar com documentos que não batem certo
            </label>
            {aceite && (
              <Campo
                rotulo="Motivo para fechar assim"
                name="integridadeAceite"
                maxLength={500}
                value={props.motivo}
                onChange={(e) => props.escrever(e.target.value)}
                ajuda="Pelo menos 10 caracteres. Fica no fecho e na auditoria."
              />
            )}
          </>
        )}
        {props.emDuvida && (
          <p className="aviso urgente">Não se sabe se o mês ficou fechado. Repetir não o fecha duas vezes.</p>
        )}
      </Formulario>
    </section>
  );
}

function ComMotivo(props: { botao: string; razao?: string; voltar: () => void; enviar: (motivo: string) => Promise<void> }) {
  return (
    <Formulario
      botao={props.botao}
      indisponivel={props.razao}
      desistir={{ botao: 'Voltar', aoDesistir: props.voltar }}
      enviar={(dados) => props.enviar(dados('motivo').trim())}
    >
      <Campo rotulo="Motivo" name="motivo" maxLength={500} ajuda="Pelo menos 10 caracteres. Fica na auditoria." />
    </Formulario>
  );
}

function Seccao({ titulo, children }: { titulo: string; children: ReactNode }) {
  const id = useId();
  return (
    <section aria-labelledby={id}>
      <h2 id={id}>{titulo}</h2>
      {children}
    </section>
  );
}

const quemEQuando = ({ em, porNome }: { em: string; porNome: string }) => `${diaEHora(em)}, por ${porNome || 'utilizador desconhecido'}`;

const declaradoEm = ({ declaracao: d }: Esquemas['ApuramentoDoIva']) =>
  d ? `Entregue em ${porExtenso(d.entregueEm)}, referência ${d.referencia}` : 'Por registar';

function saldoPorExtenso(saldo: string) {
  if (/^-?0+\.0+$/.test(saldo)) return `${emDinheiro(saldo)} MT: nada a favor do Estado nem da empresa`;
  return saldo.startsWith('-')
    ? `${emDinheiro(saldo.slice(1))} MT, a favor da empresa: passa para o mês seguinte`
    : `${emDinheiro(saldo)} MT, a favor do Estado`;
}

/** As contas do saldo, 4437 e 4438, não são linhas: já lá está por extenso. É o que o mapa em CSV também faz. */
const DESCRICOES: Record<string, string> = {
  '4432': 'IVA dedutível',
  '4433': 'IVA liquidado nas vendas',
  '4434': 'Regularizações',
};

function Apuramento({ apuramento: a }: { apuramento: Esquemas['ApuramentoDoIva'] }) {
  const linhas = a.linhas.flatMap((l) => {
    const descricao = DESCRICOES[l.conta.slice(0, 4)];
    const semDocumento = l.conta === '44331' && !l.taxa && !l.base;
    return descricao ? [{ ...l, descricao: semDocumento ? 'IVA das vendas, lançado sem documento' : descricao }] : [];
  });
  const divergencia = linhas.find((l) => l.divergencia)?.divergencia;
  return (
    <>
      <Dados
        linhas={[
          ['IVA liquidado nas vendas', `${emDinheiro(a.liquidado)} MT`],
          ['IVA dedutível', `${emDinheiro(a.dedutivel)} MT`],
          ['Regularizações', `${emDinheiro(a.regularizacoes)} MT`],
          ['Crédito do mês anterior', `${emDinheiro(a.creditoAnterior)} MT`],
          ['Saldo', saldoPorExtenso(a.saldo)],
          ['Apurado', quemEQuando(a)],
          ['Declaração', declaradoEm(a)],
          ['Declaração registada', a.declaracao && quemEQuando(a.declaracao)],
        ]}
      />
      {a.semIvaDasCompras && (
        <p className="aviso">
          Não entra o IVA das compras: o contabilista desconta-o fora do GestPro. Por isso este saldo ainda não é o que se
          entrega ao Estado.
        </p>
      )}
      {linhas.length > 0 && (
        <div className="tabela justa">
          <table aria-label="Linhas do apuramento">
            <thead>
              <tr>
                {['Descrição', 'Conta', 'Taxa', 'Base (MT)', 'IVA (MT)'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {linhas.map((l) => (
                <tr key={`${l.conta} ${l.taxa}`}>
                  <th scope="row">
                    {l.descricao}
                    {/* Aqui, e não numa coluna: num ecrã estreito a última ficava fora de vista. */}
                    {l.divergencia && <small> Divergência: {emDinheiro(l.divergencia)} MT</small>}
                  </th>
                  <td>{l.conta}</td>
                  <td className="numero">{l.taxa && emPercentagem(l.taxa)}</td>
                  <td className="numero">{l.base && emDinheiro(l.base)}</td>
                  <td className="numero">{emDinheiro(l.imposto)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {divergencia && (
        <p className="aviso">
          Há {emDinheiro(divergencia.replace('-', ''))} MT de IVA lançado a {divergencia.startsWith('-') ? 'menos' : 'mais'} do
          que o dos documentos: mostre-o ao contabilista.
        </p>
      )}
      {a.lancamento && <VerLancamento id={a.lancamento} />}
    </>
  );
}

function Fecho({ fecho: f }: { fecho: Esquemas['FechoDoPeriodo'] }) {
  return (
    <>
      <Dados linhas={[['Fechado em', quemEQuando(f)]]} />
      {f.semCustoDasVendas && (
        <p className="aviso">
          É o fecho do IVA e das receitas, não um resultado. Não tem o custo das vendas: os resultados aparecem maiores do
          que são.
        </p>
      )}
      {f.integridadeAceite && (
        <p className="aviso urgente">Fechou-se com documentos que não batiam certo. Motivo: {f.integridadeAceite}</p>
      )}
      <div className="tabela justa">
        <table aria-label="Balancete guardado">
          <caption>Balancete guardado no fecho</caption>
          <thead>
            <tr>
              {['Conta', 'Débitos (MT)', 'Créditos (MT)', 'Saldo acumulado (MT)'].map((nome) => (
                <th key={nome} scope="col">
                  {nome}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {f.balancete.map((c) => (
              <tr key={c.conta}>
                <th scope="row">{c.conta}</th>
                <td className="numero">{emDinheiro(c.debitos)}</td>
                <td className="numero">{emDinheiro(c.creditos)}</td>
                <td className="numero">{emDinheiro(c.saldo)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}
