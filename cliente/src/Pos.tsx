import { Link } from '@tanstack/react-router';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { flushSync } from 'react-dom';
import { useVenda, type Carrinho, type Meio } from './carrinho';
import { AvisoDeCredito, BotaoDeGravar, Campo, Confirmar, Dados, Erro, Espera, aviso, mudarEFocar, Titulo, useAccao, semSegundoClique } from './comum';
import { useIndisponivel, useTerminais } from './consultas';
import { usePedir, useSessao } from './contexto';
import {
  decimalDigitado,
  deCentimos,
  emCentimos,
  emDinheiro,
  emPercentagem,
  emQuantidade,
  estimar,
  passaDe,
  PEDE_A_VIRGULA,
  pontoAmbiguo,
} from './dinheiro';
import { Escolher } from './Escolher';
import { BotaoPdf, Talao } from './Impressao';
import { useLeitor } from './leitor';
import { SubTitulo } from './Registos';
import { Recusa, type Esquemas } from './servidor';

export const MEIOS_DE_VENDA: Record<Meio, string> = {
  DINHEIRO: 'Dinheiro',
  CARTAO: 'Cartão',
  MPESA: 'M-Pesa',
  EMOLA: 'e-Mola',
  TRANSFERENCIA: 'Transferência',
  CREDITO: 'A crédito',
};

const SEM_TAXA = 'Sem taxa de IVA em vigor hoje: não se vende.';

const focar = (seletor: string) => document.querySelector<HTMLInputElement>(seletor)?.focus();
const CODIGO = 'input[name="codigo"]';
const DINHEIRO = 'input[name="DINHEIRO"]';

export function Pos() {
  const { pendente, aVender, vendida } = useVenda();
  const razao = useIndisponivel('emitir', 'VENDAS_POS');
  const emDuvida = pendente && !aVender;
  // Ouve-se sempre, também sem carrinho à vista: o Enter do leitor nunca carrega num botão.
  const aoLer = useRef<(codigo: string) => void>(null);
  const [recusado, setRecusado] = useState('');
  useLeitor((codigo) => {
    setRecusado('');
    if (aoLer.current) aoLer.current(codigo);
    else setRecusado(`O código ${codigo} não foi acrescentado.`);
  });
  return (
    <>
      <Titulo>POS</Titulo>
      {razao && <p className="aviso urgente">{razao}</p>}
      {/* Uma venda em dúvida repete-se sempre daqui, com ou sem sessão POS. */}
      {recusado && (
        <p role="alert" className="erro">
          {recusado}
        </p>
      )}
      {emDuvida ? <EmDuvida razao={razao} /> : !razao && <Balcao aoLer={aoLer} />}
      {vendida && razao && <Concluida />}
    </>
  );
}

function EmDuvida({ razao }: { razao?: string }) {
  const { pendente, carrinho, erro, vender, recomecar } = useVenda();
  const [aConfirmar, setAConfirmar] = useState(false);
  const total = pendente?.pagamentos.reduce((soma, p) => soma + (emCentimos(p.valor.replace('.', ',')) ?? 0n), 0n) ?? 0n;
  return (
    <section aria-label="Venda por confirmar">
      <p className="aviso urgente">
        {erro instanceof Recusa && erro.detalhes.emitido
          ? 'A venda ficou registada, mas o servidor ainda não gravou o Registo externo de séries. Repetir devolve-a sem vender outra vez.'
          : 'Não se sabe se a venda ficou registada. Repetir não vende duas vezes: manda o mesmo pedido.'}
      </p>
      <p className="total">Total: {emDinheiro(total)} MT</p>
      <ul>
        {carrinho.linhas.map((l) => (
          <li key={l.produto.id}>
            {l.quantidade} {l.produto.unidadeMedida} de {l.produto.nome}
          </li>
        ))}
      </ul>
      <BotaoDeGravar razao={razao} autoFocus onClick={() => pendente && void vender(pendente)}>
        Repetir a venda
      </BotaoDeGravar>
      <Erro erro={erro} />
      <p>
        Se não der para repetir, confirme nas <Link to="/pos/vendas">Vendas do POS</Link> o que ficou registado antes de{' '}
        <button type="button" className="secundario" name="outra" onClick={() => setAConfirmar(true)}>
          começar outra venda
        </button>
      </p>
      {aConfirmar && (
        <Confirmar
          titulo="Começar outra venda?"
          botao="Apagar e começar outra"
          aDecorrer={false}
          confirmar={recomecar}
          voltar={() => mudarEFocar(() => setAConfirmar(false), 'button[name="outra"]')}
        >
          <p>O carrinho desta apaga-se e deixa de se poder repetir.</p>
        </Confirmar>
      )}
    </section>
  );
}

