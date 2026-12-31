import { Link } from '@tanstack/react-router';
import { createContext, useContext, useId, useRef, useState, type ReactNode } from 'react';
import { flushSync } from 'react-dom';
import { aviso, Erro, useAccao } from './comum';
import { useAbrirPdf, usePedir, useSessao } from './contexto';
import { useImpressoraNativa } from './Impressora';
import { useOperacao } from './operacao';
import { codigoDaFalha, mensagemDe, Recusa, type Esquemas } from './servidor';

type Resultado = Esquemas['ResultadoDeImpressao']['resultado'];

/** O talão de uma factura ou de uma nota. Sem o resultado dito, o servidor conta-o como impresso. */
export function Talao({
  caminho,
  garantia,
  rotulo = 'Imprimir talão',
  comPdf,
}: {
  /** Do documento: «/faturas/{id}» ou o de uma nota. */
  caminho: string;
  /** O que continua certo se o talão falhar. */
  garantia: string;
  rotulo?: string;
  comPdf?: boolean;
}) {
  const pedir = usePedir();
  const nativa = useImpressoraNativa();
  const { pode, porPin } = useSessao();
  const operacao = useOperacao(`talão ${caminho}`);
  const aCaminho = useRef(false);
  const botao = useRef<HTMLButtonElement>(null);
  const pergunta = useId();
  const [aImprimir, setAImprimir] = useState(false);
  const [erro, setErro] = useState<unknown>(null);
  const [semImpressora, setSemImpressora] = useState(false);
  /** A impressão que saiu sem confirmação, à espera de quem veja o papel. */
  const [porDizer, setPorDizer] = useState<string>();
  const [feito, setFeito] = useState('');
  const [repetir, setRepetir] = useState(false);
  // O resultado pede «ver»; o talão de uma nota pede também «leitura».
  if (!pode('faturacao:ver') || (caminho.startsWith('/notas-') && !pode('faturacao:leitura'))) return null;

  const dizer = (id: string, resultado: Resultado, motivo?: string) =>
    pedir('PUT', `/impressoes/${id}/resultado`, {
      resultado,
      ...(motivo && { motivo }),
    } satisfies Esquemas['ResultadoDeImpressao']);
  const falhou = (falha: unknown) => setErro(aviso(`${mensagemDe(falha)} ${garantia}`));

  async function exclusivo(accao: () => Promise<void>) {
    if (aCaminho.current) return;
    aCaminho.current = true;
    setErro(null);
    try {
      await accao();
    } catch (falha) {
      falhou(falha);
    } finally {
      aCaminho.current = false;
      setAImprimir(false);
    }
  }

  const imprimir = () =>
    exclusivo(async () => {
      setFeito('');
      setSemImpressora(false);
      const impressora = await nativa.obterImpressora();
      if (!impressora) return setSemImpressora(true);
      setAImprimir(true);
      const { colunas, paginaDeCodigo } = impressora;
      const pedida = await operacao
        .fazer(() =>
          pedir<Esquemas['ImpressaoPedida']>('POST', `${caminho}/impressoes`, {
            id: operacao.id(),
            colunas,
            paginaDeCodigo,
          } satisfies Esquemas['PedidoDeImpressao']),
        )
        .catch((falha: unknown) => {
          if (falha instanceof Recusa && falha.codigo === 'OPERACAO_JA_REGISTADA') operacao.recomecar();
          throw falha;
        });
      // Também com o ecrã já fechado: este id vai à impressora e não volta a servir.
      operacao.recomecar();
      setRepetir(true);
      const saida = await nativa.imprimir(pedida.conteudo).catch(async (falha: unknown) => {
        // Uma falha da ligação nativa quer dizer que nada foi enviado; de outra não se sabe.
        const codigo = codigoDaFalha(falha);
        // Se isto não chegar ao servidor, a seguinte sai com «2.ª via», que é o lado seguro.
        if (codigo) await dizer(pedida.id, 'FALHOU', codigo).catch(() => {});
        throw falha;
      });
      if (saida === 'SEM_CONFIRMACAO') return setPorDizer(pedida.id);
      await dizer(pedida.id, 'IMPRESSA').catch(() => {});
      setFeito('Talão impresso.');
    });

  const responder = (id: string, resultado: Resultado, motivo?: string) =>
    exclusivo(async () => {
      try {
        await dizer(id, resultado, motivo);
      } catch (falha) {
        // Já tinha outro resultado: não há mais o que perguntar.
        if (!(falha instanceof Recusa) || falha.codigo !== 'OPERACAO_JA_REGISTADA') throw falha;
      }
      flushSync(() => {
        setPorDizer(undefined);
        setFeito(resultado === 'FALHOU' ? 'Ficou registado que o talão não saiu.' : '');
      });
      botao.current?.focus();
    });

  return (
    <div className="talao">
      <Erro erro={erro} />
      {semImpressora && (
        <p role="alert" className="aviso urgente">
          Este Posto não tem impressora de talões. {garantia} <Link to="/impressora">Escolher a impressora</Link>
          {comPdf && !porPin && '. Entretanto há o PDF (A4).'}
        </p>
      )}
      {aImprimir && <p role="status">A imprimir o talão…</p>}
      {feito && <p role="status">{feito}</p>}
      {porDizer ? (
        <div ref={(e) => e?.focus()} role="group" aria-labelledby={pergunta} tabIndex={-1} className="aviso">
          <p id={pergunta}>O talão saiu?</p>
          <p>A impressora não confirma: veja o papel.</p>
          <div className="accoes">
            <button type="button" onClick={() => void responder(porDizer, 'SEM_CONFIRMACAO')}>
              Saiu, seguir
            </button>
            <button
              type="button"
              className="secundario"
              onClick={() => void responder(porDizer, 'FALHOU', 'O operador disse que não saiu.')}
            >
              Não saiu
            </button>
          </div>
        </div>
      ) : (
        <button ref={botao} type="button" className="secundario" onClick={() => void imprimir()}>
          {repetir ? `${rotulo} outra vez` : rotulo}
        </button>
      )}
    </div>
  );
}

