import { Link, useNavigate } from '@tanstack/react-router';
import { useEffect, useId, useRef, useState, type FormEvent, type RefObject } from 'react';
import { camposDe, Campo, ContextoCampos, Erro, Escolha, Titulo } from './comum';
import { useIndisponivel, useTaxas } from './consultas';
import { useSessao } from './contexto';
import { decimalDigitado, emDinheiro, emPercentagem, estimar, MAXIMO_DO_DOCUMENTO, somar, taxaZero } from './dinheiro';
import { diaDoVencimento, linhaNova, pedidoDe, taxaDaLinha, useEmissao, type Linha, type Rascunho } from './emissao';
import { Escolher } from './Escolher';
import { doCampo, paraCampo } from './maputo';
import { comTaxa } from './Produtos';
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
  const { mudar, emitir, falhar, esquecerErro, aEmitir, erro, incerto } = useEmissao();
  const { pode } = useSessao();
  const navegar = useNavigate();
  const razao = useIndisponivel('emitir');
  const idRazao = useId();
  const taxas = useTaxas();
  const [aConfirmar, setAConfirmar] = useState<Esquemas['PedidoDeFatura'] | null>(null);
  const voltou = useRef(false);
  const focarSeVoltou = (botao: HTMLButtonElement | null) => {
    if (botao && voltou.current) {
      voltou.current = false;
      botao.focus();
    }
  };

  const estimativas = rascunho.linhas.map((linha) =>
    estimar({
      quantidade: decimalDigitado(linha.quantidade),
      precoUnitario: decimalDigitado(linha.precoUnitario),
      desconto: decimalDigitado(linha.desconto),
      taxaIva: taxaDaLinha(linha, taxas),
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
      setAConfirmar(pedidoDe(rascunho, taxas));
    } catch (falta) {
      falhar(falta);
    }
  }

  async function confirmar() {
    if (!aConfirmar) return;
    const fatura = await emitir(aConfirmar);
    // Quem entretanto saiu do ecrã não é puxado para a factura.
    if (!noEcra.current) return;
    setAConfirmar(null);
    if (fatura) await navegar({ to: '/facturas/$id', params: { id: fatura.id } });
  }

  const campos = camposDe(erro);
  return (
    <form noValidate onSubmit={perguntar}>
      <Erro erro={erro} />
      {incerto && (
        <p className="aviso urgente">
          Não se sabe se a factura foi emitida. Pode carregar em «Emitir factura» outra vez sem risco, sem mudar os
          dados: o servidor não emite duas. Se sair da aplicação antes, procure-a primeiro na lista.
        </p>
      )}
      <ContextoCampos value={campos}>
        <fieldset className="linha" disabled={aEmitir || (aConfirmar !== null && !razao)}>
          <legend className="escondido">Dados da factura</legend>
          <Cliente rascunho={rascunho} erro={campos.cliente} />
          <Campo
            rotulo="Data de emissão (hora de Maputo)"
            name="dataEmissao"
            type="datetime-local"
            value={paraCampo(rascunho.dataEmissao)}
            onChange={(e) => mudar({ dataEmissao: doCampo(e.target.value) })}
          />
          <Campo
            rotulo="Data de vencimento"
            name="dataVencimento"
            type="date"
            value={diaDoVencimento(rascunho)}
            onChange={(e) => mudar({ vencimento: e.target.value })}
          />
          {rascunho.linhas.map((linha, i) => (
            <LinhaDoRascunho
              key={linha.chave}
              numero={i + 1}
              linha={linha}
              taxas={taxas}
              estimativa={estimativas[i] ?? { excede: {} }}
              comProdutos={pode('produtos:ver')}
              mudar={(mudanca) => mudarLinha(linha.chave, mudanca)}
              retirar={
                rascunho.linhas.length > 1
                  ? () => {
                      // Os erros do servidor vêm pelo número da linha, que muda.
                      esquecerErro();
                      mudar({ linhas: rascunho.linhas.filter((l) => l.chave !== linha.chave) });
                    }
                  : undefined
              }
            />
          ))}
          <button
            type="button"
            className="secundario"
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
      {aConfirmar && !razao ? (
        <Confirmacao
          cliente={rascunho.cliente?.nome ?? ''}
          total={totais && emDinheiro(totais.total)}
          aEmitir={aEmitir}
          confirmar={() => void confirmar()}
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

function Confirmacao({
  cliente,
  total,
  aEmitir,
  confirmar,
  voltar,
}: {
  cliente: string;
  total?: string;
  aEmitir: boolean;
  confirmar: () => void;
  voltar: () => void;
}) {
  const caixa = useRef<HTMLDivElement>(null);
  useEffect(() => caixa.current?.focus(), []);
  return (
    <div ref={caixa} role="alertdialog" aria-labelledby="confirmar-titulo" tabIndex={-1} className="aviso">
      <h2 id="confirmar-titulo">Emitir esta factura?</h2>
      <p>
        Factura a {cliente}
        {total && `, total estimado de ${total} MT`}. Depois de emitida, não se pode alterar.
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
          <button type="button" className="secundario" onClick={() => mudar({ cliente: undefined, vencimento: null })}>
            Mudar de cliente
          </button>
        </p>
      ) : (
        <Escolher<Esquemas['Cliente']>
          rotulo="Pesquisar cliente"
          caminho="/clientes"
          detalhe={(c) => `NUIT ${c.nuit}`}
          escolher={(cliente) => mudar({ cliente })}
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

function LinhaDoRascunho({
  numero,
  linha,
  taxas,
  estimativa,
  comProdutos,
  mudar,
  retirar,
}: {
  numero: number;
  linha: Linha;
  taxas: string[];
  estimativa: ReturnType<typeof estimar>;
  comProdutos: boolean;
  mudar: (mudanca: Partial<Linha>) => void;
  retirar?: () => void;
}) {
  const taxa = taxaDaLinha(linha, taxas);
  const chave = (campo: string) => `linhas[${numero - 1}].${campo}`;
  const texto = (campo: 'descricao' | 'quantidade' | 'precoUnitario' | 'desconto' | 'motivoIsencao') => ({
    name: chave(campo),
    value: linha[campo],
    onChange: (e: { target: { value: string } }) => mudar({ [campo]: e.target.value }),
  });
  return (
    <fieldset>
      <legend>Linha {numero}</legend>
      {comProdutos &&
        (linha.produto ? (
          <p>
            Produto: {linha.produto.sku}{' '}
            <button type="button" className="secundario" onClick={() => mudar({ produto: undefined })}>
              Retirar produto
            </button>
          </p>
        ) : (
          <Escolher<Esquemas['Produto']>
            rotulo="Pesquisar produto"
            caminho="/produtos"
            detalhe={(p) => `${p.sku}, ${emDinheiro(p.precoVenda)} MT`}
            escolher={(produto) =>
              mudar({
                produto,
                descricao: produto.nome,
                precoUnitario: produto.precoVenda.replace('.', ','),
                taxaIva: produto.taxaIva,
              })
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
        {comTaxa(taxas, linha.taxaIva).map((t) => (
          <option key={t} value={t}>
            {emPercentagem(t)}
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
