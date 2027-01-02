import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Acesso, type SessaoAberta } from './Acesso';
import { Area } from './Area';
import { ContextoAbrirPdf, ContextoDescargas, ContextoPedir, ContextoSessao, type Descargas, type Pedir } from './contexto';
import { ContextoPos } from './carrinho';
import { ContextoGuardadas } from './emissao';
import { ContextoImpulsos, ContextoTaloes, criarTaloes } from './Impressao';
import { ContextoOperacoes } from './operacao';
import { ContextoCodigo, useCodigoPorGuardar } from './Recuperacao';
import type { CodigoFalhaLigacao, Ligacao, LigacaoNativa, Metodo, Resposta } from './ligacao/contrato';
import { codigoDaFalha, MENSAGENS_ERRO, MENSAGENS_LIGACAO, Recusa, type CodigoErro, type Esquemas } from './servidor';
import pacote from '../package.json?raw';
import { useJaPassou } from './tempo';

const VERSAO_DO_POSTO = (JSON.parse(pacote) as { version: string }).version;
const INTERVALO_SAUDE_MS = 15_000;
const PARADO_MS = 10 * 60_000;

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
  const [deTeste, setDeTeste] = useState(false);
  const [deEnsaio, setDeEnsaio] = useState(false);
  // Com o alarme do certificado no ecrã, só uma acção do utilizador o tira.
  const alarme = useRef(false);
  const alarmes = useRef(0);
  const bloquear = useCallback((novo: Bloqueio | null) => {
    if (novo?.tipo === 'ligacao' && novo.codigo === 'CERTIFICADO_INESPERADO') {
      alarme.current = true;
      alarmes.current++;
    } else if (alarme.current) return;
    setBloqueio(novo);
  }, []);
  const [consultas] = useState(novasConsultas);
  // Sobrevive ao fim da sessão; ver ProvedorDeEmissao.
  const [guardadas] = useState<React.ContextType<typeof ContextoGuardadas>>(() => new Map());
  const [operacoes] = useState<React.ContextType<typeof ContextoOperacoes>>(() => new Map());
  const [taloes] = useState(criarTaloes);
  const [impulsos] = useState(() => new Set<string>());
  const [carrinhos] = useState<React.ContextType<typeof ContextoPos>>(() => new Map());
  // O testemunho só existe aqui, em memória.
  const testemunho = useRef<string | undefined>(undefined);
  const [sessao, setSessao] = useState<(SessaoAberta & { desde: number; porPin: boolean }) | null>(null);
  const [recado, setRecado] = useState<string | null>(null);

  const terminarSessao = useCallback(
    (motivo: string | null) => {
      testemunho.current = undefined;
      taloes.novaSessao();
      consultas.clear();
      setSessao(null);
      setRecado(motivo);
    },
    [consultas, taloes],
  );

  /** O que vale para qualquer pedido ao servidor, incluindo o PDF: falhas da ligação e recusas. */
  const tratar = useCallback(
    async <T,>(usado: string | undefined, metodo: Metodo, pedido: () => Promise<Resposta>): Promise<T> => {
      let resposta;
      try {
        resposta = await pedido();
      } catch (erro) {
        const codigo = codigoDaFalha(erro);
        if (codigo === 'SEM_LIGACAO') mudarServidor();
        if (codigo === 'SERVIDOR_INACESSIVEL' || codigo === 'CERTIFICADO_INESPERADO') {
          bloquear({ tipo: 'ligacao', codigo });
        }
        throw erro;
      }
      if (resposta.estado < 300) return resposta.corpo as T;
      const problema = resposta.corpo as Partial<Esquemas['Erro']> | null;
      const recusa = new Recusa(resposta.estado, problema?.codigo, problema?.campos, problema?.detalhes, problema?.impedimentos);
      // Uma resposta atrasada de uma sessão anterior não termina a actual.
      // O Posto desactivado perde a sessão: volta-se à entrada, que pede o Emparelhamento.
      if ((recusa.codigo === 'SESSAO_INVALIDA' || recusa.codigo === 'POSTO_NAO_EMPARELHADO') && usado && usado === testemunho.current) {
        terminarSessao(MENSAGENS_ERRO[recusa.codigo]);
      }
      if (recusa.codigo === 'BASE_DADOS_INDISPONIVEL') bloquear({ tipo: 'baseDados' });
      if (metodo !== 'GET' && recusa.codigo && ESTADO_MUDOU.includes(recusa.codigo)) void consultas.invalidateQueries();
      throw recusa;
    },
    [mudarServidor, terminarSessao, consultas, bloquear],
  );
  const enviar = useCallback(
    <T,>(usado: string | undefined, ...[metodo, caminho, corpo, aprovacao]: Parameters<Pedir>) =>
      tratar<T>(usado, metodo, () =>
        nativa.pedir({ metodo, caminho, testemunho: usado, corpo, ...(aprovacao && { aprovacao }) }),
      ),
    [nativa, tratar],
  );
  const abrirPdf = useCallback(
    async (caminho: string) => {
      const usado = testemunho.current;
      await tratar(usado, 'GET', () => nativa.abrirPdf(caminho, usado ?? ''));
    },
    [nativa, tratar],
  );
  const descargas = useMemo((): Descargas => {
    const guardar = async (pedido: (testemunho: string) => Promise<Resposta>) => {
      const usado = testemunho.current;
      return (await tratar<{ ficheiro: string }>(usado, 'GET', () => pedido(usado ?? ''))).ficheiro;
    };
    return {
      diagnostico: () => guardar((t) => nativa.guardarDiagnostico(t)),
      exportacao: () => guardar((t) => nativa.guardarExportacao(t)),
      documentosDoMes: (mes) => guardar((t) => nativa.guardarDocumentosDoMes(mes, t)),
      mapaDoIva: (mes) => guardar((t) => nativa.guardarMapaDoIva(mes, t)),
    };
  }, [nativa, tratar]);
  const pedir = useCallback(
    <T,>(...pedido: Parameters<Pedir>) => enviar<T>(testemunho.current, ...pedido),
    [enviar],
  );

  const verificarSaude = useCallback(
    async (pedidoPeloUtilizador: boolean) => {
      if (alarme.current && !pedidoPeloUtilizador) return;
      const antes = alarmes.current;
      try {
        const { corpo } = await nativa.pedir({ metodo: 'GET', caminho: '/saude' });
        const saude = corpo as Partial<Esquemas['Saude']> | null;
        // O utilizador tentou de novo, o certificado está certo e não houve alarme entretanto.
        if (pedidoPeloUtilizador && alarmes.current === antes) alarme.current = false;
        // Quem o diz é o servidor: é a ele que se instala a chave de teste, e qualquer Posto se pode ligar a ele.
        if (saude?.versao) setDeTeste(saude.versao.endsWith('-teste'));
        // Sem base de dados não vem: mantém-se o que já se mostrava.
        if (typeof saude?.ensaio === 'boolean') setDeEnsaio(saude.ensaio);
        if (saude?.baseDados === 'INDISPONIVEL') bloquear({ tipo: 'baseDados' });
        else if (!saude?.versao) bloquear({ tipo: 'ligacao', codigo: 'RESPOSTA_INVALIDA' });
        else if (maiorMenor(saude.versao) !== maiorMenor(VERSAO_DO_POSTO)) {
          bloquear({ tipo: 'versao', servidor: saude.versao });
        } else if (!alarme.current) {
          bloquear(null);
          setVerificado(true);
        }
      } catch (erro) {
        bloquear({ tipo: 'ligacao', codigo: codigoDaFalha(erro) ?? 'SERVIDOR_INACESSIVEL' });
      }
    },
    [nativa, bloquear],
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

  const sair = useCallback(
    (motivo: string | null) => {
      const usado = testemunho.current;
      // O Posto limpa-se já; avisar o servidor fica para trás e falhar não muda nada aqui.
      terminarSessao(motivo);
      void enviar(usado, 'DELETE', '/sessao').catch(() => undefined);
    },
    [enviar, terminarSessao],
  );
  const porGuardar = useCodigoPorGuardar(servidor.impressaoDigital);
  const { preso, presoAgora, avisarDaSaida } = porGuardar;
  const contextoSessao = useMemo(
    () => sessao && { utilizador: sessao.utilizador, porPin: sessao.porPin, sair: () => (preso ? avisarDaSaida() : sair(null)) },
    [sessao, sair, preso, avisarDaSaida],
  );

  // O servidor acaba uma sessão por PIN aos 15 minutos parada; o ecrã fecha-se antes.
  const porPin = sessao?.porPin;
  useEffect(() => {
    if (!porPin) return;
    let relogio: ReturnType<typeof setTimeout>;
    let ultimo = Date.now();
    const bloquear = () => sair('O ecrã bloqueou por falta de uso. Entre outra vez.');
    const armar = (evento?: Event) => {
      // Com o computador a dormir o temporizador pára: o relógio é que diz há quanto tempo está parado.
      if (Date.now() - ultimo >= PARADO_MS) {
        evento?.preventDefault();
        evento?.stopImmediatePropagation();
        bloquear();
        return;
      }
      ultimo = Date.now();
      clearTimeout(relogio);
      relogio = setTimeout(bloquear, PARADO_MS);
    };
    armar();
    const usos = ['keydown', 'pointerdown'];
    usos.forEach((uso) => window.addEventListener(uso, armar, true));
    return () => {
      clearTimeout(relogio);
      usos.forEach((uso) => window.removeEventListener(uso, armar, true));
    };
  }, [porPin, sair]);

  const expirou = useJaPassou(sessao?.expiraEm, sessao?.desde);
  useEffect(() => {
    if (expirou) terminarSessao(MENSAGENS_ERRO.SESSAO_INVALIDA);
  }, [expirou, terminarSessao]);

  useEffect(() => {
    void verificarSaude(false);
    const relogio = setInterval(() => void verificarSaude(false), INTERVALO_SAUDE_MS);
    return () => clearInterval(relogio);
  }, [verificarSaude]);

  return (
    <>
      {(deTeste || deEnsaio) && (
        <p className="faixa-de-teste">
          <strong>{!deEnsaio ? 'Pacote de teste' : deTeste ? 'Pacote de teste e base de ensaio' : 'Base de ensaio'}.</strong> O que aqui se emite não tem valor fiscal.
        </p>
      )}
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
          <ContextoGuardadas value={guardadas}>
           <ContextoPos value={carrinhos}>
            <ContextoOperacoes value={operacoes}>
             <ContextoImpulsos value={impulsos}>
              <ContextoTaloes value={taloes}>
              <QueryClientProvider client={consultas}>
                <ContextoPedir value={pedir as Pedir}>
                  <ContextoDescargas value={descargas}>
                    <ContextoAbrirPdf value={abrirPdf}>
                     <ContextoCodigo value={porGuardar}>
                      {sessao && contextoSessao ? (
                        <ContextoSessao value={contextoSessao}>
                          <Area />
                        </ContextoSessao>
                      ) : (
                        <Acesso
                          recado={recado}
                          retomas={retomas}
                          recordar={setRecado}
                          mudarServidor={mudarServidor}
                          entrou={(aberta, porPin = false) => {
                            // Uma entrada atrasada não esconde o código: fecha-se, e entra-se depois de o guardar.
                            if (presoAgora()) {
                              void enviar(aberta.testemunho, 'DELETE', '/sessao').catch(() => undefined);
                              return;
                            }
                            testemunho.current = aberta.testemunho;
                            setRecado(null);
                            setSessao({ ...aberta, porPin, desde: Date.now() });
                          }}
                        />
                      )}
                     </ContextoCodigo>
                    </ContextoAbrirPdf>
                  </ContextoDescargas>
                </ContextoPedir>
              </QueryClientProvider>
              </ContextoTaloes>
             </ContextoImpulsos>
            </ContextoOperacoes>
           </ContextoPos>
          </ContextoGuardadas>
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
  const qual = bloqueio.tipo === 'ligacao' ? bloqueio.codigo : bloqueio.tipo;
  useEffect(() => caixa.current?.focus(), [qual]);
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
