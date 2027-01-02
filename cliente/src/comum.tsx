import {
  createContext,
  useContext,
  useEffect,
  useId,
  useRef,
  useState,
  type ButtonHTMLAttributes,
  type FormEvent,
  type InputHTMLAttributes,
  type MouseEvent,
  type ReactNode,
  type SelectHTMLAttributes,
} from 'react';
import { flushSync } from 'react-dom';
import { Link } from '@tanstack/react-router';
import { useSessao } from './contexto';
import { emDinheiro, emQuantidade } from './dinheiro';
import { estadoDoDocumento } from './estadosDeCompra';
import { mesPorExtenso } from './maputo';
import { mensagemDe, MENSAGENS_ERRO, Recusa, type CodigoErro, type Esquemas } from './servidor';

/** Título de um ecrã: recebe o foco quando o ecrã aparece, para quem usa o teclado ou um leitor de ecrã. */
export function Titulo({ children }: { children: ReactNode }) {
  const titulo = useRef<HTMLHeadingElement>(null);
  useEffect(() => titulo.current?.focus(), []);
  return (
    <h1 ref={titulo} tabIndex={-1}>
      {children}
    </h1>
  );
}

const ROTULOS: Record<string, string> = {
  numero: 'Número do papel',
  total: 'Total do papel',
  codigoArranque: 'Código de arranque',
  codigoRecuperacao: 'Código de recuperação',
  codigoActual: 'Código actual',
  nomeUtilizador: 'Nome de utilizador',
  nome: 'Nome',
  palavraPasse: 'Palavra-passe',
  actual: 'Palavra-passe actual',
  nova: 'Nova palavra-passe',
  papeis: 'Papéis',
  ficheiro: 'Ficheiro',
  endereco: 'Endereço',
  cidade: 'Cidade',
  provincia: 'Província',
  telefone: 'Telefone',
  email: 'E-mail',
  regimeIva: 'Regime de IVA',
  tipo: 'Tipo',
  nuit: 'NUIT',
  diasPagamento: 'Dias para pagamento',
  sku: 'Código (SKU)',
  unidadeMedida: 'Unidade',
  precoVenda: 'Preço de venda',
  taxaIva: 'Taxa de IVA',
  categoriaIva: 'Categoria de IVA',
  categoria: 'Categoria',
  codigoBarras: 'Código de barras',
  stockMinimo: 'Stock mínimo',
  controlaStock: 'Controla stock',
  cliente: 'Cliente',
  dataEmissao: 'Data de emissão',
  dataVencimento: 'Data de vencimento',
  observacoes: 'Observações',
  linhas: 'Linhas',
  produto: 'Produto',
  descricao: 'Descrição',
  quantidade: 'Quantidade',
  precoUnitario: 'Preço unitário',
  desconto: 'Desconto',
  motivoIsencao: 'Motivo de isenção',
  codigo: 'Código',
  armazem: 'Armazém',
  origem: 'Armazém de origem',
  destino: 'Armazém de destino',
  razao: 'Razão',
  motivo: 'Motivo',
  custoUnitario: 'Custo unitário',
  justificacao: 'Justificação',
  limiteCredito: 'Limite de crédito',
  conta: 'Conta do plano',
  contaBancaria: 'Conta bancária',
  sessaoCaixa: 'Sessão de caixa',
  meio: 'Meio de pagamento',
  valor: 'Valor',
  recebidoEm: 'Data do recebimento',
  fatura: 'Factura',
  natureza: 'Natureza',
  contaCredito: 'Conta a creditar',
  conteudo: 'Ficheiro',
  nomeFicheiro: 'Nome do ficheiro',
  fornecedor: 'Fornecedor',
  contaDebito: 'Conta a debitar',
  emitidaEm: 'Data da factura',
  venceEm: 'Vence em',
  'documento.numero': 'Número da factura',
  'documento.data': 'Data da factura',
  'iva.tipoAquisicao': 'Tipo de aquisição',
  taxa: 'Taxa',
  base: 'Base',
  iva: 'IVA',
  pagoEm: 'Data do pagamento',
  referencia: 'Referência',
  data: 'Data',
  departamento: 'Departamento',
  prioridade: 'Prioridade',
  entregaDesejada: 'Entrega desejada',
  precoEstimado: 'Preço estimado',
  aprovada: 'Decisão',
  validaAte: 'Válida até',
  fornecedores: 'Fornecedores',
  especificacoes: 'Especificações',
  prazoEntregaDias: 'Prazo de entrega',
  condicoesPagamento: 'Condições de pagamento',
  marca: 'Marca',
  entregaPrevista: 'Entrega prevista',
  enderecoEntrega: 'Endereço de entrega',
  requisicao: 'Requisição',
  guia: 'Guia de remessa',
  recebida: 'Recebida',
  aceite: 'Aceite',
  rejeitada: 'Rejeitada',
  motivoRejeicao: 'Motivo da rejeição',
  minimo: 'De',
  maximo: 'Até',
  aprovadores: 'Aprovadores',
  mes: 'Mês',
  entregueEm: 'Entregue em',
  integridadeAceite: 'Motivo para fechar assim',
};

