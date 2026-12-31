import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { aviso, BotaoDeGravar, Campo, Espera, Formulario } from './comum';
import { useIndisponivel, useOferece } from './consultas';
import { usePedir, useSessao } from './contexto';
import { emCentimos, emDinheiro } from './dinheiro';
import { diaEHora } from './maputo';
import { useGaveta } from './Impressao';
import { EscolhaDeSessao, MEIOS, NovoRecebimento } from './Meios';
import { CONSUMIDOR_FINAL, Recusa, type Esquemas } from './servidor';

/** Só nestes meios se dá por recebido um dinheiro que pode nunca chegar. */
const PODE_FALHAR: Esquemas['Recebimento']['meio'][] = ['CHEQUE', 'TRANSFERENCIA'];

function explicar(falha: unknown) {
  if (!(falha instanceof Recusa) || falha.codigo !== 'CLIENTE_TECNICO') return falha;
  return aviso(
    'Esta factura é do Consumidor Final, que não pode ficar a dever: o recebimento não se anula. Se foi engano, corrija com uma nota de crédito. Um cheque sem cobertura cobra-se fora do GestPro.',
  );
}

export function useRecebimentos(fatura: string) {
  const pedir = usePedir();
  const { pode } = useSessao();
  return useQuery({
    queryKey: ['recebimentos', fatura],
    queryFn: () => pedir<Esquemas['Recebimentos']>('GET', `/faturas/${fatura}/recebimentos`),
    enabled: pode('faturacao:leitura'),
  });
}

export function Recebimentos({ fatura }: { fatura: Esquemas['Fatura'] }) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { pode } = useSessao();
  const oferece = useOferece('FATURACAO');
  const abrirGaveta = useGaveta();
  const razao = useIndisponivel('gravar', 'FATURACAO');
  const [aReceber, setAReceber] = useState(false);
  const [aAnular, setAAnular] = useState<Esquemas['Recebimento']>();
  const [feito, setFeito] = useState('');
  const { data, error, refetch } = useRecebimentos(fatura.id);
  const gere = oferece('faturacao:fatura:gerir') && fatura.cliente !== CONSUMIDOR_FINAL;
  const emAberto = BigInt(fatura.emAberto.replace('.', '')) > 0n;
  if (!pode('faturacao:leitura')) return null;
  return (
    <section aria-label="Recebimentos">
      <h2>Recebimentos</h2>
      {oferece('faturacao:fatura:pagar') && emAberto && !aReceber && (
        <BotaoDeGravar
          razao={razao}
          onClick={() => {
            setFeito('');
            setAReceber(true);
          }}
        >
          Receber
        </BotaoDeGravar>
      )}
      {aReceber && emAberto && (
        <NovoRecebimento
          caminho={`/faturas/${fatura.id}/recebimentos`}
          valor={fatura.emAberto}
          fatura={fatura.id}
          fechar={() => setAReceber(false)}
          feito={() => {
            setAReceber(false);
            setFeito('Recebimento registado.');
          }}
        />
      )}
      {/* A lista chega depois: fica por baixo, para não empurrar «Receber». */}
      {feito && <p role="status">{feito}</p>}
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : data.itens.length === 0 ? (
        <p>Ainda não há recebimentos.</p>
      ) : (
        <div className="tabela">
          <table aria-label="Recebimentos">
            <thead>
              <tr>
                <th scope="col">Data</th>
                <th scope="col">Meio</th>
                <th scope="col">Valor (MT)</th>
                <th scope="col">Situação</th>
                {gere && <th scope="col">Acções</th>}
              </tr>
            </thead>
            <tbody>
              {data.itens.map((r) => (
                <tr key={r.id}>
                  <th scope="row">{diaEHora(r.recebidoEm)}</th>
                  <td>{MEIOS[r.meio]}</td>
                  <td className="numero">{emDinheiro(r.valor)}</td>
                  <td>{r.anulado ? `Anulado${r.naoCobrado ? ', não foi cobrado' : ''}: ${r.motivoAnulacao ?? ''}` : 'Registado'}</td>
                  {gere && (
                    <td>
                      {!r.anulado && (
                        <BotaoDeGravar
                          className="secundario"
                          razao={razao}
                          aria-label={`Anular recebimento de ${emDinheiro(r.valor)} MT, ${diaEHora(r.recebidoEm)}`}
                          onClick={() => {
                            setFeito('');
                            setAAnular(r);
                          }}
                        >
                          Anular
                        </BotaoDeGravar>
                      )}
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {aAnular && (
        <Formulario
          key={aAnular.id}
          botao="Confirmar anulação"
          indisponivel={razao}
          desistir={{ botao: 'Fechar', aoDesistir: () => setAAnular(undefined) }}
          enviar={async (dados) => {
            const anulado = await pedir<Esquemas['Recebimento']>('POST', `/recebimentos/${aAnular.id}/anulacao`, {
              motivo: dados('motivo').trim(),
              ...(dados('sessaoCaixa') && { sessaoCaixa: dados('sessaoCaixa') }),
              ...(dados('naoCobrado') && { naoCobrado: true }),
            }).catch((falha: unknown) => {
              throw explicar(falha);
            });
            abrirGaveta(anulado.abrirGaveta, `anulação ${aAnular.id}`);
            setAAnular(undefined);
            setFeito('Recebimento anulado.');
            await consultas.invalidateQueries();
          }}
        >
          <Campo rotulo="Motivo da anulação" name="motivo" maxLength={500} ajuda="Pelo menos 5 caracteres." />
          {PODE_FALHAR.includes(aAnular.meio) && (
            <>
              <label className="opcao">
                <input type="checkbox" name="naoCobrado" />
                O dinheiro nunca chegou a entrar: o cheque voltou ou a transferência falhou
              </label>
              <p>
                Depois de anular, ficam em aberto{' '}
                {emDinheiro((emCentimos(fatura.emAberto) ?? 0n) + (emCentimos(aAnular.valor) ?? 0n))} MT nesta
                factura. Se já devolveu dinheiro por uma nota de crédito, esse valor também fica em dívida, porque o cliente
                o recebeu sem ter pago; nesse caso, só se anula com a opção marcada.
              </p>
            </>
          )}
          {aAnular.meio === 'DINHEIRO' && (pode('caixa:leitura') ? <EscolhaDeSessao /> : <p className="aviso">O dinheiro sai de um caixa aberto, que não pode consultar.</p>)}
        </Formulario>
      )}
    </section>
  );
}
