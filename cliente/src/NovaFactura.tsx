import { Link, useNavigate } from '@tanstack/react-router';
import { useEffect, useId, useRef, useState, type FormEvent, type RefObject } from 'react';
import { AvisoDeCredito, camposDe, Campo, ContextoCampos, Erro, Escolha, Espera, mudarEFocar, Titulo } from './comum';
import { useIndisponivel, useTaxas } from './consultas';
import { useSessao } from './contexto';
import {
  decimalDigitado,
  emDinheiro,
  emPercentagem,
  estimar,
  MAXIMO_DO_DOCUMENTO,
  PEDE_A_VIRGULA,
  pontoAmbiguo,
  somar,
  taxaZero,
} from './dinheiro';
import { diaDoVencimento, linhaNova, pedidoDe, taxaDaLinha, useEmissao, type Linha, type Rascunho } from './emissao';
import { Escolher } from './Escolher';
import { taxasNoDia } from './iva';
import { dia, diaMais, doCampo, paraCampo } from './maputo';
import type { Esquemas } from './servidor';

/** O que o contrato aceita. */
const MAXIMO_DE_LINHAS = 200;

export function NovaFactura() {
  const { rascunho, abrir, emitida } = useEmissao();
  const noEcra = useRef(true);
  useEffect(() => {
    noEcra.current = true;
    return () => void (noEcra.current = false);
  }, []);
  // Só ao abrir: depois de emitir não nasce outro rascunho com o ecrã a sair.
  useEffect(() => abrir(), []);
  return (
    <>
      <Titulo>Nova factura</Titulo>
      {emitida && !rascunho && (
        <p role="status">
          Factura {emitida.numero} emitida.{' '}
          <Link to="/facturas/$id" params={{ id: emitida.id }}>
            Ver a factura
          </Link>
        </p>
      )}
      {emitida && !rascunho && <AvisoDeCredito aviso={emitida.avisoDeCredito} />}
      {emitida && !rascunho && (
        <button type="button" onClick={abrir}>
          Emitir outra
        </button>
      )}
      {rascunho && <Formulario rascunho={rascunho} noEcra={noEcra} />}
    </>
  );
}

