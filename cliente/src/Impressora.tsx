import { useQuery, useQueryClient } from '@tanstack/react-query';
import { createContext, useContext, useEffect, useState } from 'react';
import { aviso, Campo, Erro, Escolha, Espera, Formulario, mudarEFocar, Titulo, useAccao } from './comum';
import { ContextoTaloes, Papel } from './Impressao';
import type { EstadoImpressora, Impressora, ImpressoraNativa } from './ligacao/contrato';

/** A impressora é deste computador: fala-se com a ligação nativa, não com o servidor. */
export const ContextoImpressora = createContext<ImpressoraNativa | null>(null);

export function useImpressoraNativa() {
  const nativa = useContext(ContextoImpressora);
  if (!nativa) throw new Error('Falta o ContextoImpressora');
  return nativa;
}

const ESTADOS: Record<EstadoImpressora, string> = {
  PRONTA: 'Pronta',
  SEM_PAPEL: 'Sem papel',
  TAMPA_ABERTA: 'Tampa aberta',
  INACESSIVEL: 'Não responde',
  DESCONHECIDO: 'Desconhecido',
};

/** O número habitual de cada página em `ESC t`; há impressoras que usam outro. */
const PAGINAS: Record<Impressora['paginaDeCodigo']['nome'], number> = {
  'windows-1252': 16,
  IBM00858: 19,
  IBM860: 3,
  IBM850: 2,
};

function inteiro(texto: string, minimo: number, maximo: number, mensagem: string) {
  const numero = Number(texto);
  if (!/^\d+$/.test(texto) || numero < minimo || numero > maximo) throw aviso(mensagem);
  return numero;
}

const descricaoDe = ({ ligacao, colunas, paginaDeCodigo }: Impressora) =>
  `${ligacao.tipo === 'REDE' ? `Rede ${ligacao.endereco}:${ligacao.porta}` : `Fila ${ligacao.nome}`}, ${colunas} colunas, ${paginaDeCodigo.nome} (${paginaDeCodigo.numero})`;

export function ImpressoraDoPosto() {
  const nativa = useImpressoraNativa();
  const { data, error, refetch } = useQuery({ queryKey: ['impressora'], queryFn: () => nativa.obterImpressora() });
  return (
    <>
      <Titulo>Impressora deste computador</Titulo>
      {data === undefined ? <Espera erro={error} repetir={refetch} /> : <Escolhida nativa={nativa} guardada={data} />}
    </>
  );
}

