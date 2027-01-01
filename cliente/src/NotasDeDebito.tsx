import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { BotaoDeGravar, Campo, Dados, Escolha, Espera, Formulario, Titulo } from './comum';
import { useIndisponivel, useOferece, useTaxas } from './consultas';
import { VerLancamento } from './Contabilidade';
import { usePedir, useSessao } from './contexto';
import { emDinheiro, emPercentagem, estimar, somar, taxaZero, type Valores } from './dinheiro';
import { FormularioDeDocumento } from './FormularioDeDocumento';
import { Escolher } from './Escolher';
import { LinhasDoDocumento } from './Facturas';
import { opcionais, recusaDoCampo } from './formularios';
import { dia, diaEHora, doCampo, paraCampo } from './maputo';
import { NovoRecebimento } from './Meios';
import { ESTADOS_DE_NOTA } from './NotasDeCredito';
import { BotaoPdf, Talao } from './Impressao';
import { decimalDe, useOperacao } from './operacao';
import { Paginas } from './Paginas';
import { taxaNoDia, taxasNoDia } from './iva';
import { RegistoDeImpressoes } from './RegistoDeImpressoes';
import { MENSAGENS_ERRO, Recusa, type Esquemas } from './servidor';

type Natureza = Esquemas['NotaDeDebito']['natureza'];

const NATUREZAS: Record<Natureza, string> = {
  ACERTO_PRECO: 'Acerto de preço',
  JUROS_MORA: 'Juros de mora',
  PENALIZACAO: 'Penalização',
  DESPESAS_REPERCUTIDAS: 'Despesas repercutidas',
  OUTRO: 'Outra',
};

/** Nas outras naturezas, o servidor sabe a conta. */
const PEDE_CONTA: Natureza[] = ['DESPESAS_REPERCUTIDAS', 'OUTRO'];

