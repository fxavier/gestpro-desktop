import { useState } from 'react';
import { Campo, Titulo } from './comum';
import { emDinheiro, emPercentagem } from './dinheiro';
import { dia, paraCampo } from './maputo';
import { Paginas } from './Paginas';
import type { Esquemas } from './servidor';

export const TIPOS: Record<Esquemas['DocumentoDoMes']['tipo'], string> = {
  FATURA: 'Factura',
  FATURA_RECIBO: 'Factura-recibo',
  NOTA_CREDITO: 'Nota de crédito',
  NOTA_DEBITO: 'Nota de débito',
};

export function DocumentosDoMes() {
  const [mes, setMes] = useState(() => paraCampo(new Date().toISOString()).slice(0, 7));
  const completo = /^20\d\d-(0[1-9]|1[0-2])$/.test(mes);
  return (
    <>
      <Titulo>Documentos do mês</Titulo>
      <p>Para conferir os documentos emitidos. O ficheiro mensal para a AT ainda não se produz.</p>
      <Campo rotulo="Mês" type="month" value={mes} onChange={(e) => setMes(e.target.value)} />
      {!completo ? (
        <p role="status">Indique o mês (AAAA-MM).</p>
      ) : (
        <Paginas<Esquemas['DocumentoDoMes']>
          key={mes}
          caminho={`/faturacao/documentos-do-mes?mes=${mes}`}
          pesquisavel={false}
          tabela={(documentos) => (
            <table aria-label="Documentos do mês">
              <thead>
                <tr>
                  {['Data', 'Tipo', 'Número', 'Refere', 'Cliente', 'NUIT', 'Subtotal (MT)', 'IVA (MT)', 'Total (MT)', 'Base e IVA por taxa', 'Situação'].map(
                    (nome) => (
                      <th key={nome} scope="col">
                        {nome}
                      </th>
                    ),
                  )}
                </tr>
              </thead>
              <tbody>
                {documentos.map((d) => (
                  <tr key={d.id}>
                    <td>{dia(d.dataEmissao)}</td>
                    <td>{TIPOS[d.tipo]}</td>
                    <th scope="row">
                      {d.numero}
                      {d.contingencia && <small> (Contingência)</small>}
                    </th>
                    <td>{d.refere}</td>
                    <td>{d.clienteNome}</td>
                    <td>{d.clienteNuit}</td>
                    <td className="numero">{emDinheiro(d.subtotal)}</td>
                    <td className="numero">{emDinheiro(d.ivaTotal)}</td>
                    <td className="numero">{emDinheiro(d.total)}</td>
                    <td>
                      {d.bases.map((b) => (
                        <div key={b.taxaIva}>
                          {emPercentagem(b.taxaIva)}: {emDinheiro(b.base)} + {emDinheiro(b.iva)}
                        </div>
                      ))}
                    </td>
                    <td>{d.cancelado ? `Cancelado${d.canceladoEm ? ` em ${dia(d.canceladoEm)}` : ''}` : 'Emitido'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        />
      )}
    </>
  );
}
