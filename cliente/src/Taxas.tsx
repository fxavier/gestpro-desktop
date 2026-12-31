import { Espera, Titulo } from './comum';
import { useTaxas } from './consultas';
import { useSessao } from './contexto';
import { emPercentagem } from './dinheiro';
import { CATEGORIAS_IVA } from './iva';
import { Importacao } from './Licenca';
import { dia } from './maputo';

/** O pacote de taxas em uso: de quando é, o que diz, e como se troca. */
export function Taxas() {
  const { pode } = useSessao();
  return (
    <>
      <Titulo>Taxas</Titulo>
      <Tabela />
      {pode('core_tenancy:configurar') && (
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
