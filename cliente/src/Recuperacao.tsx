import { useBlocker } from '@tanstack/react-router';
import { useState } from 'react';
import { aviso, Campo, Espera, Formulario, Titulo } from './comum';
import { usePedir, useSessao } from './contexto';
import { erroDoDestino, useCopias } from './Copias';
import { ficaEmDuvida } from './emissao';
import { recusaDoCampo } from './formularios';
import { mensagemDe, MENSAGENS_ERRO, Recusa, type Esquemas } from './servidor';

/** Mostrado uma só vez: quem o usa guarda-o apenas no seu estado, e esquece-o ao continuar. */
export function CodigoNovo({ codigo, continuar }: { codigo: string; continuar: () => void }) {
  const [guardado, setGuardado] = useState(false);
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
      <button type="button" disabled={!guardado} onClick={continuar}>
        Continuar
      </button>
    </>
  );
}

/** Dentro da sessão há um menu ao lado: um clique nele levava o código, e não há outra forma de o ver. */
function CodigoPorGuardar(props: { codigo: string; continuar: () => void }) {
  const [quisSair, setQuisSair] = useState(false);
  useBlocker({
    shouldBlockFn: () => {
      setQuisSair(true);
      return true;
    },
    enableBeforeUnload: false,
  });
  return (
    <>
      {quisSair && (
        <p role="alert" className="aviso urgente">
          Antes de sair deste ecrã, guarde o código, marque que já o guardou e escolha «Continuar».
        </p>
      )}
      <CodigoNovo {...props} />
    </>
  );
}

export function Recuperacao() {
  const { pode } = useSessao();
  const { data, error, refetch } = useCopias();
  const [codigo, setCodigo] = useState<string>();
  const [trocado, setTrocado] = useState(false);
  if (codigo) {
    return (
      <CodigoPorGuardar
        codigo={codigo}
        continuar={() => {
          setCodigo(undefined);
          setTrocado(true);
        }}
      />
    );
  }
  return (
    <>
      <Titulo>Código de recuperação</Titulo>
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
          <Gerar primeiro={data.situacao === 'SEM_CODIGO'} mostrar={setCodigo} />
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
      {abre === true && <p role="status">Este código abre a cópia mais recente. Guarde-o bem.</p>}
      {abre === false && (
        <p role="alert" className="aviso urgente">
          Este código não abre a cópia mais recente. Confira o que escreveu. Se o código mudou depois dessa cópia, faça
          outra e volte a experimentar. Se continuar, gere um código novo.
        </p>
      )}
    </section>
  );
}

function Gerar({ primeiro, mostrar }: { primeiro: boolean; mostrar: (codigo: string) => void }) {
  const pedir = usePedir();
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
          let novo;
          try {
            novo = await pedir<Esquemas['CodigoRecuperacao']>('POST', '/recuperacao/codigo', {
              palavraPasse: dados('palavraPasse'),
              ...(codigoActual && { codigoActual }),
            });
          } catch (falha) {
            throw explicar(falha);
          }
          mostrar(novo.codigoRecuperacao);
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
  if (ficaEmDuvida(falha, false)) {
    return aviso(
      `Não se sabe se o código mudou. ${mensagemDe(falha)} Não deite fora o antigo, que abre as cópias já feitas, e gere outro: se o código actual for recusado, é porque mudou, e então diga que não o tem.`,
    );
  }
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