/** Um papel que não é um documento fiscal: não se regista nem tem resultado a dizer. */
export function Papel({ caminho, rotulo }: { caminho: string; rotulo: string }) {
  const pedir = usePedir();
  const nativa = useImpressoraNativa();
  const { aDecorrer, erro, executar } = useAccao();
  const [feito, setFeito] = useState('');
  return (
    <>
      <Erro erro={erro} />
      {feito && <p role="status">{feito}</p>}
      <button
        type="button"
        className="secundario"
        disabled={aDecorrer}
        onClick={() =>
          void executar(async () => {
            setFeito('');
            const impressora = await nativa.obterImpressora();
            if (!impressora) throw aviso('Este Posto não tem impressora de talões. Escolha-a no ecrã «Impressora».');
            const { colunas, paginaDeCodigo } = impressora;
            const { conteudo } = await pedir<Esquemas['Octetos']>('POST', caminho, {
              colunas,
              paginaDeCodigo,
            } satisfies Esquemas['ConfiguracaoDaImpressora']);
            const saida = await nativa.imprimir(conteudo);
            setFeito(saida === 'IMPRESSA' ? 'Impresso.' : 'Enviado à impressora, que não confirma: veja o papel.');
          })
        }
      >
        {rotulo}
      </button>
    </>
  );
}

/** O A4. O pedido por PIN não o tem. */
export function BotaoPdf({ caminho }: { caminho: string }) {
  const abrirPdf = useAbrirPdf();
  const { porPin } = useSessao();
  const { aDecorrer, erro, executar } = useAccao();
  const nota = useId();
  if (porPin) return null;
  return (
    <>
      <Erro erro={erro} />
      <button
        type="button"
        disabled={aDecorrer}
        aria-describedby={nota}
        onClick={() => void executar(() => abrirPdf(`${caminho}/pdf`))}
      >
        Abrir PDF
      </button>{' '}
      <small id={nota}>Cada abertura fica registada: um novo pedido sai com «2.ª via».</small>
    </>
  );
}

/** Os pedidos cujo impulso já foi à impressora. Acima da sessão, como os ids das operações. */
export const ContextoImpulsos = createContext(new Set<string>());

type AbrirGaveta = (conteudo: string | undefined, pedido: string) => void;
const ContextoGaveta = createContext<AbrirGaveta | null>(null);

/** A falha da gaveta vê-se por cima dos ecrãs: o formulário que mexeu no dinheiro já pode ter fechado. */
export function ProvedorDaGaveta({ children }: { children: ReactNode }) {
  const nativa = useImpressoraNativa();
  const enviados = useContext(ContextoImpulsos);
  const [falha, setFalha] = useState<unknown>(null);
  const abrir: AbrirGaveta = (conteudo, pedido) => {
    if (!conteudo || enviados.has(pedido)) return;
    enviados.add(pedido);
    setFalha(null);
    // Não se espera: a operação está feita, abra ou não a gaveta.
    nativa.imprimir(conteudo).catch((erro: unknown) => {
      // Sabe-se que nada foi enviado: a repetição do pedido pode mandá-lo.
      if (codigoDaFalha(erro)) enviados.delete(pedido);
      setFalha(erro);
    });
  };
  return (
    <ContextoGaveta value={abrir}>
      {falha !== null && (
        <p role="alert" className="aviso urgente">
          A gaveta não abriu. {mensagemDe(falha)} A operação ficou registada: não a repita.{' '}
          <button type="button" className="secundario" onClick={() => setFalha(null)}>
            Fechar o aviso
          </button>
        </p>
      )}
      {children}
    </ContextoGaveta>
  );
}

/** Envia à impressora o impulso que veio na resposta, uma vez por pedido. */
export function useGaveta() {
  const abrir = useContext(ContextoGaveta);
  if (!abrir) throw new Error('Falta o ProvedorDaGaveta');
  return abrir;
}
