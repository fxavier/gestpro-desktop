import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useContext, useEffect, useSyncExternalStore } from 'react';
import { useAvisos, useLicenca, useReleituraPorUso } from './consultas';
import { ERROS_DE_COPIA, IMPEDIMENTOS } from './Copias';
import { useVeIntegridade } from './Integridade';
import { dia, diaEHora, mesPorExtenso } from './maputo';
import { mensagemDe, RELOGIO_CERTO, type Esquemas } from './servidor';
import { useSessao } from './contexto';
import { AvisosDaImpressora, ContextoTaloes } from './Impressao';

export const data = (instante?: string) => (instante ? dia(instante) : '—');

export const PORQUE_LEITURA: Record<NonNullable<Esquemas['Licenca']['motivo']>, string> = {
  SEM_FICHEIRO: 'Ainda não há Licença.',
  FICHEIRO_RECUSADO: 'O ficheiro da Licença foi recusado.',
};

/** Em Leitura com o fim ainda por chegar, é o relógio do servidor que o pára: dizer que terminou numa data futura confundia. */
export const jaTerminou = ({ ate }: { ate: string }) => Date.parse(ate) <= Date.now();

type Aviso = Esquemas['Aviso'];
type Licenca = Esquemas['Licenca'];

/** O aviso de cada situação da Licença. Só um deles vale de cada vez. */
const DA_SITUACAO: Record<Licenca['situacao'], string> = {
  LEITURA: 'INSTALACAO_EM_LEITURA',
  TOLERANCIA: 'LICENCA_EM_TOLERANCIA',
  PROVISORIA: 'PERIODO_PROVISORIO',
  VALIDA: 'LICENCA_A_ACABAR',
};

const PORQUE: Record<string, string> = {
  ...PORQUE_LEITURA,
  LICENCA_TERMINADA: 'A Licença terminou e a Tolerância passou.',
  PROVISORIO_TERMINADO: 'O Período provisório terminou.',
  PROVISORIO_PARADO: 'O Período provisório não está a decorrer.',
};

/**
 * Acerta os avisos com uma Licença lida, ou chegada à hora de acabar, depois deles: a faixa muda logo, com o ecrã parado e
 * sem pedir nada.
 */
function comALicenca(itens: Aviso[], licenca: Licenca, configura: boolean): Aviso[] {
  const actual = DA_SITUACAO[licenca.situacao];
  const certos = itens.filter(({ codigo }) => codigo === actual || !Object.values(DA_SITUACAO).includes(codigo));
  if (certos.some(({ codigo }) => codigo === actual)) return certos;
  const { situacao, motivo, periodoProvisorio: periodo, diasRestantes: dias, validaAte } = licenca;
  const novo = (dados: Aviso['dados']): Aviso[] => [{ codigo: actual, gravidade: 'URGENTE', dados }, ...certos];
  if (situacao === 'LEITURA') {
    const doPeriodo = periodo && !periodo.porIniciar && (jaTerminou(periodo) ? 'PROVISORIO_TERMINADO' : 'PROVISORIO_PARADO');
    return novo({ motivo: doPeriodo || (motivo ?? 'LICENCA_TERMINADA') });
  }
  if (situacao === 'TOLERANCIA' && configura && dias !== undefined && validaAte) return novo({ dias, validaAte });
  return certos;
}

/** O que pára a venda e a Licença também diz. Se falta na lista, a fonte não respondeu, e isso o caixa não pode perder. */
function comOQuePara(itens: Aviso[], licenca: Licenca, configura: boolean): Aviso[] {
  const certos = licenca.situacao === 'LEITURA' ? comALicenca(itens, licenca, configura) : itens;
  if (!licenca.relogioRecuado || certos.some(({ codigo }) => codigo === 'RELOGIO_RECUADO')) return certos;
  return [{ codigo: 'RELOGIO_RECUADO', gravidade: 'URGENTE', dados: {} }, ...certos];
}

/** Os que se mostram agora; nulo enquanto não se sabe. */
function useAvisosDeAgora() {
  const { data, dataUpdatedAt, error, refetch } = useAvisos();
  const licenca = useLicenca();
  const configura = useSessao().pode('core_tenancy:configurar');
  const maisRecente = licenca.desde > dataUpdatedAt;
  let itens = data?.itens ?? [];
  if (licenca.data && maisRecente) itens = comALicenca(itens, licenca.data, configura);
  if (licenca.data) itens = comOQuePara(itens, licenca.data, configura);
  return { itens, error, refetch, conhecidos: !!data || !!error };
}

/** Se o Início não precisa de o dizer: já está na faixa, ou ainda não se sabe se vai estar. */
export function useJaAvisado() {
  const { itens, conhecidos } = useAvisosDeAgora();
  return (codigo: string) => !conhecidos || itens.some((aviso) => aviso.codigo === codigo);
}

/** O que, ao mudar, pode trazer ou levar um aviso. */
const MUDAM_AVISOS = ['licenca', 'copias', 'integridade', 'series-registo', 'taxas', 'periodos'];

