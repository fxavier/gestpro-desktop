import { useCallback, useEffect, useState } from 'react';
import { Campo, CamposDePalavraPasse, Erro, Formulario, mudarEFocar, palavraPasseRepetida, Titulo } from './comum';
import { usePedir } from './contexto';
import { MENSAGENS_ERRO, Recusa, type Esquemas } from './servidor';
import type { operations } from './api/esquema';

export type SessaoAberta = operations['entrar']['responses'][201]['content']['application/json'];

interface Props {
  recado: string | null;
  recordar: (recado: string | null) => void;
  mudarServidor: () => void;
  entrou: (sessao: SessaoAberta, porPin?: boolean) => void;
  /** Cresce de cada vez que o servidor volta depois de um bloqueio. */
  retomas: number;
}

type Passo = 'arranque' | 'entrar' | 'recuperar' | 'emparelhar';

const porEmparelhar = (falha: unknown) => falha instanceof Recusa && falha.codigo === 'POSTO_NAO_EMPARELHADO';

/** Tudo o que se faz antes de haver sessão. */
export function Acesso({ recado, recordar, mudarServidor, entrou, retomas }: Props) {
  const pedir = usePedir();
  const [passo, setPasso] = useState<Passo | null>(null);
  const [erro, setErro] = useState<unknown>(null);
  // Mostrado uma só vez: vive apenas neste estado.
  const [codigo, setCodigo] = useState<string | null>(null);

  const consultarArranque = useCallback(() => {
    setErro(null);
    pedir<{ faltaAdministrador: boolean }>('GET', '/arranque').then(
      (arranque) => setPasso(arranque.faltaAdministrador ? 'arranque' : 'entrar'),
      setErro,
    );
  }, [pedir]);
  // Só enquanto não se sabe o passo: mais tarde tiraria do ecrã o Código de recuperação.
  const porSaber = passo === null;
  useEffect(() => {
    if (porSaber) consultarArranque();
  }, [consultarArranque, porSaber, retomas]);

  const [operadores, setOperadores] = useState<Esquemas['Operadores']['itens']>([]);
  // A lista de quem entra por PIN exige o Posto: é por ela que se sabe se este computador está emparelhado.
  useEffect(() => {
    if (passo !== 'entrar') return;
    let actual = true;
    pedir<Esquemas['Operadores']>('GET', '/sessao/operadores').then(
      (lista) => actual && setOperadores(lista.itens),
      // Sem a lista entra-se com a palavra-passe.
      (falha: unknown) => actual && porEmparelhar(falha) && setPasso('emparelhar'),
    );
    return () => void (actual = false);
  }, [pedir, passo, retomas]);

  const irPara = (novo: Passo) => {
    recordar(null);
    setPasso(novo);
  };

  if (codigo) {
    return (
      <CodigoDeRecuperacao
        codigo={codigo}
        continuar={() => {
          setCodigo(null);
          irPara('entrar');
        }}
      />
    );
  }

  if (!passo) {
    return (
      <main className="cartao">
        <Erro erro={erro} />
        {erro ? (
          <button type="button" onClick={consultarArranque}>
            Tentar novamente
          </button>
        ) : (
          <p role="status">A contactar o servidor…</p>
        )}
      </main>
    );
  }

  return (
    <main className="cartao">
      {passo === 'arranque' && (
        <>
          <Titulo key={passo}>Criar o primeiro administrador</Titulo>
          <p>
            O código de arranque está no servidor, no ficheiro «arranque/codigo-administrador.txt» da pasta de dados.
          </p>
          <Formulario
            botao="Criar administrador"
            enviar={async (dados) => {
              const corpo = {
                codigoArranque: dados('codigoArranque'),
                nomeUtilizador: dados('nomeUtilizador'),
                nome: dados('nome'),
                palavraPasse: palavraPasseRepetida(dados),
              };
              try {
                const criado = await pedir<Esquemas['CodigoRecuperacao']>('POST', '/arranque/administrador', corpo);
                setCodigo(criado.codigoRecuperacao);
              } catch (falha) {
                if (!(falha instanceof Recusa && falha.codigo === 'ARRANQUE_JA_FEITO')) throw falha;
                recordar(MENSAGENS_ERRO.ARRANQUE_JA_FEITO);
                setPasso('entrar');
              }
            }}
          >
            <Campo rotulo="Código de arranque" name="codigoArranque" />
            <Campo rotulo="Nome de utilizador" name="nomeUtilizador" ajuda="3 a 64 letras minúsculas, números, . _ -" />
            <Campo rotulo="Nome" name="nome" />
            <CamposDePalavraPasse />
          </Formulario>
        </>
      )}
      {passo === 'entrar' && (
        <>
          <Titulo key={passo}>Entrar</Titulo>
          {recado && <p role="status">{recado}</p>}
          {operadores.length > 0 && (
            <>
              <PorPin operadores={operadores} entrou={entrou} porEmparelhar={() => setPasso('emparelhar')} />
              <h2>Com a palavra-passe</h2>
            </>
          )}
          <Formulario
            botao="Entrar"
            enviar={async (dados) => {
              try {
                entrou(
                  await pedir<SessaoAberta>('POST', '/sessao', {
                    nomeUtilizador: dados('nomeUtilizador'),
                    palavraPasse: dados('palavraPasse'),
                  }),
                );
              } catch (falha) {
                if (!porEmparelhar(falha)) throw falha;
                setPasso('emparelhar');
              }
            }}
          >
            <Campo rotulo="Nome de utilizador" name="nomeUtilizador" autoComplete="username" />
            <Campo rotulo="Palavra-passe" name="palavraPasse" type="password" autoComplete="current-password" />
          </Formulario>
          <div className="accoes">
            <button type="button" className="secundario" onClick={() => irPara('recuperar')}>
              Repor o acesso do administrador
            </button>
            <button type="button" className="secundario" onClick={mudarServidor}>
              Mudar de servidor
            </button>
          </div>
        </>
      )}
      {passo === 'emparelhar' && (
        <>
          <Titulo key={passo}>Emparelhar este computador</Titulo>
          {recado && <p role="status">{recado}</p>}
          <p>
            Este computador ainda não é um Posto desta Instalação. Peça a um administrador um código de emparelhamento,
            no ecrã «Postos».
          </p>
          <Formulario
            botao="Emparelhar"
            enviar={async (dados) => {
              await pedir('POST', '/postos', {
                codigo: dados('codigo').trim(),
                nome: dados('nome').trim(),
              } satisfies Esquemas['PedidoDeEmparelhamento']);
              recordar('Este computador ficou emparelhado.');
              setPasso('entrar');
            }}
          >
            <Campo rotulo="Código de emparelhamento" name="codigo" maxLength={40} />
            <Campo rotulo="Nome deste computador" name="nome" maxLength={60} ajuda="Por exemplo «Balcão»" />
          </Formulario>
          <div className="accoes">
            <button type="button" className="secundario" onClick={() => irPara('recuperar')}>
              Repor o acesso do administrador
            </button>
            <button type="button" className="secundario" onClick={mudarServidor}>
              Mudar de servidor
            </button>
          </div>
        </>
      )}
      {passo === 'recuperar' && (
        <>
          <Titulo key={passo}>Repor o acesso do administrador</Titulo>
          <p>Precisa do Código de recuperação entregue quando o GestPro foi instalado.</p>
          <Formulario
            botao="Repor o acesso"
            enviar={async (dados) => {
              const novo = await pedir<Esquemas['CodigoRecuperacao']>('POST', '/recuperacao', {
                codigoRecuperacao: dados('codigoRecuperacao'),
                nomeUtilizador: dados('nomeUtilizador'),
                palavraPasse: palavraPasseRepetida(dados),
              });
              setCodigo(novo.codigoRecuperacao);
            }}
          >
            <Campo rotulo="Código de recuperação" name="codigoRecuperacao" />
            <Campo rotulo="Nome de utilizador" name="nomeUtilizador" />
            <CamposDePalavraPasse rotulo="Nova palavra-passe" />
          </Formulario>
          <button type="button" className="secundario" onClick={() => irPara('entrar')}>
            Voltar
          </button>
        </>
      )}
    </main>
  );
}

