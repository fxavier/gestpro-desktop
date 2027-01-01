import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from '@tanstack/react-router';
import { useEffect, useState } from 'react';
import { useAprovacao } from './Aprovacao';
import { aviso, BotaoDeGravar, Campo, Dados, Erro, Escolha, Espera, Formulario, Titulo, useAccao } from './comum';
import { useIndisponivel, useModulos, useOferece, useTerminais } from './consultas';
import { usePedir, useSessao } from './contexto';
import { emDinheiro } from './dinheiro';
import { diaEHora } from './maputo';
import { Papel, useGaveta } from './Impressao';
import { decimalDe, JaRegistada, useOperacao } from './operacao';
import { Paginas } from './Paginas';
import { SubTitulo } from './Registos';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';

type Sessao = Esquemas['SessaoDeCaixa'];

export const ESTADOS_DO_CAIXA: Record<Sessao['estado'], string> = {
  ABERTA: 'Aberto',
  FECHADA: 'Fechado',
  CANCELADA: 'Cancelado',
};

const TIPOS: Record<Esquemas['MovimentoDeCaixa']['tipo'], string> = {
  ABERTURA: 'Abertura',
  VENDA: 'Venda',
  RECEBIMENTO: 'Recebimento',
  REFORCO: 'Reforço',
  SANGRIA: 'Sangria',
  DEVOLUCAO: 'Devolução',
  PAGAMENTO: 'Pagamento',
  FECHAMENTO: 'Fecho',
};

const EM_LEITURA = 'Em Leitura pode fechar o caixa, mas não abrir nem movimentar.';

const nomeDoTerminal = (terminais: Esquemas['TerminalPos'][] | undefined, id: string) => {
  const t = terminais?.find((t) => t.id === id);
  return t ? `${t.codigo} — ${t.nome}` : '';
};

