import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Erro, Espera, Titulo, useAccao } from './comum';
import { useModulos } from './consultas';
import { usePedir, useSessao } from './contexto';
import { diaEHora } from './maputo';
import type { Esquemas } from './servidor';

type Resultado = Esquemas['Integridade'];

/** O servidor pára aqui: com tantas, pode haver mais. */
const MAXIMO = 1000;

/** O Servidor verifica pelo menos de três em três dias. Passados quatro, alguma coisa o impede, e o resultado já não diz nada. */
const atrasada = (feitaEm: string) => Date.now() - Date.parse(feitaEm) > 4 * 86_400_000;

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

/** O que o Início tem de dizer. Uma verificação que não acabou também não é «tudo certo». `codigo`: o aviso do servidor que diz o mesmo. */
export function useAvisoDaIntegridade(activa: boolean): { texto: string; codigo?: string } | undefined {
  const ultima = useUltima(activa).data;
  if (!ultima?.feitaEm) return undefined;
  if (!ultima.resultado) return { texto: 'A última verificação das facturas não chegou ao fim.' };
  if (ultima.resultado.falhas.length) return { texto: 'Há facturas ou notas que não batem certo.', codigo: 'INTEGRIDADE_FALHADA' };
  return atrasada(ultima.feitaEm) ? { texto: 'A última verificação das facturas foi há mais de quatro dias.' } : undefined;
}

export function Integridade() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const guardar = useGuardar();
  const { data: ultima, error, refetch } = useUltima(true);
  const { aDecorrer, erro, executar } = useAccao();
  const [agora, setAgora] = useState<Resultado>();
  const resultado = agora ?? ultima?.resultado;
  const velha = !agora && !!ultima?.feitaEm && atrasada(ultima.feitaEm);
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
            setAgora(undefined);
            try {
              setAgora(await pedir<Resultado>('GET', '/faturas/integridade'));
            } finally {
              // Também se falhar: o Servidor deixou dito que não chegou ao fim.
              await consultas.invalidateQueries({ queryKey: ['integridade'] });
            }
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
          {' '}{guardar} e contacte o suporte.
        </p>
      )}
      {velha && ultima.resultado && (
        <p className="aviso urgente">
          Essa verificação foi há mais de quatro dias, e por isso não se sabe se continua tudo certo. Verifique agora. O
          Servidor devia tê-lo feito sozinho: se isto se repetir, {guardar} e contacte o suporte.
        </p>
      )}
      {resultado && <Relatorio resultado={resultado} vale={!!agora || (!erro && !error && !velha)} />}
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

/** O diagnóstico está no ecrã «Licença», e só o vê quem configura a Instalação. */
export function useGuardar() {
  return useSessao().pode('core_tenancy:configurar')
    ? 'guarde o diagnóstico, no ecrã «Licença»,'
    : 'peça a um administrador que guarde o diagnóstico';
}

/** @param props.vale falso se é velho, ou se a verificação seguinte falhou: as falhas continuam a interessar, o «tudo certo» não */
function Relatorio({ resultado: { verificadas, falhas, perdidos }, vale }: { resultado: Resultado; vale: boolean }) {
  const guardar = useGuardar();
  const porDocumento = new Map<string, string[]>();
  for (const { numero, motivo } of falhas) porDocumento.set(numero, [...(porDocumento.get(numero) ?? []), MOTIVOS[motivo]]);
  const quantos = porDocumento.size;
  return (
    <>
      {quantos === 0 ? (
        vale && (
          <p role="status">
            <strong>Está tudo certo.</strong> {verificadas === 1 ? 'Foi verificado 1 documento' : `Foram verificados ${verificadas} documentos`}.
          </p>
        )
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
              {guardar.replace(/^./, (letra) => letra.toUpperCase())} e contacte o suporte com estes números. Pode ser preciso repor
              uma cópia de segurança de antes da alteração: não apague nenhuma.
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
