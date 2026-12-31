/**
 * Facturas de contingência: as que se passaram em papel numa paragem e se copiam depois. A regra fiscal é provisória
 * (questão C7), e por isso o ecrã vive todo aqui: muda-se ou tira-se sem mexer na emissão normal.
 */
import { useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate } from '@tanstack/react-router';
import { useRef, useState } from 'react';
import { AvisoDeCredito, BotaoDeGravar, Campo, Erro, Espera, mudarEFocar, Titulo, useAccao, aviso } from './comum';
import { useIndisponivel, useModulos, useTaxas } from './consultas';
import { usePedir, useSessao } from './contexto';
import { com2Casas, decimalDigitado, emDinheiro, estimar, pontoAmbiguo, PEDE_A_VIRGULA, somar } from './dinheiro';
import { diaDoVencimento, linhaNova, pedidoDe, taxaDaLinha, type Linha } from './emissao';
import { Escolher } from './Escolher';
import { FormularioDeDocumento } from './FormularioDeDocumento';
import { recusaDoCampo } from './formularios';
import { useGaveta } from './Impressao';
import { taxasNoDia } from './iva';
import { dia, doCampo, paraCampo } from './maputo';
import { CamposDoMeio, MEIOS, meioDoPedido } from './Meios';
import { LinhaDoRascunho } from './NovaFactura';
import { decimalDe, JaRegistada, useOperacao } from './operacao';
import { Recusa, type Esquemas } from './servidor';

type Pedido = Esquemas['PedidoDeContingencia'];

const TITULO = 'Registar factura de contingência';
const PERMISSAO = 'faturacao:contingencia:registar';

/** O cliente que o servidor cria em todas as instalações. O contrato não publica o identificador. */
const CONSUMIDOR_FINAL: Esquemas['Cliente'] = {
  id: '00000000-0000-4000-8000-000000000999',
  codigo: 'CF-000000',
  activo: true,
  nome: 'Consumidor Final',
  tipo: 'FISICA',
  nuit: '999999999',
  diasPagamento: 0,
};

/** O botão na lista das facturas. Registar não é emitir: um relógio atrasado não o impede. */
export function EntradaDaContingencia() {
  const { pode, porPin } = useSessao();
  const navegar = useNavigate();
  const razao = useIndisponivel('gravar', 'FATURACAO');
  // Em Leitura o servidor tira a permissão: a acção mostra-se indisponível, com a razão.
  const emLeitura = useModulos().data?.find((m) => m.codigo === 'FATURACAO')?.estado === 'LEITURA';
  if (porPin || !(pode(PERMISSAO) || emLeitura)) return null;
  return (
    <BotaoDeGravar className="secundario" razao={razao} onClick={() => void navegar({ to: '/facturas/contingencia' })}>
      {TITULO}
    </BotaoDeGravar>
  );
}

