import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { BotaoDeGravar, Campo, Dados, Escolha, Espera, Titulo } from './comum';
import { Cabecalhos, ComMotivo, escrito, Indicadores, naoFutura, useMudar } from './compras';
import { useIndisponivel } from './consultas';
import { VerLancamento } from './Contabilidade';
import { usePedir, useSessao } from './contexto';
import { emDinheiro, emPercentagem } from './dinheiro';
import { EscolhaDeFornecedor } from './Escolhas';
import { FormularioDeDocumento } from './FormularioDeDocumento';
import { opcionais, recusaDoCampo } from './formularios';
import { useGaveta } from './Impressao';
import { dia, diaEHora, paraCampo } from './maputo';
import { CamposDoMeio, MEIOS, meioDoPedido } from './Meios';
import { NovaContaAPagar, TIPOS_DE_AQUISICAO } from './NovaContaAPagar';
import { decimalDe, useOperacao } from './operacao';
import { comFiltros, Paginas } from './Paginas';
import type { Esquemas } from './servidor';

type Conta = Esquemas['ContaAPagar'];

const SITUACOES: Record<Conta['situacao'], string> = {
  ABERTA: 'Por pagar',
  PARCIALMENTE_PAGA: 'Paga em parte',
  VENCIDA: 'Vencida',
  PAGA: 'Paga',
  CANCELADA: 'Cancelada',
};

