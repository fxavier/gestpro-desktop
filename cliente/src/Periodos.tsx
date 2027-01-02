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

/** Estas deixam o formulário aberto: corrige-se ou repete-se. As outras falam do estado do mês, e ele muda com elas. */
const ficaNoFormulario = (falha: unknown) =>
  !(falha instanceof Recusa) || falha.codigo === 'PEDIDO_INVALIDO' || falha.estado >= 500;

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
  const [acto, setActo] = useState<'estornar' | 'declarar' | 'fechar' | 'reabrir'>();
  const [aDecorrer, setADecorrer] = useState(false);
  const [aVerificar, setAVerificar] = useState(false);
  const [erro, setErro] = useState<unknown>(null);
  const [feito, setFeito] = useState('');

  /** Aceite ou recusado, o que se mostra a seguir é o que o servidor disser agora. */
  async function fazer(pedido: () => Promise<unknown>, mensagem: string, noFormulario = false) {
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
    if (falha && noFormulario && ficaNoFormulario(falha)) throw falha;
    if (falha) {
      setActo(undefined);
      setErro(falha);
      return;
    }
    mudarEFocar(() => {
      setActo(undefined);
      setFeito(typeof resultado === 'string' ? `${mensagem} ${resultado}` : mensagem);
    }, '[data-foco="feito"]');
  }
  const accao = (caminho: string, corpo?: unknown) => () => pedir('POST', `/contabilidade/periodos/${mes}${caminho}`, corpo);
  const abrir = (qual: typeof acto) => {
    setErro(null);
    setFeito('');
    setActo(qual);
  };
  const fechar = (foco: string) => mudarEFocar(() => setActo(undefined), `[data-foco="${foco}"]`);

  async function verificar() {
    setAVerificar(true);
    await fazer(() => pedir('GET', '/faturas/integridade'), 'Verificação feita. O que falta para fechar já está actualizado.');
    setAVerificar(false);
  }

  const fecho = useOperacao(`fecho ${mes}`);
  const ficouFechado = fecho.emDuvida && data?.fecho?.id === fecho.id();
  useEffect(() => {
    // A resposta perdeu-se, mas o fecho é o nosso. Com o mesmo id, o fecho depois de uma reabertura não fazia nada.
    if (!ficouFechado) return;
    fecho.recomecar();
    setActo(undefined);
    setFeito(FECHADO);
  });

  const porAcabar = mes >= mesDeHoje();
  const faturacao = useModulos().data?.find((m) => m.codigo === 'FATURACAO')?.estado;
  const comFaturacao = faturacao === 'ACTIVO' || faturacao === 'LEITURA';
  // Uma verificação em falha é a única coisa que se pode aceitar, e só por quem também pode reabrir.
  const falta = data?.impedimentos.some((i) => i.codigo !== 'INTEGRIDADE_FALHADA' || !pode('financas:periodo:reabrir'));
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
                  Registe primeiro as facturas em papel com data deste mês. Depois de apurar, já não se emite nem se
                  regista nenhum documento com data dele, a não ser que se estorne o apuramento.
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
                <BotaoDeGravar razao={razao} disabled={aDecorrer} data-foco="declarar" onClick={() => abrir('declarar')}>
                  Registar a declaração
                </BotaoDeGravar>
              )}
              {data.estado === 'IVA_APURADO' && pode('financas:iva:apurar') && (
                <BotaoDeGravar
                  className="secundario"
                  razao={razao ?? (declaracao && MENSAGENS_ERRO.IVA_JA_DECLARADO)}
                  disabled={aDecorrer}
                  data-foco="estornar"
                  onClick={() => abrir('estornar')}
                >
                  Estornar o apuramento
                </BotaoDeGravar>
              )}
            </div>
            {acto === 'declarar' && data.apuramento && !declaracao && (
              <section aria-label="Registar a declaração">
                <SubTitulo focar>Registar a declaração do IVA de {nome}?</SubTitulo>
                <p>
                  O GestPro não entrega nada à AT: isto só regista que a declaração já foi entregue, por fora.{' '}
                  <strong>É definitivo.</strong> Depois não se altera nem se apaga, o apuramento já não se estorna e o mês,
                  depois de fechado, já não se reabre.
                </p>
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
                      await fazer(accao('/iva/declaracao', { entregueEm, referencia }), 'Declaração registada.', true);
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
            {acto === 'estornar' && data.estado === 'IVA_APURADO' && !declaracao && (
              <section aria-label="Estornar o apuramento">
                <SubTitulo focar>Estornar o apuramento de {nome}?</SubTitulo>
                <p>
                  Desfaz o apuramento com um lançamento contrário, e deixa emitir e registar outra vez documentos com data
                  deste mês. Para o fechar é preciso apurar de novo. Só se estorna o do último mês apurado.
                </p>
                <ComMotivo
                  botao="Confirmar o estorno"
                  razao={razao}
                  voltar={() => fechar('estornar')}
                  enviar={(motivo) => fazer(accao('/iva/estorno', { motivo }), 'Apuramento estornado. O mês voltou a estar aberto.', true)}
                />
              </section>
            )}
          </Seccao>
          <Seccao titulo="Fecho do mês">
            {data.fecho ? <Fecho fecho={data.fecho} /> : !porqueFechado(data) && <p>Este mês não está fechado.</p>}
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
                  razao={razaoComRelogio ?? (falta ? 'Ainda não se pode fechar. Veja em «O que falta para fechar».' : undefined)}
                  disabled={aDecorrer}
                  data-foco="fechar"
                  onClick={() => abrir('fechar')}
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
                  onClick={() => abrir('reabrir')}
                >
                  Reabrir o mês
                </BotaoDeGravar>
              )}
            </div>
            {acto === 'fechar' && data.estado !== 'FECHADO' && (
              <Fechar
                nome={nome}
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
                      const depois = await fecho.fazer(() => pedir<Detalhe>('POST', `/contabilidade/periodos/${mes}/fecho`, corpo));
                      // O servidor devolve o fecho com este id, mesmo que já o tenham desfeito.
                      if (depois.estado !== 'FECHADO') {
                        throw aviso('O seu pedido tinha fechado este mês, mas depois alguém o reabriu. Veja porquê antes de o fechar outra vez.');
                      }
                    },
                    FECHADO,
                    true,
                  )
                }
              />
            )}
            {acto === 'reabrir' && data.fecho && !declaracao && (
              <section aria-label="Reabrir o mês">
                <SubTitulo focar>Reabrir {nome}?</SubTitulo>
                <p>
                  Volta a aceitar recebimentos com data deste mês, e o balancete guardado deixa de valer. O IVA continua
                  apurado: para emitir ou registar documentos com data deste mês é preciso também estornar o apuramento. Só
                  se reabre o último mês fechado.
                </p>
                <ComMotivo
                  botao="Confirmar a reabertura"
                  razao={razao}
                  voltar={() => fechar('reabrir')}
                  enviar={(motivo) => fazer(accao('/reabertura', { motivo }), 'Mês reaberto. O IVA continua apurado.', true)}
                />
              </section>
            )}
          </Seccao>
          {comFaturacao && pode('faturacao:exportar') && (
            <Seccao titulo="Documentos do mês">
              <ParaOContabilista mes={mes} />
            </Seccao>
          )}
        </>
      )}
    </>
  );
}

