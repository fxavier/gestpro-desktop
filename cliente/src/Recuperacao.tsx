import { useBlocker } from '@tanstack/react-router';
import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { aviso, Campo, Erro, Espera, Formulario, Titulo } from './comum';
import { usePedir, useSessao } from './contexto';
import { erroDoDestino, useCopias } from './Copias';
import { ficaEmDuvida } from './emissao';
import { recusaDoCampo } from './formularios';
import { mensagemDe, MENSAGENS_ERRO, Recusa, type Esquemas } from './servidor';

type Codigo = Esquemas['CodigoRecuperacao'];

/** Fechar ou recarregar a janela pede confirmação. O histórico em memória do router não o faz. */
function useAvisoAoFechar(activo: boolean) {
  useEffect(() => {
    if (!activo) return;
    const avisar = (evento: Event) => evento.preventDefault();
    window.addEventListener('beforeunload', avisar);
    return () => window.removeEventListener('beforeunload', avisar);
  }, [activo]);
}

/** Só diz que há um código por confirmar, nunca qual: fica em disco porque nada trava o X da janela nem uma falha de energia. */
const MARCA = 'codigo-por-guardar:';
const INTERROMPIDO =
  'Não se confirmou que o último Código de recuperação ficou guardado. Se não o tem, gere outro. Não deite fora os que tiver escritos: abrem as cópias já feitas.';

/**
 * O código que se está a gerar ou que ainda ninguém guardou. Vive fora da sessão, e só em memória: o servidor já o mudou,
 * e uma sessão que acabe entretanto levava o único sítio onde ele se vê.
 *
 * @param servidor a impressão digital: a marca é de uma Instalação, e noutra mandava anular um código bom
 */
export function useCodigoPorGuardar(servidor: string) {
  // A janela tem-na como se escreveu; ao reabrir, vem em minúsculas e sem «:».
  const marca = MARCA + servidor.replace(/[\s:]/g, '').toLowerCase();
  const [codigo, setCodigo] = useState<string>();
  const [aGerar, setAGerar] = useState(false);
  const [quisSair, setQuisSair] = useState(false);
  /** Um código que pode ter mudado sem ninguém o ver. Acaba com outro, ou com quem diga que o tem guardado. */
  const [duvida, setDuvida] = useState<unknown>(() => localStorage.getItem(marca) && aviso(INTERROMPIDO));
  const preso = aGerar || codigo !== undefined;
  const ultimo = useRef(preso);
  useLayoutEffect(() => {
    ultimo.current = preso;
  }, [preso]);
  const presoAgora = useCallback(() => ultimo.current, []);
  const avisarDaSaida = useCallback(() => setQuisSair(true), []);
  const marcar = useCallback(() => localStorage.setItem(marca, 'sim'), [marca]);
  useAvisoAoFechar(aGerar);

  /** Uma recusa certa lança-se. Devolve a falha que deixa em dúvida se o código mudou. */
  async function gerar(pedido: () => Promise<Codigo>): Promise<unknown> {
    setQuisSair(false);
    setAGerar(true);
    marcar();
    try {
      setCodigo((await pedido()).codigoRecuperacao);
      setDuvida(null);
    } catch (falha) {
      if (!ficaEmDuvida(falha, false)) {
        if (!duvida) localStorage.removeItem(marca);
        throw falha;
      }
      setDuvida(
        aviso(
          `Não se sabe se o código mudou. ${mensagemDe(falha)} Não deite fora o antigo, que abre as cópias já feitas, e gere outro: se o código actual for recusado, é porque mudou, e então diga que não o tem.`,
        ),
      );
      return falha;
    } finally {
      setAGerar(false);
    }
  }

  return {
    codigo,
    /** Não se sai daqui: há um código a caminho ou por guardar. */
    preso,
    /** O mesmo, para quem ficou à espera de uma resposta e traz o valor de antes. */
    presoAgora,
    quisSair,
    duvida,
    gerar,
    avisarDaSaida,
    marcar,
    /** Quem vê o código, ou já o tinha, diz que está guardado. */
    confirmar: () => {
      localStorage.removeItem(marca);
      setDuvida(null);
    },
    guardado: () => setCodigo(undefined),
  };
}

export const ContextoCodigo = createContext<ReturnType<typeof useCodigoPorGuardar> | null>(null);

export function useCodigo() {
  const codigo = useContext(ContextoCodigo);
  if (!codigo) throw new Error('Falta o ContextoCodigo');
  return codigo;
}

export const A_CAMINHO = 'O código novo vem a caminho. Espere por ele: só se mostra uma vez.';

/** Sem sessão e com um código a caminho ou por guardar: só depois dele se entra. */
export function CodigoSemSessao({ recado, continuar }: { recado: string | null; continuar: () => void }) {
  const { codigo } = useCodigo();
  return (
    <main className="cartao">
      {recado && <p role="status">{recado}</p>}
      {codigo ? <CodigoNovo codigo={codigo} continuar={continuar} /> : <p role="status">{A_CAMINHO}</p>}
    </main>
  );
}