function Escolhida({ nativa, guardada }: { nativa: ImpressoraNativa; guardada: Impressora | null }) {
  const consultas = useQueryClient();
  const [tipo, setTipo] = useState(guardada?.ligacao.tipo ?? 'REDE');
  const [pagina, setPagina] = useState(guardada?.paginaDeCodigo ?? { nome: 'windows-1252' as const, numero: 16 });
  const [numero, setNumero] = useState(String(pagina.numero));
  const [feito, setFeito] = useState(false);
  const { aDecorrer, erro, executar } = useAccao();
  const rede = guardada?.ligacao.tipo === 'REDE' ? guardada.ligacao : undefined;
  const taloes = useContext(ContextoTaloes);
  useEffect(() => {
    if (guardada) taloes.comImpressora();
  }, [taloes, guardada]);

  const reler = () => consultas.invalidateQueries({ queryKey: ['impressora'] });

  return (
    <>
      {guardada ? <p>{descricaoDe(guardada)}</p> : <p>Nenhuma impressora escolhida.</p>}
      {guardada && <Estado nativa={nativa} />}
      {guardada && <Papel key={JSON.stringify(guardada)} caminho="/impressoes/prova" rotulo="Imprimir folha de teste" />}
      {feito && <p role="status">Impressora guardada.</p>}
      <Erro erro={erro} />
      <Formulario
        botao="Guardar a impressora"
        enviar={async (dados) => {
          setFeito(false);
          let ligacao: Impressora['ligacao'];
          if (tipo === 'REDE') {
            const porta = inteiro(dados('porta').trim(), 1, 65535, 'A porta vai de 1 a 65535.');
            ligacao = { tipo, endereco: dados('endereco').trim(), porta };
          } else {
            if (!dados('fila')) throw aviso('Escolha a fila.');
            ligacao = { tipo, nome: dados('fila') };
          }
          await nativa.definirImpressora({
            ligacao,
            colunas: Number(dados('colunas')) as Impressora['colunas'],
            paginaDeCodigo: {
              nome: pagina.nome,
              numero: inteiro(numero.trim(), 0, 255, 'O número da página de código vai de 0 a 255.'),
            },
          });
          setFeito(true);
          await reler();
        }}
      >
        <fieldset>
          <legend>Ligação</legend>
          {(['REDE', 'FILA'] as const).map((opcao) => (
            <label key={opcao}>
              <input type="radio" name="tipo" checked={tipo === opcao} onChange={() => setTipo(opcao)} />{' '}
              {opcao === 'REDE' ? 'Pela rede' : 'Fila do sistema'}
            </label>
          ))}
        </fieldset>
        {tipo === 'REDE' ? (
          <>
            <Campo rotulo="Endereço da impressora" name="endereco" defaultValue={rede?.endereco} ajuda="Um nome ou um IP" />
            <Campo rotulo="Porta" name="porta" inputMode="numeric" defaultValue={rede?.porta ?? 9100} />
            <p>
              Um talão fica «impressa» quando a impressora confirma. Sem resposta dela fica «enviada, sem confirmação»:
              veja o papel.
            </p>
          </>
        ) : (
          <>
            <Filas nativa={nativa} escolhida={guardada?.ligacao.tipo === 'FILA' ? guardada.ligacao.nome : ''} />
            <p>
              Numa fila do sistema fica sempre «enviada, sem confirmação»: a fila só diz que aceitou. Veja o papel.
            </p>
          </>
        )}
        <Escolha rotulo="Colunas" name="colunas" defaultValue={guardada?.colunas ?? 48}>
          <option value="32">32</option>
          <option value="42">42</option>
          <option value="48">48</option>
        </Escolha>
        <Escolha
          rotulo="Página de código"
          value={pagina.nome}
          onChange={(evento) => {
            const nome = evento.target.value as Impressora['paginaDeCodigo']['nome'];
            setPagina({ nome, numero: PAGINAS[nome] });
            setNumero(String(PAGINAS[nome]));
          }}
        >
          {Object.keys(PAGINAS).map((nome) => (
            <option key={nome}>{nome}</option>
          ))}
        </Escolha>
        <Campo
          rotulo="Número da página de código"
          inputMode="numeric"
          value={numero}
          onChange={(evento) => setNumero(evento.target.value)}
          ajuda="Mude se os acentos saírem trocados; o manual da impressora diz o número."
        />
      </Formulario>
      {guardada && (
        <button
          type="button"
          className="secundario"
          disabled={aDecorrer}
          onClick={() =>
            void executar(async () => {
              setFeito(false);
              await nativa.definirImpressora(null);
              await reler();
              // O botão desaparece: o foco não pode ir com ele.
              mudarEFocar(() => {}, 'input[name=tipo]:checked');
            })
          }
        >
          Esquecer a impressora
        </button>
      )}
    </>
  );
}

function Estado({ nativa }: { nativa: ImpressoraNativa }) {
  const { data, error, isFetching, refetch } = useQuery({
    queryKey: ['impressora', 'estado'],
    queryFn: () => nativa.estadoImpressora(),
  });
  return (
    <>
      {!data || isFetching ? (
        <Espera erro={isFetching ? null : error} repetir={refetch} />
      ) : (
        <p role="status">Estado: {ESTADOS[data]}</p>
      )}
      <button type="button" className="secundario" onClick={() => void refetch()}>
        Ver o estado outra vez
      </button>
    </>
  );
}

function Filas({ nativa, escolhida }: { nativa: ImpressoraNativa; escolhida: string }) {
  const { data, error, refetch } = useQuery({
    queryKey: ['impressora', 'filas'],
    queryFn: () => nativa.listarImpressoras(),
  });
  if (!data) return <Espera erro={error} repetir={refetch} />;
  if (!data.length) return <p>Não há filas de impressão neste computador.</p>;
  return (
    <Escolha rotulo="Fila" name="fila" defaultValue={escolhida}>
      <option value="">—</option>
      {data.map((fila) => (
        <option key={fila}>{fila}</option>
      ))}
    </Escolha>
  );
}
