import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useEffect, useId, useState } from 'react';
import { aviso, Dados, Erro, Espera, Titulo, useAccao } from './comum';
import { usePedir, useSessao } from './contexto';
import { ficaEmDuvida } from './emissao';
import { diaEHora } from './maputo';
import { mensagemDe, MENSAGENS_ERRO, Recusa, type Esquemas } from './servidor';

type Estado = Esquemas['EstadoDasCopias'];
type Tentativa = Esquemas['TentativaDeCopia'];

const CADA_MS = 5_000;
/**
 * Um ecrã aberto o dia todo não pode ficar em «tudo bem». Relê-se quando alguém lá mexe, e nunca sozinho: cada pedido
 * conta como uso, e uma sessão abandonada não acabava. O servidor também só vê as cópias a este ritmo.
 */
const PARADO_MS = 15 * 60_000;

/** @param seguir a partir de quando se quer uma leitura nova; enquanto não chega, ou houver uma cópia em curso, repete-se */
export function useCopias({ activa = true, seguir }: { activa?: boolean; seguir?: number } = {}) {
  const pedir = usePedir();
  const cache = useQueryClient();
  const consulta = useQuery({
    queryKey: ['copias'],
    queryFn: () => pedir<Estado>('GET', '/copias'),
    enabled: activa,
    refetchInterval: ({ state }) =>
      seguir !== undefined && (state.data?.emCurso || state.dataUpdatedAt < seguir) ? CADA_MS : false,
  });
  const { refetch } = consulta;
  useEffect(() => {
    if (!activa) return;
    const mexeu = () => {
      const lida = cache.getQueryState(['copias']);
      if (lida && Date.now() - Math.max(lida.dataUpdatedAt, lida.errorUpdatedAt) >= PARADO_MS) void refetch({ cancelRefetch: false });
    };
    const usos = ['keydown', 'pointerdown', 'pointermove'];
    usos.forEach((uso) => window.addEventListener(uso, mexeu, true));
    return () => usos.forEach((uso) => window.removeEventListener(uso, mexeu, true));
  }, [activa, cache, refetch]);
  return consulta;
}

/** O que fazer em cada falha. */
export const ERROS_DE_COPIA: Record<Esquemas['ErroDeCopia'], string> = {
  DESTINO_EM_FALTA:
    'A pasta das cópias não está lá. Ligue ao computador do Servidor o disco ou a pen das cópias. Se for um disco novo, prepare-o primeiro com o comando do destino.',
  DESTINO_DE_OUTRA_INSTALACAO:
    'O disco ligado tem as cópias de outra Instalação, e não se escreve nele. Ligue o desta, ou prepare outra pasta com o comando do destino.',
  DESTINO_CHEIO: 'O disco das cópias está cheio. Liberte espaço, sem mexer nas pastas das cópias, ou prepare um disco maior.',
  FICHEIRO_GRANDE_DEMAIS:
    'O disco das cópias está em FAT32, que não aceita ficheiros de 4 GB. Prepare outro disco, com outro formato. Formatar este apaga as cópias que lá estão.',
  DESTINO_INACESSIVEL:
    'O disco das cópias não respondeu, ou não deixou ler ou escrever. Veja se está bem ligado ao computador do Servidor e copie outra vez: se estava adormecido, a cópia espera que acorde. Se continuar, experimente outro disco.',
  POSTGRES_EM_FALTA: 'Faltam no Servidor os programas que copiam a base de dados. Contacte o suporte.',
  PG_DUMP_FALHOU: 'Não se conseguiu copiar a base de dados. Copie outra vez; se continuar, guarde o diagnóstico e contacte o suporte.',
  COPIA_NAO_CONFERE: 'O que ficou no disco não é o que se escreveu: o disco pode estar avariado. Experimente outro.',
  ERRO_INTERNO: 'Houve um erro no Servidor. Copie outra vez; se continuar, guarde o diagnóstico e contacte o suporte.',
  TESTE_SEM_BASE_DE_PROVA: 'Falta no Servidor a base de dados onde se experimentam as cópias. Contacte o suporte.',
  TESTE_SEM_ESPACO: 'Falta espaço no disco do Servidor para experimentar a cópia. Liberte espaço nesse disco.',
  TESTE_NAO_ABRE: 'Essa cópia não serve para repor: não se consegue abrir. Copie agora, de preferência para outro disco.',
  TESTE_NAO_REPOE:
    'Essa cópia não serve para repor. Copie agora; se o teste seguinte também falhar, guarde o diagnóstico e contacte o suporte.',
  TESTE_NAO_BATE_CERTO:
    'Essa cópia não serve para repor: o que ela traz não bate certo. Copie agora; se o teste seguinte também falhar, guarde o diagnóstico e contacte o suporte.',
  TESTE_DOCUMENTO_ESTRAGADO:
    'Um PDF estragou-se no disco das cópias. A cópia seguinte volta a escrevê-lo: copie agora. Se voltar a acontecer, troque de disco.',
};

