import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { BotaoDeGravar, Campo, Dados, Espera, Formulario, Titulo } from './comum';
import { useIndisponivel, useOferece } from './consultas';
import { VerLancamento } from './Contabilidade';
import { usePedir } from './contexto';
import { emDinheiro, emQuantidade, estimar, somar, type Valores } from './dinheiro';
import { FormularioDeDocumento } from './FormularioDeDocumento';
import { LinhasDoDocumento } from './Facturas';
import { recusaDoCampo } from './formularios';
import { dia, diaEHora, doCampo, paraCampo } from './maputo';
import { CamposDoMeio, MEIOS, meioDoPedido } from './Meios';
import { BotaoPdf, Talao, useGaveta } from './Impressao';
import { decimalDe, useOperacao } from './operacao';
import { Paginas } from './Paginas';
import { RegistoDeImpressoes } from './RegistoDeImpressoes';
import { Recusa, type Esquemas } from './servidor';

export const ESTADOS_DE_NOTA: Record<Esquemas['NotaDeCredito']['estado'], string> = {
  EMITIDA: 'Emitida',
  LIQUIDADA: 'Liquidada',
  CANCELADA: 'Cancelada',
};

export function NotasDeCredito() {
  return (
    <>
      <Titulo>Notas de crédito</Titulo>
      <p>Uma nota de crédito emite-se a partir da factura que corrige.</p>
      <ListaDeNotasDeCredito caminho="/notas-credito" />
    </>
  );
}

