import { Link } from '@tanstack/react-router';
import { createContext, useContext, useEffect, useId, useRef, useState, useSyncExternalStore } from 'react';
import { flushSync } from 'react-dom';
import { aviso, Erro, semSegundoClique, useAccao } from './comum';
import { useAbrirPdf, usePedir, useSessao } from './contexto';
import { useImpressoraNativa } from './Impressora';
import { codigoDaFalha, mensagemDe, Recusa, type Esquemas } from './servidor';

type Resultado = Esquemas['ResultadoDeImpressao']['resultado'];

interface EstadoDoTalao {
  /** Há um pedido ou uma impressão em curso: nada mais se manda para este documento. */
  ocupado: boolean;
  semImpressora: boolean;
  /** A impressão que saiu sem confirmação, à espera de quem veja o papel. */
  porDizer?: string;
  /** Saiu para a fila do sistema, onde pode ainda estar à espera. */
  naFila?: boolean;
  /** A impressora falhou sem dizer se já tinha saído alguma coisa. */
  incerto?: boolean;
  feito: string;
  jaSaiu: boolean;
}

/** A venda de um talão que saiu sozinho: se falhar, avisa-se por cima dos ecrãs. */
type VendaDoTalao = Pick<Esquemas['Venda'], 'id' | 'numero'>;

interface AvisoDaImpressora {
  /** O do documento, ou «gaveta». */
  caminho: string;
  /** Ausente no aviso da gaveta e no de um documento que não é uma venda. */
  venda?: VendaDoTalao;
  /** De um documento que não é uma venda: qual é e o que continua certo. */
  documento?: Documento;
  /** Cada falha é um aviso novo, que se volta a anunciar. */
  vez?: number;
  erro?: unknown;
  incerto?: boolean;
}

/** Como se chama no aviso um documento sem venda, e o que continua certo. */
type Documento = { nome: string; garantia: string };

const PARADO: EstadoDoTalao = { ocupado: false, semImpressora: false, feito: '', jaSaiu: false };

/**
 * Os talões por documento, fora dos ecrãs e acima da sessão: sair e voltar com um a caminho não manda outro, que
 * seria um segundo original sem «2.ª via».
 */
export function criarTaloes() {
  const estados = new Map<string, EstadoDoTalao>();
  const ouvintes = new Set<() => void>();
  const ver = (caminho: string) => estados.get(caminho) ?? PARADO;
  let avisos: readonly AvisoDaImpressora[] = [];
  let vezes = 0;
  const contar = () => ouvintes.forEach((ouvir) => ouvir());
  const calar = (caminho: string) => {
    // Sem mudança não se avisa ninguém: no fim da sessão, redesenhar antes de tempo punha uma venda recusada em dúvida.
    if (!avisos.some((a) => a.caminho === caminho)) return;
    avisos = avisos.filter((a) => a.caminho !== caminho);
    contar();
  };
  return {
    ver,
    mudar(caminho: string, mudanca: Partial<EstadoDoTalao>) {
      estados.set(caminho, { ...ver(caminho), ...mudanca });
      contar();
    },
    avisos: () => avisos,
    avisar(aviso: AvisoDaImpressora) {
      avisos = [{ ...aviso, vez: ++vezes }, ...avisos.filter((a) => a.caminho !== aviso.caminho)];
      contar();
    },
    calar,
    /** A falta de impressora diz-se uma vez por sessão, e não em cada venda nem em cada gaveta. */
    avisadoSemImpressora: false,
    avisadoGaveta: false,
    novaSessao() {
      this.avisadoSemImpressora = false;
      this.avisadoGaveta = false;
      calar('gaveta');
    },
    /** Já há impressora: os avisos de que não havia deixam de valer. */
    comImpressora() {
      avisos = avisos.filter((a) => a.erro !== undefined && codigoDaFalha(a.erro) !== 'SEM_IMPRESSORA');
      this.novaSessao();
      contar();
    },
    /** Os documentos com o talão no ecrã, onde a falha de quem o pediu à mão se vê. */
    noEcra: new Set<string>(),
    ouvir(ouvinte: () => void) {
      ouvintes.add(ouvinte);
      return () => void ouvintes.delete(ouvinte);
    },
    /** Por utilizador e documento: o id de um pedido que ainda não foi à impressora. */
    porEnviar: new Map<string, string>(),
  };
}

export const ContextoTaloes = createContext(criarTaloes());