const EM_CURSO = 'Uma cópia ou um teste do restauro está em curso.';

const IMPEDIMENTOS: Record<Exclude<Estado['situacao'], 'ACTIVAS'>, { botao: string; aviso: string }> = {
  SEM_DESTINO: {
    botao: MENSAGENS_ERRO.COPIAS_SEM_DESTINO,
    aviso: 'Não se fazem cópias: ainda não há destino. Se o disco do Servidor avariar, perde-se tudo.',
  },
  SEM_CODIGO: {
    botao: MENSAGENS_ERRO.COPIAS_SEM_CODIGO,
    aviso: 'Não se fazem cópias: ainda não há um Código de recuperação que as abra.',
  },
  SEM_ESCOLHA: {
    botao: MENSAGENS_ERRO.COPIAS_SEM_ESCOLHA,
    aviso: 'Não se fazem cópias: falta dizer se nós também as podemos abrir.',
  },
};

/** O que precisa de atenção. `grave`: não há, ou deixou de haver, cópias em que confiar. */
export function avisosDasCopias(e: Estado): { chave: string; grave: boolean; texto: string }[] {
  const { ultimaCopia, ultimaTentativa: tentativa, ultimoTeste: teste, destino } = e;
  const avisos: ReturnType<typeof avisosDasCopias> = [];
  const juntar = (chave: string, grave: boolean, texto: string) => avisos.push({ chave, grave, texto });
  if (e.situacao !== 'ACTIVAS') juntar('situacao', true, IMPEDIMENTOS[e.situacao].aviso);
  if (e.atrasada) {
    juntar('atrasada', true, ultimaCopia ? 'A última cópia boa não é das últimas 24 horas.' : 'Ainda não há nenhuma cópia boa.');
  }
  if (tentativa?.erro) {
    juntar('falhou', true, `A última cópia falhou, em ${diaEHora(tentativa.em)}. ${ERROS_DE_COPIA[tentativa.erro]}`);
  }
  if (destino?.erro && destino.erro !== tentativa?.erro) {
    juntar('destino', true, `Agora não se consegue usar o destino. ${ERROS_DE_COPIA[destino.erro]}`);
  }
  if (teste?.erro) {
    juntar('teste', true, `O último teste do restauro falhou, em ${diaEHora(teste.em)}. ${ERROS_DE_COPIA[teste.erro]}`);
  }
  if (destino?.noDiscoDosDados) {
    juntar('disco', false, 'As cópias estão no mesmo disco dos dados: se ele avariar, perdem-se as duas coisas. Use outro disco ou uma pen.');
  }
  if (ultimaCopia?.documentosEmFalta) {
    const quantos = ultimaCopia.documentosEmFalta;
    juntar('pdf', false, `${quantos === 1 ? 'Falta 1 PDF' : `Faltam ${quantos} PDF`} no servidor, e por isso também na última cópia. Contacte o suporte.`);
  }
  return avisos;
}

const contar = (t: Tentativa | undefined) => (t ? `${t.erro ? 'Falhou' : 'Correu bem'}, ${diaEHora(t.em)}` : 'Ainda não houve');

