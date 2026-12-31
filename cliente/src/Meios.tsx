import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Campo, Escolha, Espera, Formulario } from './comum';
import { useIndisponivel } from './consultas';
import { usePedir, useSessao } from './contexto';
import { emDinheiro } from './dinheiro';
import { opcionais, recusaDoCampo } from './formularios';
import { paraCampo } from './maputo';
import { useGaveta } from './Impressao';
import { decimalDe, JaRegistada, useOperacao } from './operacao';
import { Recusa, type Esquemas } from './servidor';

type Meio = Esquemas['Recebimento']['meio'];

export const MEIOS: Record<NonNullable<Esquemas['LiquidacaoFeita']['meio']>, string> = {
  DINHEIRO: 'Dinheiro',
  TRANSFERENCIA: 'Transferência',
  CHEQUE: 'Cheque',
  MPESA: 'M-Pesa',
  EMOLA: 'e-Mola',
  CARTAO: 'Cartão',
};

const NAO_DINHEIRO: Meio[] = ['TRANSFERENCIA', 'CHEQUE', 'MPESA', 'EMOLA'];

/** Os caixas abertos neste Posto: o servidor recusa numerário para a gaveta de outro. */
export function EscolhaDeSessao() {
  const pedir = usePedir();
  const { data, error, refetch } = useQuery({
    queryKey: ['/terminais-pos'],
    queryFn: () => pedir<Esquemas['TerminaisPos']>('GET', '/terminais-pos'),
  });
  if (!data) return <Espera erro={error} repetir={refetch} />;
  const abertos = data.itens.filter((t) => t.destePosto && t.caixaAberto);
  return (
    <Escolha
      rotulo="Sessão de caixa"
      name="sessaoCaixa"
      ajuda={abertos.length ? undefined : 'Não há nenhum caixa aberto neste Posto.'}
    >
      {abertos.map((t) => (
        <option key={t.id} value={t.caixaAberto}>
          {t.nome}
        </option>
      ))}
    </Escolha>
  );
}

function EscolhaDeContaBancaria({ meio }: { meio: Meio }) {
  const pedir = usePedir();
  const { data, error, refetch } = useQuery({
    queryKey: ['/contas-bancarias', '', 0],
    queryFn: () => pedir<Esquemas['ContasBancarias']>('GET', '/contas-bancarias'),
  });
  if (!data) return <Espera erro={error} repetir={refetch} />;
  const tipo = meio === 'MPESA' || meio === 'EMOLA' ? 'CARTEIRA_MOVEL' : 'BANCO';
  const contas = data.itens.filter((c) => c.activa && c.tipo === tipo);
  return (
    <Escolha
      key={tipo}
      rotulo="Conta bancária"
      name="contaBancaria"
      ajuda={contas.length ? undefined : 'Não há nenhuma conta activa para este meio. Crie-a em Contas bancárias.'}
    >
      {contas.map((c) => (
        <option key={c.id} value={c.id}>
          {c.nome}
        </option>
      ))}
    </Escolha>
  );
}

/** O meio e, conforme ele, a sessão de caixa ou a conta bancária. Só os meios que as permissões deixam. */
export function CamposDoMeio({ semMeio }: { semMeio?: string }) {
  const { pode } = useSessao();
  const meios = [
    ...(pode('caixa:operar') && pode('caixa:leitura') ? (['DINHEIRO'] as const) : []),
    ...(pode('financas:banca:escrita') && pode('financas:banca:contas:leitura') ? NAO_DINHEIRO : []),
  ];
  const [escolhido, setMeio] = useState<Meio | ''>();
  const meio = escolhido ?? (semMeio ? '' : (meios[0] ?? ''));
  return (
    <>
      <Escolha
        rotulo="Meio de pagamento"
        name="meio"
        value={meio}
        onChange={(e) => setMeio(e.target.value as Meio | '')}
        ajuda={meios.length ? undefined : 'Não tem permissão para nenhum meio de pagamento.'}
      >
        {semMeio && <option value="">{semMeio}</option>}
        {meios.map((m) => (
          <option key={m} value={m}>
            {MEIOS[m]}
          </option>
        ))}
      </Escolha>
      {/* A lista chega depois: o lugar dela já está guardado, para o botão não descer. */}
      {meio && <div className="lugar-do-campo">{meio === 'DINHEIRO' ? <EscolhaDeSessao /> : <EscolhaDeContaBancaria meio={meio} />}</div>}
    </>
  );
}

