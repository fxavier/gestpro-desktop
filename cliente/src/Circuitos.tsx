import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useContext, useId, useState } from 'react';
import { BotaoDeGravar, Campo, ContextoCampos, Erro, Escolha, Espera, Formulario, Titulo, useAccao } from './comum';
import { Cabecalhos, obrigatorio, QUORUNS } from './compras';
import { useEmLeitura, useIndisponivel } from './consultas';
import { usePedir, useSessao } from './contexto';
import { emCentimos, emDinheiro } from './dinheiro';
import { recusaDoCampo } from './formularios';
import { decimalDe, JaRegistada, useOperacao } from './operacao';
import { SubTitulo } from './Registos';
import type { Esquemas } from './servidor';

type Circuito = Esquemas['Circuito'];
type Nivel = Circuito['niveis'][number];

const TIPOS: Record<Circuito['tipo'], string> = {
  REQUISICAO_COMPRA: 'Requisições de compra',
  PEDIDO_COMPRA: 'Pedidos de compra',
};

export function Circuitos() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { pode } = useSessao();
  const emLeitura = useEmLeitura('COMPRAS');
  const razao = useIndisponivel('gravar', 'COMPRAS');
  const { aDecorrer, erro, executar } = useAccao();
  const [aberto, setAberto] = useState<Circuito | 'novo'>();
  const [feito, setFeito] = useState('');
  const { data, error, refetch } = useQuery({
    queryKey: ['circuitos'],
    queryFn: () => pedir<Circuito[]>('GET', '/compras/circuitos'),
  });
  // Em Leitura só se consulta. A sessão pode ainda trazer a permissão de antes.
  const configura = pode('compras:configurar') && !emLeitura;
  const abrir = (qual: typeof aberto) => {
    setFeito('');
    setAberto(qual);
  };
  const terminar = async (mensagem: string) => {
    setAberto(undefined);
    setFeito(mensagem);
    await consultas.invalidateQueries();
  };
  return (
    <>
      <Titulo>Circuitos de aprovação</Titulo>
      <p>
        Com um circuito activo, uma requisição ou um pedido de compra só avança depois de aprovado nos níveis que incluem o seu
        valor. Sem ele, a requisição fica logo aprovada e o pedido confirma-se à mão. Mudar um circuito não mexe no que já está à
        espera de aprovação.
      </p>
      {feito && <p role="status">{feito}</p>}
      <Erro erro={erro} />
      {razao && <p className="aviso">{razao}</p>}
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : data.length === 0 ? (
        <p role="status">Ainda não há circuitos.</p>
      ) : (
        <div className="tabela">
          <table aria-label="Circuitos de aprovação">
            <Cabecalhos nomes={['Nome', 'Para aprovar', 'Níveis', 'Situação', ...(configura ? ['Acções'] : [])]} />
            <tbody>
              {data.map((c) => (
                <tr key={c.id}>
                  <th scope="row">{c.nome}</th>
                  <td>{TIPOS[c.tipo]}</td>
                  <td>
                    {c.niveis.map((n) => (
                      <div key={n.nivel}>
                        {n.nivel}. {n.nome}, de {emDinheiro(n.minimo)} a {emDinheiro(n.maximo)} MT; {QUORUNS[n.quorum].toLowerCase()}:{' '}
                        {n.aprovadores.map((a) => (a.podeAprovar ? a.nome : `${a.nome} (já não pode aprovar)`)).join(', ')}
                      </div>
                    ))}
                  </td>
                  <td>{c.activo ? 'Activo' : 'Desactivado'}</td>
                  {configura && (
                    <td>
                      <BotaoDeGravar className="secundario" razao={razao} aria-label={`Alterar ${c.nome}`} onClick={() => abrir(c)}>
                        Alterar
                      </BotaoDeGravar>{' '}
                      <BotaoDeGravar
                        className="secundario"
                        razao={razao}
                        disabled={aDecorrer}
                        aria-label={`${c.activo ? 'Desactivar' : 'Activar'} ${c.nome}`}
                        onClick={() => {
                          setFeito('');
                          void executar(async () => {
                            try {
                              await pedir('POST', `/compras/circuitos/${c.id}/activacao`, { activo: !c.activo });
                            } finally {
                              await consultas.invalidateQueries();
                            }
                          });
                        }}
                      >
                        {c.activo ? 'Desactivar' : 'Activar'}
                      </BotaoDeGravar>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {configura && !aberto && (
        <BotaoDeGravar razao={razao} onClick={() => abrir('novo')}>
          Novo circuito
        </BotaoDeGravar>
      )}
      {aberto && (
        <FormularioDoCircuito
          key={aberto === 'novo' ? aberto : aberto.id}
          circuito={aberto === 'novo' ? undefined : aberto}
          razao={razao}
          fechar={() => setAberto(undefined)}
          feito={terminar}
        />
      )}
    </>
  );
}

function FormularioDoCircuito({
  circuito,
  razao,
  fechar,
  feito,
}: {
  circuito?: Circuito;
  razao?: string;
  fechar: () => void;
  feito: (mensagem: string) => Promise<void>;
}) {
  const pedir = usePedir();
  const operacao = useOperacao('circuito');
  const pessoas = useQuery({
    queryKey: ['aprovadores'],
    queryFn: () => pedir<Esquemas['Aprovador'][]>('GET', '/compras/aprovadores'),
  });
  const [niveis, setNiveis] = useState<{ chave: string; nivel?: Nivel }[]>(() =>
    circuito ? circuito.niveis.map((nivel) => ({ chave: crypto.randomUUID(), nivel })) : [{ chave: crypto.randomUUID() }],
  );
  const titulo = circuito ? `Alterar ${circuito.nome}` : 'Novo circuito';
  return (
    <section aria-label={titulo}>
      <SubTitulo focar>{titulo}</SubTitulo>
      <Formulario
        botao={circuito ? 'Gravar alterações' : 'Criar circuito'}
        indisponivel={razao}
        desistir={{ botao: 'Fechar', aoDesistir: fechar }}
        enviar={async (dados, formulario) => {
          const pedido: Esquemas['DadosDoCircuito'] = {
            nome: obrigatorio(dados, 'nome', 'Indique o nome.'),
            activo: dados('activo') !== '',
            niveis: niveis.map((_, i) => lerNivel(dados, new FormData(formulario), i)),
          };
          if (circuito) {
            await pedir('PUT', `/compras/circuitos/${circuito.id}`, pedido);
            await feito('Circuito alterado.');
            return;
          }
          const novo = { ...pedido, id: operacao.id(), tipo: dados('tipo') as Circuito['tipo'] } satisfies Esquemas['NovoCircuito'];
          await operacao.fazer(() => pedir('POST', '/compras/circuitos', novo));
          await feito('Circuito criado.');
        }}
      >
        {circuito ? (
          <p>Para aprovar: {TIPOS[circuito.tipo]}.</p>
        ) : (
          <Escolha rotulo="Para aprovar" name="tipo">
            {Object.entries(TIPOS).map(([valor, nome]) => (
              <option key={valor} value={valor}>
                {nome}
              </option>
            ))}
          </Escolha>
        )}
        <Campo rotulo="Nome do circuito" name="nome" maxLength={100} defaultValue={circuito?.nome} />
        <label className="opcao">
          <input type="checkbox" name="activo" defaultChecked={circuito?.activo ?? true} />
          Activo. Só pode haver um por cada tipo de documento
        </label>
        {pessoas.error && <Espera erro={pessoas.error} repetir={pessoas.refetch} />}
        {niveis.map(({ chave, nivel }, i) => (
          <CamposDoNivel
            key={chave}
            indice={i}
            nivel={nivel}
            pessoas={pessoas.data}
            retirar={niveis.length > 1 ? () => setNiveis(niveis.filter((n) => n.chave !== chave)) : undefined}
          />
        ))}
        <button type="button" className="secundario" onClick={() => setNiveis([...niveis, { chave: crypto.randomUUID() }])}>
          Juntar nível
        </button>
        {!circuito && <JaRegistada operacao={operacao} />}
      </Formulario>
    </section>
  );
}

function lerNivel(dados: (nome: string) => string, formulario: FormData, i: number): Esquemas['NivelDoCircuito'] {
  const de = (campo: string) => `niveis[${i}].${campo}`;
  const nome = obrigatorio(dados, de('nome'), 'Indique o nome.');
  const minimo = decimalDe(dados, de('minimo'));
  if (!minimo) throw recusaDoCampo(de('minimo'), 'Indique o valor.');
  const maximo = decimalDe(dados, de('maximo'));
  if (!maximo) throw recusaDoCampo(de('maximo'), 'Indique o valor.');
  // O servidor recusa-o sem dizer o campo.
  const [desde, ate] = [emCentimos(minimo), emCentimos(maximo)];
  if (desde !== undefined && ate !== undefined && ate <= desde) throw recusaDoCampo(de('maximo'), 'Tem de ser maior do que o mínimo.');
  const aprovadores = formulario.getAll(de('aprovadores')).map(String);
  if (!aprovadores.length) throw recusaDoCampo(de('aprovadores'), 'Escolha pelo menos uma pessoa.');
  return { nivel: i + 1, nome, minimo, maximo, quorum: dados(de('quorum')) as Nivel['quorum'], aprovadores };
}

function CamposDoNivel({
  indice,
  nivel,
  pessoas,
  retirar,
}: {
  indice: number;
  nivel?: Nivel;
  pessoas?: Esquemas['Aprovador'][];
  retirar?: () => void;
}) {
  const id = useId();
  const nome = (campo: string) => `niveis[${indice}].${campo}`;
  const erro = useContext(ContextoCampos)[nome('aprovadores')];
  const saem = nivel?.aprovadores.filter((a) => !a.podeAprovar) ?? [];
  return (
    <fieldset>
      <legend>Nível {indice + 1}</legend>
      <Campo rotulo="Nome do nível" name={nome('nome')} maxLength={100} defaultValue={nivel?.nome} />
      <Campo rotulo="De (MT)" name={nome('minimo')} inputMode="decimal" defaultValue={nivel?.minimo.replace('.', ',')} ajuda="Incluído." />
      <Campo rotulo="Até (MT)" name={nome('maximo')} inputMode="decimal" defaultValue={nivel?.maximo.replace('.', ',')} ajuda="Incluído." />
      <Escolha rotulo="Quem tem de aprovar" name={nome('quorum')} defaultValue={nivel?.quorum}>
        {Object.entries(QUORUNS).map(([valor, texto]) => (
          <option key={valor} value={valor}>
            {texto}
          </option>
        ))}
      </Escolha>
      <fieldset aria-describedby={erro ? id : undefined}>
        <legend>Aprovadores</legend>
        {!pessoas ? (
          <p role="status">A carregar…</p>
        ) : pessoas.length === 0 ? (
          <p>Ninguém pode aprovar compras. Dê primeiro um papel com essa permissão a alguém.</p>
        ) : (
          pessoas.map((p) => (
            <label key={p.id} className="opcao">
              <input type="checkbox" name={nome('aprovadores')} value={p.id} defaultChecked={nivel?.aprovadores.some((a) => a.id === p.id)} />
              {p.nome}
            </label>
          ))
        )}
        {erro && (
          <small id={id} className="erro-campo">
            {erro}
          </small>
        )}
      </fieldset>
      {saem.map((a) => (
        <p key={a.id} className="aviso">
          {a.nome} já não pode aprovar compras: sai ao gravar.
        </p>
      ))}
      {retirar && (
        <button type="button" className="secundario" aria-label={`Retirar o nível ${indice + 1}`} onClick={retirar}>
          Retirar nível
        </button>
      )}
    </fieldset>
  );
}
