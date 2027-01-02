import { useState, type ReactNode } from 'react';
import { Campo, mudarEFocar } from './comum';
import { obrigatorio } from './compras';
import { useSessao } from './contexto';
import { emCentimos, emDinheiro, emQuantidade, quantidadeDigitada } from './dinheiro';
import { Escolher, Escolhido } from './Escolher';
import { opcionais, recusaDoCampo } from './formularios';
import { decimalDe } from './operacao';
import { Recusa, type Esquemas } from './servidor';

/** O que uma linha já traz quando o documento parte de outro. */
export interface LinhaInicial {
  produto?: string;
  descricao: string;
  unidadeMedida: string;
  quantidade: string;
}

/** As linhas de um documento novo. Os campos chamam-se como no contrato, para cada recusa encontrar o seu. */
export function useLinhas(iniciais: LinhaInicial[] = []) {
  const [linhas, setLinhas] = useState<{ chave: string; inicial?: LinhaInicial }[]>(() =>
    iniciais.length ? iniciais.map((inicial) => ({ chave: crypto.randomUUID(), inicial })) : [{ chave: crypto.randomUUID() }],
  );
  return {
    linhas,
    juntar: () => setLinhas([...linhas, { chave: crypto.randomUUID() }]),
    retirar: (chave: string) => setLinhas(linhas.filter((l) => l.chave !== chave)),
    /** Lê cada linha; `resto` junta o que só esse documento tem. */
    ler: <T,>(dados: (nome: string) => string, resto: (de: (campo: string) => string, comProduto: boolean) => T) =>
      linhas.map((_, i) => {
        const de = (campo: string) => `linhas[${i}].${campo}`;
        const descricao = obrigatorio(dados, de('descricao'), 'Indique a descrição.');
        const unidadeMedida = obrigatorio(dados, de('unidadeMedida'), 'Indique a unidade.');
        const quantidade = decimalDe(dados, de('quantidade'));
        if (!quantidade) throw recusaDoCampo(de('quantidade'), 'Indique a quantidade.');
        const produto = dados(de('produto'));
        return { ...(produto && { produto }), descricao, unidadeMedida, quantidade, ...resto(de, !!produto) };
      }),
  };
}

/** Um campo opcional de uma linha, só com o nome dele. */
export function opcionalDaLinha<N extends string>(dados: (nome: string) => string, de: (campo: string) => string, nome: N) {
  const valor = opcionais(dados, de(nome))[de(nome)];
  return (valor ? { [nome]: valor } : {}) as { [K in N]?: string };
}

/**
 * Uma estimativa do ecrã, sem IVA, para se rever o que se escreveu; o que fica no documento é o que o servidor calcula.
 * Arredonda-se como ele: a requisição soma linhas já arredondadas, e o pedido arredonda a soma de uma vez.
 */
export function totalEstimado(linhas: { quantidade: string; precoUnitario: string; desconto?: string }[], arredonda: 'por linha' | 'a soma') {
  // Quantidade a 4 casas vezes preço a 2: 6 casas.
  const aosCentimos = (valor: bigint) => (valor + 5_000n) / 10_000n;
  let soma = 0n;
  for (const l of linhas) {
    const [quantidade, preco, desconto] = [quantidadeDigitada(l.quantidade), emCentimos(l.precoUnitario), emCentimos(l.desconto ?? '0')];
    if (!quantidade || preco === undefined || desconto === undefined) return undefined;
    const liquido = quantidade * preco - desconto * 10_000n;
    if (liquido < 0n) return undefined;
    soma += arredonda === 'por linha' ? aosCentimos(liquido) * 10_000n : liquido;
  }
  return `${emDinheiro(aosCentimos(soma))} MT`;
}