export function meioDoPedido(dados: (nome: string) => string) {
  const meio = dados('meio') as Meio;
  if (meio === 'DINHEIRO') {
    if (!dados('sessaoCaixa')) throw recusaDoCampo('sessaoCaixa', 'Escolha um caixa aberto.');
    return { meio, sessaoCaixa: dados('sessaoCaixa') };
  }
  if (!meio) throw recusaDoCampo('meio', 'Escolha o meio de pagamento.');
  if (!dados('contaBancaria')) throw recusaDoCampo('contaBancaria', 'Escolha a conta bancária.');
  return { meio, contaBancaria: dados('contaBancaria') };
}

/** Receber uma factura ou uma nota de débito. A nota recebe-se pelo total. */
export function NovoRecebimento({
  caminho,
  valor,
  fixo,
  fatura,
  feito,
  fechar,
}: {
  caminho: string;
  valor: string;
  fixo?: boolean;
  /** Quando se recebe uma factura, para explicar um valor recusado. */
  fatura?: string;
  feito: () => void;
  fechar: () => void;
}) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const operacao = useOperacao(caminho);
  const abrirGaveta = useGaveta();
  const razao = useIndisponivel('gravar', 'FATURACAO');
  const [aoAbrir] = useState(() => paraCampo(operacao.guardado || new Date().toISOString()));
  return (
    <>
      <Formulario
        botao="Registar recebimento"
        indisponivel={razao}
        desistir={{ botao: 'Fechar', aoDesistir: fechar }}
        enviar={async (dados) => {
          // No mesmo minuto vai o instante exacto: cortado podia ficar antes da emissão.
          const quando = operacao.instante(dados('recebidoEm'));
          if (!quando) throw recusaDoCampo('recebidoEm', 'Indique a data e a hora.');
          const pedido = {
            id: operacao.id(),
            valor: fixo ? valor : decimalDe(dados, 'valor'),
            recebidoEm: quando,
            ...meioDoPedido(dados),
            ...opcionais(dados, 'observacoes'),
          };
          try {
            const recebido = await operacao.fazer(() => pedir<Esquemas['Recebimento']>('POST', caminho, pedido));
            abrirGaveta(recebido.abrirGaveta, pedido.id);
          } catch (erro) {
            if (!fatura || !(erro instanceof Recusa) || erro.codigo !== 'PAGAMENTO_EXCEDE_SALDO') throw erro;
            const notas = await pedir<Esquemas['PaginaNotasDeCredito']>('GET', `/notas-credito?fatura=${fatura}`);
            const porLiquidar = notas.itens.filter((n) => n.estado === 'EMITIDA');
            if (!porLiquidar.length) throw erro;
            const quais = porLiquidar.map((n) => `${n.numero}, ${emDinheiro(n.total)} MT`).join('; ');
            throw recusaDoCampo(
              'valor',
              `O valor é maior do que o que se pode receber: há notas de crédito por liquidar (${quais}). Liquide-as ou cancele-as, ou indique um valor menor.`,
            );
          }
          await consultas.invalidateQueries();
          feito();
        }}
      >
        <Campo
          rotulo="Valor (MT)"
          name="valor"
          inputMode="decimal"
          defaultValue={valor.replace('.', ',')}
          readOnly={fixo}
          ajuda={fixo ? 'Uma nota de débito recebe-se pelo total, de uma só vez.' : undefined}
        />
        <Campo rotulo="Data do recebimento (hora de Maputo)" name="recebidoEm" type="datetime-local" defaultValue={aoAbrir} />
        <CamposDoMeio />
        <Campo rotulo="Observações" name="observacoes" maxLength={500} />
      </Formulario>
      <JaRegistada operacao={operacao} />
    </>
  );
}
