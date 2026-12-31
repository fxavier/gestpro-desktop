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
  type ReactNode,
  type SelectHTMLAttributes,
} from 'react';
import { flushSync } from 'react-dom';
import { mensagemDe, MENSAGENS_ERRO, Recusa, type CodigoErro } from './servidor';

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
  codigoArranque: 'Código de arranque',
  codigoRecuperacao: 'Código de recuperação',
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
};

/** «linhas[0].quantidade» é «Linha 1, Quantidade». */
function rotuloDe(campo: string) {
  const [, indice, resto] = /^linhas\[(\d+)\]\.(\w+)$/.exec(campo) ?? [];
  return resto ? `Linha ${Number(indice) + 1}, ${ROTULOS[resto] ?? resto}` : (ROTULOS[campo] ?? campo);
}

/** Os erros por campo da última recusa: cada campo vai buscar o seu pelo nome. */
export const ContextoCampos = createContext<Record<string, string>>({});

/** As recusas de negócio que são de um campo, embora o servidor não o diga. */
const CAMPO_DA_RECUSA: Partial<Record<CodigoErro, string>> = {
  NUIT_EM_USO: 'nuit',
  SKU_EM_USO: 'sku',
  CODIGO_BARRAS_EM_USO: 'codigoBarras',
  PRODUTO_COM_STOCK: 'controlaStock',
  CLIENTE_NAO_ATIVO: 'cliente',
  VENCIMENTO_ANTERIOR_A_EMISSAO: 'dataVencimento',
  DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE: 'dataEmissao',
};

export function camposDe(erro: unknown): Record<string, string> {
  if (!(erro instanceof Recusa)) return {};
  const campo = erro.codigo && CAMPO_DA_RECUSA[erro.codigo];
  return erro.codigo && campo ? { [campo]: MENSAGENS_ERRO[erro.codigo] } : erro.campos;
}

/** Faz a mudança, desenha já o ecrã e leva o foco ao primeiro controlo do seletor. */
export function mudarEFocar(mudanca: () => void, seletor: string) {
  flushSync(mudanca);
  document.querySelector<HTMLElement>(seletor)?.focus();
}

export function Erro({ erro }: { erro: unknown }) {
  const caixa = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (erro) caixa.current?.focus();
  }, [erro]);
  if (!erro) return null;
  const campos = erro instanceof Recusa ? Object.entries(erro.campos) : [];
  return (
    <div ref={caixa} role="alert" tabIndex={-1} className="erro">
      <p>{erro instanceof Error && erro.name === 'Aviso' ? erro.message : mensagemDe(erro)}</p>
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
      {props.indisponivel && (
        <p id={razao} className="aviso">
          {props.indisponivel}
        </p>
      )}
      <button
        type="submit"
        disabled={aDecorrer || !!props.indisponivel}
        aria-describedby={props.indisponivel ? razao : undefined}
      >
        {props.botao}
      </button>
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
  /** Erro visto pela própria interface; sem ele, mostra-se o do servidor para o mesmo nome. */
  erro?: string;
}

/** O rótulo, a ajuda e o erro, ligados ao controlo. */
function Moldado({
  rotulo,
  ajuda,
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
  const descricao = [ajuda && `${id}-ajuda`, mensagem && `${id}-erro`].filter(Boolean).join(' ');
  return (
    <div className="campo">
      <label htmlFor={id}>{rotulo}</label>
      {children({ id, 'aria-describedby': descricao || undefined, 'aria-invalid': mensagem ? true : undefined })}
      {ajuda && <small id={`${id}-ajuda`}>{ajuda}</small>}
      {mensagem && (
        <small id={`${id}-erro`} className="erro-campo">
          {mensagem}
        </small>
      )}
    </div>
  );
}

export function Campo({ rotulo, ajuda, erro, ...input }: InputHTMLAttributes<HTMLInputElement> & Rotulado) {
  return (
    <Moldado rotulo={rotulo} ajuda={ajuda} erro={erro} name={input.name}>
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
