import { useLicenca } from './consultas';
import { mensagemDe, RELOGIO_CERTO, type Esquemas } from './servidor';
import { useSessao } from './contexto';

export const data = (instante?: string) => (instante ? new Date(instante).toLocaleDateString('pt-PT') : '—');

export const PORQUE_LEITURA: Record<NonNullable<Esquemas['Licenca']['motivo']>, string> = {
  SEM_FICHEIRO: 'Ainda não há Licença.',
  FICHEIRO_RECUSADO: 'O ficheiro da Licença foi recusado.',
};

/** Avisos sobre a Licença, visíveis em todos os ecrãs. */
export function Avisos() {
  const { data: licenca, error, refetch } = useLicenca();
  const { utilizador } = useSessao();
  const administrador = utilizador.papeis.includes('ADMIN');
  const dias = licenca?.diasRestantes;

  return (
    <section aria-label="Avisos" className="avisos">
      {error && (
        // Sem levar o foco: este aviso aparece em qualquer ecrã.
        <div role="alert" className="erro">
          <p>Não foi possível ler a situação da Licença. {mensagemDe(error)}</p>
          <button type="button" className="secundario" onClick={() => void refetch()}>
            Tentar novamente
          </button>
        </div>
      )}
      {licenca?.relogioRecuado && (
        <p className="aviso urgente">
          O relógio do servidor está atrasado: não se emitem documentos até o acertar.{' '}
          {licenca.situacao !== 'LEITURA' && 'O resto continua a funcionar. '}
          {RELOGIO_CERTO}
        </p>
      )}
      {licenca?.situacao === 'LEITURA' && (
        <p className="aviso urgente">
          <strong>Instalação em Leitura.</strong>{' '}
          {licenca.motivo ? PORQUE_LEITURA[licenca.motivo] : 'A Licença terminou e a Tolerância passou.'} Pode
          consultar, exportar e fechar o que ficou a meio; não se inicia nem se emite nada.
        </p>
      )}
      {administrador && licenca?.situacao === 'TOLERANCIA' && dias !== undefined && (
        <p className="aviso urgente">
          A Licença terminou a {data(licenca.validaAte)}. Tolerância: {dias === 1 ? 'falta 1 dia' : `faltam ${dias} dias`}{' '}
          para a Instalação passar a Leitura.
        </p>
      )}
      {administrador && licenca?.situacao === 'VALIDA' && dias !== undefined && dias <= 30 && (
        <p className={dias <= 7 ? 'aviso urgente' : dias <= 15 ? 'aviso forte' : 'aviso'}>
          A Licença termina dentro de {dias === 1 ? '1 dia' : `${dias} dias`} ({data(licenca.validaAte)}). Peça a
          renovação.
        </p>
      )}
      {administrador && licenca?.excedida && (
        <p className="aviso forte">
          Excedido: há mais utilizadores activos do que a Licença permite. Continua a usar o que tem, mas não pode
          acrescentar mais.
        </p>
      )}
    </section>
  );
}