/** Pede e imprime talões. Também quem não está no ecrã do documento: o POS, ao concluir a venda. */
export function useImprimirTalao() {
  const pedir = usePedir();
  const nativa = useImpressoraNativa();
  const { utilizador } = useSessao();
  const taloes = useContext(ContextoTaloes);

  const dizer = (id: string, resultado: Resultado, motivo?: string) =>
    pedir('PUT', `/impressoes/${id}/resultado`, {
      resultado,
      ...(motivo && { motivo }),
    } satisfies Esquemas['ResultadoDeImpressao']);

  async function exclusivo(
    caminho: string,
    accao: () => Promise<void>,
    { venda, documento }: { venda?: VendaDoTalao; documento?: Documento },
    sozinho?: boolean,
  ) {
    if (taloes.ver(caminho).ocupado) return;
    taloes.mudar(caminho, { ocupado: true, semImpressora: false, incerto: false, feito: '' });
    try {
      await accao();
    } catch (erro) {
      // Na zona fixa, e não na área do talão: vê-se onde quer que se esteja e não desloca nada.
      // «Não saiu: a venda está feita» é para quem já não a vê; quem pediu e ficou no ecrã só quer saber o que falhou.
      const deQuem = venda && (sozinho || !taloes.noEcra.has(caminho)) ? { venda } : { documento };
      taloes.avisar({ caminho, ...deQuem, erro, incerto: taloes.ver(caminho).incerto });
    } finally {
      taloes.mudar(caminho, { ocupado: false });
    }
  }

  /** `sozinho`: o talão que sai ao concluir a venda, sem ninguém o pedir. */
  const imprimir = (caminho: string, venda?: VendaDoTalao, sozinho?: boolean, documento?: Documento) =>
    exclusivo(caminho, async () => {
      const impressora = await nativa.obterImpressora();
      if (!impressora) {
        if (!venda || !sozinho) return taloes.mudar(caminho, { semImpressora: true });
        if (!taloes.avisadoSemImpressora) taloes.avisar({ caminho, venda });
        taloes.avisadoSemImpressora = true;
        return;
      }
      const { colunas, paginaDeCodigo } = impressora;
      const chave = `${utilizador.nomeUtilizador} ${caminho}`;
      // Repete-se o id só enquanto o conteúdo não for à impressora: assim uma resposta perdida não conta duas.
      const id = taloes.porEnviar.get(chave) ?? crypto.randomUUID();
      taloes.porEnviar.set(chave, id);
      const pedida = await pedir<Esquemas['ImpressaoPedida']>('POST', `${caminho}/impressoes`, {
        id,
        colunas,
        paginaDeCodigo,
      } satisfies Esquemas['PedidoDeImpressao']).catch((falha: unknown) => {
        if (falha instanceof Recusa && falha.codigo === 'OPERACAO_JA_REGISTADA') taloes.porEnviar.delete(chave);
        throw falha;
      });
      taloes.porEnviar.delete(chave);
      const saida = await nativa.imprimir(pedida.conteudo).catch(async (falha: unknown) => {
        // Uma falha da ligação nativa quer dizer que nada foi enviado; de outra não se sabe.
        const codigo = codigoDaFalha(falha);
        // Se isto não chegar ao servidor, a seguinte sai com «2.ª via», que é o lado seguro.
        if (codigo) await dizer(pedida.id, 'FALHOU', codigo).catch(() => {});
        else taloes.mudar(caminho, { incerto: true });
        throw falha;
      });
      taloes.calar(caminho);
      taloes.mudar(caminho, { jaSaiu: true });
      if (saida === 'SEM_CONFIRMACAO') {
        return taloes.mudar(caminho, { porDizer: pedida.id, naFila: impressora.ligacao.tipo === 'FILA' });
      }
      await dizer(pedida.id, 'IMPRESSA').catch(() => {});
      taloes.mudar(caminho, { feito: 'Talão impresso.' });
    }, { venda, documento }, sozinho);

  const responder = (
    caminho: string,
    origem: { venda?: VendaDoTalao; documento?: Documento },
    resultado: Resultado,
    motivo?: string,
    feito = '',
  ) =>
    exclusivo(caminho, async () => {
      const { porDizer } = taloes.ver(caminho);
      if (!porDizer) return;
      try {
        await dizer(porDizer, resultado, motivo);
      } catch (falha) {
        // Já tinha outro resultado: não há mais o que perguntar.
        if (!(falha instanceof Recusa) || falha.codigo !== 'OPERACAO_JA_REGISTADA') throw falha;
      }
      taloes.calar(caminho);
      taloes.mudar(caminho, {
        porDizer: undefined,
        feito: resultado === 'FALHOU' ? 'Ficou registado que o talão não saiu.' : feito,
      });
    }, origem);

  return { imprimir, responder };
}