export function Copias() {
  const { pode } = useSessao();
  // A última tentativa que se conhecia ao pedir, e o instante a partir do qual uma leitura já fala da que se pediu.
  const [pedida, setPedida] = useState<{ antes?: string; desde: number }>();
  const { data, error, dataUpdatedAt, refetch } = useCopias({ seguir: pedida?.desde ?? 0 });
  if (!data) {
    return (
      <>
        <Titulo>Cópias de segurança</Titulo>
        <Espera erro={error} repetir={refetch} />
      </>
    );
  }
  const porVer = !!pedida && dataUpdatedAt < pedida.desde;
  const acabou = pedida && !porVer && !data.emCurso;
  const resultado = acabou && data.ultimaTentativa?.em !== pedida.antes ? data.ultimaTentativa : undefined;
  // A falha da que se acabou de pedir já está dita ao pé do botão.
  const avisos = avisosDasCopias(data).filter(({ chave }) => chave !== 'falhou' || !resultado);
  return (
    <>
      <Titulo>Cópias de segurança</Titulo>
      <p>
        O Servidor faz uma cópia de quatro em quatro horas, enquanto estiver ligado, e de sete em sete dias experimenta
        repor a última.
      </p>
      {/* Antes dos avisos e dos dados, que mudam de tamanho quando chegam os novos. */}
      {pode('core_tenancy:configurar') && (
        <p>
          <Link to="/copias/codigo">Código de recuperação e a nossa chave</Link>
        </p>
      )}
      {pode('core_tenancy:configurar') && (
        <CopiarAgora
          estado={data}
          porVer={porVer}
          resultado={resultado}
          parou={acabou && !resultado}
          setPedida={setPedida}
          reler={refetch}
        />
      )}
      {/* Aparece sozinho, quando se está noutra coisa: não leva o foco. */}
      <Erro erro={error} semFoco />
      <Dados
        linhas={[
          ['Última cópia boa', data.ultimaCopia ? diaEHora(data.ultimaCopia.em) : 'Nenhuma'],
          ['Última tentativa', contar(data.ultimaTentativa)],
          ['Destino', <span className="hash">{data.destino?.pasta ?? 'Por indicar'}</span>],
          ['Último teste do restauro', contar(data.ultimoTeste)],
          ['Nós também as abrimos', data.chaveDoFornecedor === undefined ? 'Por responder' : data.chaveDoFornecedor ? 'Sim' : 'Não'],
        ]}
      />
      {avisos.length > 0 && (
        <section aria-label="O que precisa de atenção">
          {avisos.map(({ chave, grave, texto }) => (
            <p key={chave} className={grave ? 'aviso urgente' : 'aviso'}>
              {texto}
            </p>
          ))}
        </section>
      )}
      <NoServidor ultima={data.ultimaCopia?.pasta} />
    </>
  );
}

/** O caminho do comando em cada sistema (`instalacao.md`), e uma pasta que lá serve de exemplo. */
const SISTEMAS = [
  {
    nome: 'Windows',
    comando:
      'powershell -NoProfile -ExecutionPolicy Bypass -File "C:\\Program Files\\GestPro Servidor\\pacote\\instalacao\\gestpro-instalacao.ps1"',
    destino: 'E:\\GestPro',
    barra: '\\',
  },
  {
    nome: 'Ubuntu',
    comando: 'sudo /usr/lib/gestpro-servidor/pacote/instalacao/gestpro-instalacao.sh',
    destino: '/mnt/copias/gestpro',
    barra: '/',
  },
  {
    nome: 'macOS',
    comando: 'sudo "/Library/Application Support/GestPro Servidor/pacote/instalacao/gestpro-instalacao.sh"',
    destino: '/Volumes/Copias/GestPro',
    barra: '/',
  },
];

function Comandos({ accao, copia }: { accao: 'destino' | 'repor'; copia?: string }) {
  return (
    <Dados
      linhas={SISTEMAS.map(({ nome, comando, destino, barra }) => [
        nome,
        <code className="hash">{`${comando} ${accao} "${destino}${copia ? barra + copia : ''}"`}</code>,
      ])}
    />
  );
}

