import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { usePedir, useSessao } from './contexto';
import { diaEHora } from './maputo';
import { Paginas } from './Paginas';
import { MENSAGENS_LIGACAO, type Esquemas } from './servidor';

type Impressao = Esquemas['Impressao'];

const RESULTADOS: Record<NonNullable<Impressao['resultado']>, string> = {
  IMPRESSA: 'Impressa',
  SEM_CONFIRMACAO: 'Sem confirmação: conta como impressa',
  FALHOU: 'Falhou: não conta como via',
};

/** O motivo é o código da ligação nativa ou o que o operador disse. */
const porque = (motivo: string) => (motivo in MENSAGENS_LIGACAO ? MENSAGENS_LIGACAO[motivo as keyof typeof MENSAGENS_LIGACAO] : motivo);

const resultadoDe = ({ formato, resultado }: Impressao) =>
  resultado ? RESULTADOS[resultado] : formato === 'A4' ? 'Entregue' : 'Não se sabe: conta como impressa';

/** O que já saiu de um documento, em talão e em PDF. Só se pede quando se abre. */
export function RegistoDeImpressoes({ caminho }: { caminho: string }) {
  const { porPin } = useSessao();
  const [aberto, setAberto] = useState(false);
  if (porPin) return null;
  return (
    <>
      <p>
        <button type="button" className="secundario" aria-expanded={aberto} onClick={() => setAberto(!aberto)}>
          {aberto ? 'Fechar' : 'Ver'} o registo de impressões
        </button>
      </p>
      {aberto && <Lista caminho={`${caminho}/impressoes`} />}
    </>
  );
}

function Lista({ caminho }: { caminho: string }) {
  const pedir = usePedir();
  const { utilizador, pode } = useSessao();
  const utilizadores = useQuery({
    queryKey: ['utilizadores'],
    queryFn: () => pedir<Esquemas['Utilizador'][]>('GET', '/utilizadores'),
    enabled: pode('admin:ver_utilizadores'),
  }).data;
  const postos = useQuery({
    queryKey: ['postos'],
    queryFn: () => pedir<Esquemas['Postos']>('GET', '/postos'),
    enabled: pode('core_tenancy:ver'),
  }).data;
  const quem = (id: string) => (id === utilizador.id ? utilizador.nome : (utilizadores?.find((u) => u.id === id)?.nome ?? 'Outra pessoa'));
  const onde = (id: string) => postos?.itens.find((p) => p.id === id)?.nome ?? '—';
  return (
    <Paginas<Impressao>
      caminho={caminho}
      pesquisavel={false}
      tabela={(impressoes) => (
        <table aria-label="Registo de impressões">
          <thead>
            <tr>
              {['Pedida em', 'O quê', 'Via', 'Resultado', 'Quem', 'Posto'].map((nome) => (
                <th key={nome} scope="col">
                  {nome}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {impressoes.map((i) => (
              <tr key={i.id}>
                <th scope="row">{diaEHora(i.pedidaEm)}</th>
                <td>{i.formato === 'TALAO' ? 'Talão' : 'PDF'}</td>
                <td>{i.segundaVia ? '2.ª via' : '1.ª via'}</td>
                <td>
                  {resultadoDe(i)}
                  {i.motivo && <small> ({porque(i.motivo)})</small>}
                </td>
                <td>{quem(i.pedidaPor)}</td>
                <td>{onde(i.posto)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    />
  );
}
