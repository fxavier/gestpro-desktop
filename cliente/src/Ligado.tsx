import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Acesso } from './Acesso';
import { Area } from './Area';
import { ContextoPedir, ContextoSessao, type Pedir } from './contexto';
import type { CodigoFalhaLigacao, Ligacao, LigacaoNativa } from './ligacao/contrato';
import { codigoDaFalha, MENSAGENS_ERRO, MENSAGENS_LIGACAO, Recusa, type CodigoErro, type Esquemas } from './servidor';
import pacote from '../package.json?raw';

const VERSAO_DO_POSTO = (JSON.parse(pacote) as { version: string }).version;
const INTERVALO_SAUDE_MS = 15_000;

/** Porque é que o Posto não pode operar. */
type Bloqueio =
  | { tipo: 'ligacao'; codigo: CodigoFalhaLigacao }
  | { tipo: 'baseDados' }
  | { tipo: 'versao'; servidor: string };

/** Numa escrita, mostram que o estado dos módulos, a Licença ou as permissões mudaram entretanto. */
const ESTADO_MUDOU: CodigoErro[] = [
  'SEM_PERMISSAO',
  'INSTALACAO_EM_LEITURA',
  'RELOGIO_RECUADO',
  'MODULO_DESLIGADO',
  'MODULO_INDISPONIVEL',
  'MODULO_EM_LEITURA',
];

function novasConsultas() {
  // «always»: o servidor está na rede local e responde mesmo sem internet.
  return new QueryClient({
    defaultOptions: { queries: { networkMode: 'always', retry: false } },
  });
}

const maiorMenor = (versao: string) => versao.split('.').slice(0, 2).join('.');

export function Ligado({
  nativa,
  servidor,
  mudarServidor,
}: {
  nativa: LigacaoNativa;
  servidor: Ligacao;
  mudarServidor: () => void;
}) {
  const [bloqueio, setBloqueio] = useState<Bloqueio | null>(null);
  const [verificado, setVerificado] = useState(false);
  const alarme = useRef(false);
  const [consultas] = useState(novasConsultas);
  // O testemunho só existe aqui, em memória.
  const testemunho = useRef<string | undefined>(undefined);
  const [sessao, setSessao] = useState<{ utilizador: Esquemas['UtilizadorAutenticado']; numero: number } | null>(null);
  const [recado, setRecado] = useState<string | null>(null);

  const terminarSessao = useCallback(
    (motivo: string | null) => {
      testemunho.current = undefined;
      consultas.clear();
      setSessao(null);
      setRecado(motivo);
    },
    [consultas],
  );

  const pedir = useCallback(
    async <T,>(...[metodo, caminho, corpo]: Parameters<Pedir>): Promise<T> => {
      const usado = testemunho.current;
      let resposta;
      try {
        resposta = await nativa.pedir({ metodo, caminho, testemunho: usado, corpo });
      } catch (erro) {
        const codigo = codigoDaFalha(erro);
        if (codigo === 'SEM_LIGACAO') mudarServidor();
        if (codigo === 'SERVIDOR_INACESSIVEL' || codigo === 'CERTIFICADO_INESPERADO') {
          alarme.current = codigo === 'CERTIFICADO_INESPERADO';
          setBloqueio({ tipo: 'ligacao', codigo });
        }
        throw erro;
      }
      if (resposta.estado < 300) return resposta.corpo as T;
      const problema = resposta.corpo as Partial<Esquemas['Erro']> | null;
      const recusa = new Recusa(resposta.estado, problema?.codigo, problema?.campos);
      // Uma resposta atrasada de uma sessão anterior não termina a actual.
      if (recusa.codigo === 'SESSAO_INVALIDA' && usado && usado === testemunho.current) {
        terminarSessao(MENSAGENS_ERRO.SESSAO_INVALIDA);
      }
      if (recusa.codigo === 'BASE_DADOS_INDISPONIVEL') setBloqueio({ tipo: 'baseDados' });
      if (metodo !== 'GET' && recusa.codigo && ESTADO_MUDOU.includes(recusa.codigo)) void consultas.invalidateQueries();
      throw recusa;
    },
    [nativa, mudarServidor, terminarSessao, consultas],
  );

  const verificarSaude = useCallback(
    async (pedidoPeloUtilizador: boolean) => {
      // O alarme do certificado não desaparece sozinho.
      if (alarme.current && !pedidoPeloUtilizador) return;
      try {
        const { corpo } = await nativa.pedir({ metodo: 'GET', caminho: '/saude' });
        const saude = corpo as Partial<Esquemas['Saude']> | null;
        alarme.current = false;
        if (saude?.baseDados === 'INDISPONIVEL') setBloqueio({ tipo: 'baseDados' });
        else if (!saude?.versao) setBloqueio({ tipo: 'ligacao', codigo: 'RESPOSTA_INVALIDA' });
        else if (maiorMenor(saude.versao) !== maiorMenor(VERSAO_DO_POSTO)) {
          setBloqueio({ tipo: 'versao', servidor: saude.versao });
        } else {
          setBloqueio(null);
          setVerificado(true);
        }
      } catch (erro) {
        const codigo = codigoDaFalha(erro) ?? 'SERVIDOR_INACESSIVEL';
        alarme.current = codigo === 'CERTIFICADO_INESPERADO';
        setBloqueio({ tipo: 'ligacao', codigo });
      }
    },
    [nativa],
  );

  const [retomas, setRetomas] = useState(0);
  const bloqueado = useRef(false);
  useEffect(() => {
    if (bloqueado.current && !bloqueio) {
      setRetomas((n) => n + 1);
      void consultas.invalidateQueries();
    }
    bloqueado.current = bloqueio !== null;
  }, [bloqueio, consultas]);

  const contextoSessao = useMemo(
    () =>
      sessao && {
        utilizador: sessao.utilizador,
        sair: async () => {
          // Sai-se sempre deste Posto, mesmo que o servidor não responda.
          await pedir('DELETE', '/sessao').catch(() => undefined);
          terminarSessao(null);
        },
      },
    [sessao, pedir, terminarSessao],
  );

  useEffect(() => {
    void verificarSaude(false);
    const relogio = setInterval(() => void verificarSaude(false), INTERVALO_SAUDE_MS);
    return () => clearInterval(relogio);
  }, [verificarSaude]);

  return (
    <>
      {bloqueio && (
        <EcraBloqueio
          bloqueio={bloqueio}
          servidor={servidor}
          tentar={() => void verificarSaude(true)}
          mudarServidor={mudarServidor}
        />
      )}
      {/* Escondido e não desmontado: o que se estava a escrever não se perde. */}
      {verificado && (
        <div hidden={bloqueio !== null}>
          <QueryClientProvider client={consultas}>
            <ContextoPedir value={pedir as Pedir}>
              {sessao && contextoSessao ? (
                <ContextoSessao value={contextoSessao}>
                  <Area key={sessao.numero} />
                </ContextoSessao>
              ) : (
                <Acesso
                  recado={recado}
                  retomas={retomas}
                  recordar={setRecado}
                  mudarServidor={mudarServidor}
                  entrou={(aberta) => {
                    testemunho.current = aberta.testemunho;
                    setRecado(null);
                    setSessao((anterior) => ({ utilizador: aberta.utilizador, numero: (anterior?.numero ?? 0) + 1 }));
                  }}
                />
              )}
            </ContextoPedir>
          </QueryClientProvider>
        </div>
      )}
      {!verificado && !bloqueio && <p role="status">A contactar o servidor…</p>}
    </>
  );
}

