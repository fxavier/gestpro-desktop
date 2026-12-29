import { useCallback, useEffect, useState } from 'react';
import { Campo, Erro, Formulario, Titulo } from './comum';
import { Ligado } from './Ligado';
import type { Ligacao, LigacaoNativa } from './ligacao/contrato';

export function Aplicacao({ ligacao }: { ligacao: LigacaoNativa }) {
  // undefined: ainda se está a ler; null: falta indicar o servidor.
  const [servidor, setServidor] = useState<Ligacao | null | undefined>(undefined);
  const [falha, setFalha] = useState<unknown>(null);

  const mudarServidor = useCallback(() => setServidor(null), []);

  useEffect(() => {
    ligacao.obterLigacao().then(setServidor, (erro: unknown) => {
      setFalha(erro);
      setServidor(null);
    });
  }, [ligacao]);

  if (servidor === undefined) return <p role="status">A abrir…</p>;
  if (servidor === null) {
    return (
      <EcraLigacao
        falha={falha}
        definir={async (nova) => {
          await ligacao.definirLigacao(nova);
          setFalha(null);
          setServidor(nova);
        }}
      />
    );
  }
  return <Ligado nativa={ligacao} servidor={servidor} mudarServidor={mudarServidor} />;
}

function EcraLigacao({ falha, definir }: { falha: unknown; definir: (ligacao: Ligacao) => Promise<void> }) {
  return (
    <main className="cartao">
      <Titulo>Ligar ao servidor</Titulo>
      <p>
        Indique o servidor GestPro desta empresa. A impressão digital lê-se no próprio servidor, no ficheiro
        «impressao-digital.txt» da pasta de dados.
      </p>
      <Erro erro={falha} />
      <Formulario
        botao="Ligar"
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