/** O nome de cada item das listas do contrato. */
const ITENS: Record<string, string> = { linhas: 'Linha', recebimentos: 'Pagamento', 'iva.linhas': 'IVA, linha', niveis: 'Nível' };

/** «linhas[0].quantidade» é «Linha 1, Quantidade». */
function rotuloDe(campo: string) {
  const [, lista = '', indice, resto] = /^(.+)\[(\d+)\]\.(\w+)$/.exec(campo) ?? [];
  const item = ITENS[lista];
  if (!resto || !item) return ROTULOS[campo] ?? campo;
  const rotulo = resto === 'valor' ? 'Valor' : (ROTULOS[resto] ?? resto);
  return `${item} ${Number(indice) + 1}, ${rotulo}`;
}

/** Os erros por campo da última recusa: cada campo vai buscar o seu pelo nome. */
export const ContextoCampos = createContext<Record<string, string>>({});

/** As recusas de negócio que são de um campo, embora o servidor não o diga. */
const CAMPO_DA_RECUSA: Partial<Record<CodigoErro, string | string[]>> = {
  NUIT_EM_USO: 'nuit',
  SKU_EM_USO: 'sku',
  CODIGO_BARRAS_EM_USO: 'codigoBarras',
  PRODUTO_COM_STOCK: 'controlaStock',
  CLIENTE_NAO_ATIVO: 'cliente',
  VENCIMENTO_ANTERIOR_A_EMISSAO: ['dataVencimento', 'venceEm'],
  DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE: 'dataEmissao',
  NOTA_ANTERIOR_A_FATURA: 'dataEmissao',
  ARMAZEM_EM_USO: 'codigo',
  ARMAZEM_INACTIVO: 'armazem',
  PRODUTO_SEM_STOCK: 'produto',
  STOCK_INSUFICIENTE: 'quantidade',
  CONTAGEM_EM_ABERTO: 'armazem',
  CONTA_BANCARIA_EM_USO: 'nome',
  PAGAMENTO_EXCEDE_SALDO: 'valor',
  PAGAMENTO_ANTERIOR_A_EMISSAO: ['recebidoEm', 'pagoEm'],
  MEIO_PAGAMENTO_SEM_PERMISSAO: 'meio',
  DEVOLUCAO_SEM_MEIO: 'meio',
  SESSAO_CAIXA_FECHADA: 'sessaoCaixa',
  SALDO_DE_CAIXA_INSUFICIENTE: 'sessaoCaixa',
  // No formulário da conta bancária o campo que o servidor recusa é o da conta do plano.
  CONTA_BANCARIA_INVALIDA: ['contaBancaria', 'conta'],
  CONTA_CREDITO_INVALIDA: 'contaCredito',
  CONTA_VENDAS_INVALIDA: 'conta',
  FATURA_DE_OUTRO_CLIENTE: 'fatura',
  DOCUMENTO_DO_FORNECEDOR_REPETIDO: 'documento.numero',
  CONTA_DEBITO_INVALIDA: 'contaDebito',
  CIRCUITO_EM_USO: 'nome',
  FORNECEDOR_INACTIVO: ['fornecedor', 'fornecedores'],
  RECEPCAO_ANTERIOR_AO_PEDIDO: 'data',
};

