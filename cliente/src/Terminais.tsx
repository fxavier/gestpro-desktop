import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Campo, Escolha, Espera, Formulario } from './comum';
import { useIndisponivel, useModulos, useOferece } from './consultas';
import { usePedir, useSessao } from './contexto';
import { useArmazens } from './Escolhas';
import { Registos, SubTitulo } from './Registos';
import { Recusa, type Esquemas } from './servidor';

type Terminal = Esquemas['TerminalPos'];

export function Terminais() {
  const pedir = usePedir();
  const { pode } = useSessao();
  const { data: postos } = useQuery({
    queryKey: ['postos'],
    queryFn: () => pedir<Esquemas['Postos']>('GET', '/postos'),
    enabled: pode('core_tenancy:ver'),
  });
  const pos = useModulos().data?.find((m) => m.codigo === 'VENDAS_POS')?.estado;
  const oferece = useOferece('VENDAS_POS');
  const comArmazem = (pos === 'ACTIVO' || pos === 'LEITURA') && oferece('pos:configurar');
  const [armazemDe, setArmazemDe] = useState<Terminal>();

  const onde = (t: Terminal) => {
    if (t.destePosto) return 'Este computador';
    if (!t.posto) return 'Nenhum Posto';
    const posto = postos?.itens.find((p) => p.id === t.posto);
    return posto ? `${posto.nome}${posto.activo ? '' : ' (desactivado)'}` : 'Outro computador';
  };

  return (
    <>
      <Registos<Terminal>
        titulo="Terminais POS"
        singular="Terminal POS"
        caminho="/terminais-pos"
        modulo="CAIXA"
        lista={{ pesquisavel: false }}
        permissoes={{ criar: 'caixa:configurar', editar: 'caixa:configurar', activacao: 'caixa:configurar' }}
        colunas={[
          ['Código', (t) => t.codigo],
          ['Nome', (t) => t.nome],
          ['Funciona em', onde],
          ['Caixa', (t) => (t.caixaAberto ? 'Aberto' : 'Fechado')],
        ]}
        acoes={
          comArmazem
            ? (t) => (
                <button
                  type="button"
                  className="secundario"
                  aria-label={`Armazém de ${t.nome}`}
                  onClick={() => setArmazemDe(t)}
                >
                  Armazém
                </button>
              )
            : undefined
        }
        corpo={(dados) => ({ codigo: dados('codigo').trim(), nome: dados('nome').trim() })}
        campos={(t) => (
          <>
            <Campo rotulo="Código" name="codigo" defaultValue={t?.codigo} maxLength={20} />
            <Campo rotulo="Nome" name="nome" defaultValue={t?.nome} maxLength={100} />
          </>
        )}
      />
      {armazemDe && <ArmazemDoTerminal key={armazemDe.id} terminal={armazemDe} />}
    </>
  );
}

function ArmazemDoTerminal({ terminal }: { terminal: Terminal }) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const razao = useIndisponivel('gravar', 'VENDAS_POS');
  const { activos, erro, repetir } = useArmazens();
  const [feito, setFeito] = useState(false);
  const caminho = `/pos/terminais/${terminal.id}/armazem`;
  const {
    data: actual,
    error,
    refetch,
  } = useQuery({
    queryKey: [caminho],
    queryFn: async () => {
      try {
        return (await pedir<Esquemas['ArmazemDoTerminal']>('GET', caminho)).armazem;
      } catch (falha) {
        if (falha instanceof Recusa && falha.codigo === 'NAO_ENCONTRADO') return '';
        throw falha;
      }
    },
  });
  const titulo = `Armazém de ${terminal.nome}`;
  return (
    <section aria-label={titulo}>
      <SubTitulo focar>{titulo}</SubTitulo>
      {feito && <p role="status">Armazém gravado.</p>}
      {erro ? (
        <Espera erro={erro} repetir={repetir} />
      ) : actual === undefined ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          {actual === '' && <p>Ainda não se disse de que armazém vende.</p>}
          <Formulario
            botao="Gravar o armazém"
            indisponivel={razao}
            enviar={async (dados) => {
              setFeito(false);
              await pedir('PUT', caminho, { armazem: dados('armazem') } satisfies Esquemas['ArmazemDoTerminal']);
              await consultas.invalidateQueries();
              setFeito(true);
            }}
          >
            <Escolha key={`${actual} ${activos.length}`} rotulo="Vende do armazém" name="armazem" defaultValue={actual || activos[0]?.id}>
              {activos.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.nome}
                </option>
              ))}
            </Escolha>
          </Formulario>
        </>
      )}
    </section>
  );
}
