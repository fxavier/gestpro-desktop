import { Link } from '@tanstack/react-router';
import type { ReactNode } from 'react';
import { useModulos } from './consultas';
import { useSessao } from './contexto';
import { useGuardar, useVeIntegridade } from './Integridade';
import { mesPorExtenso, ultimoDia } from './maputo';
import type { Esquemas } from './servidor';

type Impedimento = Esquemas['Impedimento'];

interface Verificacao {
  verificar: () => void;
  /** Alguma coisa a decorrer neste ecrã: não se começa outra. */
  aDecorrer: boolean;
  aVerificar: boolean;
  /** Antes de o mês acabar, verificar não serve para o fecho. */
  porAcabar: boolean;
}

/** O que falta para fechar o mês, um a um: o que é, o que fazer, e onde, para quem lá pode entrar. */
export function Impedimentos({ mes, impedimentos, ...verificacao }: { mes: string; impedimentos: Impedimento[] } & Verificacao) {
  if (!impedimentos.length) return <p>Não falta nada para fechar este mês.</p>;
  return (
    <ul>
      {impedimentos.map((impedimento) => (
        <li key={impedimento.codigo}>
          <UmImpedimento mes={mes} impedimento={impedimento} {...verificacao} />
        </li>
      ))}
    </ul>
  );
}

function UmImpedimento({ mes, impedimento: { codigo, dados }, ...verificacao }: { mes: string; impedimento: Impedimento } & Verificacao) {
  const { pode } = useSessao();
  const veIntegridade = useVeIntegridade();
  const guardar = useGuardar();
  const caixa = useModulos().data?.find((m) => m.codigo === 'CAIXA')?.estado;
  const integridade = veIntegridade && <Link to="/integridade">Ver a integridade das facturas</Link>;

  const textos: Record<Impedimento['codigo'], () => ReactNode> = {
    IVA_POR_APURAR: () => (
      <>
        <strong>O IVA deste mês está por apurar.</strong>{' '}
        {pode('financas:iva:apurar') ? 'Apure-o em cima.' : 'Peça a quem o possa apurar.'}
      </>
    ),
    MES_ANTERIOR_ABERTO: () =>
      dados.mes && (
        <>
          <strong>O mês de {mesPorExtenso(dados.mes)} está por fechar.</strong> Feche primeiro esse mês.{' '}
          <Link to="/periodos/$mes" params={{ mes: dados.mes }}>
            Abrir {mesPorExtenso(dados.mes)}
          </Link>
        </>
      ),
    BALANCETE_DESEQUILIBRADO: () => (
      <>
        <strong>Os débitos e os créditos deste mês não são iguais.</strong> Isto não devia acontecer: {guardar} e contacte
        o suporte.{' '}
        {pode('financas:relatorios:leitura') && (
          <Link to="/balancete/$de/$ate" params={{ de: `${mes}-01`, ate: ultimoDia(mes) }}>
            Ver o balancete do mês
          </Link>
        )}
      </>
    ),
    SERIES_POR_CONFIRMAR: () => (
      <>
        <strong>A numeração está por confirmar.</strong> Um administrador tem de decidir se as séries continuam ou se se
        encerram. {pode('core_tenancy:ver') && <Link to="/numeracao">Ver a numeração</Link>}
      </>
    ),
    INTEGRIDADE_POR_VERIFICAR: () => (
      <>
        <strong>Falta verificar as facturas e as notas.</strong> Só conta uma verificação completa, feita depois de o mês
        acabar.{' '}
        {!verificacao.porAcabar && (
          <>
            {veIntegridade ? 'Faça-a agora. O' : 'Peça a quem a possa fazer, ou espere: o'} Servidor também a faz sozinho, uma
            vez por noite, se estiver ligado.{' '}
            {veIntegridade && (
              <button type="button" className="secundario" disabled={verificacao.aDecorrer} onClick={verificacao.verificar}>
                Verificar agora
              </button>
            )}{' '}
          </>
        )}
        {integridade}
        {verificacao.aVerificar && <p role="status">A verificar. Com muitos documentos pode demorar…</p>}
      </>
    ),
    INTEGRIDADE_FALHADA: () => (
      <>
        <strong>Há facturas ou notas que não batem certo.</strong> Veja quais são e contacte o suporte antes de fechar.{' '}
        {pode('financas:periodo:reabrir')
          ? 'Se não se puderem reparar, pode fechar o mês mesmo assim, com um motivo.'
          : 'Se não se puderem reparar, só fecha o mês quem também o pode reabrir: peça a um administrador.'}{' '}
        {integridade}
      </>
    ),
    CAIXA_ABERTO: () => (
      <>
        <strong>Há caixas abertos desde este mês, ou de antes:</strong> {dados.terminais?.map((t) => t.nome).join(', ')}.
        Feche-os.{' '}
        {pode('caixa:leitura') && (caixa === 'ACTIVO' || caixa === 'LEITURA') && <Link to="/caixa">Ver as sessões de caixa</Link>}
      </>
    ),
  };
  return textos[codigo]();
}