/** O que a janela não faz: mexe em pastas e na base inteira, e pede as permissões de quem administra o computador. */
function NoServidor({ ultima = 'AAAA-MM-DDTHHMMSSZ' }: { ultima?: string }) {
  const titulo = useId();
  return (
    <section aria-labelledby={titulo}>
      <h2 id={titulo}>No computador do Servidor</h2>
      <p>
        Escolher o destino e repor uma cópia não se fazem aqui: fazem-se nesse computador, na linha de comandos. Em
        Windows, num PowerShell aberto como administrador; em Ubuntu e macOS, no Terminal. Copie o comando do sistema
        desse computador e troque só a pasta que está entre aspas no fim.
      </p>
      <h3>Escolher o destino, ou mudar de disco</h3>
      <Comandos accao="destino" />
      <p>
        Prepara a pasta e reinicia o Servidor: os Postos ficam parados um momento. Use uma pasta nova ou vazia, num disco
        ou numa pen ligados a esse computador, e não uma pasta da rede.
      </p>
      <h3>Repor uma cópia</h3>
      <Comandos accao="repor" copia={ultima} />
      <p>
        A pasta da cópia é a que tem a data no nome, dentro do destino. Troca a base de dados inteira: o que se registou
        depois dessa cópia deixa de lá estar, e antes de voltar a emitir decide-se a numeração. Noutro computador é
        preciso o Código de recuperação.
      </p>
    </section>
  );
}

/** O que dizer de um pedido de cópia que não foi aceite. */
function explicar(falha: unknown) {
  if (ficaEmDuvida(falha, false)) {
    return aviso(`Não se sabe se a cópia começou. Veja em baixo antes de repetir. ${mensagemDe(falha)}`);
  }
  if (!(falha instanceof Recusa)) return falha;
  if (falha.codigo === 'COPIA_EM_CURSO') return aviso('Já está a ser feita uma cópia de segurança, ou um teste do restauro.');
  return erroDoDestino(falha);
}

/** A recusa do destino traz nos detalhes o que se passa com ele. */
export function erroDoDestino(falha: Recusa) {
  const { erro } = falha.detalhes;
  const conhecido = falha.codigo === 'DESTINO_DAS_COPIAS_INDISPONIVEL' && erro !== undefined && erro in ERROS_DE_COPIA;
  return conhecido ? aviso(ERROS_DE_COPIA[erro as Esquemas['ErroDeCopia']]) : falha;
}

function CopiarAgora({
  estado,
  porVer,
  resultado,
  parou,
  setPedida,
  reler,
}: {
  estado: Estado;
  porVer: boolean;
  /** Como acabou a cópia que se pediu. */
  resultado?: Tentativa;
  /** Acabou sem o servidor lhe dar resultado. */
  parou?: boolean;
  setPedida: (pedida?: { antes?: string; desde: number }) => void;
  reler: () => Promise<unknown>;
}) {
  const pedir = usePedir();
  const { aDecorrer, erro, executar } = useAccao();
  const razao =
    estado.situacao !== 'ACTIVAS' ? IMPEDIMENTOS[estado.situacao].botao : estado.emCurso ? EM_CURSO : undefined;
  const ocupado = aDecorrer || porVer || !!razao;
  const copiar = () =>
    executar(async () => {
      const antes = estado.ultimaTentativa?.em;
      setPedida(undefined);
      try {
        await pedir('POST', '/copias');
        setPedida({ antes, desde: Date.now() });
      } catch (falha) {
        throw explicar(falha);
      } finally {
        // Aceite ou não: o que se passa com as cópias é o que o servidor disser agora.
        void reler();
      }
    });
  return (
    // Com lugar guardado: o que aqui aparece não empurra o que está por baixo.
    <div className="talao">
      {/* Sem `disabled`, que tirava o foco. */}
      <button type="button" aria-disabled={ocupado || undefined} aria-description={razao} onClick={() => !ocupado && void copiar()}>
        Copiar agora
      </button>
      <div>
        <Erro erro={erro} />
        {porVer && <p role="status">A cópia começou. A ver como corre…</p>}
        {!porVer && estado.emCurso && (
          <p role="status">{EM_CURSO} Pode demorar uns minutos, e pode sair deste ecrã. O resultado aparece aqui.</p>
        )}
        {parou && (
          <p role="alert" className="aviso">
            A cópia que pediu parou sem deixar resultado: o Servidor pode ter reiniciado. Copie outra vez.
          </p>
        )}
        {resultado && !resultado.erro && <p role="status">Cópia feita, {diaEHora(resultado.em)}.</p>}
        {resultado?.erro && (
          <p role="alert" className="aviso urgente">
            A cópia que pediu falhou. {ERROS_DE_COPIA[resultado.erro]}
          </p>
        )}
      </div>
    </div>
  );
}
