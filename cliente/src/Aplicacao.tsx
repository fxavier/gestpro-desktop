import { useCallback, useEffect, useRef, useState } from 'react';
import { Campo, Erro, Formulario, Titulo } from './comum';
import { ContextoImpressora } from './Impressora';
import { Ligado } from './Ligado';
import type { ImpressoraNativa, Ligacao, LigacaoNativa } from './ligacao/contrato';

export function Aplicacao({ ligacao }: { ligacao: LigacaoNativa & ImpressoraNativa }) {
  // undefined: ainda se está a ler; null: nunca se indicou o servidor.
  const [servidor, setServidor] = useState<(Ligacao & { numero: number }) | null | undefined>(undefined);
  const [falha, setFalha] = useState<unknown>(null);
  const [aMudar, setAMudar] = useState(false);
  const deOndeVeio = useRef<HTMLElement | null>(null);

  const mudarServidor = useCallback(() => {
    deOndeVeio.current = document.activeElement as HTMLElement | null;
    setAMudar(true);
  }, []);

  useEffect(() => {
    if (!aMudar) deOndeVeio.current?.focus();
  }, [aMudar]);

  useEffect(() => {
    ligacao.obterLigacao().then(
      (guardada) => setServidor(guardada && { ...guardada, numero: 0 }),
      (erro: unknown) => {
        setFalha(erro);
        setServidor(null);
      },
    );
  }, [ligacao]);

  if (servidor === undefined) return <p role="status">A abrir…</p>;
  return (
    <ContextoImpressora value={ligacao}>
      {(servidor === null || aMudar) && (
        <EcraLigacao
          falha={falha}
          voltar={servidor ? () => setAMudar(false) : undefined}
          definir={async (nova) => {
            await ligacao.definirLigacao(nova);
            setFalha(null);
            setAMudar(false);
            // Outro número, outro Ligado: a sessão e a cache do servidor anterior não passam.
            setServidor({ ...nova, numero: (servidor?.numero ?? 0) + 1 });
          }}
        />
      )}
      {/* Fica montado enquanto se muda de servidor, para se poder voltar sem perder nada. */}
      {servidor && (
        <div hidden={aMudar}>
          <Ligado key={servidor.numero} nativa={ligacao} servidor={servidor} mudarServidor={mudarServidor} />
        </div>
      )}
    </ContextoImpressora>
  );
}

function EcraLigacao({
  falha,
  definir,
  voltar,
}: {
  falha: unknown;
  definir: (ligacao: Ligacao) => Promise<void>;
  voltar?: () => void;
}) {
  return (
    <main className="cartao">
      <Titulo>Ligar ao servidor</Titulo>
      <p>
        Indique o servidor GestPro desta empresa. A impressão digital lê-se no próprio servidor, no ficheiro
        «impressao-digital.txt» da pasta de dados.
      </p>
      {voltar && (
        <p className="aviso">
          Se ligar de novo, perde a sessão aberta, o que estiver por gravar e um Código de recuperação que esteja no
          ecrã ou a caminho. «Voltar» deixa tudo como estava.
        </p>
      )}
      <Erro erro={falha} />
      <Formulario
        botao="Ligar"
        desistir={voltar && { botao: 'Voltar à ligação guardada', aoDesistir: voltar }}
        enviar={(dados) =>
          definir({ endereco: dados('endereco').trim(), impressaoDigital: dados('impressao').trim() })
        }
      >
        <Campo rotulo="Endereço do servidor" name="endereco" type="url" ajuda="Por exemplo https://192.168.1.10:8443" />
        <Campo rotulo="Impressão digital do certificado" name="impressao" ajuda="64 algarismos e letras de A a F" />
      </Formulario>
    </main>
  );
}
