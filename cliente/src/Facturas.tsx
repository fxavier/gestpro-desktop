import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { BotaoDeGravar, Erro, Espera, Titulo, useAccao } from './comum';
import { useIndisponivel, useModulos } from './consultas';
import { useAbrirPdf, usePedir, useSessao } from './contexto';
import { emDinheiro, emPercentagem, emQuantidade } from './dinheiro';
import { useEmissao } from './emissao';
import { dia, diaEHora } from './maputo';
import { Paginas } from './Paginas';
import type { Esquemas } from './servidor';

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
                  </th>
                  <td>{f.clienteNome}</td>
                  <td>{dia(f.dataEmissao)}</td>
                  <td>{dia(f.dataVencimento)}</td>
                  <td className="numero">{emDinheiro(f.total)}</td>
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
  const abrirPdf = useAbrirPdf();
  const { emitida } = useEmissao();
  const { aDecorrer, erro, executar } = useAccao();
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
  ];
  return (
    <>
      <Titulo key={f.id}>Factura {f.numero}</Titulo>
      {emitida?.id === f.id && <p role="status">Factura {f.numero} emitida.</p>}
      <Erro erro={erro} />
      <button type="button" disabled={aDecorrer} onClick={() => void executar(() => abrirPdf(`/faturas/${f.id}/pdf`))}>
        Abrir PDF
      </button>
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
            {f.linhas.map((linha, i) => (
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
    </>
  );
}
