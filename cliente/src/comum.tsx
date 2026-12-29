import { useEffect, useId, useRef, useState, type FormEvent, type InputHTMLAttributes, type ReactNode } from 'react';
import { mensagemDe, Recusa } from './servidor';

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
};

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
              {ROTULOS[campo] ?? campo}: {mensagem}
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
}) {
  const { aDecorrer, erro, executar } = useAccao();
  function submeter(evento: FormEvent<HTMLFormElement>) {
    evento.preventDefault();
    const formulario = evento.currentTarget;
    const dados = new FormData(formulario);
    void executar(() => props.enviar((nome) => String(dados.get(nome) ?? ''), formulario));
  }
  return (
    // A validação é do servidor, que responde em português; a do navegador viria na língua do sistema.
    <form noValidate onSubmit={submeter}>
      <Erro erro={erro} />
      {props.children}
      <button type="submit" disabled={aDecorrer}>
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

export function Campo({ rotulo, ajuda, ...input }: InputHTMLAttributes<HTMLInputElement> & { rotulo: string; ajuda?: string }) {
  const id = useId();
  return (
    <div className="campo">
      <label htmlFor={id}>{rotulo}</label>
      <input id={id} aria-describedby={ajuda && `${id}-ajuda`} autoComplete="off" spellCheck={false} {...input} />
      {ajuda && <small id={`${id}-ajuda`}>{ajuda}</small>}
    </div>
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
