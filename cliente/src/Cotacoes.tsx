import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { aviso, BotaoDeGravar, Campo, Confirmar, Dados, Erro, Escolha, Espera, Formulario, Titulo, useAccao } from './comum';
import { Cabecalhos, ComMotivo, diasDe, hoje, Indicadores, obrigatorio, Opcoes, useMudar } from './compras';
import { useIndisponivel, useOferece } from './consultas';
import { usePedir } from './contexto';
import { ConversaoEmPedido } from './ConversaoEmPedido';
import { emDinheiro, emQuantidade } from './dinheiro';
import { EscolhaDeFornecedor } from './Escolhas';
import { ESTADOS_DE_COTACAO } from './estadosDeCompra';
import { FormularioDeDocumento } from './FormularioDeDocumento';
import { opcionais, recusaDoCampo } from './formularios';
import { Linhas, nasLinhasDoEcra, opcionalDaLinha, useLinhas } from './LinhasDeCompra';
import { dia, diaCivil, diaEHora } from './maputo';
import { decimalDe, useOperacao } from './operacao';
import { comFiltros, Paginas } from './Paginas';
import { SubTitulo } from './Registos';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';

type Cotacao = Esquemas['Cotacao'];
type Convidado = Esquemas['ConvidadoDaCotacao'];

const estadoDe = (c: Pick<Cotacao, 'estado' | 'vencida'>) => ESTADOS_DE_COTACAO[c.estado] + (c.vencida ? ', vencida' : '');

export function Cotacoes() {
  const oferece = useOferece('COMPRAS');
  const razao = useIndisponivel('emitir', 'COMPRAS');
  const [aCriar, setACriar] = useState(false);
  const [estado, setEstado] = useState('');
  const caminho = comFiltros('/compras/cotacoes', { estado });
  return (
    <>
      <Titulo>Cotações</Titulo>
      {oferece('compras:cotacao:criar') && (
        <>
          {razao && <p className="aviso">{razao}</p>}
          <BotaoDeGravar razao={razao} onClick={() => setACriar(true)}>
            Nova cotação
          </BotaoDeGravar>
        </>
      )}
      {aCriar && <NovaCotacao fechar={() => setACriar(false)} />}
      <section aria-label="Filtros">
        <Escolha rotulo="Estado" value={estado} onChange={(e) => setEstado(e.target.value)}>
          <option value="">Todos</option>
          <Opcoes nomes={{ ...ESTADOS_DE_COTACAO, VENCIDA: 'Vencida' }} />
        </Escolha>
      </section>
      <Paginas<Esquemas['ResumoDaCotacao'], Esquemas['PaginaCotacoes']>
        key={caminho}
        caminho={caminho}
        resumo={({ indicadores: i }) => (
          <Indicadores
            titulo="Todas as cotações"
            linhas={[
              ['Cotações', i.total],
              ['Por responder', i.emAberto],
              ['Com respostas', i.comResposta],
              ['Adjudicadas', i.adjudicadas],
            ]}
          />
        )}
        tabela={(cotacoes) => <TabelaDeCotacoes cotacoes={cotacoes} />}
      />
    </>
  );
}

