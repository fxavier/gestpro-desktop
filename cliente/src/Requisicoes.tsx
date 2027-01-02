import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { BotaoDeGravar, Campo, Dados, Erro, Escolha, Espera, Formulario, Titulo, useAccao } from './comum';
import { Cabecalhos, ComMotivo, Indicadores, naoFutura, obrigatorio, Opcoes, useMudar } from './compras';
import { useIndisponivel, useOferece } from './consultas';
import { usePedir } from './contexto';
import { CotacoesDaRequisicao } from './Cotacoes';
import { Aprovacao } from './Decisoes';
import { emDinheiro, emQuantidade } from './dinheiro';
import { ESTADOS_DE_REQUISICAO } from './estadosDeCompra';
import { FormularioDeDocumento } from './FormularioDeDocumento';
import { opcionais, recusaDoCampo } from './formularios';
import { Linhas, opcionalDaLinha, totalEstimado, useLinhas } from './LinhasDeCompra';
import { dia, diaCivil, diaMais, inicioDoDia } from './maputo';
import { decimalDe, useOperacao } from './operacao';
import { comFiltros, Paginas } from './Paginas';
import type { Esquemas } from './servidor';

type Requisicao = Esquemas['Requisicao'];

const PRIORIDADES: Record<Requisicao['prioridade'], string> = { BAIXA: 'Baixa', MEDIA: 'Média', ALTA: 'Alta', URGENTE: 'Urgente' };

