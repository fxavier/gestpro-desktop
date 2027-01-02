import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useState } from 'react';
import { Campo, Escolha, Espera } from './comum';
import { escrito, obrigatorio, useMudar } from './compras';
import { useIndisponivel, useTaxas } from './consultas';
import { usePedir } from './contexto';
import { emPercentagem } from './dinheiro';
import { EscolhaDeFornecedor } from './Escolhas';
import { FormularioDeDocumento } from './FormularioDeDocumento';
import { opcionais, recusaDoCampo } from './formularios';
import { taxaNoDia, taxasNoDia } from './iva';
import { dia, diaMais, inicioDoDia } from './maputo';
import { decimalDe, useOperacao } from './operacao';
import type { Esquemas } from './servidor';

type Nova = Esquemas['NovaContaAPagar'];
type TipoDeAquisicao = NonNullable<Nova['iva']>['tipoAquisicao'];

export const TIPOS_DE_AQUISICAO: Record<TipoDeAquisicao, string> = {
  INVENTARIOS: 'Inventários',
  ATIVOS: 'Activos',
  OUTROS_BENS_SERVICOS: 'Outros bens e serviços',
};

/** Uma dívida que não nasceu de uma recepção. */
export function NovaContaAPagar({ fechar }: { fechar: () => void }) {
  const pedir = usePedir();
  const navegar = useNavigate();
  const mudar = useMudar('conta-a-pagar');
  const operacao = useOperacao('conta a pagar');
  const razao = useIndisponivel('emitir', 'NUCLEO');
  const { taxas, erro, repetir } = useTaxas();
  const contas = useQuery({
    queryKey: ['contas-a-debitar'],
    queryFn: () => pedir<Esquemas['ContaADebitar'][]>('GET', '/contas-a-pagar/contas-a-debitar'),
  });
  const [fornecedor, setFornecedor] = useState<Esquemas['Fornecedor']>();
  const [data, setData] = useState(() => diaMais(new Date().toISOString(), 0));
  // null enquanto ninguém lhe mexer: valem os dias de pagamento do fornecedor.
  const [vence, setVence] = useState<string | null>(null);
  const [comIva, setComIva] = useState(false);
  const [linhas, setLinhas] = useState(() => [crypto.randomUUID()]);
  const tabela = taxas?.iva ?? [];
  const normal = taxaNoDia(tabela, 'NORMAL', data) ?? '';
  return (
    <section aria-label="Nova conta a pagar">
      <h2>Nova conta a pagar</h2>
      <p>
        Para o que se deve sem ter passado por uma recepção. Os serviços registam-se aqui, com a conta de gasto certa, e não
        num pedido de compra.
      </p>
      {erro && <Espera erro={erro} repetir={repetir} />}
      {contas.error && <Espera erro={contas.error} repetir={contas.refetch} />}
      <FormularioDeDocumento<Nova>
        botao="Rever a conta"
        pergunta="Registar esta conta a pagar?"
        confirmar="Confirmar e registar"
        duvida="Não se sabe se a conta ficou registada. Pode confirmar outra vez sem risco: o servidor não regista duas."
        razao={razao}
        operacao={operacao}
        fechar={fechar}
        montar={(dados) => {
          if (!fornecedor) throw recusaDoCampo('fornecedor', 'Escolha um fornecedor.');
          const descricao = obrigatorio(dados, 'descricao', 'Indique a descrição.');
          const valor = decimalDe(dados, 'valor');
          if (!valor) throw recusaDoCampo('valor', 'Indique o valor.');
          const contaDebito = obrigatorio(dados, 'contaDebito', 'Escolha a conta a debitar.');
          const emitidaEm = inicioDoDia(dados('emitidaEm'));
          if (!emitidaEm) throw recusaDoCampo('emitidaEm', 'Indique a data.');
          const venceEm = inicioDoDia(dados('venceEm'));
          if (!venceEm) throw recusaDoCampo('venceEm', 'Indique a data.');
          const numero = dados('documento.numero').trim();
          if (comIva && !numero) throw recusaDoCampo('documento.numero', 'Para separar o IVA, indique o número da factura.');
          const iva = comIva && {
            tipoAquisicao: dados('iva.tipoAquisicao') as TipoDeAquisicao,
            linhas: linhas.map((_, i) => {
              const de = (campo: string) => `iva.linhas[${i}].${campo}`;
              const taxa = obrigatorio(dados, de('taxa'), 'Não há taxa em vigor nessa data.');
              if (linhas.slice(0, i).some((_, j) => dados(`iva.linhas[${j}].taxa`) === taxa)) {
                throw recusaDoCampo(de('taxa'), 'Esta taxa já está noutra linha.');
              }
              const linha = { taxa, base: decimalDe(dados, de('base')) || '0', iva: decimalDe(dados, de('iva')) || '0' };
              // O servidor recusa-a sem dizer a linha.
              if (!/[1-9]/.test(linha.base + linha.iva)) throw recusaDoCampo(de('base'), 'Indique a base, ou retire a linha.');
              return linha;
            }),
          };
          return {
            id: operacao.id(),
            fornecedor: fornecedor.id,
            descricao,
            valor,
            contaDebito,
            emitidaEm,
            venceEm,
            ...(numero && { documento: { numero, data: emitidaEm } }),
            ...(iva && { iva }),
            ...opcionais(dados, 'observacoes'),
          };
        }}
        resumo={(pedido) => (
          <p>
            Conta a pagar a {fornecedor?.nome}, de {escrito(pedido.valor)} MT, na conta {pedido.contaDebito}, com data de{' '}
            {dia(pedido.emitidaEm)} e a vencer em {dia(pedido.venceEm)}. Depois de registada, não se altera: só se cancela, e
            enquanto não tiver pagamentos.
          </p>
        )}
        enviar={async (pedido) => {
          const conta = await operacao.fazer(() => mudar<Esquemas['ContaAPagar']>('POST', '/contas-a-pagar', pedido));
          await navegar({ to: '/contas-a-pagar/$id', params: { id: conta.id } });
        }}
      >
        <EscolhaDeFornecedor fornecedor={fornecedor} escolher={setFornecedor} desactivados />
        <Campo rotulo="Descrição" name="descricao" maxLength={500} />
        <Campo rotulo="Número da factura" name="documento.numero" maxLength={100} ajuda="Em branco, se não há factura." />
        <Campo
          rotulo="Data da factura"
          name="emitidaEm"
          type="date"
          value={data}
          onChange={(e) => setData(e.target.value)}
          ajuda="Não pode ser futura. Sem factura, a data em que a dívida nasceu."
        />
        <Campo
          rotulo="Vence em"
          name="venceEm"
          type="date"
          value={vence ?? diaMais(inicioDoDia(data), fornecedor?.diasPagamento ?? 0)}
          onChange={(e) => setVence(e.target.value)}
          ajuda="A data mais os dias de pagamento do fornecedor, se não a mudar."
        />
        <Campo rotulo="Valor total, com IVA (MT)" name="valor" inputMode="decimal" />
        <Escolha rotulo="Conta a debitar" name="contaDebito" defaultValue="">
          <option value="">Escolha a conta</option>
          {contas.data?.map((c) => (
            <option key={c.codigo} value={c.codigo}>
              {c.codigo} — {c.nome}
            </option>
          ))}
        </Escolha>
        <label className="opcao">
          <input type="checkbox" checked={comIva} onChange={(e) => setComIva(e.target.checked)} />
          Separar o IVA da factura
        </label>
        {comIva && (
          <>
            <p>
              Uma linha por cada taxa da factura, também a de 0%. Todas juntas somam o valor total. Só se separa o IVA à taxa
              normal; o das outras fica no gasto.
            </p>
            <Escolha rotulo="Tipo de aquisição" name="iva.tipoAquisicao" defaultValue="OUTROS_BENS_SERVICOS">
              {Object.entries(TIPOS_DE_AQUISICAO).map(([valor, nome]) => (
                <option key={valor} value={valor}>
                  {nome}
                </option>
              ))}
            </Escolha>
            {linhas.map((chave, i) => (
              <LinhaDeIva
                key={chave}
                numero={i + 1}
                taxas={taxasNoDia(tabela, data)}
                normal={normal}
                retirar={linhas.length > 1 ? () => setLinhas(linhas.filter((c) => c !== chave)) : undefined}
              />
            ))}
            <button type="button" className="secundario" onClick={() => setLinhas([...linhas, crypto.randomUUID()])}>
              Juntar taxa
            </button>
          </>
        )}
        <Campo rotulo="Observações" name="observacoes" maxLength={2000} />
      </FormularioDeDocumento>
    </section>
  );
}

function LinhaDeIva({ numero, taxas, normal, retirar }: { numero: number; taxas: string[]; normal: string; retirar?: () => void }) {
  const [escolhida, setTaxa] = useState('');
  const taxa = escolhida || normal;
  const nome = (campo: string) => `iva.linhas[${numero - 1}].${campo}`;
  return (
    <fieldset>
      <legend>IVA, linha {numero}</legend>
      <Escolha rotulo="Taxa" name={nome('taxa')} value={taxa} onChange={(e) => setTaxa(e.target.value)}>
        {[...new Set([...taxas, taxa])].map((t) => (
          <option key={t} value={t}>
            {t ? emPercentagem(t) : 'Sem taxa em vigor'}
          </option>
        ))}
      </Escolha>
      <Campo rotulo="Base (MT)" name={nome('base')} inputMode="decimal" />
      <Campo rotulo="IVA (MT)" name={nome('iva')} inputMode="decimal" />
      {retirar && (
        <button type="button" className="secundario" aria-label={`Retirar a linha ${numero} do IVA`} onClick={retirar}>
          Retirar linha
        </button>
      )}
    </fieldset>
  );
}