export function ContasAPagar() {
  const { pode } = useSessao();
  const razao = useIndisponivel('emitir', 'NUCLEO');
  const [aCriar, setACriar] = useState(false);
  const [situacao, setSituacao] = useState('');
  const [fornecedor, setFornecedor] = useState<Esquemas['Fornecedor']>();
  const [venceDesde, setVenceDesde] = useState('');
  const [venceAte, setVenceAte] = useState('');
  const caminho = comFiltros('/contas-a-pagar', { situacao, fornecedor: fornecedor?.id, venceDesde, venceAte });
  return (
    <>
      <Titulo>Contas a pagar</Titulo>
      <p>
        <Link to="/contas-a-pagar/antiguidade">Ver por antiguidade</Link>
      </p>
      {pode('compras:conta-pagar:criar') && (
        <>
          {razao && <p className="aviso">{razao}</p>}
          <BotaoDeGravar razao={razao} onClick={() => setACriar(true)}>
            Nova conta a pagar
          </BotaoDeGravar>
        </>
      )}
      {aCriar && <NovaContaAPagar fechar={() => setACriar(false)} />}
      <section aria-label="Filtros">
        <Escolha rotulo="Situação" value={situacao} onChange={(e) => setSituacao(e.target.value)}>
          <option value="">Todas</option>
          {Object.entries(SITUACOES).map(([valor, nome]) => (
            <option key={valor} value={valor}>
              {nome}
            </option>
          ))}
        </Escolha>
        <EscolhaDeFornecedor rotulo="Pesquisar fornecedor" fornecedor={fornecedor} escolher={setFornecedor} desactivados />
        <Campo rotulo="Vence desde" type="date" value={venceDesde} onChange={(e) => setVenceDesde(e.target.value)} />
        <Campo rotulo="Vence até" type="date" value={venceAte} onChange={(e) => setVenceAte(e.target.value)} />
      </section>
      <Paginas<Esquemas['ResumoDaContaAPagar'], Esquemas['PaginaContasAPagar']>
        key={caminho}
        caminho={caminho}
        resumo={({ indicadores: i }) => (
          <Indicadores
            titulo="Todas as contas"
            linhas={[
              ['Contas', i.total],
              ['Em dívida', `${emDinheiro(i.emDivida)} MT`],
              ['Vencidas', i.vencidas],
              ['Pagas', i.liquidadas],
            ]}
          />
        )}
        tabela={(contas) => (
          <table aria-label="Contas a pagar">
            <Cabecalhos nomes={['Número', 'Fornecedor', 'Descrição', 'Factura', 'Vence em', 'Valor (MT)', 'Em falta (MT)', 'Situação']} />
            <tbody>
              {contas.map((c) => (
                <tr key={c.id}>
                  <th scope="row">
                    <Link to="/contas-a-pagar/$id" params={{ id: c.id }}>
                      {c.numero}
                    </Link>
                  </th>
                  <td>{c.fornecedorNome}</td>
                  <td>{c.descricao}</td>
                  <td>{c.documento}</td>
                  <td>{dia(c.venceEm)}</td>
                  <td className="numero">{emDinheiro(c.valor)}</td>
                  <td className="numero">{emDinheiro(c.emFalta)}</td>
                  <td>{SITUACOES[c.situacao]}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

export function AntiguidadeDasContas() {
  const pedir = usePedir();
  const { data, error, refetch } = useQuery({
    queryKey: ['antiguidade-das-contas'],
    queryFn: () => pedir<Esquemas['AntiguidadeDoFornecedor'][]>('GET', '/contas-a-pagar/antiguidade'),
  });
  return (
    <>
      <Titulo>Antiguidade das contas a pagar</Titulo>
      <p>O que está em falta, em MT, pelos dias que passaram do vencimento.</p>
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : data.length === 0 ? (
        <p role="status">Não há nada em dívida.</p>
      ) : (
        <div className="tabela">
          <table aria-label="Antiguidade das contas a pagar">
            <Cabecalhos nomes={['Fornecedor', 'Por vencer', '1 a 30 dias', '31 a 60 dias', '61 a 90 dias', 'Mais de 90 dias', 'Total']} />
            <tbody>
              {data.map((f) => (
                <tr key={f.fornecedor}>
                  <th scope="row">{f.nome}</th>
                  {[f.corrente, f.de1a30, f.de31a60, f.de61a90, f.mais90, f.total].map((valor, i) => (
                    <td key={i} className="numero">
                      {emDinheiro(valor)}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <p>
        <Link to="/contas-a-pagar">Ver as contas a pagar</Link>
      </p>
    </>
  );
}

/** O lançamento ficou noutro mês, porque o do documento já não aceitava. */
const lancadaNoutroMes = (c: Conta) =>
  paraCampo(c.lancadaEm).slice(0, 7) !== paraCampo(c.documento?.data ?? c.emitidaEm).slice(0, 7);

export function ContaAPagar() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const mudar = useMudar('conta-a-pagar');
  const { pode } = useSessao();
  const paraPagar = useIndisponivel('emitir', 'NUCLEO');
  const paraCancelar = useIndisponivel('gravar');
  const [acto, setActo] = useState<'pagar' | 'cancelar'>();
  const [feito, setFeito] = useState('');
  const { data: c, error, refetch } = useQuery({
    queryKey: ['conta-a-pagar', id],
    queryFn: () => pedir<Conta>('GET', `/contas-a-pagar/${id}`),
  });
  if (!c) return <Espera erro={error} repetir={refetch} />;
  const porPagar = c.situacao !== 'PAGA' && c.situacao !== 'CANCELADA';
  const paga = porPagar && pode('compras:pagamento:registar');
  const cancela = porPagar && !c.recepcao && c.pagamentos.length === 0 && pode('compras:conta-pagar:cancelar');
  const abrir = (qual: typeof acto) => {
    setFeito('');
    setActo(qual);
  };
  const terminar = (mensagem: string) => {
    setActo(undefined);
    setFeito(mensagem);
  };
  return (
    <>
      <Titulo key={c.id}>Conta a pagar {c.numero}</Titulo>
      {feito && <p role="status">{feito}</p>}
      {lancadaNoutroMes(c) && (
        <p className="aviso">
          Lançada em {dia(c.lancadaEm)}, e não na data da factura: o mês do documento já não aceitava lançamentos.
        </p>
      )}
      {c.recepcao && <p>Nasceu de uma recepção de mercadoria: paga-se, mas não se cancela.</p>}
      <Dados
        linhas={[
          ['Fornecedor', c.fornecedorNome],
          ['NUIT', c.fornecedorNuit],
          ['Descrição', c.descricao],
          [
            'Pedido de compra',
            // Com Compras desligado o servidor tira a permissão: fica só o número.
            c.pedido &&
              (pode('compras:ver') ? (
                <Link to="/compras/pedidos/$id" params={{ id: c.pedido.id }}>
                  {c.pedido.numero}
                </Link>
              ) : (
                c.pedido.numero
              )),
          ],
          ['Factura', c.documento && `${c.documento.numero}, de ${dia(c.documento.data)}`],
          ['Emissão', dia(c.emitidaEm)],
          ['Vence em', dia(c.venceEm)],
          ['Conta debitada', c.contaDebito],
          ['Tipo de aquisição', c.tipoAquisicao && TIPOS_DE_AQUISICAO[c.tipoAquisicao]],
          ['Observações', c.observacoes],
          ['Situação', SITUACOES[c.situacao]],
          ['Cancelada', c.cancelamento && `${diaEHora(c.cancelamento.em)}, por ${c.cancelamento.porNome}: ${c.cancelamento.motivo}`],
        ]}
      />
      {c.ivaPorTaxa.length > 0 && (
        <div className="tabela">
          <table aria-label="IVA por taxa">
            <Cabecalhos nomes={['Taxa', 'Base (MT)', 'IVA (MT)']} />
            <tbody>
              {c.ivaPorTaxa.map((l) => (
                <tr key={l.taxa}>
                  <th scope="row">{emPercentagem(l.taxa)}</th>
                  <td className="numero">{emDinheiro(l.base)}</td>
                  <td className="numero">{emDinheiro(l.iva)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <Dados
        linhas={[
          ['IVA separado', c.iva && `${emDinheiro(c.iva)} MT`],
          ['Valor total', `${emDinheiro(c.valor)} MT`],
          ['Pago', `${emDinheiro(c.pago)} MT`],
          ['Em falta', `${emDinheiro(c.emFalta)} MT`],
        ]}
      />
      <VerLancamento id={c.lancamento} />
      {(paga || cancela) && (
        <>
          {(paraPagar || paraCancelar) && <p className="aviso">{paraCancelar ?? paraPagar}</p>}
          <div className="accoes">
            {paga && (
              <BotaoDeGravar razao={paraPagar} onClick={() => abrir('pagar')}>
                Pagar
              </BotaoDeGravar>
            )}
            {cancela && (
              <BotaoDeGravar className="secundario" razao={paraCancelar} onClick={() => abrir('cancelar')}>
                Cancelar conta
              </BotaoDeGravar>
            )}
          </div>
        </>
      )}
      {/* Abertos, ficam até se fecharem: se outro Posto pagou primeiro, é aqui que se lê a recusa. */}
      {acto === 'pagar' && <Pagar conta={c} fechar={() => setActo(undefined)} feito={terminar} />}
      {acto === 'cancelar' && (
        <ComMotivo
          rotulo="Motivo do cancelamento"
          botao="Confirmar cancelamento"
          razao={paraCancelar}
          nota={<p>O lançamento estorna-se com a data de hoje.</p>}
          fechar={() => setActo(undefined)}
          enviar={async (motivo) => {
            await mudar<Conta>('POST', `/contas-a-pagar/${c.id}/cancelamento`, { motivo });
            terminar('Conta cancelada.');
          }}
        />
      )}
      <h2>Pagamentos</h2>
      {c.pagamentos.length === 0 ? (
        <p>Ainda não há pagamentos.</p>
      ) : (
        <div className="tabela">
          <table aria-label="Pagamentos">
            <Cabecalhos nomes={['Número', 'Data', 'Meio', 'Pago por', 'Referência', 'Observações', 'Valor (MT)']} />
            <tbody>
              {c.pagamentos.map((p) => (
                <tr key={p.id}>
                  <th scope="row">{p.numero}</th>
                  <td>{diaEHora(p.pagoEm)}</td>
                  <td>{MEIOS[p.meio]}</td>
                  <td>{p.porNome}</td>
                  <td>{p.referencia}</td>
                  <td>{p.observacoes}</td>
                  <td className="numero">{emDinheiro(p.valor)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}

function Pagar({ conta, fechar, feito }: { conta: Conta; fechar: () => void; feito: (mensagem: string) => void }) {
  const caminho = `/contas-a-pagar/${conta.id}/pagamentos`;
  const pedir = usePedir();
  const consultas = useQueryClient();
  const operacao = useOperacao(caminho);
  const abrirGaveta = useGaveta();
  const razao = useIndisponivel('emitir', 'NUCLEO');
  const [aoAbrir] = useState(() => paraCampo(operacao.guardado || new Date().toISOString()));
  return (
    <section aria-label="Pagar">
      <h2>Pagar</h2>
      <FormularioDeDocumento<Esquemas['NovoPagamentoAoFornecedor']>
        botao="Rever o pagamento"
        pergunta="Registar este pagamento?"
        confirmar="Confirmar e pagar"
        duvida="Não se sabe se o pagamento ficou registado. Pode confirmar outra vez sem risco: o servidor não paga duas vezes."
        razao={razao}
        operacao={operacao}
        fechar={fechar}
        montar={(dados) => {
          const valor = decimalDe(dados, 'valor');
          if (!valor) throw recusaDoCampo('valor', 'Indique o valor.');
          const pagoEm = operacao.instante(dados('pagoEm'));
          if (!pagoEm) throw recusaDoCampo('pagoEm', 'Indique a data e a hora.');
          naoFutura('pagoEm', pagoEm);
          return { id: operacao.id(), valor, pagoEm, ...meioDoPedido(dados), ...opcionais(dados, 'referencia', 'observacoes') };
        }}
        resumo={(pedido) => (
          <p>
            Pagar {escrito(pedido.valor)} MT a {conta.fornecedorNome}, por {MEIOS[pedido.meio]}, com data de{' '}
            {diaEHora(pedido.pagoEm)}. Depois de registado, não se pode anular.
          </p>
        )}
        enviar={async (pedido) => {
          try {
            const { pagamento, abrirGaveta: impulso } = await operacao.fazer(() =>
              pedir<Esquemas['PagamentoAoFornecedorFeito']>('POST', caminho, pedido),
            );
            abrirGaveta(impulso, pedido.id);
            feito(`Pagamento ${pagamento.numero} registado.`);
          } finally {
            await consultas.invalidateQueries();
          }
        }}
      >
        <Campo rotulo="Valor (MT)" name="valor" inputMode="decimal" defaultValue={conta.emFalta.replace('.', ',')} />
        <Campo
          rotulo="Data do pagamento (hora de Maputo)"
          name="pagoEm"
          type="datetime-local"
          defaultValue={aoAbrir}
          ajuda="Nem futura, nem anterior à emissão."
        />
        <CamposDoMeio />
        <Campo rotulo="Referência" name="referencia" maxLength={200} ajuda="O número da transferência ou do cheque, por exemplo." />
        <Campo rotulo="Observações" name="observacoes" maxLength={2000} />
      </FormularioDeDocumento>
    </section>
  );
}
