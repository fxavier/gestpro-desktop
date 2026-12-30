import { useState, type FormEvent, type ReactNode } from 'react';
import { camposDe, Confirmar, ContextoCampos, Erro, useAccao } from './comum';
import { JaRegistada, type useOperacao } from './operacao';
import { Recusa } from './servidor';

/** Sem resposta que se perceba, ou com um erro do servidor, o pedido pode ter ficado feito. */
const emDuvida = (erro: unknown) => !!erro && (!(erro instanceof Recusa) || erro.estado >= 500);

/**
 * O formulário de um documento que não se altera: revê-se antes de emitir e o que se confirma é o que segue.
 * Repetir depois de uma falha manda o mesmo pedido.
 */
export function FormularioDeDocumento<P>({
  botao,
  pergunta,
  razao,
  operacao,
  montar,
  resumo,
  enviar,
  fechar,
  children,
}: {
  botao: string;
  pergunta: string;
  razao?: string;
  operacao: ReturnType<typeof useOperacao>;
  montar: (dados: (nome: string) => string) => P;
  resumo: (pedido: P) => ReactNode;
  enviar: (pedido: P) => Promise<void>;
  fechar: () => void;
  children: ReactNode;
}) {
  const [pedido, setPedido] = useState<{ valor: P }>();
  const { aDecorrer, erro, executar } = useAccao();
  function rever(evento: FormEvent<HTMLFormElement>) {
    evento.preventDefault();
    const dados = new FormData(evento.currentTarget);
    if (razao) return;
    void executar(async () => setPedido({ valor: montar((nome) => String(dados.get(nome) ?? '')) }));
  }
  return (
    <form noValidate onSubmit={rever}>
      <Erro erro={erro} />
      {pedido && emDuvida(erro) && (
        <p className="aviso urgente">
          Não se sabe se o documento foi emitido. Pode confirmar outra vez sem risco: o servidor não emite dois. Se sair
          deste ecrã, procure-o primeiro na lista.
        </p>
      )}
      <ContextoCampos value={camposDe(erro)}>
        <fieldset className="linha" disabled={!!pedido}>
          {children}
        </fieldset>
      </ContextoCampos>
      {razao && <p className="aviso">{razao}</p>}
      {pedido && !razao ? (
        <Confirmar
          titulo={pergunta}
          botao="Confirmar e emitir"
          aDecorrer={aDecorrer || operacao.repetida}
          confirmar={() => void executar(() => enviar(pedido.valor))}
          voltar={() => setPedido(undefined)}
        >
          {resumo(pedido.valor)}
        </Confirmar>
      ) : (
        <div className="accoes">
          <button type="submit" disabled={!!razao}>
            {botao}
          </button>
          <button type="button" className="secundario" onClick={fechar}>
            Fechar
          </button>
        </div>
      )}
      <JaRegistada operacao={{ ...operacao, recomecar: () => (operacao.recomecar(), setPedido(undefined)) }} />
    </form>
  );
}
