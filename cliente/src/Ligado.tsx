import { useCallback, useEffect, useRef, useState } from 'react';
import { Titulo } from './comum';
import type { CodigoFalhaLigacao, Ligacao, LigacaoNativa } from './ligacao/contrato';
import { codigoDaFalha, MENSAGENS_LIGACAO, type Esquemas } from './servidor';
import pacote from '../package.json?raw';

const VERSAO_DO_POSTO = (JSON.parse(pacote) as { version: string }).version;
const INTERVALO_SAUDE_MS = 15_000;

/** Porque é que o Posto não pode operar. */
type Bloqueio =
  | { tipo: 'ligacao'; codigo: CodigoFalhaLigacao }
  | { tipo: 'baseDados' }
  | { tipo: 'versao'; servidor: string };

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
          <Titulo>Entrar</Titulo>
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