const focar = (elemento: HTMLElement | null) => elemento?.focus({ preventScroll: true });
/** O botão de um aviso desaparece com ele: o foco fica no conteúdo. */
const focarConteudo = () => document.querySelector('main')?.focus();
/** A pergunta chega quando a impressora acaba: não se tira o foco a quem já está a escrever. */
const focarSemInterromper = (elemento: HTMLElement | null) => {
  // Sem deslocar o ecrã: levava os botões debaixo do cursor.
  if (!document.activeElement?.matches('input, textarea, select')) elemento?.focus({ preventScroll: true });
};

/** O talão de uma factura ou de uma nota. Sem o resultado dito, o servidor conta-o como impresso. */
export function Talao({
  caminho,
  garantia,
  rotulo = 'Imprimir talão',
  comPdf,
  seguir,
  venda,
  nome,
}: {
  /** Do documento: «/faturas/{id}» ou o de uma nota. */
  caminho: string;
  /** O que continua certo se o talão falhar. */
  garantia: string;
  rotulo?: string;
  comPdf?: boolean;
  /** Para onde vai o foco quando o talão se dá por entregue: um Enter a mais não manda outro. */
  seguir?: () => void;
  /** A da factura, para o aviso de um talão que falha. */
  venda?: VendaDoTalao;
  /** Sem venda, como o aviso chama ao documento: «factura FT/1». */
  nome?: string;
}) {
  const { pode, porPin } = useSessao();
  const taloes = useContext(ContextoTaloes);
  const { imprimir, responder } = useImprimirTalao();
  const { ocupado, semImpressora, porDizer, naFila, feito, jaSaiu } = useSyncExternalStore(taloes.ouvir, () =>
    taloes.ver(caminho),
  );
  /** A impressão de que se disse «Não saiu» e falta dizer se ainda está na fila. */
  const [naoSaiu, setNaoSaiu] = useState<string>();
  // O que se disse sobre uma tentativa não fica para a próxima visita ao documento.
  useEffect(() => {
    taloes.noEcra.add(caminho);
    return () => {
      taloes.noEcra.delete(caminho);
      // Um instante depois: o StrictMode desmonta e volta a montar, e isso não é sair do ecrã.
      queueMicrotask(() => {
        if (!taloes.noEcra.has(caminho)) taloes.mudar(caminho, { semImpressora: false, feito: '' });
      });
    };
  }, [taloes, caminho]);
  const botao = useRef<HTMLButtonElement>(null);
  const pergunta = useId();
  const origem = { venda, documento: { nome: nome ?? (venda ? `venda ${venda.numero}` : 'documento'), garantia } };
  // O resultado pede «ver»; o talão de uma nota pede também «leitura».
  if (!pode('faturacao:ver') || (caminho.startsWith('/notas-') && !pode('faturacao:leitura'))) return null;

  async function dizerE(resultado: Resultado, motivo?: string, depois?: string) {
    await responder(caminho, origem, resultado, motivo, depois);
    // Desenhar já: se a pergunta saiu do ecrã, o foco sai dela.
    flushSync(() => {});
    if (resultado !== 'FALHOU' && seguir && !taloes.ver(caminho).porDizer) seguir();
    else botao.current?.focus();
  }

  return (
    // Com lugar guardado: o que aqui aparece não empurra o que está por baixo.
    <div className="talao" onClickCapture={semSegundoClique}>
      {!porDizer && (
        // Sem `disabled`, que tirava o foco.
        <button
          ref={botao}
          type="button"
          className="secundario"
          aria-disabled={ocupado || undefined}
          onClick={() => void imprimir(caminho, venda, false, origem.documento)}
        >
          {jaSaiu ? `${rotulo} outra vez` : rotulo}
        </button>
      )}
      <div>
        {semImpressora && (
          <p role="alert" className="aviso urgente">
            Este Posto não tem impressora de talões. {garantia} <Link to="/impressora">Escolher a impressora</Link>
            {comPdf && !porPin && '. Entretanto há o PDF (A4).'}
          </p>
        )}
        {ocupado && !porDizer && <p role="status">A imprimir o talão…</p>}
        {feito && <p role="status">{feito}</p>}
        {porDizer && naoSaiu === porDizer ? (
          <div key="fila" role="group" aria-labelledby={pergunta} className="aviso">
            <p id={pergunta}>
              {naFila
                ? 'O talão pode estar na fila e sair mais tarde.'
                : 'O talão pode sair mais tarde, por exemplo quando se puser papel ou se fechar a tampa.'}
            </p>
            <p>
              {naFila
                ? 'Veja a fila de impressão deste computador e apague o talão antes de imprimir outro.'
                : 'Só diga que não vai sair se tiver a certeza.'}
            </p>
            <div className="accoes">
              <button
                ref={focar}
                type="button"
                onClick={() => void dizerE('SEM_CONFIRMACAO', undefined, 'A próxima cópia sai com «2.ª via».')}
              >
                Não tenho a certeza
              </button>
              <button
                type="button"
                className="secundario"
                onClick={() =>
                  void dizerE('FALHOU', naFila ? 'O operador apagou-o da fila.' : 'O operador disse que não vai sair.')
                }
              >
                {naFila ? 'Apaguei-o da fila' : 'Não vai sair'}
              </button>
            </div>
          </div>
        ) : porDizer ? (
          <div key="saiu" ref={focarSemInterromper} role="group" aria-labelledby={pergunta} tabIndex={-1} className="aviso">
            <p id={pergunta}>O talão saiu?</p>
            <p role="status">A impressora não confirma: veja o papel.</p>
            <div className="accoes">
              <button type="button" onClick={() => void dizerE('SEM_CONFIRMACAO')}>
                Saiu, seguir
              </button>
              <button type="button" className="secundario" onClick={() => setNaoSaiu(porDizer)}>
                Não saiu
              </button>
            </div>
          </div>
        ) : null}
      </div>
    </div>
  );
}