export function NotasDeDebito() {
  const oferece = useOferece('FATURACAO');
  const razao = useIndisponivel('emitir');
  const [aCriar, setACriar] = useState(false);
  return (
    <>
      <Titulo>Notas de débito</Titulo>
      {oferece('faturacao:nd:emitir') && (
        <>
          {razao && <p className="aviso">{razao}</p>}
          <BotaoDeGravar razao={razao} onClick={() => setACriar(true)}>
            Nova nota de débito
          </BotaoDeGravar>
        </>
      )}
      {aCriar && <NovaNotaDeDebito fechar={() => setACriar(false)} />}
      <Paginas<Esquemas['ResumoDeNotaDeDebito']>
        caminho="/notas-debito"
        tabela={(notas) => (
          <table aria-label="Notas de débito">
            <thead>
              <tr>
                {['Número', 'Cliente', 'Natureza', 'Factura', 'Emissão', 'Total (MT)', 'Estado'].map((nome) => (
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
                    <Link to="/notas-debito/$id" params={{ id: n.id }}>
                      {n.numero}
                    </Link>
                  </th>
                  <td>{n.clienteNome}</td>
                  <td>{NATUREZAS[n.natureza]}</td>
                  <td>{n.faturaNumero}</td>
                  <td>{dia(n.dataEmissao)}</td>
                  <td className="numero">{emDinheiro(n.total)}</td>
                  <td>{ESTADOS_DE_NOTA[n.estado]}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

/** O total estimado, com as contas do ecrã; o que fica no documento é o do servidor. */
function estimativa(linhas: Esquemas['LinhaDeNotaDeDebito'][]) {
  const valores = linhas.flatMap((l): Valores[] => {
    const { valores } = estimar(l);
    return valores ? [valores] : [];
  });
  return valores.length === linhas.length ? emDinheiro(somar(valores).total) : undefined;
}

export function NovaNotaDeDebito({ fatura, fechar }: { fatura?: Esquemas['Fatura']; fechar: () => void }) {
  const pedir = usePedir();
  const navegar = useNavigate();
  const consultas = useQueryClient();
  const operacao = useOperacao(`nota de débito ${fatura?.id ?? ''}`);
  const razao = useIndisponivel('emitir');
  const { pode } = useSessao();
  const { taxas, erro, repetir } = useTaxas();
  const [cliente, setCliente] = useState<Esquemas['Cliente']>();
  const [natureza, setNatureza] = useState<Natureza>('ACERTO_PRECO');
  const [linhas, setLinhas] = useState(() => [crypto.randomUUID()]);
  const [aoAbrir] = useState(() => paraCampo(operacao.guardado || new Date().toISOString()));
  // A taxa de cada linha é a do dia da nota.
  const [data, setData] = useState(aoAbrir);
  const tabela = taxas?.iva ?? [];
  const taxasDoDia = taxasNoDia(tabela, data.slice(0, 10));
  const normal = taxaNoDia(tabela, 'NORMAL', data.slice(0, 10)) ?? '';
  return (
    <section aria-label="Nova nota de débito">
      <h2>Nova nota de débito</h2>
      {erro && <Espera erro={erro} repetir={repetir} />}
      <FormularioDeDocumento<Esquemas['NovaNotaDeDebito']>
        botao="Rever a nota de débito"
        pergunta="Emitir esta nota de débito?"
        razao={razao}
        operacao={operacao}
        fechar={fechar}
        montar={(dados) => {
          const obrigatorio = (campo: string, mensagem: string) => {
            const valor = dados(campo).trim();
            if (!valor) throw recusaDoCampo(campo, mensagem);
            return valor;
          };
          const doCliente = fatura?.cliente ?? cliente?.id;
          if (!doCliente) throw recusaDoCampo('cliente', 'Escolha um cliente.');
          const motivo = obrigatorio('motivo', 'Indique o motivo.');
          const dataEmissao = dados('dataEmissao') === aoAbrir ? operacao.agora() : doCampo(dados('dataEmissao'));
          if (!dataEmissao) throw recusaDoCampo('dataEmissao', 'Indique a data e a hora.');
          return {
            id: operacao.id(),
            cliente: doCliente,
            ...(fatura && { fatura: fatura.id }),
            natureza,
            ...(PEDE_CONTA.includes(natureza) && { contaCredito: dados('contaCredito').trim() }),
            motivo,
            dataEmissao,
            linhas: linhas.map((_, i) => {
              const de = (campo: string) => `linhas[${i}].${campo}`;
              const taxaIva = dados(de('taxaIva'));
              if (!taxaIva) {
                throw recusaDoCampo(de('taxaIva'), tabela.length ? MENSAGENS_ERRO.TAXA_IVA_SEM_VIGENCIA : 'As taxas ainda não chegaram.');
              }
              return {
                descricao: dados(de('descricao')).trim(),
                quantidade: decimalDe(dados, de('quantidade')),
                precoUnitario: decimalDe(dados, de('precoUnitario')),
                desconto: decimalDe(dados, de('desconto')) || '0',
                taxaIva,
                ...(taxaZero(taxaIva) && opcionaisDe(dados, de('motivoIsencao'))),
              };
            }),
          };
        }}
        resumo={(pedido) => {
          const total = estimativa(pedido.linhas);
          return (
            <p>
              Nota de débito a {fatura?.clienteNome ?? cliente?.nome}
              {total && `, total estimado de ${total} MT`}, com data de {diaEHora(pedido.dataEmissao)}. Depois de
              emitida, não se pode alterar.
            </p>
          );
        }}
        enviar={async (pedido) => {
          const nota = await operacao
            .fazer(() => pedir<Esquemas['NotaDeDebito']>('POST', '/notas-debito', pedido))
            .catch(async (falha: unknown) => {
              // Outro Posto importou um pacote com este formulário aberto.
              if (falha instanceof Recusa && falha.codigo === 'TAXA_IVA_SEM_VIGENCIA') {
                await consultas.invalidateQueries({ queryKey: ['taxas'] });
              }
              throw falha;
            });
          consultas.setQueryData(['nota-debito', nota.id], nota);
          await navegar({ to: '/notas-debito/$id', params: { id: nota.id } });
        }}
      >
        {fatura ? (
          <p>
            Sobre a factura {fatura.numero}, de {fatura.clienteNome}.
          </p>
        ) : cliente ? (
          <p>
            Cliente: {cliente.nome}{' '}
            <button type="button" className="secundario" autoFocus onClick={() => setCliente(undefined)}>
              Mudar de cliente
            </button>
          </p>
        ) : pode('clientes:ver') ? (
          <Escolher<Esquemas['Cliente']>
            rotulo="Pesquisar cliente"
            foco="cliente-nd"
            caminho="/clientes"
            detalhe={(c) => `NUIT ${c.nuit}`}
            escolher={setCliente}
          />
        ) : (
          <p className="aviso">Sem permissão para consultar clientes, emita a nota a partir da factura.</p>
        )}
        <Escolha rotulo="Natureza" name="natureza" value={natureza} onChange={(e) => setNatureza(e.target.value as Natureza)}>
          {Object.entries(NATUREZAS).map(([valor, nome]) => (
            <option key={valor} value={valor}>
              {nome}
            </option>
          ))}
        </Escolha>
        {PEDE_CONTA.includes(natureza) && (
          <Campo rotulo="Conta a creditar" name="contaCredito" inputMode="numeric" ajuda="Uma conta das classes 6 ou 7." />
        )}
        <Campo rotulo="Motivo" name="motivo" maxLength={500} />
        <Campo
          rotulo="Data de emissão (hora de Maputo)"
          name="dataEmissao"
          type="datetime-local"
          value={data}
          onChange={(e) => setData(e.target.value)}
        />
        {linhas.map((chave, i) => (
          <LinhaNova
            key={chave}
            numero={i + 1}
            taxas={taxasDoDia}
            normal={normal}
            retirar={linhas.length > 1 ? () => setLinhas(linhas.filter((c) => c !== chave)) : undefined}
          />
        ))}
        <button type="button" className="secundario" onClick={() => setLinhas([...linhas, crypto.randomUUID()])}>
          Juntar linha
        </button>
      </FormularioDeDocumento>
    </section>
  );
}

const opcionaisDe = (dados: (nome: string) => string, campo: string) => {
  const { [campo]: motivoIsencao } = opcionais(dados, campo);
  return motivoIsencao ? { motivoIsencao } : {};
};

function LinhaNova({ numero, taxas, normal, retirar }: { numero: number; taxas: string[]; normal: string; retirar?: () => void }) {
  const [escolhida, setTaxa] = useState('');
  const taxa = escolhida || normal;
  const nome = (campo: string) => `linhas[${numero - 1}].${campo}`;
  return (
    <fieldset>
      <legend>Linha {numero}</legend>
      <Campo rotulo="Descrição" name={nome('descricao')} maxLength={500} />
      <Campo rotulo="Quantidade" name={nome('quantidade')} inputMode="decimal" />
      <Campo rotulo="Preço unitário (MT)" name={nome('precoUnitario')} inputMode="decimal" />
      <Campo rotulo="Desconto (MT)" name={nome('desconto')} inputMode="decimal" />
      <Escolha rotulo="Taxa de IVA" name={nome('taxaIva')} value={taxa} onChange={(e) => setTaxa(e.target.value)}>
        {[...new Set([...taxas, taxa])].map((t) => (
          <option key={t} value={t}>
            {t ? emPercentagem(t) : 'Sem taxa em vigor'}
          </option>
        ))}
      </Escolha>
      {taxa && taxaZero(taxa) && <Campo rotulo="Motivo de isenção" name={nome('motivoIsencao')} maxLength={500} />}
      {retirar && (
        <button type="button" className="secundario" aria-label={`Retirar linha ${numero}`} onClick={retirar}>
          Retirar linha
        </button>
      )}
    </fieldset>
  );
}

export function NotaDeDebito() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const consultas = useQueryClient();
  const oferece = useOferece('FATURACAO');
  const razao = useIndisponivel('gravar', 'FATURACAO');
  const [acto, setActo] = useState<'receber' | 'cancelar'>();
  const [feito, setFeito] = useState('');
  const { data: n, error, refetch } = useQuery({
    queryKey: ['nota-debito', id],
    queryFn: () => pedir<Esquemas['NotaDeDebito']>('GET', `/notas-debito/${id}`),
  });
  if (!n) return <Espera erro={error} repetir={refetch} />;
  const porTratar = n.estado === 'EMITIDA';
  return (
    <>
      <Titulo key={n.id}>Nota de débito {n.numero}</Titulo>
      {feito && <p role="status">{feito}</p>}
      <Talao key={n.id} caminho={`/notas-debito/${n.id}`} nome={`nota de débito ${n.numero}`} garantia="O documento está emitido: não o repita." comPdf />
      <BotaoPdf caminho={`/notas-debito/${n.id}`} />
      <RegistoDeImpressoes key={`i ${n.id}`} caminho={`/notas-debito/${n.id}`} />
      <Dados
        linhas={[
          [
            'Factura',
            n.fatura && (
              <Link to="/facturas/$id" params={{ id: n.fatura }}>
                {n.faturaNumero}
              </Link>
            ),
          ],
          ['Cliente', n.clienteNome],
          ['NUIT', n.clienteNuit],
          ['Data de emissão', diaEHora(n.dataEmissao)],
          ['Natureza', NATUREZAS[n.natureza]],
          ['Conta creditada', n.contaCredito],
          ['Motivo', n.motivo],
          ['Estado', ESTADOS_DE_NOTA[n.estado]],
          ['Recebida em', n.recebimento && diaEHora(n.recebimento.recebidoEm)],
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
      {porTratar && (
        <div className="accoes">
          {oferece('faturacao:nd:liquidar') && (
            <BotaoDeGravar razao={razao} onClick={() => setActo('receber')}>
              Receber
            </BotaoDeGravar>
          )}
          {oferece('faturacao:nd:cancelar') && (
            <BotaoDeGravar className="secundario" razao={razao} onClick={() => setActo('cancelar')}>
              Cancelar nota
            </BotaoDeGravar>
          )}
        </div>
      )}
      {razao && <p className="aviso">{razao}</p>}
      {porTratar && acto === 'receber' && (
        <NovoRecebimento
          caminho={`/notas-debito/${n.id}/recebimentos`}
          valor={n.total}
          fixo
          fechar={() => setActo(undefined)}
          feito={() => {
            setActo(undefined);
            setFeito('Recebimento registado.');
          }}
        />
      )}
      {porTratar && acto === 'cancelar' && (
        <Formulario
          botao="Confirmar cancelamento"
          indisponivel={razao}
          desistir={{ botao: 'Fechar', aoDesistir: () => setActo(undefined) }}
          enviar={async (dados) => {
            await pedir('POST', `/notas-debito/${n.id}/cancelamento`, { motivo: dados('motivo').trim() });
            setActo(undefined);
            setFeito('Nota de débito cancelada.');
            await consultas.invalidateQueries();
          }}
        >
          <Campo rotulo="Motivo do cancelamento" name="motivo" maxLength={500} ajuda="Pelo menos 5 caracteres." />
        </Formulario>
      )}
    </>
  );
}
