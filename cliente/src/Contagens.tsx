import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from '@tanstack/react-router';
import { useState } from 'react';
import { BotaoDeGravar, Campo, Confirmar, Dados, Erro, Escolha, Espera, Formulario, mudarEFocar, Titulo, useAccao } from './comum';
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

const ESTADOS: Record<Esquemas['Contagem']['estado'], string> = {
  EM_CONTAGEM: 'Em contagem',
  RECONCILIADA: 'Reconciliada',
  CONCLUIDA: 'Concluída',
  CANCELADA: 'Cancelada',
};

const ESTADOS_DO_ITEM: Record<Esquemas['ItemDaContagem']['estado'], string> = {
  PENDENTE: 'Por contar',
  CONTADO: 'Contado',
  JUSTIFICADO: 'Justificado',
  AJUSTADO: 'Ajustado',
};

export function Contagens() {
  const pedir = usePedir();
  const navegar = useNavigate();
  const consultas = useQueryClient();
  const oferece = useOferece('INVENTARIO');
  const { pode } = useSessao();
  const razao = useIndisponivel('gravar', 'INVENTARIO');
  const { nomeDe } = useArmazens();
  const categorias = useQuery({
    queryKey: ['categorias'],
    queryFn: () => pedir<Esquemas['Categorias']>('GET', '/categorias'),
    enabled: pode('produtos:ver'),
  });
  return (
    <>
      <Titulo>Contagens</Titulo>
      <Paginas<Esquemas['ResumoDeContagem']>
        caminho="/contagens"
        pesquisavel={false}
        tabela={(contagens) => (
          <table aria-label="Contagens">
            <thead>
              <tr>
                {['Número', 'Armazém', 'Aberta em', 'Tipo', 'Estado'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {contagens.map((c) => (
                <tr key={c.id}>
                  <th scope="row">
                    <Link to="/contagens/$id" params={{ id: c.id }}>
                      {c.numero}
                    </Link>
                  </th>
                  <td>{nomeDe(c.armazem)}</td>
                  <td>{diaEHora(c.abertaEm)}</td>
                  <td>{c.cega ? 'Cega' : 'Com saldo'}</td>
                  <td>{ESTADOS[c.estado]}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
      {oferece('inventario:contagens:abrir') && (
        <section aria-label="Nova contagem">
          <h2>Nova contagem</h2>
          <Formulario
            botao="Abrir contagem"
            indisponivel={razao}
            enviar={async (dados) => {
              if (!dados('armazem')) throw recusaDoCampo('armazem', 'Escolha um armazém.');
              const contagem = await pedir<Esquemas['Contagem']>('POST', '/contagens', {
                armazem: dados('armazem'),
                cega: dados('cega') !== '',
                ...opcionais(dados, 'categoria', 'observacoes'),
              });
              consultas.setQueryData(['contagem', contagem.id], contagem);
              await navegar({ to: '/contagens/$id', params: { id: contagem.id } });
            }}
          >
            <EscolhaDeArmazem rotulo="Armazém" name="armazem" desactivados />
            {pode('produtos:ver') && (
              <Escolha rotulo="Categoria" name="categoria">
                <option value="">Todas</option>
                {categorias.data?.itens.map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.nome}
                  </option>
                ))}
              </Escolha>
            )}
            <label className="opcao">
              <input type="checkbox" name="cega" />
              Contagem cega
            </label>
            <Campo rotulo="Observações" name="observacoes" maxLength={2000} />
          </Formulario>
        </section>
      )}
    </>
  );
}

/** «-0.5000» é «-0,5»: o sinal não se perde com a parte inteira a zero. */
const emDiferenca = (valor: string) => (valor.startsWith('-') ? `-${emQuantidade(valor.slice(1))}` : emQuantidade(valor));

type Acto = { tipo: 'contar' | 'justificar'; produto: string; nome: string } | { tipo: 'outro' | 'reconciliar' | 'cancelar' };

export function Contagem() {
  const { id } = useParams({ strict: false }) as { id: string };
  const pedir = usePedir();
  const consultas = useQueryClient();
  const oferece = useOferece('INVENTARIO');
  const { pode } = useSessao();
  // Concluir e cancelar passam em Leitura: fecham o que ficou a meio.
  const razao = useIndisponivel('gravar', 'INVENTARIO');
  const { nomeDe } = useArmazens();
  const { aDecorrer, erro, executar } = useAccao();
  const [acto, setActo] = useState<Acto>();
  const { data: c, error, refetch } = useQuery({
    queryKey: ['contagem', id],
    queryFn: () => pedir<Esquemas['Contagem']>('GET', `/contagens/${id}`),
  });
  if (!c) return <Espera erro={error} repetir={refetch} />;

  const emContagem = c.estado === 'EM_CONTAGEM';
  const escondido = c.cega && emContagem;
  const conta = emContagem && oferece('inventario:contagens:registar');
  const justifica = emContagem && oferece('inventario:contagens:justificar');
  const fechar = () => setActo(undefined);
  const feito = async () => {
    fechar();
    await consultas.invalidateQueries();
  };
  const passar = (passo: 'reconciliacao' | 'conclusao') =>
    void executar(async () => {
      try {
        await pedir('POST', `/contagens/${c.id}/${passo}`);
        await consultas.invalidateQueries();
      } finally {
        fechar();
      }
    });

  return (
    <>
      <Titulo key={c.id}>Contagem {c.numero}</Titulo>
      <Erro erro={erro} />
      {razao && <p className="aviso">{razao}</p>}
      <Dados
        linhas={[
          ['Armazém', nomeDe(c.armazem)],
          ['Estado', ESTADOS[c.estado]],
          ['Aberta em', diaEHora(c.abertaEm)],
          ['Observações', c.observacoes],
          ['Motivo do cancelamento', c.motivoCancelamento],
        ]}
      />
      {escondido && (
        <p className="aviso">
          Contagem cega: o servidor não manda o saldo do sistema enquanto se conta. Conte o que está no armazém.
        </p>
      )}
      {c.itens.length === 0 ? (
        <p role="status">Esta contagem ainda não tem produtos.</p>
      ) : (
        <div className="tabela">
          <table aria-label="Produtos a contar">
            <thead>
              <tr>
                <th scope="col">Código</th>
                <th scope="col">Produto</th>
                <th scope="col">Estado</th>
                {!escondido && <th scope="col">Saldo do sistema</th>}
                <th scope="col">Contado</th>
                {!escondido && <th scope="col">Diferença</th>}
                <th scope="col">Justificação</th>
                {(conta || justifica) && <th scope="col">Acções</th>}
              </tr>
            </thead>
            <tbody>
              {c.itens.map((item) => (
                <tr key={item.produto}>
                  <th scope="row">{item.sku}</th>
                  <td>{item.nome}</td>
                  <td>{ESTADOS_DO_ITEM[item.estado]}</td>
                  {!escondido && <td className="numero">{item.saldoSistema && emQuantidade(item.saldoSistema)}</td>}
                  <td className="numero">{item.contada && emQuantidade(item.contada)}</td>
                  {!escondido && <td className="numero">{item.diferenca && emDiferenca(item.diferenca)}</td>}
                  <td>{item.justificacao}</td>
                  {(conta || justifica) && (
                    <td>
                      {conta && (
                        <BotaoDeGravar
                          className="secundario"
                          razao={razao}
                          aria-label={`Contar ${item.nome}`}
                          onClick={() => setActo({ tipo: 'contar', produto: item.produto, nome: item.nome })}
                        >
                          Contar
                        </BotaoDeGravar>
                      )}{' '}
                      {justifica && item.estado !== 'PENDENTE' && (
                        <BotaoDeGravar
                          className="secundario"
                          razao={razao}
                          aria-label={`Justificar ${item.nome}`}
                          onClick={() => setActo({ tipo: 'justificar', produto: item.produto, nome: item.nome })}
                        >
                          Justificar
                        </BotaoDeGravar>
                      )}
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      <div className="accoes">
        {conta && pode('produtos:ver') && (
          <BotaoDeGravar className="secundario" razao={razao} onClick={() => setActo({ tipo: 'outro' })}>
            Contar outro produto
          </BotaoDeGravar>
        )}
        {emContagem && oferece('inventario:contagens:reconciliar') && (
          <BotaoDeGravar razao={razao} disabled={aDecorrer} data-foco="reconciliar" onClick={() => setActo({ tipo: 'reconciliar' })}>
            Reconciliar
          </BotaoDeGravar>
        )}
        {c.estado === 'RECONCILIADA' && oferece('inventario:contagens:concluir') && (
          <button type="button" disabled={aDecorrer} onClick={() => passar('conclusao')}>
            Concluir contagem
          </button>
        )}
        {emContagem && oferece('inventario:contagens:cancelar') && (
          <button type="button" className="secundario" onClick={() => setActo({ tipo: 'cancelar' })}>
            Cancelar contagem
          </button>
        )}
      </div>

      {acto?.tipo === 'outro' && (
        <EscolhaDeProduto
          escolher={(p) => p && setActo({ tipo: 'contar', produto: p.id, nome: p.nome })}
        />
      )}
      {emContagem && (acto?.tipo === 'contar' || acto?.tipo === 'justificar') && (
        <section key={`${acto.tipo} ${acto.produto}`} aria-label={acto.nome}>
          <SubTitulo focar>
            {acto.tipo === 'contar' ? 'Contar' : 'Justificar'} {acto.nome}
          </SubTitulo>
          {acto.tipo === 'contar' ? (
            <Contar contagem={c.id} produto={acto.produto} feito={feito} fechar={fechar} />
          ) : (
            <Formulario
              botao="Gravar justificação"
              indisponivel={razao}
              desistir={{ botao: 'Fechar', aoDesistir: fechar }}
              enviar={async (dados) => {
                await pedir('PUT', `/contagens/${c.id}/itens/${acto.produto}/justificacao`, {
                  justificacao: dados('justificacao').trim(),
                });
                await feito();
              }}
            >
              <Campo rotulo="Justificação" name="justificacao" maxLength={2000} ajuda="Aceita a diferença sem mexer no stock." />
            </Formulario>
          )}
        </section>
      )}
      {emContagem && acto?.tipo === 'reconciliar' && (
        <Confirmar
          titulo="Reconciliar esta contagem?"
          botao="Confirmar e reconciliar"
          aDecorrer={aDecorrer}
          confirmar={() => passar('reconciliacao')}
          voltar={() => mudarEFocar(fechar, '[data-foco="reconciliar"]')}
        >
          <p>As diferenças passam para o stock e não se pode voltar atrás.</p>
        </Confirmar>
      )}
      {emContagem && acto?.tipo === 'cancelar' && (
        <Formulario
          botao="Confirmar cancelamento"
          desistir={{ botao: 'Fechar', aoDesistir: fechar }}
          enviar={async (dados) => {
            await pedir('POST', `/contagens/${c.id}/cancelamento`, { motivo: dados('motivo').trim() });
            await feito();
          }}
        >
          <Campo rotulo="Motivo do cancelamento" name="motivo" maxLength={500} ajuda="Pelo menos 5 caracteres." />
        </Formulario>
      )}
    </>
  );
}

function Contar({
  contagem,
  produto,
  feito,
  fechar,
}: {
  contagem: string;
  produto: string;
  feito: () => Promise<void>;
  fechar: () => void;
}) {
  const pedir = usePedir();
  const operacao = useOperacao(`contagem ${contagem} ${produto}`);
  const razao = useIndisponivel('gravar', 'INVENTARIO');
  return (
    <Formulario
      botao="Registar contagem"
      indisponivel={razao}
      desistir={{ botao: 'Fechar', aoDesistir: fechar }}
      enviar={async (dados) => {
        const pedido = { id: operacao.id(), quantidade: decimalDe(dados, 'quantidade') };
        await operacao.fazer(() => pedir('PUT', `/contagens/${contagem}/itens/${produto}`, pedido));
        await feito();
      }}
    >
      <Campo rotulo="Quantidade contada" name="quantidade" inputMode="decimal" />
      <JaRegistada operacao={operacao} />
    </Formulario>
  );
}