type AoLer = React.RefObject<((codigo: string) => void) | null>;

function Balcao({ aoLer }: { aoLer: AoLer }) {
  const pedir = usePedir();
  const { sessao, mudar, erro: daVenda } = useVenda();
  const { data, error, refetch } = useTerminais();
  const { erro, executar, aDecorrer } = useAccao();
  if (!data) return <Espera erro={error} repetir={refetch} />;
  const terminal = data.itens.find((t) => t.destePosto);
  if (!terminal) return <p>Este computador não tem um Terminal POS. Um administrador liga-o no ecrã «Postos».</p>;
  if (!terminal.caixaAberto) {
    return (
      <p>
        O caixa do Terminal POS {terminal.codigo} está fechado. <Link to="/caixa">Abrir o caixa</Link>
      </p>
    );
  }
  if (sessao?.sessaoCaixa !== terminal.caixaAberto) {
    return (
      <>
        {/* A recusa de uma venda por a sessão ter fechado continua à vista. */}
        <Erro erro={erro ?? daVenda} />
        <button
          type="button"
          autoFocus
          disabled={aDecorrer}
          onClick={() =>
            void executar(async () => {
              const aberta = await pedir<Esquemas['SessaoPos']>('POST', '/pos/sessoes', {
                terminal: terminal.id,
              } satisfies Esquemas['NovaSessaoPos']);
              mudar((e) => ({ ...e, sessao: aberta }));
            })
          }
        >
          Abrir sessão POS
        </button>
      </>
    );
  }
  return <Venda terminal={terminal} sessao={sessao} aoLer={aoLer} />;
}

/** O total a cobrar e o que cada linha vale, pela mesma conta do servidor. */
function contas(carrinho: Carrinho) {
  let total: bigint | undefined = 0n;
  const linhas = carrinho.linhas.map((linha) => {
    const quantidade = decimalDigitado(linha.quantidade);
    const taxaIva = linha.produto.taxaIva ?? '';
    const { valores, excede } = estimar({ quantidade, precoUnitario: linha.produto.precoVenda, desconto: '', taxaIva });
    const problema = linha.inactivo
      ? 'Produto desactivado: retire-o da venda.'
      : !taxaIva
        ? SEM_TAXA
        : pontoAmbiguo(linha.quantidade)
          ? PEDE_A_VIRGULA
          : !valores
            ? (excede.quantidade ?? 'Indique a quantidade.')
            : undefined;
    total = total === undefined || !valores || problema ? undefined : total + valores.total;
    return { ...linha, valores, problema };
  });
  if (carrinho.totalDoServidor) total = emCentimos(carrinho.totalDoServidor);
  return { linhas, total };
}

/** O que segue em `pagamentos`, ou porque é que ainda não se pode cobrar. Só o dinheiro dá troco. */
function pagamento(carrinho: Carrinho, total: bigint | undefined) {
  const valores = {} as Record<Meio, bigint>;
  for (const meio of Object.keys(MEIOS_DE_VENDA) as Meio[]) {
    const texto = carrinho.valores[meio]?.trim() ?? '';
    if (pontoAmbiguo(texto)) return { falta: PEDE_A_VIRGULA };
    const valor = texto ? emCentimos(texto) : 0n;
    if (valor === undefined) return { falta: `${MEIOS_DE_VENDA[meio]}: valor inválido.` };
    valores[meio] = valor;
  }
  if (total === undefined) return {};
  const { DINHEIRO: entregue, ...outros } = valores;
  const dosOutros = Object.values(outros).reduce((a, b) => a + b, 0n);
  if (dosOutros > total) return { falta: 'Só o dinheiro dá troco: os outros meios passam do total.' };
  const restante = total - dosOutros;
  if (entregue < restante) return { falta: `Falta: ${emDinheiro(restante - entregue)} MT` };
  const troco = entregue - restante;
  const pagamentos: Esquemas['PagamentoDeVenda'][] = [];
  if (restante > 0n) {
    pagamentos.push({
      meio: 'DINHEIRO',
      valor: deCentimos(restante),
      ...(troco > 0n && { recebido: deCentimos(entregue) }),
    });
  }
  for (const [meio, valor] of Object.entries(outros) as [Meio, bigint][]) {
    const referencia = meio === 'CREDITO' ? '' : (carrinho.referencias[meio]?.trim() ?? '');
    if (valor > 0n) pagamentos.push({ meio, valor: deCentimos(valor), ...(referencia && { referencia }) });
  }
  return pagamentos.length ? { pagamentos, troco } : {};
}

