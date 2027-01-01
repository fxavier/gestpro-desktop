import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { Campo, Dados, Espera, Titulo } from './comum';
import { usePedir, useSessao } from './contexto';
import { emDinheiro } from './dinheiro';
import { dia, diaMais } from './maputo';
import { Paginas } from './Paginas';
import type { Esquemas } from './servidor';

/** O contrato só aceita anos de quatro algarismos; um campo a meio de se escrever vem vazio. */
const DIA = /^\d{4}-\d\d-\d\d$/;

interface Periodo {
  de: string;
  ate: string;
}

/** O período vem no endereço quando se volta de uma conta; pelo menu, é o mês corrente, mesmo a partir daí. */
export function Balancete() {
  const pedido = useParams({ strict: false }) as Partial<Periodo>;
  return <BalanceteDe key={`${pedido.de} ${pedido.ate}`} pedido={pedido} />;
}

function BalanceteDe({ pedido }: { pedido: Partial<Periodo> }) {
  const [{ de, ate }, mudar] = useState(() => {
    const hoje = diaMais(new Date().toISOString(), 0);
    return { de: pedido.de ?? `${hoje.slice(0, 7)}-01`, ate: pedido.ate ?? hoje };
  });
  const erro = !DIA.test(de) || !DIA.test(ate) ? 'Indique os dois dias.' : de > ate ? 'O primeiro dia não pode ser depois do último.' : undefined;
  return (
    <>
      <Titulo>Balancete</Titulo>
      <p>
        O movimento e o saldo de cada conta. O custo das vendas ainda não se lança: os resultados aparecem maiores do que
        são.
      </p>
      <Campo rotulo="De" type="date" value={de} onChange={(e) => mudar({ de: e.target.value, ate })} />
      <Campo rotulo="Até" type="date" value={ate} onChange={(e) => mudar({ de, ate: e.target.value })} />
      {erro ? <p role="status">{erro}</p> : <ContasDoPeriodo de={de} ate={ate} />}
    </>
  );
}

function ContasDoPeriodo({ de, ate }: Periodo) {
  const pedir = usePedir();
  const { pode } = useSessao();
  const { data, error, refetch } = useQuery({
    queryKey: ['balancete', de, ate],
    queryFn: () => pedir<Esquemas['Balancete']>('GET', `/contabilidade/balancete?de=${de}&ate=${ate}`),
    placeholderData: keepPreviousData,
  });
  if (!data || error) return <Espera erro={error} repetir={refetch} />;
  if (!data.contas.length) return <p role="status">Não há movimentos até ao fim deste período.</p>;
  return (
    <div className="tabela">
      <table aria-label="Balancete">
        <thead>
          <tr>
            {['Conta', 'Saldo anterior (MT)', 'Débitos (MT)', 'Créditos (MT)', 'Saldo (MT)'].map((nome) => (
              <th key={nome} scope="col">
                {nome}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {data.contas.map((c) => (
            <tr key={c.codigo}>
              <th scope="row">
                {pode('financas:ver') ? (
                  <Link to="/balancete/$de/$ate/$codigo" params={{ de, ate, codigo: c.codigo }}>
                    {c.codigo} {c.nome}
                  </Link>
                ) : (
                  `${c.codigo} ${c.nome}`
                )}
              </th>
              <td className="numero">{emDinheiro(c.saldoAnterior)}</td>
              <td className="numero">{emDinheiro(c.debitos)}</td>
              <td className="numero">{emDinheiro(c.creditos)}</td>
              <td className="numero">{emDinheiro(c.saldoActual)}</td>
            </tr>
          ))}
        </tbody>
        <tfoot>
          <tr>
            <th scope="row">Totais</th>
            <td />
            <td className="numero">{emDinheiro(data.totalDebitos)}</td>
            <td className="numero">{emDinheiro(data.totalCreditos)}</td>
            <td />
          </tr>
        </tfoot>
      </table>
    </div>
  );
}

const porExtenso = (data: string) => dia(`${data}T12:00:00Z`);

export function LancamentosDaConta() {
  const { codigo, de, ate } = useParams({ strict: false }) as Periodo & { codigo: string };
  return (
    <>
      <Titulo>Conta {codigo}</Titulo>
      <p>
        O que se lançou de {porExtenso(de)} a {porExtenso(ate)}.{' '}
        <Link to="/balancete/$de/$ate" params={{ de, ate }}>
          Voltar ao balancete
        </Link>
      </p>
      <Paginas<Esquemas['LancamentoDaConta']>
        caminho={`/contabilidade/contas/${encodeURIComponent(codigo)}/lancamentos?de=${de}&ate=${ate}`}
        pesquisavel={false}
        tabela={(linhas) => (
          <table aria-label={`Lançamentos da conta ${codigo}`}>
            <thead>
              <tr>
                {['Lançamento', 'Data', 'Descrição', 'Débito (MT)', 'Crédito (MT)'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {linhas.map((l, i) => (
                // O mesmo lançamento pode ter duas partidas desta conta.
                <tr key={`${l.lancamento} ${i}`}>
                  <th scope="row">
                    <Link to="/lancamentos/$id" params={{ id: l.lancamento }}>
                      {l.diario} {l.periodo}/{l.numero}
                    </Link>
                  </th>
                  <td>{dia(l.data)}</td>
                  <td>{l.historico}</td>
                  <td className="numero">{l.lado === 'DEBITO' && emDinheiro(l.valor)}</td>
                  <td className="numero">{l.lado === 'CREDITO' && emDinheiro(l.valor)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

/** De um documento para o que ele lançou na contabilidade. */
export function VerLancamento({ id }: { id: string }) {
  const { pode, porPin } = useSessao();
  if (porPin || !pode('financas:ver')) return null;
  return (
    <p>
      <Link to="/lancamentos/$id" params={{ id }}>
        Ver o lançamento
      </Link>
    </p>
  );
}

export function Lancamento() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const { data: l, error, refetch } = useQuery({
    queryKey: ['lancamento', id],
    queryFn: () => pedir<Esquemas['Lancamento']>('GET', `/contabilidade/lancamentos/${id}`),
  });
  if (!l) return <Espera erro={error} repetir={refetch} />;
  return (
    <>
      <Titulo key={l.id}>
        Lançamento {l.diario} {l.periodo}/{l.numero}
      </Titulo>
      <Dados
        linhas={[
          ['Data', dia(l.data)],
          ['Histórico', l.historico],
          ['Total', `${emDinheiro(l.valorTotal)} MT`],
        ]}
      />
      <div className="tabela">
        <table aria-label="Partidas">
          <thead>
            <tr>
              {['Conta', 'Descrição', 'Débito (MT)', 'Crédito (MT)'].map((nome) => (
                <th key={nome} scope="col">
                  {nome}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {l.partidas.map((p, i) => (
              // As partidas de um lançamento não mudam nem se reordenam.
              <tr key={i}>
                <th scope="row">
                  {p.conta} {p.nomeDaConta}
                </th>
                <td>{p.historico}</td>
                <td className="numero">{p.lado === 'DEBITO' && emDinheiro(p.valor)}</td>
                <td className="numero">{p.lado === 'CREDITO' && emDinheiro(p.valor)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}
