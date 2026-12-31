import { createContext, useContext, useEffect, useRef, useState } from 'react';
import { useSessao } from './contexto';
import { decimalDigitado, PEDE_A_VIRGULA, pontoAmbiguo } from './dinheiro';
import { ficaEmDuvida } from './emissao';
import { recusaDoCampo } from './formularios';
import { doCampo, paraCampo } from './maputo';
import { Recusa } from './servidor';

const nova = () => ({ id: crypto.randomUUID(), agora: '', corpo: undefined as unknown });

/** Por utilizador e operação, só em memória e acima da sessão, como as facturas em ContextoGuardadas. */
export const ContextoOperacoes = createContext(new Map<string, ReturnType<typeof nova>>());

/**
 * Uma escrita que se pode repetir sem duplicar. Enquanto não se souber se ficou feita, o id sobrevive ao ecrã e à
 * sessão; só muda depois de ela ficar feita, ou quando o utilizador, avisado, pede um registo novo.
 */
export function useOperacao(chave: string) {
  const guardadas = useContext(ContextoOperacoes);
  const { utilizador } = useSessao();
  const guardada = `${utilizador.nomeUtilizador} ${chave}`;
  const actual = useRef(guardadas.get(guardada) ?? nova());
  const [guardado] = useState(() => guardadas.get(guardada)?.agora);
  const [emDuvida, setEmDuvida] = useState(() => guardadas.has(guardada));
  const [repetida, setRepetida] = useState(false);
  const montado = useRef(true);
  useEffect(() => {
    montado.current = true;
    return () => void (montado.current = false);
  }, []);
  const recomecar = () => {
    guardadas.delete(guardada);
    actual.current = nova();
    setRepetida(false);
    setEmDuvida(false);
  };
  return {
    repetida,
    emDuvida,
    /** O instante do pedido que ficou em dúvida: o formulário reaberto mostra-o, e repetir manda o mesmo. */
    guardado,
    recomecar,
    id: () => actual.current.id,
    /** O corpo do pedido por confirmar, para quem o repete sem o formulário. */
    corpo: () => guardadas.get(guardada)?.corpo,
    /** O instante do pedido: repetir depois de uma falha manda o mesmo, senão o servidor via outros dados. */
    agora: () => (actual.current.agora ||= new Date().toISOString()),
    /** O instante de um campo de data e hora: o do ecrã, com os segundos só enquanto o minuto for o mesmo. */
    instante(mostrado: string) {
      const { agora } = actual.current;
      if (agora && paraCampo(agora) === mostrado) return agora;
      const exacto = new Date().toISOString();
      return (actual.current.agora = paraCampo(exacto) === mostrado ? exacto : doCampo(mostrado));
    },
    async fazer<T>(pedido: () => Promise<T>, corpo?: unknown) {
      const repeticao = guardadas.has(guardada);
      // Já antes da resposta: o ecrã pode fechar-se, ou a sessão acabar, com o pedido a caminho.
      const enviada = actual.current;
      enviada.corpo = corpo;
      guardadas.set(guardada, enviada);
      try {
        const feito = await pedido();
        // Se ninguém viu a resposta, fica guardada: repetir devolve o mesmo.
        if (montado.current) recomecar();
        return feito;
      } catch (erro) {
        // O servidor confere os campos antes de procurar o id: faltar um não diz se o pedido anterior ficou feito.
        const duvida = ficaEmDuvida(erro, repeticao) || (repeticao && erro instanceof Recusa && erro.codigo === 'PEDIDO_INVALIDO');
        if (!duvida) {
          // Uma resposta tardia não apaga o registo novo que entretanto se pediu.
          if (guardadas.get(guardada) === enviada) guardadas.delete(guardada);
          // Recusado, não ficou feito: a próxima tentativa é de agora.
          enviada.agora = '';
        }
        setEmDuvida(duvida);
        if (erro instanceof Recusa && (erro.codigo === 'MOVIMENTO_JA_REGISTADO' || erro.codigo === 'OPERACAO_JA_REGISTADA')) {
          setRepetida(true);
        }
        throw erro;
      }
    },
  };
}

const DUVIDA = 'Não se sabe se o pedido anterior ficou registado. Repeti-lo com os mesmos dados não o duplica.';

export function JaRegistada({ operacao, duvida = DUVIDA }: { operacao: ReturnType<typeof useOperacao>; duvida?: string }) {
  if (!operacao.repetida && !operacao.emDuvida) return null;
  return (
    <p className="aviso urgente">
      {operacao.emDuvida && `${duvida} `}
      Confirme na lista o que ficou registado. Se quer mesmo registar outra vez:{' '}
      <button type="button" className="secundario" onClick={operacao.recomecar}>
        Registar como novo
      </button>
    </p>
  );
}

/** O texto de um campo de dinheiro ou de quantidade na forma do contrato. */
export function decimalDe(dados: (nome: string) => string, campo: string) {
  const texto = dados(campo).trim();
  if (pontoAmbiguo(texto)) throw recusaDoCampo(campo, PEDE_A_VIRGULA);
  const numero = decimalDigitado(texto);
  // O que não é um número não chega às contas do ecrã, que rebentariam com ele.
  if (numero && !/^-?(\d+(\.\d*)?|\.\d+)$/.test(numero)) throw recusaDoCampo(campo, 'Escreva um número, como 1500,50.');
  return numero;
}