export function Contingencia() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const navegar = useNavigate();
  const operacao = useOperacao('/faturas/contingencia');
  const abrirGaveta = useGaveta();
  const [feita, setFeita] = useState<Esquemas['Fatura']>();
  /** A data do papel fica de uma factura para a seguinte: numa paragem são várias do mesmo dia. */
  const [data, setData] = useState('');
  /** O pedido que ficou sem resposta antes de se sair do ecrã. */
  const [pendente, setPendente] = useState(() => (operacao.emDuvida ? (operacao.corpo() as Pedido | undefined) : undefined));
  const repeticao = useAccao();
  /** O id que o servidor diz já ter factura: não se volta a usar. */
  const [jaFeita, setJaFeita] = useState('');

  async function registar(pedido: Pedido) {
    setJaFeita('');
    const fatura = await operacao
      .fazer(() => pedir<Esquemas['Fatura']>('POST', '/faturas/contingencia', pedido), pedido)
      .catch((erro: unknown) => {
        if (erro instanceof Recusa && erro.codigo === 'FATURA_JA_EMITIDA') setJaFeita(pedido.id);
        throw erro;
      });
    abrirGaveta(fatura.abrirGaveta, pedido.id);
    consultas.setQueryData(['fatura', fatura.id], fatura);
    await consultas.invalidateQueries();
    setPendente(undefined);
    setFeita(fatura);
  }

  return (
    <>
      <Titulo>{TITULO}</Titulo>
      {jaFeita && (
        <div className="accoes">
          <Link to="/facturas/$id" params={{ id: jaFeita }}>
            Ver a factura já registada
          </Link>
          <button type="button" className="secundario" onClick={() => (operacao.recomecar(), setJaFeita(''))}>
            Registar como outra
          </button>
        </div>
      )}
      {feita ? (
        <>
          <p role="status">Factura {feita.numero} registada.</p>
          <AvisoDeCredito aviso={feita.avisoDeCredito} />
          <div className="accoes">
            <button type="button" autoFocus onClick={() => mudarEFocar(() => setFeita(undefined), '[name="numero"]')}>
              Registar outra
            </button>
            <Link to="/facturas/$id" params={{ id: feita.id }}>
              Ver a factura
            </Link>
          </div>
        </>
      ) : pendente ? (
        <>
          <Erro erro={repeticao.erro} />
          <p>
            Factura {pendente.numero}, de {dia(pendente.dataEmissao)}, total {emDinheiro(com2Casas(pendente.total))} MT.
          </p>
          <button
            type="button"
            disabled={repeticao.aDecorrer}
            onClick={() => void repeticao.executar(() => registar(pendente))}
          >
            Repetir
          </button>
          <JaRegistada operacao={{ ...operacao, recomecar: () => (operacao.recomecar(), setPendente(undefined)) }} />
          {/* Recusada de vez: não ficou registada, e volta-se a copiar. */}
          {!!repeticao.erro && !operacao.emDuvida && (
            <button type="button" className="secundario" onClick={() => setPendente(undefined)}>
              Voltar ao formulário
            </button>
          )}
        </>
      ) : (
        <Copia
          operacao={operacao}
          data={data}
          mudarData={setData}
          registar={registar}
          fechar={() => void navegar({ to: '/facturas' })}
        />
      )}
    </>
  );
}