/** Os talões de venda que não saíram e a gaveta que não abriu: quem vende já pode estar na venda seguinte. */
export function AvisosDaImpressora() {
  const taloes = useContext(ContextoTaloes);
  const { pode } = useSessao();
  const avisos = useSyncExternalStore(taloes.ouvir, taloes.avisos);
  return avisos.map(({ caminho, venda, documento, erro, incerto, vez }) => (
    <p key={vez} role="alert" className="aviso urgente">
      {documento ? (
        `Talão da ${documento.nome}: ${incerto ? 'pode ter saído, veja o papel. ' : ''}${mensagemDe(erro)} ${documento.garantia}`
      ) : !venda ? (
        `A gaveta não abriu. ${mensagemDe(erro)} A operação ficou registada: não a repita.`
      ) : (
        <>
          O talão da venda {venda.numero} {incerto ? 'pode não ter saído: veja o papel' : 'não saiu'}. A venda está feita:
          não a repita.{' '}
          {erro ? (
            mensagemDe(erro)
          ) : (
            <>
              Este Posto não tem impressora de talões. <Link to="/impressora">Escolher a impressora</Link>
            </>
          )}{' '}
          {pode('vendas:ver') && (
            <Link to="/pos/vendas/$id" params={{ id: venda.id }}>
              Ver a venda
            </Link>
          )}
        </>
      )}{' '}
      <button
        type="button"
        className="secundario"
        onClick={() => {
          focarConteudo();
          taloes.calar(caminho);
        }}
      >
        Fechar o aviso
      </button>
    </p>
  ));
}

/** Um papel que não é um documento fiscal: não se regista nem tem resultado a dizer. */
export function Papel({ caminho, rotulo }: { caminho: string; rotulo: string }) {
  const pedir = usePedir();
  const nativa = useImpressoraNativa();
  const { aDecorrer, erro, executar } = useAccao();
  const [feito, setFeito] = useState('');
  return (
    <>
      <Erro erro={erro} semFoco />
      {feito && <p role="status">{feito}</p>}
      {/* Sem `disabled`, que tirava o foco. */}
      <button
        type="button"
        className="secundario"
        aria-disabled={aDecorrer || undefined}
        onClick={() =>
          !aDecorrer &&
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

/**
 * Envia à impressora o impulso que veio na resposta, uma vez por pedido. A falha avisa-se por cima dos ecrãs: o
 * formulário que mexeu no dinheiro já pode ter fechado.
 */
export function useGaveta() {
  const nativa = useImpressoraNativa();
  const enviados = useContext(ContextoImpulsos);
  const taloes = useContext(ContextoTaloes);
  return (conteudo: string | undefined, pedido: string) => {
    if (!conteudo || enviados.has(pedido)) return;
    enviados.add(pedido);
    // O de não haver impressora diz-se uma vez: fica até o fecharem.
    const anterior = taloes.avisos().find((a) => a.caminho === 'gaveta');
    if (anterior && codigoDaFalha(anterior.erro) !== 'SEM_IMPRESSORA') taloes.calar('gaveta');
    // Não se espera: a operação está feita, abra ou não a gaveta.
    nativa.imprimir(conteudo).catch((erro: unknown) => {
      const codigo = codigoDaFalha(erro);
      // Sabe-se que nada foi enviado: a repetição do pedido pode mandá-lo.
      if (codigo) enviados.delete(pedido);
      if (codigo === 'SEM_IMPRESSORA') {
        if (taloes.avisadoGaveta) return;
        taloes.avisadoGaveta = true;
      }
      taloes.avisar({ caminho: 'gaveta', erro });
    });
  };
}
