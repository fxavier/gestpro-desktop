import { useState } from 'react';
import { Campo, Erro, Titulo, useAccao } from './comum';
import { useDescargas } from './contexto';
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
      {completo && <ParaOContabilista key={`csv-${mes}`} mes={mes} />}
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

/** @param fechado o mês já não aceita documentos nem cancelamentos, e o ficheiro não muda */
export function ParaOContabilista({ mes, fechado = false }: { mes: string; fechado?: boolean }) {
  const { documentosDoMes } = useDescargas();
  const { aDecorrer, erro, executar } = useAccao();
  const [ficheiro, setFicheiro] = useState('');
  return (
    <section aria-label="Para o contabilista">
      <p>
        O mês inteiro num ficheiro CSV, que o Excel abre, com uma linha por documento e a base e o IVA de cada taxa. Não é
        o ficheiro oficial da AT e não serve para lho entregar. Os valores vêm positivos, como no
        documento. Para somar o mês, multiplique-os pela coluna efeito: é 1, -1 nas notas de crédito e 0 nos documentos
        cancelados.
      </p>
      {fechado ? (
        <p>Enquanto o mês estiver fechado, os documentos dele não mudam, e este ficheiro também não.</p>
      ) : (
        <p>
          O mês ainda pode mudar, e o ficheiro que já entregou deixa então de estar certo: se emitir um documento com data
          desse mês, se registar uma factura de contingência com data desse mês, ou se cancelar, mesmo noutro mês, uma nota
          de crédito ou de débito dele, que passa a ter efeito 0.
        </p>
      )}
      <Erro erro={erro} />
      {/* Sem `disabled`, que tirava o foco. */}
      <button
        type="button"
        aria-disabled={aDecorrer || undefined}
        onClick={() =>
          !aDecorrer &&
          void executar(async () => {
            setFicheiro('');
            setFicheiro(await documentosDoMes(mes));
          })
        }
      >
        Guardar para o contabilista (CSV)
      </button>
      {aDecorrer && <p role="status">A guardar o ficheiro…</p>}
      {ficheiro && <p role="status">Ficheiro guardado em {ficheiro}</p>}
    </section>
  );
}