function Copia({
  operacao,
  data,
  mudarData,
  registar,
  fechar,
}: {
  operacao: ReturnType<typeof useOperacao>;
  data: string;
  mudarData: (data: string) => void;
  registar: (pedido: Pedido) => Promise<void>;
  fechar: () => void;
}) {
  const { pode } = useSessao();
  const razao = useIndisponivel('gravar', 'FATURACAO');
  const { taxas, erro: falhaDasTaxas, repetir: relerTaxas } = useTaxas();
  const tabela = taxas?.iva ?? [];
  const [cliente, setCliente] = useState<Esquemas['Cliente']>();
  const [vencimento, setVencimento] = useState<string | null>(null);
  const [linhas, setLinhas] = useState(() => [linhaNova()]);
  const consumidorFinal = cliente?.id === CONSUMIDOR_FINAL.id;
  const recebe = pode('faturacao:fatura:pagar');
  /** O Consumidor Final nunca fica a dever: começa com um pagamento. */
  const [juntos, setJuntos] = useState<string[]>([]);
  const [primeiro] = useState(() => crypto.randomUUID());
  const pagamentos = !recebe ? [] : consumidorFinal ? [primeiro, ...juntos] : juntos;
  const caixas = useRef(new Map<string, HTMLFieldSetElement>());

  // Sem data ainda, as taxas e a estimativa são as de hoje.
  const emissao = (data && doCampo(`${data}T12:00`)) || new Date().toISOString();
  const diaDoPapel = data || paraCampo(emissao).slice(0, 10);
  const rascunho = { id: operacao.id(), cliente, dataEmissao: emissao, vencimento, linhas, observacoes: '' };
  const venceEm = diaDoVencimento(rascunho, emissao);
  const estimativas = linhas.map((linha): ReturnType<typeof estimar> =>
    pontoAmbiguo(linha.quantidade)
      ? { excede: { quantidade: PEDE_A_VIRGULA } }
      : estimar({
          quantidade: decimalDigitado(linha.quantidade),
          precoUnitario: decimalDigitado(linha.precoUnitario),
          desconto: decimalDigitado(linha.desconto),
          taxaIva: taxaDaLinha(linha, tabela, emissao),
        }),
  );
  const valores = estimativas.flatMap((e) => (e.valores ? [e.valores] : []));
  const estimado = valores.length === linhas.length ? somar(valores).total : undefined;

  const mudarLinha = (chave: string, mudanca: Partial<Linha>) =>
    setLinhas((ls) => ls.map((l) => (l.chave === chave ? { ...l, ...mudanca } : l)));

  function montar(dados: (nome: string) => string): Pedido {
    const numero = dados('numero').trim();
    const total = decimalDe(dados, 'total');
    if (!numero) throw recusaDoCampo('numero', 'Indique o número que está no papel.');
    if (!data) throw recusaDoCampo('dataEmissao', 'Indique a data que está no papel.');
    if (data > paraCampo(new Date().toISOString()).slice(0, 10)) {
      throw recusaDoCampo('dataEmissao', 'A data do papel não pode ser futura.');
    }
    if (!total) throw recusaDoCampo('total', 'Indique o total que está no papel.');
    const { linhas: doPedido } = pedidoDe(rascunho, tabela);
    if (consumidorFinal && !recebe) {
      throw aviso('Uma factura ao Consumidor Final regista-se com o pagamento, e a sua conta não pode registar pagamentos.');
    }
    const recebidoEm = new Date().toISOString();
    const recebimentos = pagamentos.map((chave) => {
      const caixa = caixas.current.get(chave);
      const campo = (nome: string) => caixa?.querySelector<HTMLInputElement>(`[name="${nome}"]`)?.value ?? '';
      // Com um só pagamento, o valor em branco é o total do papel.
      const valor = decimalDe(campo, 'valor') || (pagamentos.length === 1 ? total : '');
      if (!valor) throw recusaDoCampo('valor', 'Indique o valor de cada pagamento.');
      return { id: crypto.randomUUID(), valor, recebidoEm, ...meioDoPedido(campo) };
    });
    return {
      id: operacao.id(),
      numero,
      cliente: rascunho.cliente?.id ?? '',
      dataEmissao: data,
      dataVencimento: venceEm,
      total,
      linhas: doPedido,
      ...(recebimentos.length > 0 && { recebimentos }),
    };
  }

  return (
    <>
      <p className="aviso">O stock não baixa: registe a saída à parte. Depois de registada, não se pode corrigir.</p>
      {falhaDasTaxas && <Espera erro={falhaDasTaxas} repetir={relerTaxas} />}
      <FormularioDeDocumento<Pedido>
        botao="Conferir"
        pergunta="O que está aqui é o que está no papel?"
        confirmar="Confirmar e registar"
        duvida="Não se sabe se a factura foi registada. Pode confirmar outra vez sem risco: o servidor não regista duas."
        razao={razao}
        operacao={operacao}
        montar={montar}
        enviar={registar}
        fechar={fechar}
        resumo={(pedido) => (
          <>
            <p>
              Factura {pedido.numero}, de {dia(pedido.dataEmissao)}, a {cliente?.nome}: {emDinheiro(com2Casas(pedido.total))} MT.
            </p>
            {pedido.recebimentos?.map((r) => (
              <p key={r.id}>
                Recebido agora: {emDinheiro(com2Casas(r.valor))} MT em {MEIOS[r.meio]}.
              </p>
            ))}
            <p>Depois não se pode corrigir: um papel mal copiado só se acerta com nota de crédito.</p>
          </>
        )}
      >
        <Cliente cliente={cliente} escolher={(c) => (setCliente(c), setVencimento(null))} />
        <Campo rotulo="Número do papel" name="numero" maxLength={30} />
        <Campo rotulo="Data do papel" name="dataEmissao" type="date" value={data} onChange={(e) => mudarData(e.target.value)} />
        <Campo
          rotulo="Data de vencimento"
          name="dataVencimento"
          type="date"
          value={data ? venceEm : ''}
          onChange={(e) => setVencimento(e.target.value)}
        />
        {linhas.map((linha, i) => (
          <LinhaDoRascunho
            key={linha.chave}
            numero={i + 1}
            linha={linha}
            taxas={taxasNoDia(tabela, diaDoPapel)}
            taxa={taxaDaLinha(linha, tabela, emissao)}
            estimativa={estimativas[i] ?? { excede: {} }}
            comProdutos={pode('produtos:ver')}
            mudar={(mudanca) => mudarLinha(linha.chave, mudanca)}
            retirar={
              linhas.length > 1
                ? () =>
                    mudarEFocar(
                      () => setLinhas((ls) => ls.filter((l) => l.chave !== linha.chave)),
                      `[data-linha="${i}"] input, [data-linha="${i}"] button, [data-foco="juntar"]`,
                    )
                : undefined
            }
          />
        ))}
        <button
          type="button"
          className="secundario"
          data-foco="juntar"
          onClick={() => setLinhas((ls) => [...ls, linhaNova()])}
        >
          Juntar linha
        </button>
        {estimado !== undefined && <p>As linhas somam cerca de {emDinheiro(estimado)} MT.</p>}
        <Campo rotulo="Total do papel, com IVA (MT)" name="total" inputMode="decimal" />
        {recebe && (
          <>
            <p>
              O dinheiro entra na sessão de caixa aberta agora, com a data de hoje: registe antes de a fechar.
              {!consumidorFinal && ' Sem pagamento, a factura fica por receber.'}
            </p>
            {pagamentos.map((chave, i) => (
              <Pagamento
                key={chave}
                numero={i + 1}
                guardar={(caixa) => {
                  if (caixa) caixas.current.set(chave, caixa);
                }}
                retirar={juntos.includes(chave) ? () => setJuntos((js) => js.filter((j) => j !== chave)) : undefined}
              />
            ))}
            <button type="button" className="secundario" onClick={() => setJuntos((js) => [...js, crypto.randomUUID()])}>
              Juntar pagamento
            </button>
          </>
        )}
      </FormularioDeDocumento>
    </>
  );
}