export function Caixa() {
  const razao = useIndisponivel('gravar', 'CAIXA');
  const oferece = useOferece('CAIXA');
  const { data, error, refetch } = useTerminais();
  const [estado, setEstado] = useState('');
  const [feito, setFeito] = useState('');
  const daqui = data?.itens.find((t) => t.destePosto);
  return (
    <>
      <Titulo>Sessões de caixa</Titulo>
      {razao && <p className="aviso">{EM_LEITURA}</p>}
      {feito && <p role="status">{feito}</p>}
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : !daqui ? (
        <p>Este computador não tem um Terminal POS. Um administrador liga-o no ecrã «Postos».</p>
      ) : (
        <>
          {daqui.caixaAberto ? (
            <p>
              O caixa do Terminal POS {daqui.codigo} — {daqui.nome} está aberto.{' '}
              <Link to="/caixa/$id" params={{ id: daqui.caixaAberto }}>
                Ver o caixa aberto
              </Link>
            </p>
          ) : (
            !daqui.activo && <p>O Terminal POS deste computador está desactivado.</p>
          )}
          {oferece('caixa:abertura') && daqui.activo && <Abrir terminal={daqui} razao={razao} feito={setFeito} />}
        </>
      )}
      <SubTitulo>Histórico</SubTitulo>
      <Escolha rotulo="Estado" value={estado} onChange={(e) => setEstado(e.target.value)}>
        <option value="">Todos</option>
        {Object.entries(ESTADOS_DO_CAIXA).map(([valor, nome]) => (
          <option key={valor} value={valor}>
            {nome}
          </option>
        ))}
      </Escolha>
      <Paginas<Sessao>
        key={estado}
        caminho={estado ? `/caixa/sessoes?estado=${estado}` : '/caixa/sessoes'}
        pesquisavel={false}
        tabela={(sessoes) => (
          <table aria-label="Sessões de caixa">
            <thead>
              <tr>
                <th scope="col">Número</th>
                <th scope="col">Terminal POS</th>
                <th scope="col">Aberto em</th>
                <th scope="col">Estado</th>
                <th scope="col">Esperado (MT)</th>
                <th scope="col">Diferença (MT)</th>
              </tr>
            </thead>
            <tbody>
              {sessoes.map((s) => (
                <tr key={s.id}>
                  <th scope="row">
                    <Link to="/caixa/$id" params={{ id: s.id }}>
                      {s.numero}
                    </Link>
                  </th>
                  <td>{nomeDoTerminal(data?.itens, s.terminal)}</td>
                  <td>{diaEHora(s.abertaEm)}</td>
                  <td>{ESTADOS_DO_CAIXA[s.estado]}</td>
                  <td className="numero">{s.estado !== 'ABERTA' && emDinheiro(s.esperado)}</td>
                  <td className="numero">{s.diferenca && emDinheiro(s.diferenca)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

function Abrir({
  terminal,
  razao,
  feito,
}: {
  terminal: Esquemas['TerminalPos'];
  razao?: string;
  feito: (texto: string) => void;
}) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const operacao = useOperacao('/caixa/sessoes');
  // Uma abertura em dúvida que afinal ficou feita: o seu id não volta a servir.
  const feitaEntretanto = operacao.emDuvida && terminal.caixaAberto === operacao.id();
  useEffect(() => {
    if (feitaEntretanto) operacao.recomecar();
  });
  if (terminal.caixaAberto) return null;
  return (
    <section aria-label="Abrir o caixa">
      <SubTitulo>
        Abrir o caixa de {terminal.codigo} — {terminal.nome}
      </SubTitulo>
      <Formulario
        botao="Abrir caixa"
        indisponivel={razao}
        enviar={async (dados) => {
          feito('');
          const pedido = {
            id: operacao.id(),
            terminal: terminal.id,
            fundoInicial: decimalDe(dados, 'fundoInicial'),
          } satisfies Esquemas['AberturaDeCaixa'];
          const sessao = await operacao.fazer(() => pedir<Sessao>('POST', '/caixa/sessoes', pedido));
          await consultas.invalidateQueries();
          if (sessao.estado !== 'ABERTA') {
            throw aviso(
              'Esse pedido já tinha sido registado e esse caixa já não está aberto. Abra de novo para começar outro.',
            );
          }
          feito(`Caixa ${sessao.numero} aberto.`);
        }}
      >
        <Campo rotulo="Fundo inicial (MT)" name="fundoInicial" inputMode="decimal" />
      </Formulario>
      <JaRegistada operacao={operacao} />
    </section>
  );
}

type Accao = 'reforco' | 'sangria' | 'fecho' | 'cancelamento';

export function SessaoDeCaixa() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const { utilizador, pode } = useSessao();
  const oferece = useOferece('CAIXA');
  const razao = useIndisponivel('gravar', 'CAIXA');
  const emLeitura = useModulos().data?.find((m) => m.codigo === 'CAIXA')?.estado === 'LEITURA';
  const terminais = useTerminais().data?.itens;
  const operadores = useQuery({
    queryKey: ['operadores'],
    queryFn: () => pedir<Esquemas['Operadores']>('GET', '/sessao/operadores'),
  }).data?.itens;
  const { data: s, error, refetch } = useQuery({
    queryKey: ['sessao-caixa', id],
    queryFn: () => pedir<Sessao>('GET', `/caixa/sessoes/${id}`),
  });
  const [accao, setAccao] = useState<Accao>();
  const [feito, setFeito] = useState('');
  if (!s) return <Espera erro={error} repetir={refetch} />;

  const meu = s.responsavel === utilizador.id;
  const quem = meu ? 'Você' : (operadores?.find((o) => o.id === s.responsavel)?.nome ?? 'Outra pessoa');
  const terminal = terminais?.find((t) => t.id === s.terminal);
  // O servidor volta a verificar tudo: isto só diz antes porque não se pode.
  const semMovimentar =
    razao ??
    (terminal && !terminal.destePosto
      ? MENSAGENS_ERRO.TERMINAL_DE_OUTRO_POSTO
      : !meu && !pode('caixa:fechar_de_outro')
        ? MENSAGENS_ERRO.SESSAO_CAIXA_DE_OUTRO
        : undefined);
  const escolher = (nova: Accao) => {
    setFeito('');
    setAccao(nova);
  };
  const terminada = (texto: string) => {
    setAccao(undefined);
    setFeito(texto);
  };
  const acoes: [Accao, string, string, string | undefined][] = [
    ['reforco', 'caixa:reforco', 'Reforçar', semMovimentar],
    ['sangria', 'caixa:sangria', 'Fazer sangria', semMovimentar],
    ['fecho', 'caixa:fecho', 'Fechar o caixa', undefined],
    ['cancelamento', 'caixa:cancelar', 'Cancelar o caixa', undefined],
  ];

  return (
    <>
      <Titulo>Caixa {s.numero}</Titulo>
      {emLeitura && s.estado === 'ABERTA' && <p className="aviso">{EM_LEITURA}</p>}
      {feito && <p role="status">{feito}</p>}
      {/* Só com o caixa terminado: com ele aberto o papel mostrava o esperado. */}
      {s.estado !== 'ABERTA' && <Papel key={s.id} caminho={`/caixa/sessoes/${s.id}/resumo`} rotulo="Imprimir o resumo" />}
      <Dados
        linhas={[
          ['Estado', ESTADOS_DO_CAIXA[s.estado]],
          ['Terminal POS', nomeDoTerminal(terminais, s.terminal)],
          ['Responsável', quem],
          ['Aberto em', diaEHora(s.abertaEm)],
          ['Terminado em', s.terminadaEm && diaEHora(s.terminadaEm)],
          ['Fundo inicial (MT)', emDinheiro(s.fundoInicial)],
          // Contagem cega: com o caixa aberto, quem conta não vê o que se espera.
          ['Entradas (MT)', s.estado !== 'ABERTA' ? emDinheiro(s.totalEntradas) : undefined],
          ['Saídas (MT)', s.estado !== 'ABERTA' ? emDinheiro(s.totalSaidas) : undefined],
          ['Esperado no caixa (MT)', s.estado !== 'ABERTA' ? emDinheiro(s.esperado) : undefined],
          ['Contado (MT)', s.contado && emDinheiro(s.contado)],
          ['Diferença (MT)', s.diferenca && diferencaEmTexto(s.diferenca)],
          ['Observações', s.observacoes],
          ['Motivo do cancelamento', s.motivoCancelamento],
        ]}
      />
      {s.estado === 'ABERTA' && (
        <div className="accoes">
          {acoes.map(
            ([nome, permissao, rotulo, porque]) =>
              oferece(permissao) && (
                <BotaoDeGravar key={nome} className="secundario" razao={porque} onClick={() => escolher(nome)}>
                  {rotulo}
                </BotaoDeGravar>
              ),
          )}
        </div>
      )}
      {s.estado === 'ABERTA' && (accao === 'reforco' || accao === 'sangria') && (
        <Movimentar key={accao} sessao={s.id} tipo={accao} razao={semMovimentar} feito={terminada} />
      )}
      {(accao === 'fecho' || accao === 'cancelamento') && (
        <Terminar key={accao} sessao={s} tipo={accao} feito={terminada} desistir={() => setAccao(undefined)} />
      )}
      <SubTitulo>Movimentos</SubTitulo>
      <Paginas<Esquemas['MovimentoDeCaixa']>
        caminho={`/caixa/sessoes/${s.id}/movimentos`}
        pesquisavel={false}
        tabela={(movimentos) => (
          <table aria-label="Movimentos do caixa">
            <thead>
              <tr>
                <th scope="col">Data</th>
                <th scope="col">Tipo</th>
                <th scope="col">Descrição</th>
                <th scope="col">Valor (MT)</th>
              </tr>
            </thead>
            <tbody>
              {movimentos.map((m) => (
                <tr key={m.id}>
                  <th scope="row">{diaEHora(m.criadoEm)}</th>
                  <td>{TIPOS[m.tipo]}</td>
                  <td>{m.descricao}</td>
                  <td className="numero">{emDinheiro(m.valor)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}

const diferencaEmTexto = (valor: string) =>
  `${emDinheiro(valor)}${valor.startsWith('-') ? ' (falta dinheiro)' : /[1-9]/.test(valor) ? ' (sobra dinheiro)' : ''}`;

function Movimentar({
  sessao,
  tipo,
  razao,
  feito,
}: {
  sessao: string;
  tipo: 'reforco' | 'sangria';
  razao?: string;
  feito: (texto: string) => void;
}) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const caminho = `/caixa/sessoes/${sessao}/${tipo}s`;
  const operacao = useOperacao(caminho);
  const abrirGaveta = useGaveta();
  const nome = tipo === 'reforco' ? 'reforço' : 'sangria';
  return (
    <>
      <Formulario
        botao={`Registar ${nome}`}
        indisponivel={razao}
        desistir={{ botao: 'Fechar', aoDesistir: () => feito('') }}
        enviar={async (dados) => {
          const pedido = {
            id: operacao.id(),
            valor: decimalDe(dados, 'valor'),
            motivo: dados('motivo').trim(),
          } satisfies Esquemas['MovimentoManualDeCaixa'];
          const resposta = await operacao.fazer(() => pedir<Sessao>('POST', caminho, pedido));
          abrirGaveta(resposta.abrirGaveta, pedido.id);
          await consultas.invalidateQueries();
          feito(tipo === 'reforco' ? 'Reforço registado.' : 'Sangria registada.');
        }}
      >
        <Campo rotulo="Valor (MT)" name="valor" inputMode="decimal" autoFocus />
        <Campo rotulo="Motivo" name="motivo" maxLength={255} />
      </Formulario>
      <JaRegistada operacao={operacao} />
    </>
  );
}

/** Fechar e cancelar não têm id: repetir um já feito dá SESSAO_CAIXA_FECHADA, e o ecrã relê o caixa. */
function Terminar({
  sessao,
  tipo,
  feito,
  desistir,
}: {
  sessao: Sessao;
  tipo: 'fecho' | 'cancelamento';
  feito: (texto: string) => void;
  desistir: () => void;
}) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { erro, executar, aDecorrer } = useAccao();
  const fecho = tipo === 'fecho';
  // O caixa de outra pessoa pede a aprovação de um supervisor.
  const { aprovar, aPedir, dialogo } = useAprovacao();

  return (
    <>
      <Erro erro={erro} />
      {sessao.estado === 'ABERTA' && (
        <Formulario
          botao={fecho ? 'Confirmar o fecho' : 'Confirmar o cancelamento'}
          desistir={{ botao: 'Voltar', aoDesistir: desistir }}
          indisponivel={aDecorrer ? (aPedir ? 'Falta a aprovação do supervisor.' : 'A terminar…') : undefined}
          enviar={async (dados) => {
            const observacoes = fecho ? dados('observacoes').trim() : '';
            const corpo = fecho
              ? ({ contado: decimalDe(dados, 'contado'), ...(observacoes && { observacoes }) } satisfies Esquemas['FechoDeCaixa'])
              : ({ motivo: dados('motivo').trim() } satisfies Esquemas['Motivo']);
            await executar(async () => {
              try {
                await aprovar((credencial) => pedir('POST', `/caixa/sessoes/${sessao.id}/${tipo}`, corpo, credencial));
              } finally {
                // Mesmo na falha: o caixa pode ter ficado terminado.
                await consultas.invalidateQueries();
              }
              feito(fecho ? 'Caixa fechado.' : 'Caixa cancelado.');
            });
          }}
        >
          {fecho ? (
            <>
              <Campo rotulo="Dinheiro contado (MT)" name="contado" inputMode="decimal" autoFocus />
              <Campo rotulo="Observações" name="observacoes" maxLength={500} />
            </>
          ) : (
            <Campo rotulo="Motivo do cancelamento" name="motivo" maxLength={500} ajuda="Pelo menos 5 caracteres." autoFocus />
          )}
        </Formulario>
      )}
      {dialogo}
    </>
  );
}