function TabelaDeCotacoes({ cotacoes }: { cotacoes: Esquemas['ResumoDaCotacao'][] }) {
  return (
    <table aria-label="Cotações">
      <Cabecalhos nomes={['Número', 'Data', 'Requisição', 'Válida até', 'Respostas', 'Estado']} />
      <tbody>
        {cotacoes.map((c) => (
          <tr key={c.id}>
            <th scope="row">
              <Link to="/compras/cotacoes/$id" params={{ id: c.id }}>
                {c.numero}
              </Link>
            </th>
            <td>{dia(c.data)}</td>
            <td>{c.requisicao?.numero}</td>
            <td>{diaCivil(c.validaAte)}</td>
            <td>
              {c.respostas} de {c.convidados}
            </td>
            <td>{estadoDe(c)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** Na página da requisição: as cotações que se pediram para ela, e pedir outra. */
export function CotacoesDaRequisicao({ requisicao }: { requisicao: Esquemas['Requisicao'] }) {
  const oferece = useOferece('COMPRAS');
  const razao = useIndisponivel('emitir', 'COMPRAS');
  const [aCriar, setACriar] = useState(false);
  const serve = ['RASCUNHO', 'EM_APROVACAO', 'APROVADA'].includes(requisicao.estado);
  return (
    <section aria-label="Cotações da requisição">
      <h2>Cotações</h2>
      {serve && oferece('compras:cotacao:criar') && (
        <BotaoDeGravar razao={razao} onClick={() => setACriar(true)}>
          Pedir cotações
        </BotaoDeGravar>
      )}
      {aCriar && <NovaCotacao requisicao={requisicao} fechar={() => setACriar(false)} />}
      <Paginas<Esquemas['ResumoDaCotacao']>
        caminho={comFiltros('/compras/cotacoes', { requisicao: requisicao.id })}
        pesquisavel={false}
        tabela={(cotacoes) => <TabelaDeCotacoes cotacoes={cotacoes} />}
      />
    </section>
  );
}

function lerValidade(dados: (nome: string) => string) {
  const validaAte = obrigatorio(dados, 'validaAte', 'Indique a data.');
  // O servidor recusa-a sem dizer o campo.
  if (validaAte < hoje()) throw recusaDoCampo('validaAte', 'Pelo relógio deste computador, a validade já passou.');
  return validaAte;
}

function NovaCotacao({ requisicao, fechar }: { requisicao?: Esquemas['Requisicao']; fechar: () => void }) {
  const navegar = useNavigate();
  const mudar = useMudar('cotacao');
  const operacao = useOperacao(`cotação ${requisicao?.id ?? ''}`);
  const razao = useIndisponivel('emitir', 'COMPRAS');
  const linhas = useLinhas(requisicao?.linhas);
  const [convidados, setConvidados] = useState<Esquemas['Fornecedor'][]>([]);
  return (
    <section aria-label="Nova cotação">
      <h2>Nova cotação</h2>
      {requisicao && <p>Para a requisição {requisicao.numero}.</p>}
      <FormularioDeDocumento<Esquemas['NovaCotacao']>
        botao="Rever a cotação"
        pergunta="Criar esta cotação?"
        confirmar="Confirmar e criar"
        duvida="Não se sabe se a cotação ficou criada. Pode confirmar outra vez sem risco: o servidor não cria duas."
        razao={razao}
        operacao={operacao}
        fechar={fechar}
        montar={(dados) => ({
          id: operacao.id(),
          ...(requisicao && { requisicao: requisicao.id }),
          validaAte: lerValidade(dados),
          ...opcionais(dados, 'observacoes'),
          fornecedores: convidados.map((f) => f.id),
          linhas: linhas.ler(dados, (de) => opcionalDaLinha(dados, de, 'especificacoes')),
        })}
        resumo={(pedido) =>
          convidados.length ? (
            <p>
              Cotação válida até {diaCivil(pedido.validaAte)}, a pedir a: {convidados.map((f) => f.nome).join('; ')}. Depois de
              criada, as linhas não se alteram e não se podem convidar mais fornecedores.
            </p>
          ) : (
            <p>Sem fornecedores convidados, não se pode enviar, e depois de criada já não se podem juntar. Volte e convide-os.</p>
          )
        }
        enviar={async (pedido) => {
          const c = await operacao.fazer(() => mudar<Cotacao>('POST', '/compras/cotacoes', pedido));
          await navegar({ to: '/compras/cotacoes/$id', params: { id: c.id } });
        }}
      >
        <Campo rotulo="Válida até" name="validaAte" type="date" ajuda="De hoje em diante. Depois desse dia já não se responde nem se adjudica." />
        <fieldset>
          <legend>Fornecedores a convidar</legend>
          {convidados.length > 0 && (
            <ul>
              {convidados.map((f) => (
                <li key={f.id}>
                  {f.nome}{' '}
                  <button
                    type="button"
                    className="secundario"
                    aria-label={`Retirar ${f.nome}`}
                    onClick={() => setConvidados(convidados.filter((c) => c.id !== f.id))}
                  >
                    Retirar
                  </button>
                </li>
              ))}
            </ul>
          )}
          <EscolhaDeFornecedor
            rotulo="Convidar fornecedor"
            campo="fornecedores"
            escolher={(f) => f && setConvidados((antes) => (antes.some((c) => c.id === f.id) ? antes : [...antes, f]))}
          />
        </fieldset>
        <Linhas
          estado={linhas}
          campos={(nome) => <Campo rotulo="Especificações" name={nome('especificacoes')} maxLength={2000} />}
        />
        <Campo rotulo="Observações" name="observacoes" maxLength={2000} />
      </FormularioDeDocumento>
    </section>
  );
}

const faltamPrecos = (c: Cotacao, f: Convidado) => c.linhas.filter((l) => !f.linhas.some((r) => r.ordem === l.ordem)).length;

type Acto = { tipo: 'responder' | 'adjudicar'; fornecedor: Convidado } | { tipo: 'cancelar' };

export function CotacaoDeCompra() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const mudar = useMudar('cotacao');
  const oferece = useOferece('COMPRAS');
  const razao = useIndisponivel('gravar', 'COMPRAS');
  const { aDecorrer, erro, executar } = useAccao();
  const [acto, setActo] = useState<Acto>();
  const [feito, setFeito] = useState('');
  const { data: c, error, refetch } = useQuery({
    queryKey: ['cotacao', id],
    queryFn: () => pedir<Cotacao>('GET', `/compras/cotacoes/${id}`),
  });
  if (!c) return <Espera erro={error} repetir={refetch} />;
  const caminho = `/compras/cotacoes/${c.id}`;
  const rascunho = c.estado === 'RASCUNHO';
  const aResponder = c.estado === 'ENVIADA' || c.estado === 'RESPONDIDA';
  const envia = rascunho && !c.vencida && oferece('compras:cotacao:enviar');
  const responde = aResponder && !c.vencida && oferece('compras:cotacao:resposta');
  const adjudica = c.estado === 'RESPONDIDA' && !c.vencida && oferece('compras:cotacao:adjudicar');
  const cancela = (rascunho || aResponder) && oferece('compras:cotacao:cancelar');
  const abrir = (qual?: Acto) => {
    setFeito('');
    setActo(qual);
  };
  const terminar = (mensagem: string) => {
    setActo(undefined);
    setFeito(mensagem);
  };
  const passar = (passo: string, mensagem: string, corpo?: unknown) =>
    void executar(async () => {
      try {
        await mudar<Cotacao>('POST', `${caminho}/${passo}`, corpo);
        setFeito(mensagem);
      } finally {
        setActo(undefined);
      }
    });
  return (
    <>
      <Titulo key={c.id}>Cotação {c.numero}</Titulo>
      {feito && <p role="status">{feito}</p>}
      <Erro erro={erro} />
      {c.vencida && (
        <p className="aviso">
          A validade passou em {diaCivil(c.validaAte)}: já não se envia, não se responde nem se adjudica. Cancele-a e peça outra.
        </p>
      )}
      <Dados
        linhas={[
          ['Estado', estadoDe(c)],
          ['Motivo', c.motivoFim],
          [
            'Requisição',
            c.requisicao && (
              <Link to="/compras/requisicoes/$id" params={{ id: c.requisicao.id }}>
                {c.requisicao.numero}
              </Link>
            ),
          ],
          [
            'Pedido de compra',
            c.pedido && (
              <Link to="/compras/pedidos/$id" params={{ id: c.pedido.id }}>
                {c.pedido.numero}
              </Link>
            ),
          ],
          ['Data', dia(c.data)],
          ['Válida até', diaCivil(c.validaAte)],
          ['Observações', c.observacoes],
        ]}
      />
      {razao && <p className="aviso">{razao}</p>}
      {(envia || cancela) && (
        <div className="accoes">
          {envia && (
            <BotaoDeGravar
              razao={razao ?? (c.convidados.length ? undefined : MENSAGENS_ERRO.COTACAO_SEM_FORNECEDORES)}
              disabled={aDecorrer}
              onClick={() => {
                abrir();
                passar('envio', 'Cotação enviada.');
              }}
            >
              Marcar como enviada
            </BotaoDeGravar>
          )}
          {cancela && (
            <BotaoDeGravar className="secundario" razao={razao} onClick={() => abrir({ tipo: 'cancelar' })}>
              Cancelar cotação
            </BotaoDeGravar>
          )}
        </div>
      )}
      {envia && <p>O GestPro não manda nada aos fornecedores: peça-lhes os preços e marque aqui que os pediu.</p>}
      {acto?.tipo === 'cancelar' && (
        <ComMotivo
          rotulo="Motivo do cancelamento"
          botao="Confirmar cancelamento"
          razao={razao}
          fechar={() => setActo(undefined)}
          enviar={async (motivo) => {
            await mudar<Cotacao>('POST', `${caminho}/cancelamento`, { motivo });
            terminar('Cotação cancelada.');
          }}
        />
      )}
      {c.estado === 'ADJUDICADA' && !c.pedido && oferece('compras:pedido:criar') && <ConversaoEmPedido cotacao={c} />}
      <h2>Respostas</h2>
      {c.convidados.length === 0 ? (
        <p>Não se convidou nenhum fornecedor.</p>
      ) : (
        <div className="tabela">
          <table aria-label="Respostas">
            <Cabecalhos nomes={['Fornecedor', 'Resposta', 'Total, sem IVA (MT)', 'Prazo (dias)', 'Condições de pagamento', 'Observações', 'Acções']} />
            <tbody>
              {c.convidados.map((f) => {
                const faltam = faltamPrecos(c, f);
                return (
                  <tr key={f.fornecedor}>
                    <th scope="row">{c.vencedor === f.fornecedor ? `${f.nome} (vencedor)` : f.nome}</th>
                    <td>{f.respondidaEm ? diaEHora(f.respondidaEm) : 'Por responder'}</td>
                    <td className="numero">
                      {f.total && emDinheiro(f.total)}
                      {f.respondidaEm && faltam > 0 && (
                        <small>
                          {' '}
                          (falta o preço de {faltam} {faltam === 1 ? 'linha' : 'linhas'})
                        </small>
                      )}
                    </td>
                    <td className="numero">{f.prazoEntregaDias}</td>
                    <td>{f.condicoesPagamento}</td>
                    <td>{f.observacoes}</td>
                    <td>
                      {responde && (
                        <BotaoDeGravar
                          className="secundario"
                          razao={razao}
                          aria-label={`${f.respondidaEm ? 'Corrigir' : 'Registar'} a resposta de ${f.nome}`}
                          onClick={() => abrir({ tipo: 'responder', fornecedor: f })}
                        >
                          {f.respondidaEm ? 'Corrigir' : 'Registar resposta'}
                        </BotaoDeGravar>
                      )}{' '}
                      {adjudica && f.respondidaEm && (
                        <BotaoDeGravar
                          razao={razao ?? (faltam ? MENSAGENS_ERRO.COTACAO_INCOMPLETA : undefined)}
                          aria-label={`Adjudicar a ${f.nome}`}
                          onClick={() => abrir({ tipo: 'adjudicar', fornecedor: f })}
                        >
                          Adjudicar
                        </BotaoDeGravar>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      {acto?.tipo === 'adjudicar' && (
        <Confirmar
          titulo={`Adjudicar a ${acto.fornecedor.nome}?`}
          botao="Confirmar e adjudicar"
          aDecorrer={aDecorrer}
          confirmar={() => passar('adjudicacao', 'Cotação adjudicada.', { fornecedor: acto.fornecedor.fornecedor })}
          voltar={() => setActo(undefined)}
        >
          <p>
            Por {emDinheiro(acto.fornecedor.total ?? '0.00')} MT, sem IVA. Depois de adjudicada, a cotação já não se cancela nem
            recebe respostas.
          </p>
        </Confirmar>
      )}
      {acto?.tipo === 'responder' && (
        <Responder
          key={acto.fornecedor.fornecedor}
          cotacao={c}
          fornecedor={acto.fornecedor}
          razao={razao}
          fechar={() => setActo(undefined)}
          enviar={async (corpo) => {
            await mudar<Cotacao>('PUT', `${caminho}/respostas/${acto.fornecedor.fornecedor}`, corpo);
            terminar(`Resposta de ${acto.fornecedor.nome} registada.`);
          }}
        />
      )}
      <PrecosPorLinha cotacao={c} />
    </>
  );
}

function PrecosPorLinha({ cotacao: c }: { cotacao: Cotacao }) {
  const responderam = c.convidados.filter((f) => f.respondidaEm);
  return (
    <>
      <h2>{responderam.length ? 'Preços por linha' : 'Linhas'}</h2>
      <div className="tabela">
        <table aria-label={responderam.length ? 'Preços por linha' : 'Linhas'}>
          <thead>
            <tr>
              <th scope="col">Descrição</th>
              <th scope="col">Quantidade</th>
              <th scope="col">Especificações</th>
              {responderam.map((f) => (
                <th key={f.fornecedor} scope="col">
                  {f.nome} (MT)
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {c.linhas.map((l) => (
              <tr key={l.ordem}>
                <th scope="row">{l.descricao}</th>
                <td>
                  {emQuantidade(l.quantidade)} {l.unidadeMedida}
                </td>
                <td>{l.especificacoes}</td>
                {responderam.map((f) => {
                  const r = f.linhas.find((linha) => linha.ordem === l.ordem);
                  return (
                    <td key={f.fornecedor} className="numero">
                      {r ? emDinheiro(r.precoUnitario) : 'Sem preço'}
                      {r && (
                        <small>
                          {' '}
                          ({[r.marca, `${r.prazoEntregaDias} dias`, r.observacoes].filter(Boolean).join('; ')})
                        </small>
                      )}
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}

function Responder({
  cotacao,
  fornecedor: f,
  razao,
  fechar,
  enviar,
}: {
  cotacao: Cotacao;
  fornecedor: Convidado;
  razao?: string;
  fechar: () => void;
  enviar: (corpo: Esquemas['RespostaACotacao']) => Promise<void>;
}) {
  return (
    <section aria-label={`Resposta de ${f.nome}`}>
      <SubTitulo focar>Resposta de {f.nome}</SubTitulo>
      {f.respondidaEm && <p>Gravar substitui a resposta inteira.</p>}
      <Formulario
        botao="Gravar resposta"
        indisponivel={razao}
        desistir={{ botao: 'Fechar', aoDesistir: fechar }}
        enviar={async (dados) => {
          const prazoEntregaDias = diasDe(dados, 'prazoEntregaDias');
          const posicoes: number[] = [];
          const linhas = cotacao.linhas.flatMap((l, i) => {
            const de = (campo: string) => `linhas[${i}].${campo}`;
            const precoUnitario = decimalDe(dados, de('precoUnitario'));
            if (!precoUnitario) return [];
            posicoes.push(i);
            return {
              ordem: l.ordem,
              precoUnitario,
              ...(dados(de('prazoEntregaDias')).trim() && { prazoEntregaDias: diasDe(dados, de('prazoEntregaDias')) }),
              ...opcionalDaLinha(dados, de, 'marca'),
              ...opcionalDaLinha(dados, de, 'observacoes'),
            };
          });
          if (!linhas.length) throw aviso('Indique o preço de pelo menos uma linha.');
          await nasLinhasDoEcra(posicoes, () => enviar({ prazoEntregaDias, ...opcionais(dados, 'condicoesPagamento', 'observacoes'), linhas }));
        }}
      >
        <Campo rotulo="Prazo de entrega (dias)" name="prazoEntregaDias" inputMode="numeric" defaultValue={f.prazoEntregaDias} ajuda="De 1 a 365." />
        <Campo rotulo="Condições de pagamento" name="condicoesPagamento" maxLength={200} defaultValue={f.condicoesPagamento} />
        <Campo rotulo="Observações" name="observacoes" maxLength={2000} defaultValue={f.observacoes} />
        {cotacao.linhas.map((l, i) => {
          const r = f.linhas.find((linha) => linha.ordem === l.ordem);
          const nome = (campo: string) => `linhas[${i}].${campo}`;
          return (
            <fieldset key={l.ordem}>
              <legend>
                {l.ordem}. {l.descricao}
              </legend>
              <p>
                {emQuantidade(l.quantidade)} {l.unidadeMedida}
                {l.especificacoes && `. ${l.especificacoes}`}
              </p>
              <Campo
                rotulo="Preço unitário, sem IVA (MT)"
                name={nome('precoUnitario')}
                inputMode="decimal"
                defaultValue={r?.precoUnitario.replace('.', ',')}
                ajuda="Em branco, se não deu preço a esta linha."
              />
              <Campo rotulo="Prazo desta linha (dias)" name={nome('prazoEntregaDias')} inputMode="numeric" defaultValue={r?.prazoEntregaDias} ajuda="Em branco, o da resposta." />
              <Campo rotulo="Marca" name={nome('marca')} maxLength={100} defaultValue={r?.marca} />
              <Campo rotulo="Observações da linha" name={nome('observacoes')} maxLength={2000} defaultValue={r?.observacoes} />
            </fieldset>
          );
        })}
      </Formulario>
    </section>
  );
}
