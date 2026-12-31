import { useState, type FormEvent, type ReactNode } from 'react';
import { camposDe, Confirmar, ContextoCampos, Erro, useAccao } from './comum';
import { JaRegistada, type useOperacao } from './operacao';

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
  confirmar = 'Confirmar e emitir',
  duvida = 'Não se sabe se o documento foi emitido. Pode confirmar outra vez sem risco: o servidor não emite dois.',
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
  confirmar?: string;
  duvida?: string;
  children: ReactNode;
}) {
  const [pedido, setPedido] = useState<{ valor: P }>();
  // Depois de «Voltar», o foco vai para o botão que reaparece, e não se perde.
  const [voltou, setVoltou] = useState(false);
  const voltar = () => {
    setVoltou(true);
    setPedido(undefined);
  };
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
      <ContextoCampos value={camposDe(erro)}>
        <fieldset className="linha" disabled={!!pedido}>
          {children}
        </fieldset>
      </ContextoCampos>
      {razao && <p className="aviso">{razao}</p>}
      {pedido && !razao ? (
        <Confirmar
          titulo={pergunta}
          botao={confirmar}
          aDecorrer={aDecorrer || operacao.repetida}
          confirmar={() => void executar(() => enviar(pedido.valor))}
          voltar={voltar}
        >
          {resumo(pedido.valor)}
        </Confirmar>
      ) : (
        <div className="accoes">
          <button type="submit" disabled={!!razao} autoFocus={voltou}>
            {botao}
          </button>
          <button type="button" className="secundario" onClick={fechar}>
            Fechar
          </button>
        </div>
      )}
      <JaRegistada
        operacao={{ ...operacao, recomecar: () => (operacao.recomecar(), setPedido(undefined)) }}
        duvida={duvida}
      />
    </form>
  );
}