export function camposDe(erro: unknown): Record<string, string> {
  if (!(erro instanceof Recusa)) return {};
  const campo = erro.codigo && CAMPO_DA_RECUSA[erro.codigo];
  const { codigo } = erro;
  if (!codigo || !campo) return erro.campos;
  return Object.fromEntries([campo].flat().map((c) => [c, MENSAGENS_ERRO[codigo]]));
}

/** Faz a mudança, desenha já o ecrã e leva o foco ao primeiro controlo do seletor. */
export function mudarEFocar(mudanca: () => void, seletor: string) {
  flushSync(mudanca);
  document.querySelector<HTMLElement>(seletor)?.focus();
}

/** O que o servidor junta a uma recusa para ajudar a resolvê-la. */
function detalheDe({ codigo, detalhes }: Recusa) {
  if (codigo === 'STOCK_INSUFICIENTE' && detalhes.disponivel && detalhes.pedido) {
    return `${detalhes.nome ? `${detalhes.nome}. ` : ''}Disponível: ${emQuantidade(detalhes.disponivel)}; pedido: ${emQuantidade(detalhes.pedido)}.`;
  }
  if (codigo === 'TOTAL_DIFERENTE_DO_PAPEL' && detalhes.calculado) return `As linhas somam ${emDinheiro(detalhes.calculado)} MT.`;
  if (codigo === 'PAGAMENTOS_NAO_BATEM_TOTAL' && detalhes.total) return `O total é ${emDinheiro(detalhes.total)} MT.`;
  if (codigo === 'DEVOLUCAO_SEM_MEIO' && detalhes.aDevolver) return `A devolver: ${emDinheiro(detalhes.aDevolver)} MT.`;
  if (codigo === 'DOCUMENTO_NOUTRO_ESTADO') return estadoDoDocumento(detalhes);
  if (codigo === 'APROVADOR_SEM_PERMISSAO' && detalhes.nomes) return `${detalhes.nomes}.`;
  return undefined;
}

