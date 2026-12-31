import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type ChangeEvent } from 'react';
import { data as formatar, PORQUE_LEITURA } from './Avisos';
import { Erro, Espera, Titulo, useAccao } from './comum';
import { useLicenca, useModulos } from './consultas';
import { useGuardarDiagnostico, usePedir, useSessao } from './contexto';
import { Recusa, type CodigoErro, type Esquemas } from './servidor';

const SITUACOES: Record<Esquemas['Licenca']['situacao'], string> = {
  VALIDA: 'Válida',
  TOLERANCIA: 'Em Tolerância',
  LEITURA: 'Leitura',
};

/** O maior ficheiro que o contrato aceita no pedido. */
const MAXIMO = 20_000;

const FICHEIROS: Ficheiro[] = [
  {
    rotulo: 'Importar Licença (ficheiro .lic)',
    extensao: '.lic',
    caminho: '/licenca',
    sucesso: 'Licença aplicada.',
    ilegivel: 'LICENCA_ILEGIVEL',
  },
  {
    rotulo: 'Importar desbloqueio do relógio (ficheiro .desbloqueio)',
    extensao: '.desbloqueio',
    caminho: '/licenca/desbloqueio',
    sucesso: 'Desbloqueio aplicado.',
    ilegivel: 'LICENCA_ILEGIVEL',
  },
];

export function Licenca() {
  const { pode } = useSessao();
  return (
    <>
      <Titulo>Licença</Titulo>
      <Situacao />
      {pode('core_tenancy:configurar') && <Importacao ficheiros={FICHEIROS} />}
      {pode('core_tenancy:ver') && <PedidoDeLicenca />}
      <Diagnostico />
    </>
  );
}

function Situacao() {
  const { data: licenca, error, refetch } = useLicenca();
  const modulos = useModulos();
  const titulo = useId();
  if (!licenca) return <Espera erro={error} repetir={refetch} />;
  const limite = (valor: number | null) => valor ?? 'Sem limite';
  const linhas: [string, React.ReactNode][] = [
    ['Situação', SITUACOES[licenca.situacao]],
    ...(licenca.motivo ? [['Motivo', PORQUE_LEITURA[licenca.motivo]] as [string, string]] : []),
    ['Cliente', licenca.cliente ?? '—'],
    ['Revisão', licenca.revisao ?? '—'],
    ['Válida até', formatar(licenca.validaAte)],
    ['Fim da Tolerância', formatar(licenca.toleranciaAte)],
    ['Dias restantes', licenca.diasRestantes ?? '—'],
    ...(licenca.limites
      ? ([
          ['Utilizadores', limite(licenca.limites.utilizadores)],
          ['Postos', limite(licenca.limites.postos)],
          ['Armazéns', limite(licenca.limites.armazens)],
        ] as [string, React.ReactNode][])
      : []),
  ];
  return (
    <>
      <dl>
        {linhas.map(([termo, valor]) => (
          <div key={termo}>
            <dt>{termo}</dt>
            <dd>{valor}</dd>
          </div>
        ))}
      </dl>
      <h2 id={titulo}>Módulos incluídos</h2>
      {!modulos.data ? (
        <Espera erro={modulos.error} repetir={modulos.refetch} />
      ) : (
        <ul aria-labelledby={titulo}>
          {modulos.data
            .filter((modulo) => modulo.licenciado)
            .map((modulo) => (
              <li key={modulo.codigo}>{modulo.nome}</li>
            ))}
        </ul>
      )}
    </>
  );
}

/** O pacote para o suporte. Não depende da Licença: é quando ela falha que mais faz falta. */
export function Diagnostico() {
  const { pode, porPin } = useSessao();
  if (porPin || !pode('core_tenancy:configurar')) return null;
  return <GuardarDiagnostico />;
}

function GuardarDiagnostico() {
  const guardar = useGuardarDiagnostico();
  const { aDecorrer, erro, executar } = useAccao();
  const [ficheiro, setFicheiro] = useState('');
  return (
    <>
      <h2>Diagnóstico</h2>
      <p>
        Um ficheiro zip para enviar ao suporte, com um ficheiro por assunto: versões, base de dados, Licença e módulos,
        séries, taxas, disco, configuração e os registos recentes do servidor, só desde o arranque. Não leva dados
        pessoais nem segredos, nem clientes, produtos ou documentos: das séries vai só o último número de cada uma.
      </p>
      <Erro erro={erro} />
      {/* Sem `disabled`, que tirava o foco. */}
      <button
        type="button"
        aria-disabled={aDecorrer || undefined}
        onClick={() =>
          !aDecorrer &&
          void executar(async () => {
            setFicheiro('');
            setFicheiro(await guardar());
          })
        }
      >
        Guardar o diagnóstico
      </button>
      {aDecorrer && <p role="status">A guardar o diagnóstico…</p>}
      {ficheiro && <p role="status">Ficheiro guardado em {ficheiro}</p>}
    </>
  );
}

interface Ficheiro {
  rotulo: string;
  extensao: string;
  caminho: string;
  sucesso: string;
  /** A recusa de um ficheiro maior do que o contrato aceita. */
  ilegivel: CodigoErro;
}

/** Ficheiros assinados por nós: seguem tal como vieram, e o servidor é que os verifica. */
export function Importacao({ ficheiros }: { ficheiros: Ficheiro[] }) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { aDecorrer, erro, executar } = useAccao();
  const [feito, setFeito] = useState<string | null>(null);

  const importar = ({ caminho, sucesso, ilegivel }: Ficheiro) => (evento: ChangeEvent<HTMLInputElement>) => {
    const campo = evento.currentTarget;
    const ficheiro = campo.files?.[0];
    if (!ficheiro) return;
    setFeito(null);
    void executar(async () => {
      try {
        if (ficheiro.size > MAXIMO) throw new Recusa(422, ilegivel);
        await pedir('PUT', caminho, { ficheiro: await ficheiro.text() });
        await consultas.invalidateQueries();
        setFeito(sucesso);
      } finally {
        // Sem isto, escolher outra vez o mesmo ficheiro não faria nada.
        campo.value = '';
      }
    });
  };

  return (
    <>
      <h2>Importar</h2>
      <Erro erro={erro} />
      {feito && <p role="status">{feito}</p>}
      {ficheiros.map((f) => (
        <label key={f.caminho} className="ficheiro">
          <span>{f.rotulo}</span>
          <input type="file" accept={f.extensao} disabled={aDecorrer} onChange={importar(f)} />
        </label>
      ))}
    </>
  );
}

function PedidoDeLicenca() {
  const pedir = usePedir();
  const { data, error, refetch } = useQuery({
    queryKey: ['instalacao'],
    queryFn: () => pedir<{ versao: 1; id: string; chavePublica: string }>('GET', '/instalacao'),
  });
  const [copia, setCopia] = useState<string | null>(null);
  const texto = data ? JSON.stringify(data) : '';
  return (
    <>
      <h2>Pedido de licença</h2>
      <p>Para pedir ou mudar a Licença, envie-nos estes dados. Não são secretos.</p>
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          <textarea aria-label="Dados do pedido de licença" readOnly rows={4} value={texto} />
          <button
            type="button"
            onClick={async () => {
              try {
                // Sem contexto seguro, navigator.clipboard não existe e isto também falha.
                await navigator.clipboard.writeText(texto);
                setCopia('Copiado.');
              } catch {
                setCopia('Não foi possível copiar. Seleccione o texto e copie-o.');
              }
            }}
          >
            Copiar
          </button>
          {copia && <p role="status">{copia}</p>}
        </>
      )}
    </>
  );
}
