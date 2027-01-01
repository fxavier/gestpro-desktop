import { useQuery } from '@tanstack/react-query';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { aviso, Erro, Escolha, Espera } from './comum';
import { usePedir, useSessao } from './contexto';
import type { Pedido } from './ligacao/contrato';
import { Recusa, type Esquemas } from './servidor';

export type Credencial = NonNullable<Pedido['aprovacao']>;

/** O que um supervisor resolve. */
const PEDE_APROVACAO = ['APROVACAO_NECESSARIA', 'MEIO_PAGAMENTO_SEM_PERMISSAO'];
/** Recusas que se resolvem sem sair do diálogo. */
const TENTAR_DE_NOVO = ['PIN_ERRADO', 'PIN_BLOQUEADO', ...PEDE_APROVACAO];

/** Na repetição vem também a recusa que quem aprova tem à vista. */
type Fazer<T> = (credencial?: Credencial, vista?: Recusa) => Promise<T>;

interface Pendente {
  fazer: Fazer<unknown>;
  feito: (resultado: unknown) => void;
  falhou: (erro: unknown) => void;
  recusa: Recusa;
  oQue?: (recusa: Recusa) => string;
}

/**
 * A aprovação do supervisor, para qualquer operação aprovável: `aprovar` faz o pedido e, se o servidor responder
 * APROVACAO_NECESSARIA ou MEIO_PAGAMENTO_SEM_PERMISSAO, mostra o `dialogo` e repete-o com quem aprova e o seu PIN.
 * `oQue` diz a quem aprova o que está a aprovar, com o que o servidor disse na recusa.
 */
export function useAprovacao() {
  const [pendente, setPendente] = useState<Pendente>();

  async function aprovar<T>(fazer: Fazer<T>, oQue?: Pendente['oQue']): Promise<T> {
    try {
      return await fazer();
    } catch (erro) {
      if (!(erro instanceof Recusa && erro.codigo && PEDE_APROVACAO.includes(erro.codigo))) throw erro;
      return new Promise<T>((feito, falhou) =>
        setPendente({ fazer, feito: feito as (r: unknown) => void, falhou, recusa: erro, oQue }),
      );
    }
  }

  return {
    aprovar,
    aPedir: !!pendente,
    dialogo: pendente && <Supervisor pendente={pendente} fechar={() => setPendente(undefined)} />,
  };
}

function Supervisor({ pendente, fechar }: { pendente: Pendente; fechar: () => void }) {
  const pedir = usePedir();
  const { utilizador } = useSessao();
  const titulo = useId();
  const [vista, setVista] = useState(pendente.recusa);
  const oQue = pendente.oQue?.(vista);
  const { data, error, refetch } = useQuery({
    queryKey: ['operadores'],
    queryFn: () => pedir<Esquemas['Operadores']>('GET', '/sessao/operadores'),
  });
  const supervisores = data?.itens.filter((o) => o.id !== utilizador.id);
  const [erro, setErro] = useState<unknown>(null);
  const [aAprovar, setAAprovar] = useState(false);
  const aCaminho = useRef(false);
  const pin = useRef<HTMLInputElement>(null);
  const caixa = useRef<HTMLDivElement>(null);

  // Fechar o ecrã sem nada a caminho é desistir. A caminho, é a resposta que decide: o pedido pode ficar feito.
  const montado = useRef(false);
  useEffect(() => {
    montado.current = true;
    return () => {
      montado.current = false;
      // O StrictMode desmonta e volta a montar de seguida: só desiste se continuar desmontado.
      queueMicrotask(() => {
        if (!montado.current && !aCaminho.current) pendente.falhou(pendente.recusa);
      });
    };
  }, [pendente]);
  const temLista = !!supervisores;
  useEffect(() => (temLista ? pin.current?.focus() : caixa.current?.focus()), [temLista]);

  const desistir = () => {
    if (aCaminho.current) return;
    pendente.falhou(pendente.recusa);
    fechar();
  };

  async function submeter(evento: FormEvent<HTMLFormElement>) {
    evento.preventDefault();
    if (aCaminho.current || !pin.current) return;
    const supervisor = String(new FormData(evento.currentTarget).get('supervisor') ?? '');
    const credencial = { utilizador: supervisor, pin: pin.current.value };
    // O PIN não fica no ecrã nem em estado nenhum.
    pin.current.value = '';
    if (!/^\d{4,6}$/.test(credencial.pin)) {
      setErro(aviso('O PIN tem 4 a 6 algarismos.'));
      pin.current.focus();
      return;
    }
    aCaminho.current = true;
    setAAprovar(true);
    setErro(null);
    try {
      pendente.feito(await pendente.fazer(credencial, vista));
      fechar();
    } catch (falha) {
      if (falha instanceof Recusa && falha.codigo && TENTAR_DE_NOVO.includes(falha.codigo)) {
        // Só estas recusas trazem o valor: o PIN errado deixa à vista o que já lá estava.
        const agora = PEDE_APROVACAO.includes(falha.codigo) ? falha : vista;
        setVista(agora);
        setErro(pendente.oQue?.(agora) === oQue ? falha : aviso('O valor mudou entretanto. Confirme-o e escreva o PIN outra vez.'));
        pin.current?.focus();
      } else {
        pendente.falhou(falha);
        fechar();
      }
    } finally {
      aCaminho.current = false;
      setAAprovar(false);
    }
  }

  return (
    <div
      ref={caixa}
      role="dialog"
      aria-labelledby={titulo}
      aria-describedby={oQue && `${titulo}-o-que`}
      tabIndex={-1}
      className="aviso"
      onKeyDown={(e) => e.key === 'Escape' && desistir()}
    >
      <h2 id={titulo}>Aprovação do supervisor</h2>
      {oQue && (
        <p id={`${titulo}-o-que`}>
          <strong>{oQue}</strong>
        </p>
      )}
      <p>Falta-lhe permissão para isto. Um supervisor escolhe o seu nome e escreve o seu PIN.</p>
      <Erro erro={erro} />
      {!supervisores ? (
        <Espera erro={error} repetir={refetch} />
      ) : supervisores.length === 0 ? (
        <p>Ninguém pode aprovar neste Posto. Um supervisor define primeiro o seu PIN, em «O meu PIN».</p>
      ) : null}
      <form noValidate onSubmit={(e) => void submeter(e)}>
        {!!supervisores?.length && (
          <>
            <Escolha rotulo="Supervisor" name="supervisor">
              {supervisores.map((o) => (
                <option key={o.id} value={o.id}>
                  {o.nome}
                </option>
              ))}
            </Escolha>
            <div className="campo">
              <label htmlFor={`${titulo}-pin`}>PIN do supervisor</label>
              <input ref={pin} id={`${titulo}-pin`} type="password" inputMode="numeric" maxLength={6} autoComplete="off" />
            </div>
          </>
        )}
        <div className="accoes">
          {!!supervisores?.length && (
            <button type="submit" disabled={aAprovar}>
              Aprovar
            </button>
          )}
          <button type="button" className="secundario" disabled={aAprovar} onClick={desistir}>
            Cancelar
          </button>
        </div>
      </form>
    </div>
  );
}
