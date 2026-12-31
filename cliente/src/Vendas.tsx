import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { useAprovacao } from './Aprovacao';
import { BotaoDeGravar, Campo, Dados, Espera, aviso, Formulario, Titulo } from './comum';
import { useIndisponivel, useOferece } from './consultas';
import { usePedir } from './contexto';
import { decimalDigitado, emDinheiro, emQuantidade } from './dinheiro';
import { LinhasDoDocumento } from './Facturas';
import { diaEHora } from './maputo';
import { decimalDe, JaRegistada, useOperacao } from './operacao';
import { Paginas } from './Paginas';
import { MEIOS_DE_VENDA } from './Pos';
import { SubTitulo } from './Registos';
import { Recusa, type Esquemas } from './servidor';

type Venda = Esquemas['Venda'];

export function Vendas() {
  return (
    <>
      <Titulo>Vendas do POS</Titulo>
      <Paginas<Esquemas['ResumoDeVenda']>
        caminho="/pos/vendas"
        tabela={(vendas) => (
          <table aria-label="Vendas">
            <thead>
              <tr>
                <th scope="col">Número</th>
                <th scope="col">Factura</th>
                <th scope="col">Cliente</th>
                <th scope="col">Data</th>
                <th scope="col">Total (MT)</th>
                <th scope="col">Situação</th>
              </tr>
            </thead>
            <tbody>
              {vendas.map((v) => (
                <tr key={v.id}>
                  <th scope="row">
                    <Link to="/pos/vendas/$id" params={{ id: v.id }}>
                      {v.numero}
                    </Link>
                  </th>
                  <td>{v.faturaNumero}</td>
                  <td>{v.clienteNome}</td>
                  <td>{diaEHora(v.vendidaEm)}</td>
                  <td className="numero">{emDinheiro(v.total)}</td>
                  <td>{v.anulada && 'Anulada'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

export function VendaDoPos() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const oferece = useOferece('VENDAS_POS');
  const razao = useIndisponivel('emitir', 'VENDAS_POS');
  const { data: venda, error, refetch } = useQuery({
    queryKey: ['venda', id],
    queryFn: () => pedir<Venda>('GET', `/pos/vendas/${id}`),
  });
  const [accao, setAccao] = useState<'anular' | 'devolver'>();
  const [feito, setFeito] = useState('');
  if (!venda) return <Espera erro={error} repetir={refetch} />;
  const escolher = (nova: 'anular' | 'devolver') => {
    setFeito('');
    setAccao(nova);
  };
  return (
    <>
      <Titulo key={venda.id}>Venda {venda.numero}</Titulo>
      {feito && <p role="status">{feito}</p>}
      <Dados
        linhas={[
          [venda.faturaTipo === 'FATURA_RECIBO' ? 'Factura-recibo' : 'Factura', venda.faturaNumero],
          ['Cliente', venda.clienteNome],
          ['Data', diaEHora(venda.vendidaEm)],
          ['Subtotal (MT)', emDinheiro(venda.subtotal)],
          ['IVA (MT)', emDinheiro(venda.ivaTotal)],
          ['Total (MT)', emDinheiro(venda.total)],
          ['Situação', venda.anulada ? 'Anulada' : undefined],
        ]}
      />
      <LinhasDoDocumento linhas={venda.linhas} />
      <SubTitulo>Pagamentos</SubTitulo>
      <ul>
        {venda.pagamentos.map((p, i) => (
          <li key={i}>
            {MEIOS_DE_VENDA[p.meio]}: {emDinheiro(p.valor)} MT
            {p.troco !== '0.00' && `, troco ${emDinheiro(p.troco)} MT`}
            {p.referencia && `, ${p.referencia}`}
          </li>
        ))}
      </ul>
      {venda.devolucoes.length > 0 && (
        <>
          <SubTitulo>Devoluções</SubTitulo>
          <ul>
            {venda.devolucoes.map((d) => (
              <li key={d.id}>
                {diaEHora(d.feitaEm)} — {d.anulacao ? 'Anulação' : 'Devolução'}, nota de crédito {d.notaCredito},{' '}
                {emDinheiro(d.total)} MT: {d.motivo}
                {d.aprovadaPor && ' (aprovada por um supervisor)'}
              </li>
            ))}
          </ul>
        </>
      )}
      {/* Sem a permissão, o servidor pede a aprovação de um supervisor: a acção mostra-se a quem opera o POS. */}
      {!venda.anulada && oferece('pos:operar') && (
        <>
          {razao && <p className="aviso">{razao}</p>}
          <div className="accoes">
            <BotaoDeGravar className="secundario" razao={razao} onClick={() => escolher('anular')}>
              Anular a venda
            </BotaoDeGravar>
            <BotaoDeGravar className="secundario" razao={razao} onClick={() => escolher('devolver')}>
              Devolver artigos
            </BotaoDeGravar>
          </div>
        </>
      )}
      {accao && !venda.anulada && (
        <Devolver
          key={accao}
          venda={venda}
          anular={accao === 'anular'}
          razao={razao}
          fechar={() => setAccao(undefined)}
          feito={(texto) => {
            setAccao(undefined);
            setFeito(texto);
          }}
        />
      )}
    </>
  );
}

const MEIOS_A_DEVOLVER = ['DINHEIRO', 'CARTAO', 'TRANSFERENCIA', 'MPESA', 'EMOLA'] as const;
type MeioADevolver = (typeof MEIOS_A_DEVOLVER)[number];

function Devolver({
  venda,
  anular,
  razao,
  feito,
  fechar,
}: {
  venda: Venda;
  anular: boolean;
  razao?: string;
  feito: (texto: string) => void;
  fechar: () => void;
}) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const caminho = `/pos/vendas/${venda.id}/devolucoes`;
  const operacao = useOperacao(caminho);
  const { aprovar, aPedir, dialogo } = useAprovacao();
  // Anular o que ainda não teve devoluções devolve pelos meios com que se pagou.
  const [valores, setValores] = useState<Partial<Record<MeioADevolver, string>>>(() => {
    const pagos = anular && venda.devolucoes.length === 0 ? venda.pagamentos : [];
    return Object.fromEntries(pagos.flatMap((p) => (p.meio === 'CREDITO' ? [] : [[p.meio, p.valor.replace('.', ',')]])));
  });
  return (
    <section aria-label={anular ? 'Anular a venda' : 'Devolver artigos'}>
      <SubTitulo focar>{anular ? 'Anular a venda' : 'Devolver artigos'}</SubTitulo>
      <Formulario
        botao={anular ? 'Confirmar a anulação' : 'Confirmar a devolução'}
        indisponivel={razao ?? (aPedir ? 'Falta a aprovação do supervisor.' : undefined)}
        desistir={{ botao: 'Fechar', aoDesistir: fechar }}
        enviar={async (dados) => {
          const linhas = venda.linhas.flatMap((_, ordem) => {
            const quantidade = decimalDigitado(dados(`linha${ordem}`));
            return quantidade ? [{ ordem, quantidade }] : [];
          });
          // Sem linhas o servidor anulava tudo.
          if (!anular && !linhas.length) throw aviso('Indique a quantidade a devolver de pelo menos um artigo.');
          // Vazio ou zero não é um meio.
          const devolucao = MEIOS_A_DEVOLVER.flatMap((meio) =>
            /^[0.,]*$/.test(dados(meio).trim()) ? [] : [{ meio, valor: decimalDe(dados, meio) }],
          );
          const pedido = {
            id: operacao.id(),
            motivo: dados('motivo').trim(),
            ...(!anular && { linhas }),
            devolucao,
          } satisfies Esquemas['NovaDevolucao'];
          try {
            await operacao.fazer(() => aprovar((credencial) => pedir('POST', caminho, pedido, credencial)));
          } catch (falha) {
            // O dinheiro sai da gaveta da sessão POS de quem devolve.
            if (falha instanceof Recusa && falha.codigo === 'SESSAO_POS_FECHADA') {
              throw aviso('Para devolver dinheiro precisa de uma sessão POS sua neste Posto. Abra-a no ecrã «POS» e repita.');
            }
            const aDevolver = falha instanceof Recusa ? falha.detalhes.aDevolver : undefined;
            if (!aDevolver) throw falha;
            setValores({ DINHEIRO: aDevolver.replace('.', ',') });
            throw aviso(`A devolver: ${emDinheiro(aDevolver)} MT. Confirme por que meios e repita.`);
          }
          await consultas.invalidateQueries();
          feito(anular ? 'Venda anulada.' : 'Devolução registada.');
        }}
      >
        <Campo rotulo="Motivo" name="motivo" maxLength={500} ajuda="Pelo menos 5 caracteres." />
        {!anular &&
          venda.linhas.map((l, ordem) => (
            <Campo
              key={ordem}
              rotulo={`Devolver de ${l.descricao}`}
              name={`linha${ordem}`}
              inputMode="decimal"
              ajuda={`Vendidos: ${emQuantidade(l.quantidade)}`}
            />
          ))}
        <fieldset>
          <legend>Dinheiro a devolver, se houver</legend>
          {MEIOS_A_DEVOLVER.map((meio) => (
            <Campo
              key={meio}
              rotulo={`Devolver em ${MEIOS_DE_VENDA[meio]} (MT)`}
              name={meio}
              inputMode="decimal"
              value={valores[meio] ?? ''}
              onChange={(e) => setValores((v) => ({ ...v, [meio]: e.target.value }))}
            />
          ))}
        </fieldset>
      </Formulario>
      <JaRegistada operacao={operacao} />
      {dialogo}
    </section>
  );
}
