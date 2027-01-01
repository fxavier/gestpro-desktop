import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Erro, Escolha, Titulo, useAccao } from './comum';
import { useIndisponivel, useOferece } from './consultas';
import { usePedir } from './contexto';
import { Recusa, type Esquemas } from './servidor';

/** O que o contrato aceita. */
const MAXIMO = 5 * 1024 * 1024;

const TIPOS = {
  produtos: {
    nome: 'Produtos',
    caminho: '/produtos/importacao',
    permissao: 'produtos:criar',
    modulo: undefined,
    colunas:
      'codigo, nome, unidade, preco, iva (normal, reduzida ou isenta, ou a percentagem de hoje, como 16). Opcionais: categoria (cria-se se faltar), codigo de barras, stock minimo, controla stock.',
  },
  clientes: {
    nome: 'Clientes',
    caminho: '/clientes/importacao',
    permissao: 'clientes:criar',
    modulo: undefined,
    colunas:
      'nome, tipo (singular, empresa ou revendedor) e nuit. Opcionais: email, telefone, endereco, cidade, dias de pagamento, limite de credito.',
  },
  fornecedores: {
    nome: 'Fornecedores',
    caminho: '/fornecedores/importacao',
    permissao: 'fornecedores:criar',
    modulo: undefined,
    colunas:
      'codigo, nome, tipo (singular ou empresa) e nuit. Opcionais: email, telefone, endereco, cidade, dias de pagamento.',
  },
  stock: {
    nome: 'Stock inicial',
    caminho: '/stock/importacao',
    permissao: 'inventario:movimentar',
    modulo: 'INVENTARIO',
    colunas: 'codigo (do produto), armazem (código) e quantidade. Opcional: custo unitario.',
  },
} as const;

type Tipo = keyof typeof TIPOS;

export function Importacao() {
  const inventario = useOferece('INVENTARIO');
  const nucleo = useOferece();
  const tipos = (Object.keys(TIPOS) as Tipo[]).filter((t) =>
    (TIPOS[t].modulo ? inventario : nucleo)(TIPOS[t].permissao),
  );
  const [escolhido, setTipo] = useState<Tipo>();
  const tipo = escolhido ?? tipos[0];
  return (
    <>
      <Titulo>Importação</Titulo>
      {!tipo ? (
        <p>Não tem permissão para importar.</p>
      ) : (
        <>
          <Escolha rotulo="O que importar" value={tipo} onChange={(e) => setTipo(e.target.value as Tipo)}>
            {tipos.map((t) => (
              <option key={t} value={t}>
                {TIPOS[t].nome}
              </option>
            ))}
          </Escolha>
          {/* Outro tipo, outro ficheiro: a simulação anterior não serve. */}
          <DeUmTipo key={tipo} tipo={tipo} />
        </>
      )}
    </>
  );
}

const contar = (n: number, nome: string) => `${n} ${nome}${n === 1 ? '' : 's'}`;

const emBase64 = (ficheiro: File) =>
  new Promise<string>((resolver, rejeitar) => {
    const leitor = new FileReader();
    leitor.onload = () => resolver(String(leitor.result).replace(/^[^,]*,/, ''));
    leitor.onerror = () => rejeitar(leitor.error ?? new Error('Não foi possível ler o ficheiro.'));
    leitor.readAsDataURL(ficheiro);
  });

function DeUmTipo({ tipo }: { tipo: Tipo }) {
  const { caminho, colunas, modulo } = TIPOS[tipo];
  const pedir = usePedir();
  const consultas = useQueryClient();
  const razao = useIndisponivel('gravar', modulo);
  const idRazao = useId();
  const { aDecorrer, erro, executar } = useAccao();
  const [ficheiro, setFicheiro] = useState<{ nomeFicheiro: string; conteudo: string }>();
  const [resultado, setResultado] = useState<Esquemas['ResultadoDaImportacao'] & { simulado: boolean }>();

  const enviar = (simular: boolean) =>
    void executar(async () => {
      setResultado(undefined);
      const recebido = await pedir<Esquemas['ResultadoDaImportacao']>('POST', caminho, { ...ficheiro, simular });
      setResultado({ ...recebido, simulado: simular });
      if (!simular) await consultas.invalidateQueries();
    });

  const semErros = resultado?.erros.length === 0;
  return (
    <>
      <p>A primeira linha do ficheiro é o cabeçalho. Colunas: {colunas}</p>
      {tipo === 'stock' && <p className="aviso">O custo unitário guarda-se e ainda não entra na contabilidade.</p>}
      <p>É tudo ou nada: com um só erro, nada se grava. Primeiro simule.</p>
      <Erro erro={erro} />
      <label className="ficheiro">
        <span>Escolher ficheiro CSV ou XLSX</span>
        <input
          type="file"
          accept=".csv,.xlsx"
          disabled={aDecorrer}
          onChange={(e) => {
            const campo = e.currentTarget;
            const escolhido = campo.files?.[0];
            if (!escolhido) return;
            setFicheiro(undefined);
            setResultado(undefined);
            void executar(async () => {
              // Sem isto, escolher outra vez o mesmo ficheiro, já corrigido, não faria nada.
              campo.value = '';
              if (escolhido.size > MAXIMO) throw new Recusa(422, 'FICHEIRO_ILEGIVEL');
              setFicheiro({ nomeFicheiro: escolhido.name, conteudo: await emBase64(escolhido) });
            });
          }}
        />
      </label>
      {ficheiro && (
        <>
          <p>Ficheiro: {ficheiro.nomeFicheiro}</p>
          {razao && (
            <p id={idRazao} className="aviso">
              {razao}
            </p>
          )}
          <div className="accoes">
            <button
              type="button"
              className="secundario"
              disabled={aDecorrer || !!razao}
              aria-describedby={razao ? idRazao : undefined}
              onClick={() => enviar(true)}
            >
              Simular
            </button>
            {resultado?.simulado && semErros && resultado.linhas > 0 && (
              <button type="button" disabled={aDecorrer || !!razao} onClick={() => enviar(false)}>
                Gravar {contar(resultado.linhas, 'linha')}
              </button>
            )}
          </div>
        </>
      )}
      {resultado && (
        <p role="status">
          {!semErros
            ? `${contar(resultado.linhas, 'linha')} ${resultado.linhas === 1 ? 'lida' : 'lidas'}, ${contar(resultado.erros.length, 'erro')}. Nada foi gravado: corrija o ficheiro e escolha-o de novo.`
            : resultado.simulado
              ? `Simulação sem erros: ${contar(resultado.linhas, 'linha')}. Ainda nada foi gravado.`
              : `Importação feita: ${contar(resultado.gravadas, 'linha')} ${resultado.gravadas === 1 ? 'gravada' : 'gravadas'}.`}
        </p>
      )}
      {resultado && !semErros && (
        <div className="tabela">
          <table aria-label="Erros por linha">
            <thead>
              <tr>
                <th scope="col">Linha</th>
                <th scope="col">Coluna</th>
                <th scope="col">Erro</th>
              </tr>
            </thead>
            <tbody>
              {resultado.erros.map((e, i) => (
                <tr key={i}>
                  <th scope="row">{e.linha}</th>
                  <td>{e.coluna}</td>
                  <td>{e.mensagem}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}
