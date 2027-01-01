import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Erro, Espera, Titulo, useAccao } from './comum';
import { useModulos } from './consultas';
import { usePedir, useSessao } from './contexto';
import { diaEHora } from './maputo';
import type { Esquemas } from './servidor';

type Resultado = Esquemas['Integridade'];

/** O servidor pára aqui: com tantas, pode haver mais. */
const MAXIMO = 1000;

const MOTIVOS: Record<Resultado['falhas'][number]['motivo'], string> = {
  HASH_NAO_BATE: 'Foi alterado depois de emitido.',
  NUMERO_EM_FALTA: 'Falta na série: o documento desapareceu da base de dados.',
  NUMERO_ACIMA_DO_ULTIMO: 'O contador da série recuou para antes deste número.',
  TOTAIS_NAO_BATEM: 'As linhas não somam o total do documento.',
  LANCAMENTO_NAO_BATE: 'O lançamento na contabilidade falta ou não corresponde ao documento.',
  FATURA_EM_FALTA: 'Ficou o lançamento na contabilidade, mas o documento já não existe.',
  LACUNA_NAO_BATE: 'Está marcado como número perdido numa reposição, mas isso não bate certo com o que há na base de dados.',
};

/** Quem só vende não a vê: não é a ele que cabe tratar disto. */
export function useVeIntegridade() {
  const { pode, porPin, soVende } = useSessao();
  const estado = useModulos().data?.find((m) => m.codigo === 'FATURACAO')?.estado;
  return !porPin && !soVende && pode('faturacao:leitura') && (estado === 'ACTIVO' || estado === 'LEITURA');
}

function useUltima(activa: boolean) {
  const pedir = usePedir();
  return useQuery({
    queryKey: ['integridade'],
    queryFn: () => pedir<Esquemas['UltimaVerificacao']>('GET', '/faturas/integridade/ultima'),
    enabled: activa,
  });
}

/** O que o Início tem de dizer. Uma verificação que não acabou também não é «tudo certo». */
export function useAvisoDaIntegridade(activa: boolean) {
  const ultima = useUltima(activa).data;
  if (!ultima?.feitaEm) return undefined;
  if (!ultima.resultado) return 'A última verificação das facturas não chegou ao fim.';
  return ultima.resultado.falhas.length ? 'Há facturas ou notas que não batem certo.' : undefined;
}

export function Integridade() {
  const pedir = usePedir();
  const { data: ultima, error, refetch } = useUltima(true);
  const { aDecorrer, erro, executar } = useAccao();
  const [agora, setAgora] = useState<Resultado>();
  const resultado = agora ?? ultima?.resultado;
  return (
    <>
      <Titulo>Integridade das facturas</Titulo>
      <p>
        Confirma que as facturas e as notas estão como foram emitidas, que não falta nenhum número e que cada uma bate
        certo com a contabilidade. O Servidor faz isto sozinho uma vez por noite, ou de três em três dias se
        o desligarem à noite. Pode continuar-se a vender enquanto verifica.
      </p>
      <Erro erro={erro} />
      {/* Sem `disabled`, que tirava o foco. */}
      <button
        type="button"
        aria-disabled={aDecorrer || undefined}
        onClick={() =>
          !aDecorrer &&
          void executar(async () => {
            setAgora(await pedir<Resultado>('GET', '/faturas/integridade'));
          })
        }
      >
        Verificar agora
      </button>
      {aDecorrer && <p role="status">A verificar. Com muitos documentos pode demorar…</p>}
      {agora ? (
        <p role="status">Verificado agora.</p>
      ) : !ultima ? (
        <Espera erro={error} repetir={refetch} />
      ) : !ultima.feitaEm ? (
        <p>Ainda não houve nenhuma verificação.</p>
      ) : (
        <p>
          Última verificação: {diaEHora(ultima.feitaEm)}, {ultima.automatica ? 'feita pelo Servidor, sozinho' : 'pedida por alguém'}.
        </p>
      )}
      {!agora && ultima?.feitaEm && !ultima.resultado && (
        <p className="aviso urgente">
          Essa verificação não chegou ao fim, e por isso não se sabe se está tudo certo. Verifique agora; se voltar a falhar,
          guarde o diagnóstico, no ecrã «Licença», e contacte o suporte.
        </p>
      )}
      {resultado && <Relatorio resultado={resultado} />}
      <details>
        <summary>O que esta verificação não apanha</summary>
        <ul>
          <li>Quem, com acesso directo à base de dados, refaça tudo de maneira que bata certo.</li>
          <li>
            Nos recebimentos, anulações e liquidações: a data, o meio de pagamento, a conta, o motivo e quem os registou. O
            valor e o lançamento confere-os.
          </li>
          <li>Os números das vendas do POS, das sessões de caixa e das contagens de stock. As facturas das vendas confere-as.</li>
          <li>A última factura de contingência, se a apagarem com o lançamento dela.</li>
        </ul>
      </details>
    </>
  );
}

function Relatorio({ resultado: { verificadas, falhas, perdidos } }: { resultado: Resultado }) {
  const porDocumento = new Map<string, string[]>();
  for (const { numero, motivo } of falhas) porDocumento.set(numero, [...(porDocumento.get(numero) ?? []), MOTIVOS[motivo]]);
  const quantos = porDocumento.size;
  return (
    <>
      {quantos === 0 ? (
        <p role="status">
          <strong>Está tudo certo.</strong> {verificadas === 1 ? 'Foi verificado 1 documento' : `Foram verificados ${verificadas} documentos`}.
        </p>
      ) : (
        <>
          <p role="alert" className="aviso urgente">
            <strong>{quantos === 1 ? 'Há 1 documento que não bate certo.' : `Há ${quantos} documentos que não batem certo.`}</strong>
            {falhas.length >= MAXIMO && ' A lista está cheia: pode haver mais.'}
          </p>
          <h2>O que fazer</h2>
          <ol>
            <li>Não tente corrigir nem emitir outra vez estes documentos.</li>
            <li>Compare-os com o papel ou o PDF que o cliente recebeu, para saber o que foi emitido.</li>
            <li>
              Guarde o diagnóstico, no ecrã «Licença», e contacte o suporte com estes números. Pode ser preciso repor uma
              cópia de segurança de antes da alteração: não apague nenhuma.
            </li>
          </ol>
          <div className="tabela">
            <table aria-label="Documentos que não batem certo">
              <thead>
                <tr>
                  <th scope="col">Documento</th>
                  <th scope="col">O que não bate certo</th>
                </tr>
              </thead>
              <tbody>
                {[...porDocumento].map(([numero, motivos]) => (
                  <tr key={numero}>
                    <th scope="row">{numero}</th>
                    <td>{motivos.join(' ')}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
      {!!perdidos?.length && (
        <>
          <h2>Números perdidos numa reposição</h2>
          <p>Saíram antes de se repor uma cópia de segurança e já não estão na base de dados. Não são falhas.</p>
          <ul>
            {perdidos.map(({ desde, ate }) => (
              <li key={desde}>{desde === ate ? desde : `${desde} a ${ate}`}</li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}