function Fechar(props: {
  nome: string;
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
    return descricao ? [{ ...l, descricao }] : [];
  });
  const diverge = linhas.some((l) => l.divergencia);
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
          [
            'Declaração',
            a.declaracao
              ? `Entregue em ${porExtenso(a.declaracao.entregueEm)}, referência ${a.declaracao.referencia}`
              : 'Por registar',
          ],
        ]}
      />
      {a.semIvaDasCompras && (
        <p className="aviso">
          Não entra o IVA das compras: o contabilista desconta-o fora do GestPro. Por isso este saldo ainda não é o que se
          entrega ao Estado.
        </p>
      )}
      {linhas.length > 0 && (
        <div className="tabela">
          <table aria-label="Linhas do apuramento">
            <thead>
              <tr>
                {['Descrição', 'Conta', 'Taxa', 'Base (MT)', 'IVA (MT)', ...(diverge ? ['Divergência (MT)'] : [])].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {linhas.map((l) => (
                <tr key={`${l.conta} ${l.taxa}`}>
                  <th scope="row">{l.descricao}</th>
                  <td>{l.conta}</td>
                  <td className="numero">{l.taxa && emPercentagem(l.taxa)}</td>
                  <td className="numero">{l.base && emDinheiro(l.base)}</td>
                  <td className="numero">{emDinheiro(l.imposto)}</td>
                  {diverge && <td className="numero">{l.divergencia && emDinheiro(l.divergencia)}</td>}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {diverge && (
        <p className="aviso">Há uma divergência entre o IVA dos documentos e o que dão a base e a taxa: mostre-a ao contabilista.</p>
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
      <div className="tabela">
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
