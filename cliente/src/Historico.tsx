import { useQuery } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { Titulo } from './comum';
import { DOCUMENTOS, QuemE, TIPOS } from './ContaCorrente';
import { usePedir, useSessao } from './contexto';
import { emDinheiro } from './dinheiro';
import { diaEHora } from './maputo';
import { Paginas } from './Paginas';
import type { Esquemas } from './servidor';

const FACTOS: Record<Esquemas['FactoDoCliente']['tipo'], string> = {
  ...TIPOS,
  COMPENSACAO: 'Compensação',
  ACTIVACAO: 'Activado',
  DESACTIVACAO: 'Desactivado',
};

export function Historico() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const { pode } = useSessao();
  const utilizadores = useQuery({
    queryKey: ['utilizadores'],
    queryFn: () => pedir<Esquemas['Utilizador'][]>('GET', '/utilizadores'),
    enabled: pode('admin:ver_utilizadores'),
  });
  // Sem poder ver os utilizadores não se mostra o autor: um identificador não diz quem foi.
  const autor = (quem?: string) => utilizadores.data?.find((u) => u.id === quem)?.nomeUtilizador;
  return (
    <>
      <Titulo>Histórico do cliente</Titulo>
      <QuemE cliente={id} />
      <Paginas<Esquemas['FactoDoCliente']>
        caminho={`/clientes/${id}/historico`}
        pesquisavel={false}
        tabela={(factos) => (
          <table aria-label="Histórico">
            <thead>
              <tr>
                {['Data', 'Facto', 'Documento', 'Débito (MT)', 'Crédito (MT)', 'Detalhes'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {factos.map((f) => {
                const para = f.tipo in DOCUMENTOS ? DOCUMENTOS[f.tipo as keyof typeof DOCUMENTOS] : undefined;
                return (
                  <tr key={`${f.tipo} ${f.id} ${f.fatura}`}>
                    <td>{diaEHora(f.data)}</td>
                    <td>{FACTOS[f.tipo]}</td>
                    <th scope="row">
                      {para ? (
                        <Link to={para} params={{ id: f.id }}>
                          {f.numero}
                        </Link>
                      ) : (
                        f.numero
                      )}
                    </th>
                    <td className="numero">{f.debito && emDinheiro(f.debito)}</td>
                    <td className="numero">{f.credito && emDinheiro(f.credito)}</td>
                    <td>
                      {f.venda && <div>Venda do POS {f.venda}</div>}
                      {f.valor && (
                        <div>
                          Abateu {emDinheiro(f.valor)} MT à factura {f.fatura}
                        </div>
                      )}
                      {f.motivo && <div>Motivo: {f.motivo}</div>}
                      {autor(f.autor) && <div>Por {autor(f.autor)}</div>}
                    </td>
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
