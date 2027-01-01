import { useQuery } from '@tanstack/react-query';
import { Espera, Titulo } from './comum';
import { useTaxas } from './consultas';
import { usePedir, useSessao } from './contexto';
import { emPercentagem } from './dinheiro';
import { TIPOS } from './DocumentosDoMes';
import { CATEGORIAS_IVA } from './iva';
import { Importacao } from './Licenca';
import { dia } from './maputo';
import { Paginas } from './Paginas';
import type { Esquemas } from './servidor';

const AFECTADOS = '/taxas/documentos-afectados';

/** O pacote de taxas em uso: de quando é, o que diz, e como se troca. */
export function Taxas() {
  const { pode } = useSessao();
  const { chegaram } = useTaxas(); // ou falharam: antes disso, a tabela empurrava o que fica por baixo
  return (
    <>
      <Titulo>Taxas</Titulo>
      <Tabela />
      {chegaram && pode('core_tenancy:configurar') && (
        <Importacao
          ficheiros={[
            {
              rotulo: 'Importar taxas (ficheiro .taxas)',
              extensao: '.taxas',
              caminho: '/taxas',
              sucesso: 'Taxas aplicadas.',
              ilegivel: 'TAXAS_ILEGIVEIS',
            },
          ]}
        />
      )}
      {chegaram && pode('core_tenancy:ver') && <Afectados />}
    </>
  );
}

/** Só informa: se se corrigem, e como, é com o contabilista. */
function Afectados() {
  const pedir = usePedir();
  // A chave é a da primeira página de Paginas: um só pedido serve o aviso e a lista.
  const { data, error, refetch } = useQuery({
    queryKey: [AFECTADOS, '', 0],
    queryFn: () => pedir<Esquemas['DocumentosAfectados']>('GET', AFECTADOS),
  });
  if (error) return <Espera erro={error} repetir={refetch} />;
  if (!data?.total) return null;
  return (
    <>
      <h2>Documentos afectados</h2>
      <p role="status" className="aviso forte">
        {data.total === 1
          ? 'Há 1 documento com uma taxa que não estava em vigor na data dele. Nada foi alterado: ficou com a taxa antiga. Confirme com o seu contabilista se é preciso corrigir, e como.'
          : `Há ${data.total} documentos com uma taxa que não estava em vigor na data deles. Nada foi alterado: ficaram com a taxa antiga. Confirme com o seu contabilista se é preciso corrigir, e como.`}
      </p>
      <Paginas<Esquemas['DocumentoAfectado']>
        key={data.total} // Outro total é outra lista: a página em que se estava pode já não existir.
        caminho={AFECTADOS}
        pesquisavel={false}
        tabela={(documentos) => (
          <table aria-label="Documentos afectados">
            <thead>
              <tr>
                {['Data', 'Tipo', 'Número', 'Taxas'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {documentos.map((d) => (
                <tr key={d.id}>
                  <td>{dia(d.dataEmissao)}</td>
                  <td>{TIPOS[d.tipo]}</td>
                  <th scope="row">{d.numero}</th>
                  <td>
                    {d.taxas.map((t) => (
                      <div key={t.usada}>
                        {emPercentagem(t.usada)} (em vigor: {t.emVigor ? emPercentagem(t.emVigor) : 'por confirmar'})
                      </div>
                    ))}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

function Tabela() {
  const { taxas, erro, repetir } = useTaxas();
  if (!taxas) return <Espera erro={erro} repetir={repetir} />;
  const dias = Math.max(0, Math.floor((Date.now() - Date.parse(taxas.emitidoEm)) / 86_400_000));
  const umAnoDepois = new Date(taxas.emitidoEm);
  umAnoDepois.setUTCFullYear(umAnoDepois.getUTCFullYear() + 1);
  return (
    <>
      {Date.now() >= umAnoDepois.getTime() && (
        <p className="aviso forte">
          Estas taxas foram emitidas há mais de 12 meses. Pode continuar a trabalhar, mas confirme connosco se há um
          pacote mais recente.
        </p>
      )}
      <dl>
        {[
          ['Pacote', taxas.numero || 'As que vêm com o programa'],
          ['Emitido em', dia(taxas.emitidoEm)],
          ['Idade', dias === 1 ? '1 dia' : `${dias} dias`],
        ].map(([termo, valor]) => (
          <div key={termo}>
            <dt>{termo}</dt>
            <dd>{valor}</dd>
          </div>
        ))}
      </dl>
      <h2>IVA</h2>
      <table>
        <thead>
          <tr>
            <th scope="col">Categoria</th>
            <th scope="col">Taxa</th>
            <th scope="col">Desde</th>
            <th scope="col">Até</th>
          </tr>
        </thead>
        <tbody>
          {taxas.iva.map((t) => (
            <tr key={t.categoria + t.desde}>
              <th scope="row">{CATEGORIAS_IVA[t.categoria]}</th>
              <td>{emPercentagem(t.taxa)}</td>
              <td>{dia(t.desde)}</td>
              <td>{t.ate ? dia(t.ate) : 'Sem fim marcado'}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  );
}