function Formulario({ rascunho, noEcra }: { rascunho: Rascunho; noEcra: RefObject<boolean> }) {
  const { pendente, mudar, emitir, emitirOutra, falhar, esquecerErro, aEmitir, erro, jaEmitida } = useEmissao();
  const emDuvida = pendente !== null && !aEmitir;
  const { pode } = useSessao();
  const navegar = useNavigate();
  const razao = useIndisponivel('emitir');
  const idRazao = useId();
  const { taxas, erro: falhaDasTaxas, repetir: relerTaxas } = useTaxas();
  const tabela = taxas?.iva ?? [];
  /** O que a pergunta mostra é o que se envia: fica tudo parado no momento em que se pede. */
  const [aConfirmar, setAConfirmar] = useState<Confirmar | null>(null);
  // Com uma razão para não emitir, a pergunta desaparece de vez, e não volta com o pedido antigo.
  if (razao && aConfirmar) setAConfirmar(null);
  const voltou = useRef(false);
  const focarSeVoltou = (botao: HTMLButtonElement | null) => {
    if (botao && voltou.current) {
      voltou.current = false;
      botao.focus();
    }
  };

  // Depois de pedida, a taxa e as datas são as do pedido, mesmo que entretanto mudem.
  const emissao = pendente?.dataEmissao ?? rascunho.dataEmissao ?? new Date().toISOString();
  const taxaDe = (linha: Linha, i: number) => pendente?.linhas[i]?.taxaIva ?? taxaDaLinha(linha, tabela, emissao);
  const vencimento = pendente ? paraCampo(pendente.dataVencimento).slice(0, 10) : diaDoVencimento(rascunho, emissao);

  const estimativas = rascunho.linhas.map((linha, i): ReturnType<typeof estimar> =>
    pontoAmbiguo(linha.quantidade)
      ? { excede: { quantidade: PEDE_A_VIRGULA } }
      : estimar({
          quantidade: decimalDigitado(linha.quantidade),
          precoUnitario: decimalDigitado(linha.precoUnitario),
          desconto: decimalDigitado(linha.desconto),
          taxaIva: taxaDe(linha, i),
        }),
  );
  const valores = estimativas.flatMap((e) => (e.valores ? [e.valores] : []));
  const totais = valores.length === rascunho.linhas.length ? somar(valores) : undefined;

  const mudarLinha = (chave: string, mudanca: Partial<Linha>) =>
    mudar({ linhas: rascunho.linhas.map((l) => (l.chave === chave ? { ...l, ...mudanca } : l)) });

  function perguntar(evento: FormEvent) {
    evento.preventDefault();
    if (razao) return;
    try {
      const pedido = pedidoDe(rascunho, tabela);
      esquecerErro();
      setAConfirmar({ pedido, cliente: rascunho.cliente?.nome ?? '', total: totais && emDinheiro(totais.total) });
    } catch (falta) {
      falhar(falta);
    }
  }

  async function enviar(pedido: Esquemas['PedidoDeFatura']) {
    const fatura = await emitir(pedido);
    // Quem entretanto saiu do ecrã não é puxado para a factura.
    if (!noEcra.current) return;
    setAConfirmar(null);
    if (fatura) await navegar({ to: '/facturas/$id', params: { id: fatura.id } });
  }

  const campos = camposDe(erro);
  return (
    <form noValidate onSubmit={perguntar}>
      <Erro erro={erro} />
      {emDuvida && (
        <p className="aviso urgente">
          Não se sabe se a factura foi emitida. Pode carregar em «Repetir» sem risco: o servidor não emite duas. Até se
          saber, os dados ficam como estão. Se fechar a aplicação antes, procure-a primeiro na lista.
        </p>
      )}
      {falhaDasTaxas && <Espera erro={falhaDasTaxas} repetir={relerTaxas} />}
      <ContextoCampos value={campos}>
        <fieldset className="linha" disabled={aEmitir || aConfirmar !== null || pendente !== null || jaEmitida}>
          <legend className="escondido">Dados da factura</legend>
          <Cliente rascunho={rascunho} erro={campos.cliente} />
          <Campo
            rotulo="Data de emissão (hora de Maputo)"
            name="dataEmissao"
            type="datetime-local"
            value={paraCampo(emissao)}
            onChange={(e) => mudar({ dataEmissao: doCampo(e.target.value) })}
          />
          <Campo
            rotulo="Data de vencimento"
            name="dataVencimento"
            type="date"
            value={vencimento}
            onChange={(e) => mudar({ vencimento: e.target.value })}
          />
          {rascunho.linhas.map((linha, i) => (
            <LinhaDoRascunho
              key={linha.chave}
              numero={i + 1}
              linha={linha}
              taxas={taxasNoDia(tabela, diaMais(emissao, 0))}
              taxa={taxaDe(linha, i)}
              estimativa={estimativas[i] ?? { excede: {} }}
              comProdutos={pode('produtos:ver')}
              mudar={(mudanca) => mudarLinha(linha.chave, mudanca)}
              retirar={
                rascunho.linhas.length > 1
                  ? () => {
                      // Os erros do servidor vêm pelo número da linha, que muda.
                      mudarEFocar(
                        () => {
                          esquecerErro();
                          mudar({ linhas: rascunho.linhas.filter((l) => l.chave !== linha.chave) });
                        },
                        // A linha que fica no lugar desta ou, se era a última, «Juntar linha».
                        `[data-linha="${i}"] input, [data-linha="${i}"] button, [data-foco="juntar"]`,
                      );
                    }
                  : undefined
              }
            />
          ))}
          <button
            type="button"
            className="secundario"
            data-foco="juntar"
            disabled={rascunho.linhas.length >= MAXIMO_DE_LINHAS}
            onClick={() => mudar({ linhas: [...rascunho.linhas, linhaNova()] })}
          >
            Juntar linha
          </button>
          <Campo
            rotulo="Observações"
            name="observacoes"
            maxLength={1000}
            value={rascunho.observacoes}
            onChange={(e) => mudar({ observacoes: e.target.value })}
          />
        </fieldset>
      </ContextoCampos>

      <section aria-label="Totais (estimativa)">
        <h2>Totais (estimativa)</h2>
        <dl>
          {(
            [
              ['Subtotal', totais?.subtotal],
              ['IVA', totais?.iva],
              ['Total', totais?.total],
            ] as const
          ).map(([termo, valor]) => (
            <div key={termo}>
              <dt>{termo}</dt>
              <dd>{valor === undefined ? '—' : emDinheiro(valor)}</dd>
            </div>
          ))}
        </dl>
        {totais && totais.total >= MAXIMO_DO_DOCUMENTO && (
          <p className="erro">O total chega a 10 biliões: o servidor não o aceita.</p>
        )}
        <p>
          <small>Os valores que ficam na factura são os calculados pelo servidor.</small>
        </p>
      </section>

      {razao && (
        <p id={idRazao} className="aviso">
          {razao}
        </p>
      )}
      {jaEmitida ? (
        <div className="accoes">
          <Link to="/facturas/$id" params={{ id: rascunho.id }}>
            Ver a factura já emitida
          </Link>
          <button type="button" onClick={emitirOutra}>
            Emitir outra factura
          </button>
        </div>
      ) : emDuvida ? (
        <div className="accoes">
          <button
            type="button"
            disabled={!!razao}
            aria-describedby={razao ? idRazao : undefined}
            onClick={() => void enviar(pendente)}
          >
            Repetir
          </button>
          <Link to="/facturas">Ver facturas</Link>
        </div>
      ) : aConfirmar ? (
        <Confirmacao
          {...aConfirmar}
          aEmitir={aEmitir}
          confirmar={() => void enviar(aConfirmar.pedido)}
          voltar={() => {
            voltou.current = true;
            setAConfirmar(null);
          }}
        />
      ) : (
        <button ref={focarSeVoltou} type="submit" disabled={aEmitir || !!razao} aria-describedby={razao ? idRazao : undefined}>
          Emitir factura
        </button>
      )}
    </form>
  );
}

