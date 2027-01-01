import { useContext, useSyncExternalStore } from 'react';
import { useLicenca } from './consultas';
import { mensagemDe, RELOGIO_CERTO, type Esquemas } from './servidor';
import { useSessao } from './contexto';
import { AvisosDaImpressora, ContextoTaloes } from './Impressao';

export const data = (instante?: string) => (instante ? new Date(instante).toLocaleDateString('pt-PT') : '—');

export const PORQUE_LEITURA: Record<NonNullable<Esquemas['Licenca']['motivo']>, string> = {
  SEM_FICHEIRO: 'Ainda não há Licença.',
  FICHEIRO_RECUSADO: 'O ficheiro da Licença foi recusado.',
};

/** Em Leitura com o fim ainda por chegar, é o relógio do servidor que o pára: dizer que terminou numa data futura confundia. */
export const jaTerminou = ({ ate }: { ate: string }) => Date.parse(ate) <= Date.now();

function porqueLeitura({ motivo, periodoProvisorio }: Esquemas['Licenca']) {
  if (periodoProvisorio && !periodoProvisorio.porIniciar)
    return jaTerminou(periodoProvisorio) ? 'O Período provisório terminou.' : 'O Período provisório não está a decorrer.';
  return motivo ? PORQUE_LEITURA[motivo] : 'A Licença terminou e a Tolerância passou.';
}

/** Os avisos sobre a Licença, o que bloqueia mais primeiro. */
function useAvisosDaLicenca() {
  const { data: licenca, error, refetch } = useLicenca();
  const { utilizador } = useSessao();
  const administrador = utilizador.papeis.includes('ADMIN');
  const dias = licenca?.diasRestantes;

  return [
    error && (
      // Sem levar o foco: este aviso aparece em qualquer ecrã.
      <div key="erro" role="alert" className="erro">
        <p>Não foi possível ler a situação da Licença. {mensagemDe(error)}</p>
        <button type="button" className="secundario" onClick={() => void refetch()}>
          Tentar novamente
        </button>
      </div>
    ),
    licenca?.situacao === 'LEITURA' && (
      <p key="leitura" className="aviso urgente">
        <strong>Instalação em Leitura.</strong> {porqueLeitura(licenca)} Pode consultar e fechar o que ficou a meio; não
        se inicia nem se emite nada. Um administrador exporta tudo em «Exportar os dados».
      </p>
    ),
    licenca?.relogioRecuado && (
      <p key="relogio" className="aviso urgente">
        O relógio do servidor está atrasado: não se emitem documentos até o acertar.{' '}
        {licenca.situacao !== 'LEITURA' && 'O resto continua a funcionar. '}
        {RELOGIO_CERTO}
      </p>
    ),
    administrador && licenca?.situacao === 'TOLERANCIA' && dias !== undefined && (
      <p key="tolerancia" className="aviso urgente">
        A Licença terminou a {data(licenca.validaAte)}. Tolerância: {dias === 1 ? 'falta 1 dia' : `faltam ${dias} dias`}{' '}
        para a Instalação passar a Leitura.
      </p>
    ),
    administrador && licenca?.situacao === 'PROVISORIA' && dias !== undefined && (
      <p key="provisorio" className="aviso urgente">
        Período provisório: {dias === 1 ? 'falta 1 dia' : `faltam ${dias} dias`} para a Instalação passar a Leitura. Peça a
        Licença desta Instalação no ecrã «Licença».
      </p>
    ),
    administrador && licenca?.situacao === 'VALIDA' && dias !== undefined && dias <= 30 && (
      <p key="prazo" className={dias <= 7 ? 'aviso urgente' : dias <= 15 ? 'aviso forte' : 'aviso'}>
        A Licença termina dentro de {dias === 1 ? '1 dia' : `${dias} dias`} ({data(licenca.validaAte)}). Peça a
        renovação.
      </p>
    ),
    administrador && licenca?.excedida && (
      <p key="excedida" className="aviso forte">
        Excedido: há mais utilizadores activos do que a Licença permite. Continua a usar o que tem, mas não pode
        acrescentar mais.
      </p>
    ),
  ].filter(Boolean);
}

/**
 * Os avisos que chegam quando querem. De altura fixa e fora do conteúdo, não deslocam nem tapam botões; o que acabou
 * de acontecer vem primeiro, e a faixa da Licença, que fica, não o empurra para fora da vista.
 */
export function ZonaDeAvisos() {
  const taloes = useContext(ContextoTaloes);
  const daImpressora = useSyncExternalStore(taloes.ouvir, taloes.avisos).length;
  const daLicenca = useAvisosDaLicenca();
  const total = daImpressora + daLicenca.length;
  return (
    <div className="zona-de-avisos">
      {total > 1 && <p className="contagem">{total} avisos</p>}
      <div>
        <AvisosDaImpressora />
        <section aria-label="Avisos" className="avisos">
          {daLicenca}
        </section>
      </div>
    </div>
  );
}