export function Linhas({
  estado,
  campos,
}: {
  estado: ReturnType<typeof useLinhas>;
  /** O que cada linha tem a mais, com o nome de cada campo; o produto, quando foi aqui escolhido. */
  campos: (nome: (campo: string) => string, comProduto: boolean) => ReactNode;
}) {
  const { pode } = useSessao();
  return (
    <>
      {!pode('produtos:ver') && <p className="aviso">Não tem permissão para consultar produtos: descreva cada linha por palavras.</p>}
      {estado.linhas.map(({ chave, inicial }, i) => (
        <LinhaDeCompra
          key={chave}
          numero={i + 1}
          inicial={inicial}
          campos={campos}
          retirar={estado.linhas.length > 1 ? () => estado.retirar(chave) : undefined}
        />
      ))}
      <button type="button" className="secundario" disabled={estado.linhas.length >= 200} onClick={estado.juntar}>
        Juntar linha
      </button>
    </>
  );
}

function LinhaDeCompra({
  numero,
  inicial,
  campos,
  retirar,
}: {
  numero: number;
  inicial?: LinhaInicial;
  campos: (nome: (campo: string) => string, comProduto: boolean) => ReactNode;
  retirar?: () => void;
}) {
  const { pode } = useSessao();
  const [produto, setProduto] = useState<{ id: string; nome: string } | undefined>(
    inicial?.produto ? { id: inicial.produto, nome: inicial.descricao } : undefined,
  );
  // Só escolher um produto volta a preencher o nome e a unidade: tirá-lo deixa o que lá estiver, corrigido ou não.
  const [modelo, setModelo] = useState({ vez: 0, descricao: inicial?.descricao, unidadeMedida: inicial?.unidadeMedida });
  const nome = (campo: string) => `linhas[${numero - 1}].${campo}`;
  const escolher = (p: Esquemas['Produto']) =>
    mudarEFocar(() => {
      setProduto(p);
      setModelo({ vez: modelo.vez + 1, descricao: p.nome, unidadeMedida: p.unidadeMedida });
    }, `[name="${nome('descricao')}"]`);
  return (
    <fieldset>
      <legend>Linha {numero}</legend>
      <input type="hidden" name={nome('produto')} value={produto?.id ?? ''} />
      {produto ? (
        <Escolhido campo={nome('produto')} foco={nome('produto')} botao="Tirar o produto" mudar={() => setProduto(undefined)}>
          Produto: {produto.nome}
        </Escolhido>
      ) : (
        pode('produtos:ver') && (
          <Escolher<Esquemas['Produto']>
            rotulo="Pesquisar produto"
            foco={nome('produto')}
            campo={nome('produto')}
            caminho="/produtos"
            detalhe={(p) => p.sku}
            escolher={escolher}
          />
        )
      )}
      <Campo key={`d ${modelo.vez}`} rotulo="Descrição" name={nome('descricao')} maxLength={500} defaultValue={modelo.descricao} />
      <Campo key={`u ${modelo.vez}`} rotulo="Unidade" name={nome('unidadeMedida')} maxLength={30} defaultValue={modelo.unidadeMedida} />
      <Campo rotulo="Quantidade" name={nome('quantidade')} inputMode="decimal" defaultValue={inicial && emQuantidade(inicial.quantidade)} />
      {campos(nome, !!produto)}
      {retirar && (
        <button type="button" className="secundario" aria-label={`Retirar linha ${numero}`} onClick={retirar}>
          Retirar linha
        </button>
      )}
    </fieldset>
  );
}

/**
 * Quando só seguem algumas linhas do ecrã, o servidor conta-as pela ordem em que as recebeu: a recusa volta à linha
 * onde se escreveu. `posicoes` diz, para cada linha enviada, qual era no ecrã.
 */
export async function nasLinhasDoEcra<T>(posicoes: number[], pedido: () => Promise<T>) {
  try {
    return await pedido();
  } catch (erro) {
    if (!(erro instanceof Recusa)) throw erro;
    const campos = Object.entries(erro.campos).map(([campo, mensagem]) => [
      campo.replace(/^linhas\[(\d+)\]/, (tudo, i) => (posicoes[Number(i)] === undefined ? tudo : `linhas[${posicoes[Number(i)]}]`)),
      mensagem,
    ]);
    throw new Recusa(erro.estado, erro.codigo, Object.fromEntries(campos), erro.detalhes);
  }
}
