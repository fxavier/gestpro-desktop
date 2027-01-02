import { useNavigate } from '@tanstack/react-router';
import { useState } from 'react';
import { Formulario } from './comum';
import { useMudar } from './compras';
import { useIndisponivel } from './consultas';
import { Escolher, Escolhido } from './Escolher';
import { recusaDoCampo } from './formularios';
import { dia } from './maputo';
import { JaRegistada, useOperacao } from './operacao';
import type { Esquemas } from './servidor';

/** Um pedido nasce sempre de uma requisição aprovada: a da cotação ou, se ela não tem nenhuma, a que se escolher. */
export function ConversaoEmPedido({ cotacao: c }: { cotacao: Esquemas['Cotacao'] }) {
  const navegar = useNavigate();
  const mudar = useMudar('pedido-de-compra');
  const operacao = useOperacao(`conversão ${c.id}`);
  const razao = useIndisponivel('emitir', 'COMPRAS');
  const [escolhida, setEscolhida] = useState<Esquemas['ResumoDaRequisicao']>();
  const requisicao = c.requisicao ?? escolhida;
  return (
    <section aria-label="Converter em pedido">
      <h2>Converter em pedido</h2>
      <p>
        O pedido fica com as linhas, as quantidades e os preços do vencedor, e com a data de hoje. A requisição tem de estar
        aprovada, e uma cotação só dá um pedido.
      </p>
      <Formulario
        botao="Converter em pedido"
        indisponivel={razao}
        enviar={async () => {
          if (!requisicao) throw recusaDoCampo('requisicao', 'Escolha a requisição aprovada.');
          const conversao: Esquemas['ConversaoEmPedido'] = { id: operacao.id(), requisicao: requisicao.id, cotacao: c.id };
          const p = await operacao.fazer(() => mudar<Esquemas['PedidoDeCompra']>('POST', '/compras/pedidos/conversao', conversao));
          await navegar({ to: '/compras/pedidos/$id', params: { id: p.id } });
        }}
      >
        {c.requisicao ? (
          <p>Requisição: {c.requisicao.numero}</p>
        ) : escolhida ? (
          <Escolhido campo="requisicao" foco="requisicao" botao="Mudar de requisição" focar mudar={() => setEscolhida(undefined)}>
            Requisição: {escolhida.numero}
          </Escolhido>
        ) : (
          <Escolher<Esquemas['ResumoDaRequisicao']>
            rotulo="Pesquisar requisição aprovada"
            foco="requisicao"
            campo="requisicao"
            caminho="/compras/requisicoes?estado=APROVADA"
            detalhe={(r) => `${r.departamento}, ${dia(r.data)}`}
            escolher={setEscolhida}
          />
        )}
        <JaRegistada operacao={operacao} duvida="Não se sabe se o pedido ficou criado. Pode converter outra vez sem risco: o servidor não cria dois." />
      </Formulario>
    </section>
  );
}