/** Importar a Licença, copiar, verificar, decidir as séries: cada ecrã relê o que é dele, e é isso que aqui se ouve. */
function useAvisosEmDia(refetch: ReturnType<typeof useAvisos>['refetch']) {
  const cache = useQueryClient();
  useReleituraPorUso('avisos', refetch);
  useEffect(() => {
    const interessa = ({ queryKey }: { queryKey: readonly unknown[] }) => MUDAM_AVISOS.includes(String(queryKey[0]));
    // Pelo conteúdo e não pela referência: o que nenhum ecrã usa sai da memória ao fim de 5 minutos, e volta noutro objecto.
    const lidos = new Map(cache.getQueryCache().findAll({ predicate: interessa }).map((q) => [q.queryHash, JSON.stringify(q.state.data)]));
    return cache.getQueryCache().subscribe((evento) => {
      if (evento.type !== 'updated' || evento.action.type !== 'success') return;
      if (!interessa(evento.query)) return;
      const { queryHash, state } = evento.query;
      const agora = JSON.stringify(state.data);
      const antes = lidos.get(queryHash);
      lidos.set(queryHash, agora);
      // O primeiro pedido pode ainda estar no ar, com o que havia antes: sem o cancelar, este juntava-se-lhe.
      if (antes !== undefined && antes !== agora) void cache.cancelQueries({ queryKey: ['avisos'] }).then(() => refetch());
      // O servidor já responde: a falha de há pouco não fica à espera de que alguém carregue no botão.
      else if (cache.getQueryState(['avisos'])?.status === 'error') void refetch({ cancelRefetch: false });
    });
  }, [cache, refetch]);
}

const faltam = (dias: number) => (dias === 1 ? 'falta 1 dia' : `faltam ${dias} dias`);

const LIMITES: Record<string, string> = { UTILIZADORES: 'utilizadores activos', POSTOS: 'Postos activos', ARMAZENS: 'armazéns activos' };