function Pagamento({
  numero,
  guardar,
  retirar,
}: {
  numero: number;
  guardar: (caixa: HTMLFieldSetElement | null) => void;
  retirar?: () => void;
}) {
  return (
    <fieldset ref={guardar}>
      <legend>Pagamento {numero}</legend>
      <Campo rotulo="Valor (MT)" name="valor" inputMode="decimal" />
      <CamposDoMeio />
      {retirar && (
        <button type="button" className="secundario" aria-label={`Retirar pagamento ${numero}`} onClick={retirar}>
          Retirar pagamento
        </button>
      )}
    </fieldset>
  );
}

function Cliente({
  cliente,
  escolher,
}: {
  cliente?: Esquemas['Cliente'];
  escolher: (cliente?: Esquemas['Cliente']) => void;
}) {
  const { pode } = useSessao();
  return (
    <fieldset>
        <legend>Cliente</legend>
        {cliente ? (
          <p>
            {cliente.nome} — NUIT {cliente.nuit}{' '}
            <button
              type="button"
              className="secundario"
              onClick={() => mudarEFocar(() => escolher(undefined), '[data-foco="cliente"]')}
            >
              Mudar de cliente
            </button>
          </p>
        ) : (
          <>
            <button
              type="button"
              className="secundario"
              onClick={() => mudarEFocar(() => escolher(CONSUMIDOR_FINAL), '[name="numero"]')}
            >
              Consumidor Final
            </button>
            {pode('clientes:ver') && (
              <Escolher<Esquemas['Cliente']>
                rotulo="Pesquisar cliente"
                foco="cliente"
                caminho="/clientes"
                detalhe={(c) => `NUIT ${c.nuit}`}
                escolher={(c) => mudarEFocar(() => escolher(c), '[name="numero"]')}
              />
            )}
          </>
        )}
    </fieldset>
  );
}