function PorPin({
  operadores,
  entrou,
  porEmparelhar: emparelhar,
}: {
  operadores: Esquemas['Operadores']['itens'];
  entrou: Props['entrou'];
  porEmparelhar: () => void;
}) {
  const pedir = usePedir();
  const [escolhido, setEscolhido] = useState<string>();
  const [bloqueado, setBloqueado] = useState(false);
  return (
    <section aria-label="Entrar com PIN">
      <h2>Com PIN</h2>
      <div className="accoes">
        {operadores.map((o) => (
          <button
            key={o.id}
            type="button"
            className={o.id === escolhido ? undefined : 'secundario'}
            aria-pressed={o.id === escolhido}
            aria-label={`Entrar com PIN: ${o.nome}`}
            onClick={() => {
              setBloqueado(false);
              mudarEFocar(() => setEscolhido(o.id), 'input[name="pin"]');
            }}
          >
            {o.nome}
          </button>
        ))}
      </div>
      {escolhido && (
        <Formulario
          key={escolhido}
          botao="Entrar com o PIN"
          enviar={async (dados, formulario) => {
            const pin = dados('pin');
            formulario.reset();
            setBloqueado(false);
            try {
              entrou(await pedir<SessaoAberta>('POST', '/sessao/pin', { utilizador: escolhido, pin } satisfies Esquemas['EntradaPorPin']), true);
            } catch (falha) {
              if (porEmparelhar(falha)) return emparelhar();
              setBloqueado(falha instanceof Recusa && falha.codigo === 'PIN_BLOQUEADO');
              throw falha;
            }
          }}
        >
          <Campo rotulo="PIN" name="pin" type="password" inputMode="numeric" maxLength={6} />
        </Formulario>
      )}
      {bloqueado && (
        <p className="aviso">
          O bloqueio não passa com o tempo: entre uma vez com o nome de utilizador e a palavra-passe.{' '}
          <button
            type="button"
            className="secundario"
            onClick={() => mudarEFocar(() => setEscolhido(undefined), 'input[name="nomeUtilizador"]')}
          >
            Usar a palavra-passe
          </button>
        </p>
      )}
    </section>
  );
}

function CodigoDeRecuperacao({ codigo, continuar }: { codigo: string; continuar: () => void }) {
  const [guardado, setGuardado] = useState(false);
  return (
    <main className="cartao">
      <Titulo>Guarde o Código de recuperação</Titulo>
      <p>
        <strong>Não volta a ser mostrado.</strong> Escreva-o num papel e guarde-o em lugar seguro: repõe o acesso do
        administrador. O código anterior deixou de valer, se existia.
      </p>
      <p className="codigo">{codigo}</p>
      <label className="opcao">
        <input type="checkbox" checked={guardado} onChange={(e) => setGuardado(e.target.checked)} />
        Já guardei o Código de recuperação
      </label>
      <button type="button" disabled={!guardado} onClick={continuar}>
        Continuar
      </button>
    </main>
  );
}