/** O texto e o que fazer são daqui; do servidor vêm o código e os dados. */
function Texto({
  aviso: { codigo, gravidade, dados },
  emLeitura,
  veIntegridade,
}: {
  aviso: Aviso;
  emLeitura: boolean;
  /** Vem de fora: pede os módulos, e um aviso que aparece com o ecrã parado não pede nada. */
  veIntegridade: boolean;
}) {
  const { pode, porPin } = useSessao();
  const configura = pode('core_tenancy:configurar');
  const texto = (chave: string) => String(dados[chave] ?? '');
  const numero = (chave: string) => Number(dados[chave]);
  const quando = (chave: string) => (dados[chave] === undefined ? undefined : diaEHora(texto(chave)));
  const oQueFalhou = ERROS_DE_COPIA[texto('erro') as Esquemas['ErroDeCopia']] as string | undefined;
  const asCopias = !porPin && <Link to="/copias">Ver as cópias de segurança</Link>;

  switch (codigo) {
    case 'INSTALACAO_EM_LEITURA':
      return (
        <>
          <strong>Instalação em Leitura.</strong> {PORQUE[texto('motivo')]} Pode consultar e fechar o que ficou a meio; não
          se inicia nem se emite nada.{' '}
          {configura ? 'Um administrador exporta tudo em «Exportar os dados».' : 'Chame o administrador.'}
        </>
      );
    case 'RELOGIO_RECUADO':
      return (
        <>
          O relógio do servidor está atrasado: não se emitem documentos até o acertar.{' '}
          {!emLeitura && 'O resto continua a funcionar. '}
          {configura ? RELOGIO_CERTO : 'Chame o administrador.'}
        </>
      );
    case 'SERIES_POR_CONFIRMAR':
      return (
        <>
          A numeração está por confirmar: não se emite nem se numera nada até se decidir.{' '}
          {!configura && 'Chame o administrador. '}
          {!porPin && pode('core_tenancy:ver') && <Link to="/numeracao">Ver a numeração</Link>}
        </>
      );
    case 'DISCO_CHEIO':
      return (
        <>
          O disco do Servidor está quase cheio{gravidade === 'URGENTE' && ', e pode deixar de se emitir'}.{' '}
          {configura
            ? `Restam ${Math.floor(numero('livres') / 2 ** 20)} MB. Liberte espaço nesse disco, sem mexer nas pastas do GestPro.`
            : 'Chame o administrador.'}
        </>
      );
    case 'LICENCA_EM_TOLERANCIA':
      return (
        <>
          A Licença terminou a {data(texto('validaAte'))}. Tolerância: {faltam(numero('dias'))} para a Instalação passar a
          Leitura.
        </>
      );
    case 'PERIODO_PROVISORIO':
      return (
        <>
          Período provisório: {faltam(numero('dias'))} para a Instalação passar a Leitura. Peça a Licença desta Instalação no
          ecrã «Licença».
        </>
      );
    case 'LICENCA_A_ACABAR':
      return (
        <>
          A Licença termina dentro de {numero('dias') === 1 ? '1 dia' : `${numero('dias')} dias`} ({data(texto('validaAte'))}).
          Peça a renovação.
        </>
      );
    case 'LIMITE_EXCEDIDO':
      return (
        <>
          Excedido: há {numero('tem')} {LIMITES[texto('limite')] ?? 'registos activos'} e a Licença permite {numero('permite')}.
          Continua a usar o que tem, mas não pode acrescentar mais. Desactive o que está a mais, ou peça outra Licença.
        </>
      );
    case 'RENOVACAO_SEM_CONTACTO':
      return (
        <>
          O Servidor não consegue falar com o serviço de renovação
          {quando('contactoEm') ? ` desde ${quando('contactoEm')}` : ''}, e a Licença termina dentro de{' '}
          {numero('dias') === 1 ? '1 dia' : `${numero('dias')} dias`}. Ligue-o à internet, ou peça-nos o ficheiro da Licença.
        </>
      );
    case 'COPIAS_POR_CONFIGURAR':
      return (
        <>
          {IMPEDIMENTOS[texto('falta') as keyof typeof IMPEDIMENTOS]?.aviso ?? 'Não se fazem cópias: falta configurá-las.'} {asCopias}
        </>
      );
    case 'COPIA_ATRASADA':
      return (
        <>
          {quando('ultimaEm') ? `A última cópia boa é de ${quando('ultimaEm')}.` : 'Ainda não há nenhuma cópia boa.'}{' '}
          {oQueFalhou ?? 'Ligue o disco das cópias ao computador do Servidor e copie agora.'} {asCopias}
        </>
      );
    case 'RESTAURO_POR_TESTAR':
      return (
        <>
          {gravidade === 'FORTE'
            ? `O último teste do restauro falhou, a ${quando('ultimoEm')}. ${oQueFalhou ?? 'Copie agora.'}`
            : `${quando('ultimoEm') ? `O último teste do restauro foi a ${quando('ultimoEm')}.` : 'Ainda nunca se experimentou repor uma cópia.'} Deixe o Servidor ligado, com o disco das cópias: ele experimenta sozinho.`}{' '}
          {asCopias}
        </>
      );
    case 'TAXAS_ANTIGAS':
      return (
        <>
          As taxas têm {numero('dias')} dias. Peça-nos o pacote mais recente e importe-o.{' '}
          {!porPin && <Link to="/taxas">Ver as taxas</Link>}
        </>
      );
    case 'INTEGRIDADE_FALHADA':
      return (
        <>
          {numero('falhas') === 1 ? '1 documento não bate certo' : `${numero('falhas')} documentos não batem certo`} com o que foi
          emitido. Não apague nada: envie-nos o diagnóstico.{' '}
          {veIntegridade && <Link to="/integridade">Ver a integridade das facturas</Link>}
        </>
      );
    case 'MES_POR_FECHAR':
      return (
        <>
          Falta fechar o mês de {mesPorExtenso(texto('mes'))}
          {numero('quantos') > 1 && `, e ao todo ${numero('quantos')} meses`}.{' '}
          {!porPin && (
            <Link to="/periodos/$mes" params={{ mes: texto('mes') }}>
              Ver o que falta
            </Link>
          )}
        </>
      );
    case 'AVISO_INDISPONIVEL':
      return <>Não foi possível verificar uma parte do sistema. Se continuar, envie o diagnóstico.</>;
    default:
      return <>Há um aviso que esta versão não conhece. Actualize este Posto.</>;
  }
}

const CLASSE: Record<Aviso['gravidade'], string> = { URGENTE: 'aviso urgente', FORTE: 'aviso forte', AVISO: 'aviso' };

/**
 * Os avisos que chegam quando querem. De altura fixa e fora do conteúdo, não deslocam nem tapam botões; o que acabou
 * de acontecer vem primeiro, e os que ficam não o empurram para fora da vista.
 */
export function ZonaDeAvisos() {
  const taloes = useContext(ContextoTaloes);
  const daImpressora = useSyncExternalStore(taloes.ouvir, taloes.avisos).length;
  const { itens, error, refetch } = useAvisosDeAgora();
  useAvisosEmDia(refetch);
  const veIntegridade = useVeIntegridade();
  const total = daImpressora + itens.length + (error ? 1 : 0);
  const emLeitura = itens.some(({ codigo }) => codigo === 'INSTALACAO_EM_LEITURA');
  return (
    <div className="zona-de-avisos">
      {total > 1 && <p className="contagem">{total} avisos</p>}
      <div>
        <AvisosDaImpressora />
        <section aria-label="Avisos" className="avisos">
          {error && (
            // Sem levar o foco: este aviso aparece em qualquer ecrã.
            <div role="alert" className="erro">
              <p>Não foi possível saber o que precisa de atenção. {mensagemDe(error)}</p>
              <button type="button" className="secundario" onClick={() => void refetch()}>
                Tentar novamente
              </button>
            </div>
          )}
          {itens.map((aviso, i) => (
            <p key={`${aviso.codigo} ${i}`} className={CLASSE[aviso.gravidade] ?? 'aviso'}>
              <Texto aviso={aviso} emLeitura={emLeitura} veIntegridade={veIntegridade} />
            </p>
          ))}
        </section>
      </div>
    </div>
  );
}
