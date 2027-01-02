import { useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useState } from 'react';
import { aviso, Campo, Dados } from './comum';
import { Cabecalhos, naoFutura, useMudar } from './compras';
import { useIndisponivel } from './consultas';
import { useSessao } from './contexto';
import { emDinheiro, emQuantidade, quantidadeDigitada } from './dinheiro';
import { EscolhaDeArmazem, useArmazens } from './Escolhas';
import { FormularioDeDocumento } from './FormularioDeDocumento';
import { opcionais, recusaDoCampo } from './formularios';
import { nasLinhasDoEcra, opcionalDaLinha } from './LinhasDeCompra';
import { dia, diaEHora, paraCampo } from './maputo';
import { decimalDe, useOperacao } from './operacao';
import { Recusa, type Esquemas } from './servidor';

type Pedido = Esquemas['PedidoDeCompra'];

/** Dar entrada do que chegou. Entra o stock, nasce a dívida e o pedido muda de estado, tudo de uma vez no servidor. */
export function Receber({ pedido: p, fechar, feito }: { pedido: Pedido; fechar: () => void; feito: (mensagem: string) => void }) {
  const caminho = `/compras/pedidos/${p.id}/recepcoes`;
  const mudar = useMudar('pedido-de-compra');
  const consultas = useQueryClient();
  const { pode } = useSessao();
  const operacao = useOperacao(caminho);
  const razao = useIndisponivel('emitir', 'COMPRAS');
  const [aoAbrir] = useState(() => paraCampo(operacao.guardado || new Date().toISOString()));
  const [tudo, setTudo] = useState(0);
  // As que faltavam ao abrir: repetir depois de uma resposta perdida não pode mudar as linhas do formulário.
  const [porReceber] = useState(() => p.linhas.filter((l) => /[1-9]/.test(l.emFalta)));
  // O aceite de cada linha, só para saber se é preciso armazém: o que segue lê-se do formulário.
  const [aceites, setAceites] = useState<Record<number, string>>({});
  const pedeArmazem = porReceber.some((l) => l.controlaStock && /[1-9]/.test(aceites[l.ordem] ?? ''));
  /** O servidor não diz a linha em que se recebeu a mais. Procura-se no pedido já relido: outro Posto pode ter recebido primeiro. */
  const comALinha = (erro: unknown, recepcao: Esquemas['NovaRecepcao']) => {
    if (!(erro instanceof Recusa) || erro.codigo !== 'QUANTIDADE_EXCEDIDA') return erro;
    const actual = consultas.getQueryData<Pedido>(['pedido-de-compra', p.id]) ?? p;
    const campos = recepcao.linhas.flatMap((l) => {
      const emFalta = actual.linhas.find((linha) => linha.ordem === l.pedidoLinha)?.emFalta ?? '0';
      if ((quantidadeDigitada(l.recebida) ?? 0n) <= (quantidadeDigitada(emFalta) ?? 0n)) return [];
      const i = porReceber.findIndex((linha) => linha.ordem === l.pedidoLinha);
      return [[`linhas[${i}].recebida`, `Passa do que falta: ${emQuantidade(emFalta)}.`]];
    });
    return new Recusa(erro.estado, erro.codigo, Object.fromEntries(campos), erro.detalhes);
  };
  const nomeDa = (ordem: number) => p.linhas.find((l) => l.ordem === ordem)?.descricao;
  return (
    <section aria-label="Receber mercadoria">
      <h2>Receber mercadoria</h2>
      <p>Escreva só o que chegou. O rejeitado volta para o fornecedor: não entra em stock, não se paga e continua em falta.</p>
      <FormularioDeDocumento<Esquemas['NovaRecepcao']>
        botao="Rever a recepção"
        pergunta="Registar esta recepção?"
        confirmar="Confirmar e receber"
        duvida="Não se sabe se a recepção ficou registada. Pode confirmar outra vez sem risco: o servidor não a recebe duas vezes."
        razao={razao}
        operacao={operacao}
        fechar={fechar}
        montar={(dados) => {
          const data = operacao.instante(dados('data'));
          if (!data) throw recusaDoCampo('data', 'Indique a data e a hora.');
          naoFutura('data', data);
          const linhas = porReceber.flatMap((l, i) => {
            const de = (campo: string) => `linhas[${i}].${campo}`;
            const ler = (campo: string) => {
              const texto = decimalDe(dados, de(campo)) || '0';
              const quantidade = quantidadeDigitada(texto);
              if (quantidade === undefined) throw recusaDoCampo(de(campo), 'Uma quantidade como 2,5, até 4 casas decimais.');
              return { texto, quantidade };
            };
            const [recebida, aceite, rejeitada] = [ler('recebida'), ler('aceite'), ler('rejeitada')];
            // Em branco ou a zero, não chegou.
            if (!recebida.quantidade && !aceite.quantidade && !rejeitada.quantidade) return [];
            if (!recebida.quantidade) throw recusaDoCampo(de('recebida'), 'Indique o que chegou.');
            // O servidor recusa-o sem dizer a linha.
            if (aceite.quantidade + rejeitada.quantidade !== recebida.quantidade) {
              throw recusaDoCampo(de('recebida'), 'O aceite mais o rejeitado tem de dar o recebido.');
            }
            const linha = { pedidoLinha: l.ordem, recebida: recebida.texto, aceite: aceite.texto, rejeitada: rejeitada.texto };
            return { ...linha, ...opcionalDaLinha(dados, de, 'motivoRejeicao'), ...opcionalDaLinha(dados, de, 'observacoes') };
          });
          if (!linhas.length) throw aviso('Indique o que chegou em pelo menos uma linha.');
          // O servidor recusa-o sem dizer o campo. Quem não pode ver armazéns não o tem para preencher: fica a recusa dele.
          const entraEmStock = linhas.some((l) => /[1-9]/.test(l.aceite) && porReceber.some((p) => p.ordem === l.pedidoLinha && p.controlaStock));
          if (entraEmStock && pode('inventario:ver') && !dados('armazem')) throw recusaDoCampo('armazem', 'Escolha o armazém onde entra.');
          return { id: operacao.id(), data, ...opcionais(dados, 'armazem', 'guia', 'observacoes'), linhas };
        }}
        resumo={(recepcao) => (
          <>
            <ul>
              {recepcao.linhas.map((l) => (
                <li key={l.pedidoLinha}>
                  {nomeDa(l.pedidoLinha)}: recebidos {emQuantidade(l.recebida)}, aceites {emQuantidade(l.aceite)}, rejeitados{' '}
                  {emQuantidade(l.rejeitada)}
                </li>
              ))}
            </ul>
            <p>Com data de {diaEHora(recepcao.data)}. Depois de registada, a recepção não se corrige nem se desfaz.</p>
          </>
        )}
        enviar={async (recepcao) => {
          const posicoes = recepcao.linhas.map((l) => porReceber.findIndex((linha) => linha.ordem === l.pedidoLinha));
          const depois = await operacao
            .fazer(() => nasLinhasDoEcra(posicoes, () => mudar<Pedido>('POST', caminho, recepcao)))
            .catch((erro: unknown) => {
              throw comALinha(erro, recepcao);
            });
          const conta = depois.recepcoes.find((r) => r.id === recepcao.id)?.conta;
          feito(`Recepção registada.${conta ? ` Nasceu a conta a pagar ${conta.numero}.` : ''}`);
        }}
      >
        <Campo
          rotulo="Data da recepção (hora de Maputo)"
          name="data"
          type="datetime-local"
          defaultValue={aoAbrir}
          ajuda="Quando a mercadoria chegou: nem futura, nem anterior ao pedido."
        />
        <Campo rotulo="Guia de remessa" name="guia" maxLength={100} />
        <button
          type="button"
          className="secundario"
          onClick={() => {
            setTudo(tudo + 1);
            setAceites(Object.fromEntries(porReceber.map((l) => [l.ordem, l.emFalta])));
          }}
        >
          Chegou tudo o que falta
        </button>
        {porReceber.map((l, i) => {
          const nome = (campo: string) => `linhas[${i}].${campo}`;
          const falta = tudo ? emQuantidade(l.emFalta) : undefined;
          return (
            // A chave volta a preencher as três quantidades; o resto do formulário fica como está.
            <fieldset key={`${l.ordem} ${tudo}`}>
              <legend>
                {l.ordem}. {l.descricao}
              </legend>
              <p>
                Em falta: {emQuantidade(l.emFalta)} {l.unidadeMedida}
              </p>
              <Campo rotulo="Recebida" name={nome('recebida')} inputMode="decimal" defaultValue={falta} />
              <Campo rotulo="Aceite" name={nome('aceite')} inputMode="decimal" defaultValue={falta} onChange={(e) => setAceites({ ...aceites, [l.ordem]: e.target.value })} />
              <Campo rotulo="Rejeitada" name={nome('rejeitada')} inputMode="decimal" defaultValue={tudo ? '0' : undefined} />
              <Campo rotulo="Motivo da rejeição" name={nome('motivoRejeicao')} maxLength={500} />
              <Campo rotulo="Observações da linha" name={nome('observacoes')} maxLength={2000} />
            </fieldset>
          );
        })}
        {pedeArmazem && <EscolhaDeArmazem rotulo="Armazém" name="armazem" />}
        <Campo rotulo="Observações" name="observacoes" maxLength={2000} />
      </FormularioDeDocumento>
    </section>
  );
}

