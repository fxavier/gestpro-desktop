import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { AvisoDeCredito, BotaoDeGravar, Espera, Titulo } from './comum';
import { useIndisponivel, useModulos, useOferece } from './consultas';
import { VerLancamento } from './Contabilidade';
import { usePedir, useSessao } from './contexto';
import { emDinheiro, emPercentagem, emQuantidade } from './dinheiro';
import { useEmissao } from './emissao';
import { EntradaDaContingencia } from './Contingencia';
import { BotaoPdf, Talao } from './Impressao';
import { dia, diaEHora } from './maputo';
import { ListaDeNotasDeCredito, NovaNotaDeCredito } from './NotasDeCredito';
import { NovaNotaDeDebito } from './NotasDeDebito';
import { Paginas } from './Paginas';
import { Recebimentos, useRecebimentos } from './Recebimentos';
import { RegistoDeImpressoes } from './RegistoDeImpressoes';
import { CONSUMIDOR_FINAL, type Esquemas } from './servidor';

export function Facturas() {
  const { pode } = useSessao();
  const navegar = useNavigate();
  const razao = useIndisponivel('emitir');
  // Em Leitura o servidor tira a permissão de emitir: a acção mostra-se indisponível, com a razão.
  const emLeitura = useModulos().data?.find((m) => m.codigo === 'FATURACAO')?.estado === 'LEITURA';
  return (
    <>
      <Titulo>Facturas</Titulo>
      {(pode('faturacao:fatura:emitir') || emLeitura) && (
        <>
          {razao && <p className="aviso">{razao}</p>}
          <BotaoDeGravar razao={razao} onClick={() => void navegar({ to: '/facturas/nova' })}>
            Nova factura
          </BotaoDeGravar>
        </>
      )}
      <EntradaDaContingencia />
      <Paginas<Esquemas['ResumoDeFatura']>
        caminho="/faturas"
        tabela={(facturas) => (
          <table>
            <thead>
              <tr>
                <th scope="col">Número</th>
                <th scope="col">Cliente</th>
                <th scope="col">Emissão</th>
                <th scope="col">Vencimento</th>
                <th scope="col">Total (MT)</th>
                <th scope="col">Em aberto (MT)</th>
                <th scope="col">Situação</th>
              </tr>
            </thead>
            <tbody>
              {facturas.map((f) => (
                <tr key={f.id}>
                  <th scope="row">
                    <Link to="/facturas/$id" params={{ id: f.id }}>
                      {f.numero}
                    </Link>
                    {f.tipo === 'FATURA_RECIBO' && <small> (factura-recibo)</small>}
                    {f.contingencia && <small> (Contingência)</small>}
                  </th>
                  <td>{f.clienteNome}</td>
                  <td>{dia(f.dataEmissao)}</td>
                  <td>{dia(f.dataVencimento)}</td>
                  <td className="numero">{emDinheiro(f.total)}</td>
                  <td className="numero">{emDinheiro(f.emAberto)}</td>
                  <td>{f.vencida && <strong>Vencida</strong>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

export function Factura() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const { emitida } = useEmissao();
  const { data: f, error, refetch } = useQuery({
    queryKey: ['fatura', id],
    queryFn: () => pedir<Esquemas['Fatura']>('GET', `/faturas/${id}`),
  });
  if (!f) return <Espera erro={error} repetir={refetch} />;

  const dados: [string, string | undefined][] = [
    ['Cliente', f.clienteNome],
    ['NUIT', f.clienteNuit],
    ['Morada', f.clienteMorada],
    ['Data de emissão', diaEHora(f.dataEmissao)],
    ['Data de vencimento', `${dia(f.dataVencimento)}${f.vencida ? ' — Vencida' : ''}`],
    ['Observações', f.observacoes],
  ];
  const totais: [string, string][] = [
    ['Subtotal', f.subtotal],
    ['IVA', f.ivaTotal],
    ['Total', f.total],
    ['Em aberto', f.emAberto],
  ];
  return (
    <>
      <Titulo key={f.id}>
        {f.tipo === 'FATURA_RECIBO' ? 'Factura-recibo' : 'Factura'} {f.numero}
      </Titulo>
      {emitida?.id === f.id && <p role="status">Factura {f.numero} emitida.</p>}
      {/* Só a resposta à emissão traz o aviso: uma consulta já não. */}
      {emitida?.id === f.id && <AvisoDeCredito aviso={emitida.avisoDeCredito} />}
      {/* A do papel não tem talão nem PDF nossos: seriam um segundo original. */}
      {f.contingencia ? (
        <p className="aviso">Contingência: factura passada em papel numa paragem; o documento é o papel.</p>
      ) : (
        <>
          <Talao key={f.id} caminho={`/faturas/${f.id}`} nome={`factura ${f.numero}`} garantia="O documento está emitido: não o repita." comPdf />
          <BotaoPdf caminho={`/faturas/${f.id}`} />
          <RegistoDeImpressoes key={`i ${f.id}`} caminho={`/faturas/${f.id}`} />
        </>
      )}
      <dl>
        {dados.map(
          ([termo, valor]) =>
            valor && (
              <div key={termo}>
                <dt>{termo}</dt>
                <dd>{valor}</dd>
              </div>
            ),
        )}
      </dl>
      <LinhasDoDocumento linhas={f.linhas} />
      <dl>
        {totais.map(([termo, valor]) => (
          <div key={termo}>
            <dt>{termo}</dt>
            <dd>{emDinheiro(valor)}</dd>
          </div>
        ))}
        <div>
          <dt>Hash</dt>
          <dd className="hash">{f.hash}</dd>
        </div>
      </dl>
      <VerLancamento id={f.lancamento} />
      <Recebimentos key={`r ${f.id}`} fatura={f} />
      <NotasDaFactura key={`n ${f.id}`} fatura={f} />
    </>
  );
}

/** As notas de crédito desta factura, e a emissão de notas sobre ela. */
function NotasDaFactura({ fatura }: { fatura: Esquemas['Fatura'] }) {
  const { pode } = useSessao();
  const oferece = useOferece('FATURACAO');
  const razao = useIndisponivel('emitir');
  const [aEmitir, setAEmitir] = useState<'credito' | 'debito'>();
  // Os recebimentos ficam por cima: os botões esperam por eles, para não descerem debaixo do cursor.
  const { isFetched } = useRecebimentos(fatura.id);
  if (!pode('faturacao:leitura')) return null;
  return (
    <section aria-label="Notas">
      <h2>Notas de crédito desta factura</h2>
      <div className="accoes">
        {isFetched && oferece('faturacao:nc:emitir') && (
          <BotaoDeGravar razao={razao} onClick={() => setAEmitir('credito')}>
            Emitir nota de crédito
          </BotaoDeGravar>
        )}
        {isFetched && oferece('faturacao:nd:emitir') && fatura.cliente !== CONSUMIDOR_FINAL && (
          <BotaoDeGravar className="secundario" razao={razao} onClick={() => setAEmitir('debito')}>
            Emitir nota de débito
          </BotaoDeGravar>
        )}
      </div>
      {aEmitir === 'credito' && <NovaNotaDeCredito fatura={fatura} fechar={() => setAEmitir(undefined)} />}
      {aEmitir === 'debito' && <NovaNotaDeDebito fatura={fatura} fechar={() => setAEmitir(undefined)} />}
      {razao && (oferece('faturacao:nc:emitir') || oferece('faturacao:nd:emitir')) && <p className="aviso">{razao}</p>}
      <ListaDeNotasDeCredito caminho={`/notas-credito?fatura=${fatura.id}`} pesquisavel={false} />
    </section>
  );
}

/** As linhas de um documento emitido: factura ou nota. */
export function LinhasDoDocumento({ linhas }: { linhas: Esquemas['LinhaDeFatura'][] }) {
  return (
    <div className="tabela">
      <table aria-label="Linhas">
        <thead>
          <tr>
            {['Descrição', 'Quantidade', 'Preço (MT)', 'Desconto', 'IVA', 'Subtotal', 'Valor do IVA', 'Total'].map((nome) => (
              <th key={nome} scope="col">
                {nome}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {linhas.map((linha, i) => (
            // As linhas de um documento emitido não mudam nem se reordenam.
            <tr key={i}>
              <th scope="row">
                {linha.descricao}
                {linha.motivoIsencao && <small> ({linha.motivoIsencao})</small>}
              </th>
              <td className="numero">{emQuantidade(linha.quantidade)}</td>
              <td className="numero">{emDinheiro(linha.precoUnitario)}</td>
              <td className="numero">{emDinheiro(linha.desconto)}</td>
              <td className="numero">{emPercentagem(linha.taxaIva)}</td>
              <td className="numero">{emDinheiro(linha.subtotal)}</td>
              <td className="numero">{emDinheiro(linha.iva)}</td>
              <td className="numero">{emDinheiro(linha.total)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