interface Confirmar {
  pedido: Esquemas['PedidoDeFatura'];
  cliente: string;
  total?: string;
}

function Confirmacao({
  pedido,
  cliente,
  total,
  aEmitir,
  confirmar,
  voltar,
}: Confirmar & { aEmitir: boolean; confirmar: () => void; voltar: () => void }) {
  const caixa = useRef<HTMLDivElement>(null);
  useEffect(() => caixa.current?.focus(), []);
  return (
    <div ref={caixa} role="alertdialog" aria-labelledby="confirmar-titulo" tabIndex={-1} className="aviso">
      <h2 id="confirmar-titulo">Emitir esta factura?</h2>
      <p>
        Factura a {cliente}
        {total && `, total estimado de ${total} MT`}. Depois de emitida, não se pode alterar.
      </p>
      <p>
        Emissão: {dia(pedido.dataEmissao)}, {paraCampo(pedido.dataEmissao).slice(11)}. Vencimento:{' '}
        {dia(pedido.dataVencimento)}.
      </p>
      <div className="accoes">
        <button type="button" disabled={aEmitir} onClick={confirmar}>
          Confirmar e emitir
        </button>
        <button type="button" className="secundario" disabled={aEmitir} onClick={voltar}>
          Voltar a editar
        </button>
      </div>
    </div>
  );
}

function Cliente({ rascunho, erro }: { rascunho: Rascunho; erro?: string }) {
  const { mudar } = useEmissao();
  const id = useId();
  return (
    <fieldset aria-describedby={erro ? id : undefined}>
      <legend>Cliente</legend>
      {rascunho.cliente ? (
        <p>
          {rascunho.cliente.nome} — NUIT {rascunho.cliente.nuit}{' '}
          {/* Outro cliente, outro prazo. */}
          <button
            type="button"
            className="secundario"
            onClick={() => mudarEFocar(() => mudar({ cliente: undefined, vencimento: null }), '[data-foco="cliente"]')}
          >
            Mudar de cliente
          </button>
        </p>
      ) : (
        <Escolher<Esquemas['Cliente']>
          rotulo="Pesquisar cliente"
          foco="cliente"
          caminho="/clientes"
          detalhe={(c) => `NUIT ${c.nuit}`}
          escolher={(cliente) => mudarEFocar(() => mudar({ cliente }), '[name="dataEmissao"]')}
        />
      )}
      {erro && (
        <small id={id} className="erro-campo">
          {erro}
        </small>
      )}
    </fieldset>
  );
}