function NomeDoArmazem({ id }: { id: string }) {
  return useArmazens().nomeDe(id);
}

export function Recepcoes({ pedido: p }: { pedido: Pedido }) {
  const { pode } = useSessao();
  if (!p.recepcoes.length) return null;
  return (
    <>
      <h2>Recepções</h2>
      {p.recepcoes.map((r) => (
        <section key={r.id} aria-label={`Recepção de ${diaEHora(r.data)}`}>
          <h3>Recepção de {diaEHora(r.data)}</h3>
          <Dados
            linhas={[
              ['Recebida por', r.responsavelNome],
              ['Armazém', r.armazem && pode('inventario:ver') ? <NomeDoArmazem id={r.armazem} /> : undefined],
              ['Guia de remessa', r.guia],
              ['Observações', r.observacoes],
              ['Situação', r.comDivergencia ? 'Com divergência: rejeitou-se alguma coisa' : undefined],
              [
                'Conta a pagar',
                r.conta && (
                  <>
                    {pode('fornecedores:ver') ? (
                      <Link to="/contas-a-pagar/$id" params={{ id: r.conta.id }}>
                        {r.conta.numero}
                      </Link>
                    ) : (
                      r.conta.numero
                    )}
                    , de {emDinheiro(r.conta.valor)} MT; faltam {emDinheiro(r.conta.emFalta)} MT; vence em {dia(r.conta.venceEm)}
                  </>
                ),
              ],
            ]}
          />
          <div className="tabela">
            <table aria-label={`Linhas da recepção de ${diaEHora(r.data)}`}>
              <Cabecalhos nomes={['Descrição', 'Recebida', 'Aceite', 'Rejeitada', 'Motivo da rejeição', 'Observações']} />
              <tbody>
                {r.linhas.map((l) => (
                  <tr key={l.ordem}>
                    <th scope="row">{p.linhas.find((linha) => linha.ordem === l.pedidoLinha)?.descricao}</th>
                    <td className="numero">{emQuantidade(l.recebida)}</td>
                    <td className="numero">{emQuantidade(l.aceite)}</td>
                    <td className="numero">{emQuantidade(l.rejeitada)}</td>
                    <td>{l.motivoRejeicao}</td>
                    <td>{l.observacoes}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      ))}
    </>
  );
}