export function Requisicoes() {
  const oferece = useOferece('COMPRAS');
  const razao = useIndisponivel('emitir', 'COMPRAS');
  const [aCriar, setACriar] = useState(false);
  const [estado, setEstado] = useState('');
  const [prioridade, setPrioridade] = useState('');
  const caminho = comFiltros('/compras/requisicoes', { estado, prioridade });
  return (
    <>
      <Titulo>Requisições de compra</Titulo>
      {oferece('compras:requisicao:criar') && (
        <>
          {razao && <p className="aviso">{razao}</p>}
          <BotaoDeGravar razao={razao} onClick={() => setACriar(true)}>
            Nova requisição
          </BotaoDeGravar>
        </>
      )}
      {aCriar && <NovaRequisicao fechar={() => setACriar(false)} />}
      <section aria-label="Filtros">
        <Escolha rotulo="Estado" value={estado} onChange={(e) => setEstado(e.target.value)}>
          <option value="">Todos</option>
          <Opcoes nomes={ESTADOS_DE_REQUISICAO} />
        </Escolha>
        <Escolha rotulo="Prioridade" value={prioridade} onChange={(e) => setPrioridade(e.target.value)}>
          <option value="">Todas</option>
          <Opcoes nomes={PRIORIDADES} />
        </Escolha>
      </section>
      <Paginas<Esquemas['ResumoDaRequisicao'], Esquemas['PaginaRequisicoes']>
        key={caminho}
        caminho={caminho}
        resumo={({ indicadores: i }) => (
          <Indicadores
            titulo="Todas as requisições"
            linhas={[
              ['Requisições', i.total],
              ['Em aprovação', i.pendentes],
              ['Aprovadas', i.aprovadas],
              ['Valor estimado', `${emDinheiro(i.valor)} MT`],
            ]}
          />
        )}
        tabela={(requisicoes) => (
          <table aria-label="Requisições de compra">
            <Cabecalhos nomes={['Número', 'Data', 'Pedida por', 'Departamento', 'Prioridade', 'Estimativa (MT)', 'Estado']} />
            <tbody>
              {requisicoes.map((r) => (
                <tr key={r.id}>
                  <th scope="row">
                    <Link to="/compras/requisicoes/$id" params={{ id: r.id }}>
                      {r.numero}
                    </Link>
                  </th>
                  <td>{dia(r.data)}</td>
                  <td>{r.solicitante}</td>
                  <td>{r.departamento}</td>
                  <td>{PRIORIDADES[r.prioridade]}</td>
                  <td className="numero">{emDinheiro(r.total)}</td>
                  <td>{ESTADOS_DE_REQUISICAO[r.estado]}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

/** O cabeçalho, que é tudo o que se pode mudar num rascunho. */
function CamposDoCabecalho({ r }: { r?: Requisicao }) {
  return (
    <>
      <Campo
        rotulo="Data"
        name="data"
        type="date"
        defaultValue={diaMais(r?.data ?? new Date().toISOString(), 0)}
        ajuda={r ? 'Não pode ser futura, nem mudar de ano.' : 'Não pode ser futura.'}
      />
      <Campo rotulo="Departamento" name="departamento" maxLength={100} defaultValue={r?.departamento} />
      <Escolha rotulo="Prioridade" name="prioridade" defaultValue={r?.prioridade ?? 'MEDIA'}>
        <Opcoes nomes={PRIORIDADES} />
      </Escolha>
      <Campo rotulo="Justificação" name="justificacao" maxLength={2000} defaultValue={r?.justificacao} ajuda="Pelo menos 10 caracteres." />
      <Campo rotulo="Entrega desejada" name="entregaDesejada" type="date" defaultValue={r?.entregaDesejada} />
      <Campo rotulo="Observações" name="observacoes" maxLength={2000} defaultValue={r?.observacoes} />
    </>
  );
}

function lerCabecalho(dados: (nome: string) => string, r?: Requisicao): Esquemas['DadosDaRequisicao'] {
  const escolhido = dados('data');
  // Na mesma data vai o instante que lá estava, e não o princípio do dia.
  const data = r && diaMais(r.data, 0) === escolhido ? r.data : inicioDoDia(escolhido);
  if (!data) throw recusaDoCampo('data', 'Indique a data.');
  // A que já lá estava, aceitou-a o servidor: com o relógio do Posto atrasado, não pode impedir o resto.
  if (data !== r?.data) naoFutura('data', data);
  // O servidor recusa-o sem dizer o campo.
  if (r && diaMais(r.data, 0).slice(0, 4) !== escolhido.slice(0, 4)) {
    throw recusaDoCampo('data', 'O ano não pode mudar: o número da requisição é desse ano.');
  }
  return {
    data,
    departamento: obrigatorio(dados, 'departamento', 'Indique o departamento.'),
    prioridade: dados('prioridade') as Requisicao['prioridade'],
    justificacao: obrigatorio(dados, 'justificacao', 'Diga para que é.'),
    ...opcionais(dados, 'entregaDesejada', 'observacoes'),
  };
}

function NovaRequisicao({ fechar }: { fechar: () => void }) {
  const navegar = useNavigate();
  const mudar = useMudar('requisicao');
  const operacao = useOperacao('requisição de compra');
  const razao = useIndisponivel('emitir', 'COMPRAS');
  const linhas = useLinhas();
  return (
    <section aria-label="Nova requisição">
      <h2>Nova requisição</h2>
      <FormularioDeDocumento<Esquemas['NovaRequisicao']>
        botao="Rever a requisição"
        pergunta="Criar esta requisição?"
        confirmar="Confirmar e criar"
        duvida="Não se sabe se a requisição ficou criada. Pode confirmar outra vez sem risco: o servidor não cria duas."
        razao={razao}
        operacao={operacao}
        fechar={fechar}
        montar={(dados) => ({
          id: operacao.id(),
          ...lerCabecalho(dados),
          linhas: linhas.ler(dados, (de) => {
            // Em branco não conta como zero: é o valor que diz quem tem de aprovar.
            const precoEstimado = decimalDe(dados, de('precoEstimado'));
            if (!precoEstimado) throw recusaDoCampo(de('precoEstimado'), 'Indique o preço, mesmo que aproximado.');
            return { precoEstimado, ...opcionalDaLinha(dados, de, 'observacoes') };
          }),
        })}
        resumo={(pedido) => {
          const total = totalEstimado(pedido.linhas.map((l) => ({ ...l, precoUnitario: l.precoEstimado })), 'por linha');
          return (
            <p>
              Requisição de {pedido.departamento}, com {pedido.linhas.length} {pedido.linhas.length === 1 ? 'linha' : 'linhas'}
              {total && ` e uma estimativa de ${total}, sem IVA`}. Fica em rascunho até a submeter. Depois de criada, só o
              cabeçalho se altera; as linhas não.
            </p>
          );
        }}
        enviar={async (pedido) => {
          const r = await operacao.fazer(() => mudar<Requisicao>('POST', '/compras/requisicoes', pedido));
          await navegar({ to: '/compras/requisicoes/$id', params: { id: r.id } });
        }}
      >
        <CamposDoCabecalho />
        <Linhas
          estado={linhas}
          campos={(nome) => (
            <>
              <Campo rotulo="Preço estimado, sem IVA (MT)" name={nome('precoEstimado')} inputMode="decimal" />
              <Campo rotulo="Observações da linha" name={nome('observacoes')} maxLength={2000} />
            </>
          )}
        />
      </FormularioDeDocumento>
    </section>
  );
}

const CANCELAVEL: Requisicao['estado'][] = ['RASCUNHO', 'EM_APROVACAO', 'APROVADA'];

export function RequisicaoDeCompra() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const mudar = useMudar('requisicao');
  const oferece = useOferece('COMPRAS');
  const razao = useIndisponivel('gravar', 'COMPRAS');
  const { aDecorrer, erro, executar } = useAccao();
  const [acto, setActo] = useState<'alterar' | 'cancelar'>();
  const [feito, setFeito] = useState('');
  const { data: r, error, refetch } = useQuery({
    queryKey: ['requisicao', id],
    queryFn: () => pedir<Requisicao>('GET', `/compras/requisicoes/${id}`),
  });
  if (!r) return <Espera erro={error} repetir={refetch} />;
  const caminho = `/compras/requisicoes/${r.id}`;
  const rascunho = r.estado === 'RASCUNHO';
  const altera = rascunho && oferece('compras:requisicao:editar');
  const submete = rascunho && oferece('compras:requisicao:submeter');
  const cancela = CANCELAVEL.includes(r.estado) && oferece('compras:requisicao:cancelar');
  const abrir = (qual: typeof acto) => {
    setFeito('');
    setActo(qual);
  };
  const terminar = (mensagem: string) => {
    setActo(undefined);
    setFeito(mensagem);
  };
  return (
    <>
      <Titulo key={r.id}>Requisição {r.numero}</Titulo>
      {feito && <p role="status">{feito}</p>}
      <Erro erro={erro} />
      <Dados
        linhas={[
          ['Estado', ESTADOS_DE_REQUISICAO[r.estado]],
          ['Motivo', r.motivoFim],
          [
            'Pedido de compra',
            r.pedido && (
              <Link to="/compras/pedidos/$id" params={{ id: r.pedido.id }}>
                {r.pedido.numero}
              </Link>
            ),
          ],
          ['Data', dia(r.data)],
          ['Pedida por', r.solicitanteNome],
          ['Departamento', r.departamento],
          ['Prioridade', PRIORIDADES[r.prioridade]],
          ['Justificação', r.justificacao],
          ['Entrega desejada', r.entregaDesejada && diaCivil(r.entregaDesejada)],
          ['Observações', r.observacoes],
        ]}
      />
      <div className="tabela">
        <table aria-label="Linhas">
          <Cabecalhos nomes={['Descrição', 'Quantidade', 'Unidade', 'Preço estimado (MT)', 'Subtotal (MT)', 'Observações']} />
          <tbody>
            {r.linhas.map((l) => (
              <tr key={l.ordem}>
                <th scope="row">{l.descricao}</th>
                <td className="numero">{emQuantidade(l.quantidade)}</td>
                <td>{l.unidadeMedida}</td>
                <td className="numero">{emDinheiro(l.precoEstimado)}</td>
                <td className="numero">{emDinheiro(l.subtotal)}</td>
                <td>{l.observacoes}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <Dados linhas={[['Estimativa, sem IVA', `${emDinheiro(r.total)} MT`]]} />
      {(altera || submete || cancela) && (
        <>
          {razao && <p className="aviso">{razao}</p>}
          <div className="accoes">
            {submete && (
              <BotaoDeGravar
                razao={razao}
                disabled={aDecorrer}
                onClick={() => {
                  abrir(undefined);
                  void executar(async () => {
                    await mudar<Requisicao>('POST', `${caminho}/submissao`);
                    setFeito('Requisição submetida.');
                  });
                }}
              >
                Submeter
              </BotaoDeGravar>
            )}
            {altera && (
              <BotaoDeGravar className="secundario" razao={razao} onClick={() => abrir('alterar')}>
                Alterar
              </BotaoDeGravar>
            )}
            {cancela && (
              <BotaoDeGravar className="secundario" razao={razao} onClick={() => abrir('cancelar')}>
                Cancelar requisição
              </BotaoDeGravar>
            )}
          </div>
        </>
      )}
      {/* Abertos, ficam até se fecharem: se outro Posto mudou o documento primeiro, é aqui que se lê a recusa. */}
      {acto === 'alterar' && (
        <section aria-label="Alterar a requisição">
          <h2>Alterar a requisição</h2>
          <Formulario
            botao="Gravar alterações"
            indisponivel={razao}
            desistir={{ botao: 'Fechar', aoDesistir: () => setActo(undefined) }}
            enviar={async (dados) => {
              await mudar<Requisicao>('PUT', caminho, lerCabecalho(dados, r));
              terminar('Requisição alterada.');
            }}
          >
            <CamposDoCabecalho r={r} />
          </Formulario>
        </section>
      )}
      {acto === 'cancelar' && (
        <ComMotivo
          rotulo="Motivo do cancelamento"
          botao="Confirmar cancelamento"
          razao={razao}
          fechar={() => setActo(undefined)}
          enviar={async (motivo) => {
            await mudar<Requisicao>('POST', `${caminho}/cancelamento`, { motivo });
            terminar('Requisição cancelada.');
          }}
        />
      )}
      <Aprovacao
        niveis={r.niveis}
        decidir={async (decisao) => {
          await mudar<Requisicao>('POST', `${caminho}/decisao`, decisao);
          setFeito('Decisão registada.');
        }}
      />
      <CotacoesDaRequisicao requisicao={r} />
    </>
  );
}
