import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState, type ChangeEvent } from 'react';
import { data as formatar, jaTerminou, PORQUE_LEITURA } from './Avisos';
import { Confirmar, Erro, Espera, mudarEFocar, Titulo, useAccao } from './comum';
import { useLicenca, useModulos } from './consultas';
import { useDescargas, usePedir, useSessao } from './contexto';
import { hora } from './maputo';
import { Recusa, type CodigoErro, type Esquemas } from './servidor';

const SITUACOES: Record<Esquemas['Licenca']['situacao'], string> = {
  VALIDA: 'Válida',
  TOLERANCIA: 'Em Tolerância',
  PROVISORIA: 'Período provisório',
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
  const veInstalacao = pode('core_tenancy:ver');
  // Cada parte espera pelas de cima, que ao chegarem a empurravam para debaixo de outro clique. Uma falha também conta:
  // é quando a Licença falha que estes botões mais fazem falta.
  const licenca = useLicenca().isFetchedAfterMount;
  const modulos = useModulos().isFetchedAfterMount;
  const instalacao = useInstalacao(veInstalacao).isFetchedAfterMount || !veInstalacao;
  return (
    <>
      <Titulo>Licença</Titulo>
      <Situacao />
      {licenca && modulos && (
        <>
          <PeriodoProvisorio />
          {pode('core_tenancy:configurar') && <Importacao ficheiros={FICHEIROS} />}
          {veInstalacao && <PedidoDeLicenca />}
          {instalacao && <Diagnostico />}
        </>
      )}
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

/** Num computador novo, depois de repor uma cópia: trabalhar uns dias com a Licença do anterior. */
function PeriodoProvisorio() {
  const { data: licenca } = useLicenca();
  const { pode } = useSessao();
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { aDecorrer, erro, executar } = useAccao();
  const [aConfirmar, setAConfirmar] = useState(false);
  const [iniciado, setIniciado] = useState(false);
  const titulo = useId();
  const periodo = licenca?.periodoProvisorio;
  if (!periodo) return null;
  const fim = `${formatar(periodo.ate)}, às ${hora(periodo.ate)}`;
  const administrador = pode('core_tenancy:configurar');
  const iniciar = () =>
    executar(async () => {
      setAConfirmar(false);
      try {
        await pedir('POST', '/licenca/periodo-provisorio');
        // O botão desaparece: sem isto o foco perdia-se.
        mudarEFocar(() => setIniciado(true), '[data-foco="periodo"]');
      } finally {
        // Também depois de uma recusa: outro administrador pode tê-lo iniciado.
        await consultas.invalidateQueries();
      }
    });
  return (
    <section aria-labelledby={titulo} data-foco="periodo" tabIndex={-1}>
      <h2 id={titulo}>Período provisório</h2>
      {iniciado && <p role="status">Período provisório iniciado.</p>}
      {periodo.porIniciar ? (
        <p>
          Este computador é novo e a Licença que veio na cópia é do anterior. Enquanto a nova não chega, pode trabalhar até
          7 dias com os módulos e limites dessa Licença. Primeiro decidem-se as séries, em «Numeração». Inicia-se uma só
          vez{administrador ? '.' : ', por um administrador.'}
        </p>
      ) : licenca.situacao === 'PROVISORIA' ? (
        <p>Trabalha com a Licença do computador anterior. O período termina a {fim}, e então a Instalação passa a Leitura.</p>
      ) : jaTerminou(periodo) ? (
        <p>O período terminou a {fim} e não se repete.</p>
      ) : (
        <p>
          O período não está a decorrer, embora o fim dele seja a {fim}. Veja se estão certos o relógio do servidor e o
          deste computador e, se estiverem, contacte o suporte.
        </p>
      )}
      <p>
        Peça já a Licença desta Instalação: envie-nos os dados do «Pedido de licença», que está neste ecrã e leva o id deste
        computador. Quando ela chegar, importe-a aqui.
      </p>
      <Erro erro={erro} />
      {periodo.porIniciar && administrador && !aConfirmar && (
        <button type="button" aria-disabled={aDecorrer || undefined} onClick={() => !aDecorrer && setAConfirmar(true)}>
          Iniciar o Período provisório
        </button>
      )}
      {aConfirmar && (
        <Confirmar
          titulo="Iniciar o Período provisório?"
          botao="Iniciar agora"
          aDecorrer={aDecorrer}
          confirmar={() => void iniciar()}
          voltar={() => setAConfirmar(false)}
        >
          <p>Os dias começam a contar já e não se interrompem. Se começasse agora, terminava a {fim}.</p>
        </Confirmar>
      )}
    </section>
  );
}

/** O pacote para o suporte. Não depende da Licença: é quando ela falha que mais faz falta. */
export function Diagnostico() {
  const { pode, porPin } = useSessao();
  if (porPin || !pode('core_tenancy:configurar')) return null;
  return <GuardarDiagnostico />;
}

function GuardarDiagnostico() {
  const { diagnostico: guardar } = useDescargas();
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

function useInstalacao(activa = true) {
  const pedir = usePedir();
  return useQuery({
    queryKey: ['instalacao'],
    queryFn: () => pedir<{ versao: 1; id: string; chavePublica: string }>('GET', '/instalacao'),
    enabled: activa,
  });
}

function PedidoDeLicenca() {
  const { data, error, refetch } = useInstalacao();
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