/** `semFoco`: o erro que chega quando quem o pediu já pode estar noutra coisa. Anuncia-se e não mexe no ecrã. */
export function Erro({ erro, semFoco }: { erro: unknown; semFoco?: boolean }) {
  const caixa = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (erro && !semFoco) caixa.current?.focus();
  }, [erro, semFoco]);
  if (!erro) return null;
  const campos = erro instanceof Recusa ? Object.entries(erro.campos) : [];
  return (
    <div ref={caixa} role="alert" tabIndex={-1} className="erro">
      <p>{erro instanceof Error && erro.name === 'Aviso' ? erro.message : mensagemDe(erro)}</p>
      {erro instanceof Recusa && erro.codigo === 'SERIES_POR_CONFIRMAR' && <IrParaNumeracao />}
      {erro instanceof Recusa && detalheDe(erro) && <p>{detalheDe(erro)}</p>}
      {erro instanceof Recusa && erro.codigo === 'PAPEL_JA_REGISTADO' && erro.detalhes.fatura && (
        <p>
          <Link to="/facturas/$id" params={{ id: erro.detalhes.fatura }}>
            Ver essa factura
          </Link>
        </p>
      )}
      {erro instanceof Recusa && erro.codigo === 'PERIODO_ANTERIOR_POR_APURAR' && erro.detalhes.mes && (
        <p>
          <Link to="/periodos/$mes" params={{ mes: erro.detalhes.mes }}>
            Abrir {mesPorExtenso(erro.detalhes.mes)}
          </Link>
        </p>
      )}
      {campos.length > 0 && (
        <ul>
          {campos.map(([campo, mensagem]) => (
            <li key={campo}>
              {rotuloDe(campo)}: {mensagem}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** Só com sessão: as recusas de numeração não aparecem antes dela. */
function IrParaNumeracao() {
  const { pode, porPin } = useSessao();
  if (porPin || !pode('core_tenancy:ver')) return null;
  return (
    <p>
      <Link to="/numeracao">Ir para «Numeração»</Link>
    </p>
  );
}

export function AvisoDeCredito({ aviso }: { aviso?: Esquemas['AvisoDeCredito'] }) {
  if (!aviso) return null;
  return (
    <p role="alert" className="aviso urgente">
      O cliente passa do limite de crédito: deve {emDinheiro(aviso.utilizado)} MT de um limite de{' '}
      {emDinheiro(aviso.limite)} MT.
    </p>
  );
}

/** Um erro detectado pela própria interface, com o texto a mostrar. */
export function aviso(mensagem: string) {
  return Object.assign(new Error(mensagem), { name: 'Aviso' });
}

/**
 * Uma acção do utilizador e o seu erro. Não se usa a cache de mutações: guardaria palavras-passe.
 */
export function useAccao() {
  const [aDecorrer, setADecorrer] = useState(false);
  const [erro, setErro] = useState<unknown>(null);
  async function executar(accao: () => Promise<void>) {
    setADecorrer(true);
    setErro(null);
    try {
      await accao();
    } catch (falha) {
      setErro(falha);
    } finally {
      setADecorrer(false);
    }
  }
  return { aDecorrer, erro, executar };
}

export function Formulario(props: {
  botao: string;
  enviar: (dados: (nome: string) => string, formulario: HTMLFormElement) => Promise<void>;
  children: ReactNode;
  /** Desistir do formulário. Não se pode enquanto se envia: o que já foi pedido acontece na mesma. */
  desistir?: { botao: string; aoDesistir: () => void };
  /** Porque é que agora não se pode gravar. */
  indisponivel?: string;
}) {
  const razao = useId();
  const { aDecorrer, erro, executar } = useAccao();
  function submeter(evento: FormEvent<HTMLFormElement>) {
    evento.preventDefault();
    const formulario = evento.currentTarget;
    const dados = new FormData(formulario);
    if (props.indisponivel) return;
    void executar(() => props.enviar((nome) => String(dados.get(nome) ?? ''), formulario));
  }
  return (
    // A validação é do servidor, que responde em português; a do navegador viria na língua do sistema.
    <form noValidate onSubmit={submeter}>
      <Erro erro={erro} />
      <ContextoCampos value={camposDe(erro)}>{props.children}</ContextoCampos>
      <button
        type="submit"
        disabled={aDecorrer || !!props.indisponivel}
        aria-describedby={props.indisponivel ? razao : undefined}
      >
        {props.botao}
      </button>
      {props.indisponivel && (
        <p id={razao} className="aviso">
          {props.indisponivel}
        </p>
      )}
      {props.desistir && (
        <div className="accoes">
          <button type="button" className="secundario" disabled={aDecorrer} onClick={props.desistir.aoDesistir}>
            {props.desistir.botao}
          </button>
        </div>
      )}
    </form>
  );
}

interface Rotulado {
  rotulo: string;
  ajuda?: string;
  /** O que convém saber do que se escreveu. Não é um erro, e não impede de enviar. */
  aviso?: string;
  /** Erro visto pela própria interface; sem ele, mostra-se o do servidor para o mesmo nome. */
  erro?: string;
}

/** O rótulo, a ajuda e o erro, ligados ao controlo. */
function Moldado({
  rotulo,
  ajuda,
  aviso,
  erro,
  name,
  children,
}: Rotulado & {
  name?: string;
  children: (atributos: { id: string; 'aria-describedby'?: string; 'aria-invalid'?: true }) => ReactNode;
}) {
  const id = useId();
  const doServidor = useContext(ContextoCampos)[name ?? ''];
  const mensagem = erro ?? doServidor;
  const descricao = [ajuda && `${id}-ajuda`, aviso && `${id}-aviso`, mensagem && `${id}-erro`].filter(Boolean).join(' ');
  return (
    <div className="campo">
      <label htmlFor={id}>{rotulo}</label>
      {children({ id, 'aria-describedby': descricao || undefined, 'aria-invalid': mensagem ? true : undefined })}
      {ajuda && <small id={`${id}-ajuda`}>{ajuda}</small>}
      {aviso && (
        <p id={`${id}-aviso`} className="aviso">
          {aviso}
        </p>
      )}
      {mensagem && (
        <small id={`${id}-erro`} className="erro-campo">
          {mensagem}
        </small>
      )}
    </div>
  );
}

export function Campo({ rotulo, ajuda, aviso, erro, ...input }: InputHTMLAttributes<HTMLInputElement> & Rotulado) {
  return (
    <Moldado rotulo={rotulo} ajuda={ajuda} aviso={aviso} erro={erro} name={input.name}>
      {(atributos) => <input {...atributos} autoComplete="off" spellCheck={false} {...input} />}
    </Moldado>
  );
}

export function Escolha({ rotulo, ajuda, erro, ...select }: SelectHTMLAttributes<HTMLSelectElement> & Rotulado) {
  return (
    <Moldado rotulo={rotulo} ajuda={ajuda} erro={erro} name={select.name}>
      {(atributos) => <select {...atributos} {...select} />}
    </Moldado>
  );
}

/** O segundo clique de um duplo clique não activa o que entretanto apareceu no mesmo sítio. */
export function semSegundoClique(evento: MouseEvent) {
  if (evento.detail < 2) return;
  evento.preventDefault();
  evento.stopPropagation();
}

/** Uma acção que grava. Quando não pode ser, fica à vista, indisponível e com a razão. */
export function BotaoDeGravar({ razao, disabled, ...botao }: ButtonHTMLAttributes<HTMLButtonElement> & { razao?: string }) {
  return (
    <button type="button" {...botao} disabled={disabled || !!razao} aria-description={razao} title={razao} />
  );
}

/** Confirmação escrita duas vezes, para um erro de dedo não deixar ninguém de fora. */
export function palavraPasseRepetida(dados: (nome: string) => string) {
  const palavraPasse = dados('palavraPasse');
  if (palavraPasse !== dados('repetida')) throw aviso('As palavras-passe não são iguais.');
  return palavraPasse;
}

export function CamposDePalavraPasse({ rotulo = 'Palavra-passe' }: { rotulo?: string }) {
  return (
    <>
      <Campo rotulo={rotulo} name="palavraPasse" type="password" autoComplete="new-password" ajuda="10 a 128 caracteres" />
      <Campo rotulo="Repetir a palavra-passe" name="repetida" type="password" autoComplete="new-password" />
    </>
  );
}

/** O que mostrar enquanto uma consulta não tem dados. */
export function Espera({ erro, repetir }: { erro: unknown; repetir: () => unknown }) {
  if (!erro) return <p role="status">A carregar…</p>;
  return (
    <>
      <Erro erro={erro} />
      <button type="button" onClick={() => void repetir()}>
        Tentar novamente
      </button>
    </>
  );
}

/** A pergunta antes de um acto que não se desfaz. */
export function Confirmar({
  titulo,
  botao,
  aDecorrer,
  confirmar,
  voltar,
  children,
}: {
  titulo: string;
  botao: string;
  aDecorrer: boolean;
  confirmar: () => void;
  voltar: () => void;
  children?: ReactNode;
}) {
  const id = useId();
  const caixa = useRef<HTMLDivElement>(null);
  useEffect(() => caixa.current?.focus(), []);
  return (
    <div ref={caixa} role="alertdialog" aria-labelledby={id} tabIndex={-1} className="aviso">
      <h2 id={id}>{titulo}</h2>
      {children}
      <div className="accoes">
        <button type="button" disabled={aDecorrer} onClick={confirmar}>
          {botao}
        </button>
        <button type="button" className="secundario" disabled={aDecorrer} onClick={voltar}>
          Voltar
        </button>
      </div>
    </div>
  );
}

/** Termos e valores de um registo; o que não tem valor não se mostra. */
export function Dados({ linhas }: { linhas: [string, ReactNode][] }) {
  return (
    <dl>
      {linhas.map(
        ([termo, valor]) =>
          valor !== undefined &&
          valor !== '' && (
            <div key={termo}>
              <dt>{termo}</dt>
              <dd>{valor}</dd>
            </div>
          ),
      )}
    </dl>
  );
}
