import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { BotaoDeGravar, Campo, Escolha, Espera, Formulario, Titulo } from './comum';
import { useIndisponivel, useOferece } from './consultas';
import { usePedir, useSessao } from './contexto';
import { emQuantidade } from './dinheiro';
import { EscolhaDeArmazem, EscolhaDeProduto, useArmazens } from './Escolhas';
import { opcionais, recusaDoCampo } from './formularios';
import { diaEHora } from './maputo';
import { decimalDe, JaRegistada, useOperacao } from './operacao';
import { Paginas } from './Paginas';
import { SubTitulo } from './Registos';
import type { Esquemas } from './servidor';

export function Stock() {
  const [armazem, setArmazem] = useState('');
  const { nomeDe } = useArmazens();
  const caminho = armazem ? `/stock/saldos?armazem=${armazem}` : '/stock/saldos';
  return (
    <>
      <Titulo>Stock</Titulo>
      <Alertas />
      <h2>Saldos</h2>
      <FiltroDeArmazem valor={armazem} mudar={setArmazem} />
      <Paginas<Esquemas['SaldoDeStock']>
        key={caminho}
        caminho={caminho}
        tabela={(saldos) => (
          <table aria-label="Saldos">
            <thead>
              <tr>
                {['Código', 'Produto', 'Armazém', 'Saldo', 'Unidade'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {saldos.map((s) => (
                <tr key={`${s.produto} ${s.armazem}`}>
                  <th scope="row">{s.sku}</th>
                  <td>{s.nome}</td>
                  <td>{nomeDe(s.armazem)}</td>
                  <td className="numero">{emQuantidade(s.saldo)}</td>
                  <td>{s.unidadeMedida}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

function Alertas() {
  const pedir = usePedir();
  const { data, error, refetch } = useQuery({
    queryKey: ['alertas'],
    queryFn: () => pedir<Esquemas['AlertasDeStock']>('GET', '/stock/alertas'),
  });
  return (
    <>
      <h2>Alertas de stock mínimo</h2>
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : data.itens.length === 0 ? (
        <p role="status">Não há produtos abaixo do mínimo.</p>
      ) : (
        <div className="tabela">
          <table aria-label="Alertas de stock mínimo">
            <thead>
              <tr>
                {['Código', 'Produto', 'Saldo em todos os armazéns', 'Mínimo'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {data.itens.map((a) => (
                <tr key={a.produto}>
                  <th scope="row">{a.sku}</th>
                  <td>{a.nome}</td>
                  <td className="numero">{emQuantidade(a.saldo)}</td>
                  <td className="numero">{emQuantidade(a.minimo)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}

function FiltroDeArmazem({ valor, mudar }: { valor: string; mudar: (armazem: string) => void }) {
  const { armazens, erro, repetir } = useArmazens();
  return (
    <>
      {erro && <Espera erro={erro} repetir={repetir} />}
      <Escolha rotulo="Filtrar por armazém" value={valor} onChange={(e) => mudar(e.target.value)}>
        <option value="">Todos os armazéns</option>
        {armazens.map((a) => (
          <option key={a.id} value={a.id}>
            {a.nome}
            {!a.activo && ' (desactivado)'}
          </option>
        ))}
      </Escolha>
    </>
  );
}

const TIPOS: Record<Esquemas['MovimentoDeStock']['tipo'], string> = {
  ENTRADA: 'Entrada',
  SAIDA: 'Saída',
  TRANSFERENCIA_ENTRADA: 'Transferência (entrada)',
  TRANSFERENCIA_SAIDA: 'Transferência (saída)',
};

const ORIGENS: Record<Esquemas['MovimentoDeStock']['documentoTipo'], string> = {
  Venda: 'Venda',
  DevolucaoVenda: 'Devolução de venda',
  AjusteInventario: 'Contagem',
  StockInicial: 'Stock inicial',
  Perda: 'Perda',
  Manual: 'Manual',
  RecebimentoCompra: 'Recepção de compra',
};

type Movimento = 'entrada' | 'saida' | 'transferencia';

const MOVIMENTOS: Record<Movimento, { abrir: string; titulo: string; botao: string; feito: string; caminho: string }> = {
  entrada: { abrir: 'Nova entrada', titulo: 'Entrada de stock', botao: 'Registar entrada', feito: 'Entrada registada.', caminho: '/stock/entradas' },
  saida: { abrir: 'Nova saída', titulo: 'Saída de stock', botao: 'Registar saída', feito: 'Saída registada.', caminho: '/stock/saidas' },
  transferencia: {
    abrir: 'Nova transferência',
    titulo: 'Transferência entre armazéns',
    botao: 'Transferir stock',
    feito: 'Transferência registada.',
    caminho: '/stock/transferencias',
  },
};

export function Movimentos() {
  const oferece = useOferece('INVENTARIO');
  const { pode } = useSessao();
  const razao = useIndisponivel('gravar', 'INVENTARIO');
  const [armazem, setArmazem] = useState('');
  const [produto, setProduto] = useState<Esquemas['Produto']>();
  const [aRegistar, setARegistar] = useState<Movimento>();
  const { nomeDe } = useArmazens();

  const filtros = new URLSearchParams({ ...(armazem && { armazem }), ...(produto && { produto: produto.id }) });
  const caminho = filtros.size ? `/stock/movimentos?${filtros}` : '/stock/movimentos';
  return (
    <>
      <Titulo>Movimentos de stock</Titulo>
      {razao && <p className="aviso">{razao}</p>}
      {oferece('inventario:movimentar') && (
        <div className="accoes">
          {(Object.keys(MOVIMENTOS) as Movimento[]).map((tipo) => (
            <BotaoDeGravar key={tipo} razao={razao} onClick={() => setARegistar(tipo)}>
              {MOVIMENTOS[tipo].abrir}
            </BotaoDeGravar>
          ))}
        </div>
      )}
      {aRegistar && !razao && <NovoMovimento key={aRegistar} tipo={aRegistar} fechar={() => setARegistar(undefined)} />}
      <h2>Consultar</h2>
      <FiltroDeArmazem valor={armazem} mudar={setArmazem} />
      {pode('produtos:ver') && <EscolhaDeProduto rotulo="Filtrar por produto" produto={produto} escolher={setProduto} />}
      <Paginas<Esquemas['MovimentoDeStock']>
        key={caminho}
        caminho={caminho}
        pesquisavel={false}
        tabela={(movimentos) => (
          <table aria-label="Movimentos">
            <thead>
              <tr>
                {['Data', 'Tipo', 'Código', 'Produto', 'Armazém', 'Quantidade', 'Documento', 'Motivo'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {movimentos.map((m) => (
                <tr key={m.id}>
                  <th scope="row">{diaEHora(m.criadoEm)}</th>
                  <td>{TIPOS[m.tipo]}</td>
                  <td>{m.sku}</td>
                  <td>{m.nome}</td>
                  <td>{nomeDe(m.armazem)}</td>
                  <td className="numero">{emQuantidade(m.quantidade)}</td>
                  <td>{ORIGENS[m.documentoTipo]}</td>
                  <td>{m.motivo}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

function NovoMovimento({ tipo, fechar }: { tipo: Movimento; fechar: () => void }) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const operacao = useOperacao(MOVIMENTOS[tipo].caminho);
  const [produto, setProduto] = useState<Esquemas['Produto']>();
  const [razaoDaEntrada, setRazao] = useState('Manual');
  const [feito, setFeito] = useState('');
  const { titulo, botao, caminho, ...movimento } = MOVIMENTOS[tipo];

  function corpo(dados: (nome: string) => string) {
    const obrigatorio = (campo: string, mensagem: string) => {
      const valor = dados(campo);
      if (!valor) throw recusaDoCampo(campo, mensagem);
      return valor;
    };
    if (!produto) throw recusaDoCampo('produto', 'Escolha um produto.');
    const comum = { id: operacao.id(), produto: produto.id, quantidade: decimalDe(dados, 'quantidade') };
    if (tipo === 'transferencia') {
      const origem = obrigatorio('origem', 'Escolha o armazém.');
      const destino = obrigatorio('destino', 'Escolha o armazém.');
      if (origem === destino) throw recusaDoCampo('destino', 'Tem de ser diferente da origem.');
      return { ...comum, origem, destino, motivo: dados('motivo').trim() };
    }
    const armazem = obrigatorio('armazem', 'Escolha um armazém.');
    if (tipo === 'saida') return { ...comum, armazem, razao: dados('razao'), motivo: dados('motivo').trim() };
    const custo = razaoDaEntrada === 'StockInicial' ? decimalDe(dados, 'custoUnitario') : '';
    return { ...comum, armazem, razao: razaoDaEntrada, ...opcionais(dados, 'motivo'), ...(custo && { custoUnitario: custo }) };
  }

  return (
    <section aria-label={titulo}>
      <SubTitulo focar>{titulo}</SubTitulo>
      {feito && <p role="status">{feito}</p>}
      <Formulario
        botao={botao}
        desistir={{ botao: 'Fechar', aoDesistir: fechar }}
        enviar={async (dados, formulario) => {
          setFeito('');
          const pedido = corpo(dados);
          const saldo = await operacao.fazer(() => pedir<Esquemas['SaldoDeStock'] | null>('POST', caminho, pedido));
          formulario.reset();
          setRazao('Manual');
          setProduto(undefined);
          setFeito(saldo ? `${movimento.feito} Saldo: ${emQuantidade(saldo.saldo)} ${saldo.unidadeMedida}.` : movimento.feito);
          await consultas.invalidateQueries();
        }}
      >
        <EscolhaDeProduto produto={produto} escolher={setProduto} />
        {tipo === 'transferencia' ? (
          <>
            <EscolhaDeArmazem rotulo="Armazém de origem" name="origem" desactivados />
            <EscolhaDeArmazem rotulo="Armazém de destino" name="destino" inicial={1} />
          </>
        ) : (
          <EscolhaDeArmazem rotulo="Armazém" name="armazem" desactivados={tipo === 'saida'} />
        )}
        <Campo rotulo="Quantidade" name="quantidade" inputMode="decimal" />
        {tipo === 'entrada' && (
          <Escolha rotulo="Razão" name="razao" value={razaoDaEntrada} onChange={(e) => setRazao(e.target.value)}>
            <option value="Manual">Manual</option>
            <option value="StockInicial">Stock inicial</option>
          </Escolha>
        )}
        {tipo === 'saida' && (
          <Escolha rotulo="Razão" name="razao">
            <option value="Manual">Manual</option>
            <option value="Perda">Perda</option>
          </Escolha>
        )}
        <Campo rotulo="Motivo" name="motivo" maxLength={500} />
        {tipo === 'entrada' && razaoDaEntrada === 'StockInicial' && (
          <Campo
            rotulo="Custo unitário (MT)"
            name="custoUnitario"
            inputMode="decimal"
            ajuda="Opcional. O custo guarda-se e ainda não entra em nenhuma conta."
          />
        )}
      </Formulario>
      <JaRegistada operacao={operacao} />
    </section>
  );
}
