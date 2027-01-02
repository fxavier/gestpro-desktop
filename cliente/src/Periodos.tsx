import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useId, type ReactNode } from 'react';
import { Campo, Dados, Erro, Espera, Formulario, Titulo } from './comum';
import { VerLancamento } from './Contabilidade';
import { usePedir } from './contexto';
import { emDinheiro, emPercentagem } from './dinheiro';
import { recusaDoCampo } from './formularios';
import { diaEHora, mesPorExtenso, paraCampo, porExtenso } from './maputo';
import type { Esquemas } from './servidor';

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
          <Campo rotulo="Mês" name="mes" type="month" defaultValue={paraCampo(new Date().toISOString()).slice(0, 7)} />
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

function DetalheDoMes({ mes }: { mes: string }) {
  const pedir = usePedir();
  const { data, error, refetch } = useQuery({
    queryKey: ['periodos', mes],
    queryFn: () => pedir<Detalhe>('GET', `/contabilidade/periodos/${mes}`),
  });
  return (
    <>
      <Titulo>{tituloDoMes(mes)}</Titulo>
      <p>
        <Link to="/periodos">Ver todos os meses</Link>
      </p>
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          <Erro erro={error} semFoco />
          <Dados linhas={[['Estado', <strong>{ESTADOS[data.estado]}</strong>]]} />
          {porqueFechado(data) && <p className="aviso">{porqueFechado(data)}</p>}
          <Seccao titulo="Apuramento do IVA">
            {data.apuramento ? <Apuramento apuramento={data.apuramento} /> : <p>O IVA deste mês não está apurado.</p>}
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
          </Seccao>
        </>
      )}
    </>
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