/** Mostrado uma só vez: quem o usa guarda-o apenas no seu estado, e esquece-o ao continuar. */
export function CodigoNovo({ codigo, continuar }: { codigo: string; continuar: () => void }) {
  const [guardado, setGuardado] = useState(false);
  useAvisoAoFechar(true);
  const { marcar, confirmar } = useCodigo();
  useEffect(marcar, [marcar]);
  return (
    <>
      <Titulo>Guarde o Código de recuperação</Titulo>
      <p>
        <strong>Não volta a ser mostrado.</strong> Escreva-o num papel e guarde-o em lugar seguro, longe deste
        computador: repõe o acesso do administrador e abre as cópias de segurança. O código anterior deixou de valer
        para o acesso, se existia. Não o deite fora: cópias mais antigas podem precisar dele.
      </p>
      <p className="codigo">{codigo}</p>
      <label className="opcao">
        <input type="checkbox" checked={guardado} onChange={(e) => setGuardado(e.target.checked)} />
        Já guardei o Código de recuperação
      </label>
      <button
        type="button"
        disabled={!guardado}
        onClick={() => {
          confirmar();
          continuar();
        }}
      >
        Continuar
      </button>
    </>
  );
}

export function Recuperacao() {
  const { pode } = useSessao();
  const { data, error, refetch } = useCopias();
  const { codigo, preso, presoAgora, quisSair, duvida, avisarDaSaida, guardado } = useCodigo();
  const [trocado, setTrocado] = useState(false);
  // O router só solta o bloqueio depois de o ecrã mudar: um clique nesse intervalo perdia-se sem se dizer nada.
  useBlocker({
    shouldBlockFn: () => {
      if (!presoAgora()) return false;
      avisarDaSaida();
      return true;
    },
    enableBeforeUnload: false,
    disabled: !preso,
  });
  const avisoDeSaida = preso && quisSair && (
    <p role="alert" className="aviso urgente">
      {codigo ? 'Antes de sair, guarde o código, marque que já o guardou e escolha «Continuar».' : A_CAMINHO}
    </p>
  );
  if (codigo) {
    return (
      <>
        {avisoDeSaida}
        <CodigoNovo
          codigo={codigo}
          continuar={() => {
            guardado();
            setTrocado(true);
            void refetch();
          }}
        />
      </>
    );
  }
  return (
    <>
      <Titulo>Código de recuperação</Titulo>
      {avisoDeSaida}
      <Erro erro={duvida} />
      {trocado && (
        <p role="status" className="aviso">
          O código novo está a valer. Faça agora uma cópia de segurança e depois experimente aqui o que escreveu no
          papel.
        </p>
      )}
      <p>
        Abre as cópias de segurança noutro computador e repõe o acesso do administrador. Se o perder e este computador
        avariar, as cópias não se abrem, a não ser que nos autorize a abri-las.
      </p>
      {!pode('core_tenancy:configurar') ? (
        <p>Quem pode configurar a empresa é que gera o código.</p>
      ) : !data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          <Experimentar />
          <Gerar primeiro={data.situacao === 'SEM_CODIGO'} />
          <ChaveDoFornecedor estado={data} reler={refetch} />
        </>
      )}
    </>
  );
}

function Experimentar() {
  const pedir = usePedir();
  const [abre, setAbre] = useState<boolean>();
  return (
    <section aria-label="Experimentar o código">
      <h2>Experimentar o código que guardou</h2>
      <p>Confirma, sem mudar nada, que o código do papel abre a cópia mais recente do disco das cópias.</p>
      <Formulario
        botao="Experimentar"
        enviar={async (dados, formulario) => {
          setAbre(undefined);
          try {
            const resultado = await pedir<{ abre: boolean }>('POST', '/recuperacao/codigo/confirmacao', {
              codigoRecuperacao: dados('codigoRecuperacao').trim(),
            });
            formulario.reset();
            setAbre(resultado.abre);
          } catch (falha) {
            if (!(falha instanceof Recusa)) throw falha;
            if (falha.detalhes.erro === 'SEM_COPIAS') throw aviso('No disco das cópias ainda não há nenhuma cópia. Faça uma e volte a experimentar.');
            throw erroDoDestino(falha);
          }
        }}
      >
        <Campo rotulo="Código de recuperação" name="codigoRecuperacao" />
      </Formulario>
      {abre === true && (
        <p role="status">
          Este código abre a cópia mais recente. Guarde-o bem. Isto não prova que é o que está a valer: se o código mudou
          depois dessa cópia, ela ainda se abre com o anterior. Para ter a certeza, faça outra cópia e volte a experimentar.
        </p>
      )}
      {abre === false && (
        <p role="alert" className="aviso urgente">
          Este código não abre a cópia mais recente. Confira o que escreveu. Se o código mudou depois dessa cópia, faça
          outra e volte a experimentar. Se continuar, gere um código novo.
        </p>
      )}
    </section>
  );
}