export function LinhaDoRascunho({
  numero,
  linha,
  taxas,
  taxa,
  estimativa,
  comProdutos,
  mudar,
  retirar,
}: {
  numero: number;
  linha: Linha;
  taxas: string[];
  taxa: string;
  estimativa: ReturnType<typeof estimar>;
  comProdutos: boolean;
  mudar: (mudanca: Partial<Linha>) => void;
  retirar?: () => void;
}) {
  const chave = (campo: string) => `linhas[${numero - 1}].${campo}`;
  const texto = (campo: 'descricao' | 'quantidade' | 'precoUnitario' | 'desconto' | 'motivoIsencao') => ({
    name: chave(campo),
    value: linha[campo],
    onChange: (e: { target: { value: string } }) => mudar({ [campo]: e.target.value }),
  });
  return (
    <fieldset data-linha={numero - 1}>
      <legend>Linha {numero}</legend>
      {comProdutos &&
        (linha.produto ? (
          <p>
            Produto: {linha.produto.sku}{' '}
            <button
              type="button"
              className="secundario"
              onClick={() => mudarEFocar(() => mudar({ produto: undefined, taxaIva: taxa }), `[data-foco="produto-${numero}"]`)}
            >
              Retirar produto
            </button>
          </p>
        ) : (
          <Escolher<Esquemas['Produto']>
            rotulo="Pesquisar produto"
            foco={`produto-${numero}`}
            caminho="/produtos"
            detalhe={(p) => `${p.sku}, ${emDinheiro(p.precoVenda)} MT`}
            escolher={(produto) =>
              mudarEFocar(
                () =>
                  mudar({
                    produto,
                    descricao: produto.nome,
                    precoUnitario: produto.precoVenda.replace('.', ','),
                    taxaIva: '',
                  }),
                `[name="${chave('descricao')}"]`,
              )
            }
          />
        ))}
      <Campo rotulo="Descrição" maxLength={500} {...texto('descricao')} />
      <Campo rotulo="Quantidade" inputMode="decimal" erro={estimativa.excede.quantidade} {...texto('quantidade')} />
      <Campo
        rotulo="Preço unitário (MT)"
        inputMode="decimal"
        erro={estimativa.excede.precoUnitario}
        {...texto('precoUnitario')}
      />
      <Campo rotulo="Desconto (MT)" inputMode="decimal" erro={estimativa.excede.desconto} {...texto('desconto')} />
      <Escolha rotulo="Taxa de IVA" name={chave('taxaIva')} value={taxa} onChange={(e) => mudar({ taxaIva: e.target.value })}>
        {/* A escolhida pode não vigorar no dia: mostra-se na mesma, e o servidor decide. */}
        {[...new Set([...taxas, taxa])].map((t) => (
          <option key={t} value={t}>
            {t ? emPercentagem(t) : 'Sem taxa em vigor'}
          </option>
        ))}
      </Escolha>
      {taxa && taxaZero(taxa) && <Campo rotulo="Motivo de isenção" maxLength={500} {...texto('motivoIsencao')} />}
      {estimativa.valores && (
        <p>
          Estimativa: {emDinheiro(estimativa.valores.subtotal)} + IVA {emDinheiro(estimativa.valores.iva)} ={' '}
          {emDinheiro(estimativa.valores.total)} MT
        </p>
      )}
      {retirar && (
        <button type="button" className="secundario" aria-label={`Retirar linha ${numero}`} onClick={retirar}>
          Retirar linha
        </button>
      )}
    </fieldset>
  );
}