function EcraBloqueio({
  bloqueio,
  servidor,
  tentar,
  mudarServidor,
}: {
  bloqueio: Bloqueio;
  servidor: Ligacao;
  tentar: () => void;
  mudarServidor: () => void;
}) {
  const caixa = useRef<HTMLElement>(null);
  useEffect(() => caixa.current?.focus(), [bloqueio.tipo]);
  const perigo = bloqueio.tipo === 'ligacao' && bloqueio.codigo === 'CERTIFICADO_INESPERADO';
  const titulo = perigo
    ? 'Perigo: certificado do servidor inesperado'
    : bloqueio.tipo === 'baseDados'
      ? 'Base de dados indisponível'
      : bloqueio.tipo === 'versao'
        ? 'Versão diferente do servidor'
        : 'Servidor indisponível';
  return (
    <main
      ref={caixa}
      role="alertdialog"
      aria-labelledby="bloqueio-titulo"
      aria-describedby="bloqueio-texto"
      tabIndex={-1}
      className={perigo ? 'cartao perigo' : 'cartao'}
    >
      <h1 id="bloqueio-titulo">{titulo}</h1>
      <div id="bloqueio-texto">
        {bloqueio.tipo === 'ligacao' && <p>{MENSAGENS_LIGACAO[bloqueio.codigo]}</p>}
        {bloqueio.tipo === 'baseDados' && <p>O servidor responde, mas não consegue usar a base de dados.</p>}
        {bloqueio.tipo === 'versao' && (
          <p>
            O servidor está na versão {bloqueio.servidor} e este Posto na {VERSAO_DO_POSTO}. Actualize o Posto ou o
            servidor para a mesma versão.
          </p>
        )}
        <p>
          <strong>Não é possível vender nem registar enquanto isto durar.</strong> Se for preciso vender, passe
          facturas manuais e registe-as depois.
        </p>
        <p>Servidor: {servidor.endereco}</p>
      </div>
      <div className="accoes">
        <button type="button" onClick={tentar}>
          Tentar novamente
        </button>
        <button type="button" className="secundario" onClick={mudarServidor}>
          {perigo ? 'Indicar a ligação de novo' : 'Indicar outro servidor'}
        </button>
      </div>
    </main>
  );
}