function Gerar({ primeiro }: { primeiro: boolean }) {
  const pedir = usePedir();
  const { gerar } = useCodigo();
  const [conhece, setConhece] = useState(true);
  const comActual = conhece && !primeiro;
  return (
    <section aria-label="Gerar um código novo">
      <h2>Gerar um código novo</h2>
      <p>
        {primeiro
          ? 'Esta Instalação é de antes das cópias de segurança: o código que tem não as abre. Gere outro, que as abre e passa a repor também o acesso.'
          : 'Para quem perdeu o código, ou se alguém o viu. O que está a valer deixa de repor o acesso.'}
      </p>
      <Formulario
        botao="Gerar um código novo"
        enviar={async (dados) => {
          const codigoActual = comActual ? dados('codigoActual').trim() : '';
          if (comActual && !codigoActual) throw recusaDoCampo('codigoActual', 'Escreva o código actual, ou diga que não o tem.');
          await gerar(() =>
            pedir<Codigo>('POST', '/recuperacao/codigo', {
              palavraPasse: dados('palavraPasse'),
              ...(codigoActual && { codigoActual }),
            }),
          ).catch((falha: unknown) => {
            throw explicar(falha);
          });
        }}
      >
        {!primeiro && (
          <fieldset>
            <legend>Tem o código que está a valer?</legend>
            <label className="opcao">
              <input type="radio" name="conhece" checked={conhece} onChange={() => setConhece(true)} />
              Tenho o código actual
            </label>
            <label className="opcao">
              <input type="radio" name="conhece" checked={!conhece} onChange={() => setConhece(false)} />
              Não tenho o código actual
            </label>
          </fieldset>
        )}
        {comActual && (
          <Campo
            rotulo="Código actual"
            name="codigoActual"
            ajuda="Depois da próxima cópia, o código novo abre também as que já estão nesse disco. Um disco guardado à parte continua a precisar do antigo."
          />
        )}
        {!conhece && !primeiro && (
          <p className="aviso">
            As cópias já feitas só abrem com o código da altura. Se encontrar o papel antigo, não o deite fora. O código
            novo só abre as cópias que se fizerem a partir de agora.
          </p>
        )}
        <Campo rotulo="A sua palavra-passe" name="palavraPasse" type="password" autoComplete="current-password" />
      </Formulario>
    </section>
  );
}

function explicar(falha: unknown) {
  if (!(falha instanceof Recusa)) return falha;
  if (falha.codigo === 'CREDENCIAIS_INVALIDAS') return recusaDoCampo('palavraPasse', 'A palavra-passe está errada.');
  if (falha.codigo === 'CODIGO_RECUPERACAO_INVALIDO') return recusaDoCampo('codigoActual', MENSAGENS_ERRO.CODIGO_RECUPERACAO_INVALIDO);
  return falha;
}

function ChaveDoFornecedor({ estado, reler }: { estado: Esquemas['EstadoDasCopias']; reler: () => Promise<unknown> }) {
  const pedir = usePedir();
  const [escolha, setEscolha] = useState<boolean>();
  const [feito, setFeito] = useState(false);
  const marcada = escolha ?? estado.chaveDoFornecedor;
  const opcao = (valor: boolean, texto: string) => (
    <label className="opcao">
      <input
        type="radio"
        name="autorizar"
        checked={marcada === valor}
        onChange={() => {
          setFeito(false);
          setEscolha(valor);
        }}
      />
      {texto}
    </label>
  );
  return (
    <section aria-label="A nossa chave">
      <h2>Podemos nós também abrir as cópias?</h2>
      <p>
        As cópias vão cifradas. Se autorizar, cada uma pode abrir-se também com uma chave que só nós temos: serve para o
        ajudar se perder o código, e quer dizer que, com uma cópia na mão, podemos ler os dados da empresa. Se não
        autorizar e perder o código, ninguém as abre noutro computador.
      </p>
      {!estado.haChaveDoFornecedor && (
        <p className="aviso">
          Esta versão do programa ainda não traz a nossa chave. A escolha fica guardada, mas por agora só o código abre as
          cópias noutro computador, mesmo que autorize.
        </p>
      )}
      <Formulario
        botao="Guardar a escolha"
        enviar={async () => {
          setFeito(false);
          if (marcada === undefined) throw aviso('Escolha uma das respostas.');
          await pedir('PUT', '/copias/chave-do-fornecedor', { autorizar: marcada });
          setFeito(true);
          await reler();
        }}
      >
        <fieldset>
          <legend>A sua resposta</legend>
          {opcao(true, 'Sim, autorizo')}
          {opcao(false, 'Não autorizo')}
        </fieldset>
      </Formulario>
      {feito && <p role="status">Escolha guardada. Vale para as cópias que se fizerem a partir de agora.</p>}
    </section>
  );
}