function Venda({
  terminal,
  sessao,
  aoLer,
}: {
  terminal: Esquemas['TerminalPos'];
  sessao: Esquemas['SessaoPos'];
  aoLer: AoLer;
}) {
  const pedir = usePedir();
  const { pode, porPin } = useSessao();
  const venda = useVenda();
  const { carrinho, aVender, aProcurar, vendida, erro, jaRegistada } = venda;
  const [pesquisa, setPesquisa] = useState('');
  const [achados, setAchados] = useState<Esquemas['ProdutoPos'][]>([]);
  const [alerta, setAlerta] = useState('');
  const fechar = useAccao();
  const [aFechar, setAFechar] = useState(false);
  const fecharSessao = () =>
    void fechar.executar(async () => {
      await pedir('POST', `/pos/sessoes/${sessao.id}/fecho`);
      venda.mudar((e) => ({ ...e, sessao: undefined }));
    });
  const { linhas, total } = contas(carrinho);
  // Por PIN não se vende a crédito: o que se tinha escrito antes de trocar de operador não conta.
  const aPagar = porPin ? { ...carrinho, valores: { ...carrinho.valores, CREDITO: '' } } : carrinho;
  const { pagamentos, troco, falta } = pagamento(aPagar, total);
  const procuraCliente = !porPin && pode('clientes:ver');
  const meios = (Object.keys(MEIOS_DE_VENDA) as Meio[]).filter((m) => m !== 'CREDITO' || (carrinho.cliente && !porPin));
  const pronto = !!pagamentos && linhas.length > 0 && aProcurar === 0 && !aVender;
  // A pergunta é sobre este carrinho: sem artigos, ou com a venda a caminho, deixa de valer e não volta sozinha.
  if (aFechar && (!linhas.length || aVender)) setAFechar(false);

  // O foco começa no código e volta a ele quando se fecha o resumo de uma venda.
  const concluida = !!vendida;
  const concluidaNoEcra = useRef<HTMLDivElement>(null);
  useEffect(() => {
    // Ao concluir, e só então, o resumo sobe: o talão fica à vista sem o ecrã ter de se mexer quando responder.
    if (concluida) concluidaNoEcra.current?.scrollIntoView?.({ block: 'start' });
    else focar(CODIGO);
  }, [concluida]);

  const buscar = (texto: string) =>
    pedir<Esquemas['ProdutosPos']>(
      'GET',
      `/pos/produtos?${new URLSearchParams({ terminal: terminal.id, pesquisa: texto })}`,
    );

  async function procurar(texto: string) {
    if (venda.congelado()) {
      setAlerta(`A venda está a ser registada: o código ${texto} não foi acrescentado.`);
      return;
    }
    setAlerta('');
    setAchados([]);
    venda.setErro(null);
    try {
      const { itens } = await venda.aEsperar(() => buscar(texto));
      const exacto = itens.find((p) => p.codigoBarras === texto || p.sku.toLowerCase() === texto.toLowerCase());
      if (venda.congelado()) setAlerta(`A venda está a ser registada: o código ${texto} não foi acrescentado.`);
      else if (exacto) venda.acrescentar(exacto);
      else if (itens.length) setAchados(itens);
      else setAlerta(`Código desconhecido: ${texto}`);
    } catch (falha) {
      venda.setErro(falha);
    }
  }

  useEffect(() => {
    aoLer.current = (codigo) => {
      setPesquisa('');
      void procurar(codigo);
    };
    return () => void (aoLer.current = null);
  });

  /** Depois de uma recusa: o que o servidor sabe dos produtos do carrinho. */
  async function reler(falha: unknown) {
    if (!(falha instanceof Recusa)) return;
    const { codigo, detalhes } = falha;
    if (codigo === 'STOCK_INSUFICIENTE' && detalhes.disponivel) {
      venda.mudarLinhas((ls) =>
        ls.map((l) =>
          l.produto.id === detalhes.produto ? { ...l, produto: { ...l.produto, disponivel: detalhes.disponivel } } : l,
        ),
      );
    }
    if (codigo === 'PAGAMENTOS_NAO_BATEM_TOTAL') {
      venda.mudarCarrinho((c) => ({ ...c, totalDoServidor: detalhes.total }));
    }
    if (codigo === 'PRODUTO_INACTIVO' || codigo === 'TAXA_IVA_SEM_VIGENCIA' || codigo === 'PAGAMENTOS_NAO_BATEM_TOTAL') {
      const relidos = await venda.aEsperar(() =>
        Promise.all(
          carrinho.linhas.map(async ({ produto }) => {
            const { itens } = await buscar(produto.sku);
            return [produto.id, itens.find((p) => p.id === produto.id) ?? null] as const;
          }),
        ),
      );
      const porId = new Map(relidos);
      // Sobre o carrinho de agora: entretanto pode ter-se lido outro código.
      venda.mudarCarrinho((c) => ({
        ...c,
        linhas: c.linhas.map((l) => {
          const produto = porId.get(l.produto.id);
          return produto === undefined ? l : { ...l, produto: produto ?? l.produto, inactivo: !produto };
        }),
      }));
    }
    focar(DINHEIRO);
  }

  async function concluir(evento?: FormEvent) {
    evento?.preventDefault();
    if (!pronto || venda.procurando() || !pagamentos) return;
    const falha = await venda.vender({
      id: carrinho.id,
      sessaoPos: sessao.id,
      ...(carrinho.cliente && { cliente: carrinho.cliente.id }),
      linhas: carrinho.linhas.map((l) => ({ produto: l.produto.id, quantidade: decimalDigitado(l.quantidade) })),
      pagamentos,
    });
    if (falha) await reler(falha).catch(venda.setErro);
  }

  const escreverValor = (meio: Meio, valor: string) =>
    venda.mudarCarrinho((c) => ({ ...c, valores: { ...c.valores, [meio]: valor } }));

  function certo() {
    if (total === undefined) return;
    const outros = (Object.keys(MEIOS_DE_VENDA) as Meio[])
      .filter((m) => m !== 'DINHEIRO')
      .reduce((soma, m) => soma + (emCentimos(aPagar.valores[m] ?? '') ?? 0n), 0n);
    if (total >= outros) flushSync(() => escreverValor('DINHEIRO', deCentimos(total - outros).replace('.', ',')));
    focar(DINHEIRO);
  }

  const atalhos = useRef<Record<string, () => void>>({});
  useEffect(() => {
    atalhos.current = {
      F2: () => focar(CODIGO),
      F4: () => focar(DINHEIRO),
      F8: certo,
      F9: () => void concluir(),
      Escape: () => focar(CODIGO),
    };
  });
  useEffect(() => {
    function tecla(evento: KeyboardEvent) {
      const atalho = atalhos.current[evento.key];
      if (!atalho) return;
      evento.preventDefault();
      // O valor acabado de escrever tem de estar no estado antes de se concluir.
      flushSync(atalho);
    }
    window.addEventListener('keydown', tecla);
    return () => window.removeEventListener('keydown', tecla);
  }, []);

  // Um código que não entrou tem de se ver: o artigo sairia sem ser cobrado. Só quando aparece, e não a cada desenho.
  const noAlarme = useRef<HTMLParagraphElement>(null);
  useEffect(() => {
    noAlarme.current?.scrollIntoView?.({ block: 'nearest' });
  }, [alerta]);
  const alarme = alerta && (
    <p key={alerta} ref={noAlarme} role="alert" className="erro">
      {alerta}
    </p>
  );
  const procura = (
    <>
      {aProcurar > 0 && <p role="status">A procurar o produto…</p>}
      {achados.length > 0 && (
        <ul className="escolhas">
          {achados.map((p) => (
            <li key={p.id}>
              <button
                type="button"
                className="secundario"
                aria-label={`Acrescentar ${p.nome}`}
                onClick={() => {
                  setAchados([]);
                  venda.acrescentar(p);
                  focar(CODIGO);
                }}
              >
                {p.nome} — {p.sku} — {emDinheiro(p.precoVenda)} MT
              </button>
            </li>
          ))}
        </ul>
      )}
    </>
  );

  return (
    <>
      <p className="atalhos">
        <kbd>F2</kbd> código · <kbd>F4</kbd> dinheiro · <kbd>F8</kbd> valor certo · <kbd>F9</kbd> ou <kbd>Enter</kbd>{' '}
        concluir · <kbd>Esc</kbd> voltar ao código
      </p>
      <Erro erro={fechar.erro} />
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          const texto = pesquisa.trim();
          setPesquisa('');
          if (texto) void procurar(texto);
        }}
      >
        <Campo
          rotulo="Código ou nome do produto (F2)"
          name="codigo"
          maxLength={100}
          value={pesquisa}
          onChange={(e) => setPesquisa(e.target.value)}
        />
      </form>
      {vendida ? (
        // Um duplo clique em «Concluir a venda» não carrega no que aparece no mesmo ponto.
        <div ref={concluidaNoEcra} onClickCapture={semSegundoClique}>
          {/* Por cima: o que correu mal não pode ficar fora da janela. */}
          {alarme}
          <Erro erro={erroDaVenda(erro)} />
          <Concluida />
          {procura}
        </div>
      ) : (
        <>
          {alarme}
          {procura}
          {linhas.length === 0 ? (
            <p>Carrinho vazio. Leia um código ou procure um produto.</p>
          ) : (
            <div className="tabela">
              <table aria-label="Carrinho">
                <thead>
                  <tr>
                    <th scope="col">Produto</th>
                    <th scope="col">Quantidade</th>
                    <th scope="col">Preço (MT)</th>
                    <th scope="col">IVA</th>
                    <th scope="col">Total (MT)</th>
                    <th scope="col">Acções</th>
                  </tr>
                </thead>
                <tbody>
                  {linhas.map((l) => (
                    <tr key={l.produto.id}>
                      <th scope="row">
                        {l.produto.nome}
                        {l.problema && <div className="erro-campo">{l.problema}</div>}
                        {l.produto.disponivel !== undefined && passaDe(l.quantidade, l.produto.disponivel) && (
                          <div className="erro-campo">Só há {emQuantidade(l.produto.disponivel)} disponíveis.</div>
                        )}
                      </th>
                      <td>
                        <input
                          aria-label={`Quantidade de ${l.produto.nome}`}
                          inputMode="decimal"
                          autoComplete="off"
                          size={6}
                          disabled={aVender}
                          value={l.quantidade}
                          onChange={(e) =>
                            venda.mudarLinhas((ls) =>
                              ls.map((o) =>
                                o.produto.id === l.produto.id ? { ...o, quantidade: e.target.value } : o,
                              ),
                            )
                          }
                        />{' '}
                        {l.produto.unidadeMedida}
                      </td>
                      <td className="numero">{emDinheiro(l.produto.precoVenda)}</td>
                      <td className="numero">{l.produto.taxaIva && emPercentagem(l.produto.taxaIva)}</td>
                      <td className="numero">{l.valores && emDinheiro(l.valores.total)}</td>
                      <td>
                        <button
                          type="button"
                          className="secundario"
                          disabled={aVender}
                          aria-label={`Retirar ${l.produto.nome}`}
                          onClick={() => {
                            venda.mudarLinhas((ls) => ls.filter((o) => o.produto.id !== l.produto.id));
                            focar(CODIGO);
                          }}
                        >
                          Retirar
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          <p className="total" role="status" aria-label="Total a pagar">
            Total a pagar: {total === undefined ? '—' : `${emDinheiro(total)} MT`}
          </p>
          <Erro erro={erroDaVenda(erro)} />
          {jaRegistada && (
            <p className="aviso urgente">
              Confirme nas <Link to="/pos/vendas">Vendas do POS</Link> o que ficou registado. Se quer mesmo vender de
              novo:{' '}
              <button type="button" className="secundario" onClick={venda.comoNovaVenda}>
                Registar como nova venda
              </button>
            </p>
          )}
          {carrinho.cliente ? (
            <p>
              Cliente: {carrinho.cliente.nome}{' '}
              <button
                type="button"
                className="secundario"
                disabled={aVender}
                onClick={() =>
                  venda.mudarCarrinho((c) => ({ ...c, cliente: undefined, valores: { ...c.valores, CREDITO: '' } }))
                }
              >
                Sem cliente
              </button>
            </p>
          ) : (
            procuraCliente && (
              <Escolher<Esquemas['Cliente']>
                rotulo="Pesquisar cliente"
                foco="cliente"
                caminho="/clientes"
                detalhe={(c) => c.nuit}
                escolher={(cliente) => venda.mudarCarrinho((c) => ({ ...c, cliente }))}
              />
            )
          )}
          {porPin && <p>Uma venda a crédito faz-se depois de entrar com a palavra-passe.</p>}
          <form noValidate onSubmit={(e) => void concluir(e)}>
            <fieldset disabled={aVender}>
              <legend>Pagamento</legend>
              {meios.map((meio) => (
                <div key={meio}>
                  <Campo
                    rotulo={meio === 'DINHEIRO' ? 'Dinheiro entregue (F4)' : MEIOS_DE_VENDA[meio]}
                    name={meio}
                    inputMode="decimal"
                    value={carrinho.valores[meio] ?? ''}
                    onChange={(e) => escreverValor(meio, e.target.value)}
                  />
                  {meio !== 'DINHEIRO' && meio !== 'CREDITO' && !!carrinho.valores[meio] && (
                    <Campo
                      rotulo={`Referência — ${MEIOS_DE_VENDA[meio]}`}
                      maxLength={100}
                      value={carrinho.referencias[meio] ?? ''}
                      onChange={(e) =>
                        venda.mudarCarrinho((c) => ({
                          ...c,
                          referencias: { ...c.referencias, [meio]: e.target.value },
                        }))
                      }
                    />
                  )}
                </div>
              ))}
            </fieldset>
            {/* Presa em baixo: o que aparece no ecrã não a move. */}
            <div className="barra-fixa">
              <div className="estado">
                <p aria-live="polite">{falta ?? (troco ? `Troco: ${emDinheiro(troco)} MT` : '')}</p>
                {aVender && <p role="status">A registar a venda…</p>}
              </div>
              <button type="submit" disabled={!pronto}>
                Concluir a venda (F9)
              </button>
              <button
                type="button"
                name="fechar-sessao"
                className="secundario ultimo"
                disabled={fechar.aDecorrer || aVender}
                onClick={() => (linhas.length ? setAFechar(true) : fecharSessao())}
              >
                Fechar a sessão POS
              </button>
            </div>
          </form>
          {aFechar && (
            <Confirmar
              titulo="Fechar a sessão POS?"
              botao="Fechar a sessão"
              aDecorrer={fechar.aDecorrer}
              confirmar={() => {
                setAFechar(false);
                fecharSessao();
              }}
              voltar={() => mudarEFocar(() => setAFechar(false), 'button[name="fechar-sessao"]')}
            >
              <p>Há artigos no carrinho que ficam por cobrar.</p>
            </Confirmar>
          )}
        </>
      )}
    </>
  );
}

/** A recusa do total traz o que o servidor cobra: diz-se esse valor. */
function erroDaVenda(erro: unknown) {
  if (erro instanceof Recusa && erro.codigo === 'PAGAMENTOS_NAO_BATEM_TOTAL' && erro.detalhes.total) {
    return aviso(`O servidor cobra ${emDinheiro(erro.detalhes.total)} MT. Confirme o pagamento e conclua outra vez.`);
  }
  return erro;
}

/** O talão e o A4 da factura de uma venda. */
export function TalaoDaVenda({ venda, seguir }: { venda: Esquemas['Venda']; seguir?: () => void }) {
  const { pode } = useSessao();
  if (!pode('faturacao:ver')) return null;
  return (
    <>
      <Talao
        key={venda.fatura}
        caminho={`/faturas/${venda.fatura}`}
        garantia="A venda está feita: não a repita. Só o talão é que não saiu."
        comPdf
        venda={venda}
        seguir={seguir}
      />
      <BotaoPdf caminho={`/faturas/${venda.fatura}`} />
    </>
  );
}

function Concluida() {
  const { vendida, fecharVendida } = useVenda();
  const novaVenda = useRef<HTMLButtonElement>(null);
  if (!vendida) return null;
  const troco = vendida.pagamentos.reduce((soma, p) => soma + BigInt(p.troco.replace('.', '')), 0n);
  return (
    <section aria-label="Venda concluída">
      {/* O foco fica no título: um Enter a mais não faz o troco desaparecer. */}
      <SubTitulo focar>Venda concluída</SubTitulo>
      <Dados
        linhas={[
          ['Venda', vendida.numero],
          [vendida.faturaTipo === 'FATURA_RECIBO' ? 'Factura-recibo' : 'Factura', vendida.faturaNumero],
          ['Cliente', vendida.clienteNome],
          ['Total (MT)', emDinheiro(vendida.total)],
          ['Troco (MT)', emDinheiro(troco)],
        ]}
      />
      <AvisoDeCredito aviso={vendida.avisoDeCredito} />
      <div className="accoes">
        <button
          ref={novaVenda}
          type="button"
          onClick={() => {
            flushSync(fecharVendida);
            focar(CODIGO);
          }}
        >
          Nova venda
        </button>
      </div>
      <TalaoDaVenda venda={vendida} seguir={() => novaVenda.current?.focus()} />
      <p>Ler um código começa outra venda.</p>
    </section>
  );
}
