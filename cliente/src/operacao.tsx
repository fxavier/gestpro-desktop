import { useRef, useState } from 'react';
import { recusaDoCampo } from './formularios';
import { decimalDigitado, PEDE_A_VIRGULA, pontoAmbiguo } from './dinheiro';
import { Recusa } from './servidor';

const nova = () => ({ id: crypto.randomUUID(), agora: '' });

/**
 * Uma escrita que se pode repetir sem duplicar. O id nasce com o formulário e só muda depois de ela ficar feita,
 * ou quando o utilizador, avisado de que já está registada, pede um registo novo.
 */
export function useOperacao() {
  const actual = useRef(nova());
  const [repetida, setRepetida] = useState(false);
  const recomecar = () => {
    actual.current = nova();
    setRepetida(false);
  };
  return {
    repetida,
    recomecar,
    id: () => actual.current.id,
    /** O instante do pedido: repetir depois de uma falha manda o mesmo, senão o servidor via outros dados. */
    agora: () => (actual.current.agora ||= new Date().toISOString()),
    async fazer<T>(pedido: () => Promise<T>) {
      try {
        const feito = await pedido();
        recomecar();
        return feito;
      } catch (erro) {
        if (erro instanceof Recusa) {
          if (erro.codigo === 'MOVIMENTO_JA_REGISTADO' || erro.codigo === 'OPERACAO_JA_REGISTADA') setRepetida(true);
          // Recusado, não ficou feito: a próxima tentativa é de agora.
          else if (erro.estado < 500) actual.current.agora = '';
        }
        throw erro;
      }
    },
  };
}

export function JaRegistada({ operacao }: { operacao: ReturnType<typeof useOperacao> }) {
  if (!operacao.repetida) return null;
  return (
    <p className="aviso urgente">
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
  return decimalDigitado(texto);
}
