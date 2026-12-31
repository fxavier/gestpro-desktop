import { useQuery } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { Dados, Titulo } from './comum';
import { usePedir, useSessao } from './contexto';
import { com2Casas, emDinheiro } from './dinheiro';
import { dia } from './maputo';
import { Paginas } from './Paginas';
import type { Esquemas } from './servidor';

export const TIPOS: Record<Esquemas['MovimentoDaConta']['tipo'], string> = {
  FATURA: 'Factura',
  FATURA_RECIBO: 'Factura-recibo',
  NOTA_CREDITO: 'Nota de crédito',
  NOTA_DEBITO: 'Nota de débito',
  RECEBIMENTO: 'Recebimento',
  ANULACAO: 'Anulação de recebimento',
  DEVOLUCAO: 'Devolução',
  CANCELAMENTO: 'Cancelamento',
};

export const DOCUMENTOS: Partial<Record<Esquemas['MovimentoDaConta']['tipo'], '/facturas/$id' | '/notas-credito/$id' | '/notas-debito/$id'>> = {
  FATURA: '/facturas/$id',
  FATURA_RECIBO: '/facturas/$id',
  NOTA_CREDITO: '/notas-credito/$id',
  NOTA_DEBITO: '/notas-debito/$id',
};

export function ContaCorrente() {
  const { id } = useParams({ strict: false }) as { id: string };
  return (
    <>
      <Titulo>Conta-corrente</Titulo>
      <QuemE cliente={id} />
      <Paginas<Esquemas['MovimentoDaConta'], Esquemas['ContaCorrente']>
        caminho={`/clientes/${id}/conta-corrente`}
        pesquisavel={false}
        resumo={(conta) => <Resumo conta={conta} />}
        tabela={(movimentos) => (
          <table aria-label="Movimentos da conta">
            <thead>
              <tr>
                {['Data', 'Tipo', 'Documento', 'Débito (MT)', 'Crédito (MT)'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {movimentos.map((m) => {
                const para = DOCUMENTOS[m.tipo];
                return (
                  <tr key={`${m.tipo} ${m.documento}`}>
                    <td>{dia(m.data)}</td>
                    <td>{TIPOS[m.tipo]}</td>
                    <th scope="row">
                      {para ? (
                        <Link to={para} params={{ id: m.documento }}>
                          {m.numero}
                        </Link>
                      ) : (
                        m.numero
                      )}
                    </th>
                    <td className="numero">{emDinheiro(m.debito)}</td>
                    <td className="numero">{emDinheiro(m.credito)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

/** O nome e o NUIT do cliente, para quem os pode ver. */
export function QuemE({ cliente }: { cliente: string }) {
  const pedir = usePedir();
  const { pode } = useSessao();
  const { data } = useQuery({
    queryKey: ['cliente', cliente],
    queryFn: () => pedir<Esquemas['Cliente']>('GET', `/clientes/${cliente}`),
    enabled: pode('clientes:ver'),
  });
  return (
    data && (
      <p>
        {data.nome} — NUIT {data.nuit}
      </p>
    )
  );
}

function Resumo({ conta }: { conta: Esquemas['ContaCorrente'] }) {
  const limite = conta.limiteCredito === undefined ? undefined : com2Casas(conta.limiteCredito);
  const centimos = (valor: string) => BigInt(valor.replace('.', ''));
  return (
    <>
      <Dados
        linhas={[
          ['Em aberto', `${emDinheiro(conta.emAberto)} MT`],
          ['Vencido', `${emDinheiro(conta.vencido)} MT`],
          ['Crédito utilizado', `${emDinheiro(conta.creditoUtilizado)} MT`],
          ['Limite de crédito', limite === undefined ? 'Sem limite' : `${emDinheiro(limite)} MT`],
        ]}
      />
      {limite !== undefined && centimos(conta.creditoUtilizado) > centimos(limite) && (
        <p className="aviso">O crédito utilizado ultrapassa o limite de crédito. O limite só avisa.</p>
      )}
    </>
  );
}