export function ListaDeNotasDeCredito({ caminho, pesquisavel }: { caminho: string; pesquisavel?: boolean }) {
  return (
    <Paginas<Esquemas['ResumoDeNotaDeCredito']>
      caminho={caminho}
      pesquisavel={pesquisavel}
      tabela={(notas) => (
        <table aria-label="Notas de crédito">
          <thead>
            <tr>
              {['Número', 'Factura', 'Cliente', 'Emissão', 'Total (MT)', 'Estado'].map((nome) => (
                <th key={nome} scope="col">
                  {nome}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {notas.map((n) => (
              <tr key={n.id}>
                <th scope="row">
                  <Link to="/notas-credito/$id" params={{ id: n.id }}>
                    {n.numero}
                  </Link>
                </th>
                <td>{n.faturaNumero}</td>
                <td>{n.clienteNome}</td>
                <td>{dia(n.dataEmissao)}</td>
                <td className="numero">{emDinheiro(n.total)}</td>
                <td>{ESTADOS_DE_NOTA[n.estado]}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    />
  );
}

/** O servidor conta as linhas do pedido; o ecrã mostra as da factura. */
function naLinhaDaFactura(erro: unknown, pedido: Esquemas['NovaNotaDeCredito']) {
  if (!(erro instanceof Recusa)) return erro;
  const campos = Object.entries(erro.campos).map(([campo, mensagem]) => [
    campo.replace(/^linhas\[(\d+)\]/, (tudo, i: string) => {
      const ordem = pedido.linhas[Number(i)]?.ordem;
      return ordem === undefined ? tudo : `linhas[${ordem}]`;
    }),
    mensagem,
  ]);
  return new Recusa(erro.estado, erro.codigo, Object.fromEntries(campos) as Record<string, string>, erro.detalhes);
}

/** Com o desconto na proporção do que se credita; o servidor acerta os cêntimos na última nota da linha. */
function totalEstimado(fatura: Esquemas['Fatura'], linhas: Esquemas['NovaNotaDeCredito']['linhas']) {
  const valores = linhas.flatMap(({ ordem, quantidade }): Valores[] => {
    const linha = fatura.linhas[ordem];
    if (!linha) return [];
    const parte = (Number(quantidade) || 0) / Number(linha.quantidade);
    // Só o desconto passa por number, e só nesta estimativa de ecrã.
    const desconto = (Number(linha.desconto) * parte).toFixed(2);
    const { valores } = estimar({ ...linha, quantidade, desconto });
    return valores ? [valores] : [];
  });
  return valores.length === linhas.length ? `, total estimado de ${emDinheiro(somar(valores).total)} MT` : '';
}

export function NovaNotaDeCredito({ fatura, fechar }: { fatura: Esquemas['Fatura']; fechar: () => void }) {
  const pedir = usePedir();
  const navegar = useNavigate();
  const consultas = useQueryClient();
  const operacao = useOperacao(`nota de crédito ${fatura.id}`);
  const razao = useIndisponivel('emitir');
  const [aoAbrir] = useState(() => paraCampo(operacao.guardado || new Date().toISOString()));
  return (
    <section aria-label="Nova nota de crédito">
      <h2>Nova nota de crédito</h2>
      <FormularioDeDocumento<Esquemas['NovaNotaDeCredito']>
        botao="Rever a nota de crédito"
        pergunta="Emitir esta nota de crédito?"
        razao={razao}
        operacao={operacao}
        fechar={fechar}
        montar={(dados) => {
          const linhas = fatura.linhas.flatMap((_, ordem) => {
            const quantidade = decimalDe(dados, `linhas[${ordem}].quantidade`);
            return quantidade ? [{ ordem, quantidade }] : [];
          });
          if (!linhas.length) throw recusaDoCampo('linhas', 'Indique a quantidade em pelo menos uma linha.');
          const motivo = dados('motivo').trim();
          if (!motivo) throw recusaDoCampo('motivo', 'Indique o motivo.');
          const dataEmissao = dados('dataEmissao') === aoAbrir ? operacao.agora() : doCampo(dados('dataEmissao'));
          if (!dataEmissao) throw recusaDoCampo('dataEmissao', 'Indique a data e a hora.');
          return { id: operacao.id(), fatura: fatura.id, motivo, dataEmissao, linhas };
        }}
        resumo={(pedido) => (
          <>
            <p>
              Sobre a factura {fatura.numero}, com data de {diaEHora(pedido.dataEmissao)}
              {totalEstimado(fatura, pedido.linhas)}. Depois de emitida, não se pode alterar.
            </p>
            <p>A nota de crédito não repõe stock. Numa venda do POS, repõe-se devolvendo no POS.</p>
            <ul>
              {pedido.linhas.map((l) => (
                <li key={l.ordem}>
                  {fatura.linhas[l.ordem]?.descricao}: {emQuantidade(l.quantidade)}
                </li>
              ))}
            </ul>
          </>
        )}
        enviar={async (pedido) => {
          const nota = await operacao
            .fazer(() => pedir<Esquemas['NotaDeCredito']>('POST', '/notas-credito', pedido))
            .catch((erro: unknown) => {
              throw naLinhaDaFactura(erro, pedido);
            });
          consultas.setQueryData(['nota-credito', nota.id], nota);
          await navegar({ to: '/notas-credito/$id', params: { id: nota.id } });
        }}
      >
        <Campo rotulo="Motivo" name="motivo" maxLength={500} />
        <Campo rotulo="Data de emissão (hora de Maputo)" name="dataEmissao" type="datetime-local" defaultValue={aoAbrir} />
        {fatura.linhas.map((linha, i) => (
          // As linhas de um documento emitido não mudam nem se reordenam.
          <Campo
            key={i}
            rotulo={`Quantidade a creditar, linha ${i + 1} (${linha.descricao})`}
            name={`linhas[${i}].quantidade`}
            inputMode="decimal"
            ajuda={`Facturado: ${emQuantidade(linha.quantidade)}. Vazio: não se credita.`}
          />
        ))}
      </FormularioDeDocumento>
    </section>
  );
}

export function NotaDeCredito() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const consultas = useQueryClient();
  const abrirGaveta = useGaveta();
  const oferece = useOferece('FATURACAO');
  const razao = useIndisponivel('gravar', 'FATURACAO');
  const [acto, setActo] = useState<'liquidar' | 'cancelar'>();
  const [feito, setFeito] = useState('');
  const { data: n, error, refetch } = useQuery({
    queryKey: ['nota-credito', id],
    queryFn: () => pedir<Esquemas['NotaDeCredito']>('GET', `/notas-credito/${id}`),
  });
  if (!n) return <Espera erro={error} repetir={refetch} />;
  const terminar = async (mensagem: string) => {
    setActo(undefined);
    setFeito(mensagem);
    await consultas.invalidateQueries();
  };
  const porTratar = n.estado === 'EMITIDA';
  return (
    <>
      <Titulo key={n.id}>Nota de crédito {n.numero}</Titulo>
      {feito && <p role="status">{feito}</p>}
      <Talao key={n.id} caminho={`/notas-credito/${n.id}`} nome={`nota de crédito ${n.numero}`} garantia="O documento está emitido: não o repita." comPdf />
      <BotaoPdf caminho={`/notas-credito/${n.id}`} />
      <RegistoDeImpressoes key={`i ${n.id}`} caminho={`/notas-credito/${n.id}`} />
      <Dados
        linhas={[
          [
            'Factura',
            <Link key="f" to="/facturas/$id" params={{ id: n.fatura }}>
              {n.faturaNumero}
            </Link>,
          ],
          ['Cliente', n.clienteNome],
          ['NUIT', n.clienteNuit],
          ['Data de emissão', diaEHora(n.dataEmissao)],
          ['Motivo', n.motivo],
          ['Estado', ESTADOS_DE_NOTA[n.estado]],
        ]}
      />
      <LinhasDoDocumento linhas={n.linhas} />
      <Dados
        linhas={[
          ['Subtotal', emDinheiro(n.subtotal)],
          ['IVA', emDinheiro(n.ivaTotal)],
          ['Total', emDinheiro(n.total)],
          ['Hash', <span key="h" className="hash">{n.hash}</span>],
        ]}
      />
      <VerLancamento id={n.lancamento} />
      {n.liquidacoes.length > 0 && (
        <>
          <h2>Liquidação</h2>
          <ul>
            {n.liquidacoes.map((l, i) => (
              <li key={i}>
                {l.forma === 'COMPENSACAO' ? 'Abatido na factura' : 'Devolvido'}: {emDinheiro(l.valor)} MT
                {l.meio && ` (${MEIOS[l.meio]})`}
              </li>
            ))}
          </ul>
        </>
      )}
      {porTratar && (
        <div className="accoes">
          {oferece('faturacao:nc:liquidar') && (
            <BotaoDeGravar razao={razao} onClick={() => setActo('liquidar')}>
              Liquidar
            </BotaoDeGravar>
          )}
          {oferece('faturacao:nc:cancelar') && (
            <BotaoDeGravar className="secundario" razao={razao} onClick={() => setActo('cancelar')}>
              Cancelar nota
            </BotaoDeGravar>
          )}
        </div>
      )}
      {razao && <p className="aviso">{razao}</p>}
      {porTratar && acto === 'liquidar' && (
        <Formulario
          key="liquidar"
          botao="Confirmar liquidação"
          indisponivel={razao}
          desistir={{ botao: 'Fechar', aoDesistir: () => setActo(undefined) }}
          enviar={async (dados) => {
            const liquidada = await pedir<Esquemas['NotaDeCredito']>(
              'POST',
              `/notas-credito/${n.id}/liquidacao`,
              dados('meio') ? meioDoPedido(dados) : {},
            );
            abrirGaveta(liquidada.abrirGaveta, `liquidação ${n.id}`);
            await terminar('Nota de crédito liquidada.');
          }}
        >
          <p>Abate primeiro o que está em aberto na factura. Só o que sobrar se devolve, e é preciso dizer como.</p>
          <div className="lugar-do-valor">
            <ADevolver fatura={n.fatura} total={n.total} />
          </div>
          <CamposDoMeio semMeio="Sem devolução (só abate na factura)" />
        </Formulario>
      )}
      {porTratar && acto === 'cancelar' && (
        <Formulario
          key="cancelar"
          botao="Confirmar cancelamento"
          indisponivel={razao}
          desistir={{ botao: 'Fechar', aoDesistir: () => setActo(undefined) }}
          enviar={async (dados) => {
            await pedir('POST', `/notas-credito/${n.id}/cancelamento`, { motivo: dados('motivo').trim() });
            await terminar('Nota de crédito cancelada.');
          }}
        >
          <Campo rotulo="Motivo do cancelamento" name="motivo" maxLength={500} ajuda="Pelo menos 5 caracteres." />
        </Formulario>
      )}
    </>
  );
}

/** Quanto sai ao liquidar, pelo que a factura tem hoje em aberto; quem decide é o servidor. */
function ADevolver({ fatura, total }: { fatura: string; total: string }) {
  const pedir = usePedir();
  const { data, error, refetch } = useQuery({
    queryKey: ['fatura', fatura],
    queryFn: () => pedir<Esquemas['Fatura']>('GET', `/faturas/${fatura}`),
  });
  if (!data) return <Espera erro={error} repetir={refetch} />;
  const sobra = BigInt(total.replace('.', '')) - BigInt(data.emAberto.replace('.', ''));
  return (
    <p role="status">
      A devolver: {emDinheiro(sobra > 0n ? sobra : 0n)} MT (em aberto na factura: {emDinheiro(data.emAberto)} MT).
    </p>
  );
}
