import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { Campo, Escolha, Espera } from './comum';
import { useTaxas } from './consultas';
import { usePedir } from './contexto';
import { decimalDigitado, emDinheiro, emPercentagem, emQuantidade, PEDE_A_VIRGULA, pontoAmbiguo } from './dinheiro';
import { CATEGORIAS_IVA, ORDEM_IVA, rotuloDaCategoria } from './iva';
import { diaMais } from './maputo';
import { opcionais, recusaDoCampo } from './formularios';
import { Registos } from './Registos';
import type { Esquemas } from './servidor';

export function Produtos() {
  const { taxas, erro, repetir } = useTaxas();
  const hoje = diaMais(new Date().toISOString(), 0);
  const pedir = usePedir();
  const lidas = useQuery({ queryKey: ['categorias'], queryFn: () => pedir<Esquemas['Categorias']>('GET', '/categorias') });
  const categorias = lidas.data?.itens ?? [];
  return (
    <>
      {erro && <Espera erro={erro} repetir={repetir} />}
      {lidas.error && <Espera erro={lidas.error} repetir={lidas.refetch} />}
      <Registos<Esquemas['Produto']>
        titulo="Produtos"
        singular="produto"
        nota={
          <p>
            <Link to="/categorias">Ver as categorias</Link>
          </p>
        }
        caminho="/produtos"
        permissoes={{ criar: 'produtos:criar', editar: 'produtos:editar', activacao: 'produtos:editar' }}
        colunas={[
          ['Código', (p) => p.sku],
          ['Nome', (p) => p.nome],
          ['Unidade', (p) => p.unidadeMedida],
          ['Preço (MT)', (p) => emDinheiro(p.precoVenda)],
          ['IVA', (p) => (p.taxaIva === undefined ? 'Sem taxa em vigor' : emPercentagem(p.taxaIva))],
          ['Categoria', (p) => categorias.find((c) => c.id === p.categoria)?.nome],
          ['Código de barras', (p) => p.codigoBarras],
          ['Stock mínimo', (p) => (p.controlaStock ? emQuantidade(p.stockMinimo) : 'Não controla')],
        ]}
        // O servidor substitui tudo: um campo que não siga fica apagado.
        corpo={(dados) => {
          const minimo = dados('stockMinimo').trim();
          if (pontoAmbiguo(minimo)) throw recusaDoCampo('stockMinimo', PEDE_A_VIRGULA);
          return {
            sku: dados('sku').trim(),
            nome: dados('nome').trim(),
            unidadeMedida: dados('unidadeMedida').trim(),
            precoVenda: decimalDigitado(dados('precoVenda')),
            categoriaIva: dados('categoriaIva'),
            ...opcionais(dados, 'categoria', 'codigoBarras'),
            ...(minimo && { stockMinimo: decimalDigitado(minimo) }),
            controlaStock: dados('controlaStock') === 'sim',
          };
        }}
        campos={(p) => (
          <>
            <Campo rotulo="Código (SKU)" name="sku" defaultValue={p?.sku} maxLength={50} />
            <Campo rotulo="Nome" name="nome" defaultValue={p?.nome} maxLength={200} />
            <Campo rotulo="Unidade" name="unidadeMedida" defaultValue={p?.unidadeMedida ?? 'un'} maxLength={20} />
            <Campo
              rotulo="Preço de venda (MT)"
              name="precoVenda"
              inputMode="decimal"
              defaultValue={p?.precoVenda.replace('.', ',')}
            />
            <Escolha rotulo="Categoria de IVA" name="categoriaIva" defaultValue={p?.categoriaIva ?? ORDEM_IVA[0]}>
              {ORDEM_IVA.map((categoria) => (
                <option key={categoria} value={categoria}>
                  {taxas ? rotuloDaCategoria(taxas.iva, categoria, hoje) : CATEGORIAS_IVA[categoria]}
                </option>
              ))}
            </Escolha>
            {/* A actual tem sempre lugar, e o mesmo: se saísse da lista ao chegarem as categorias, a escolha perdia-se. */}
            <Escolha rotulo="Categoria" name="categoria" defaultValue={p?.categoria ?? ''}>
              <option value="">Sem categoria</option>
              {p?.categoria && <option value={p.categoria}>{nomeDe(categorias.find((c) => c.id === p.categoria))}</option>}
              {categorias
                .filter((c) => c.activa && c.id !== p?.categoria)
                .map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.nome}
                  </option>
                ))}
            </Escolha>
            <Campo rotulo="Código de barras" name="codigoBarras" defaultValue={p?.codigoBarras} maxLength={50} />
            <Escolha rotulo="Controla stock" name="controlaStock" defaultValue={p?.controlaStock === false ? 'nao' : 'sim'}>
              <option value="sim">Sim</option>
              <option value="nao">Não, é um serviço</option>
            </Escolha>
            <Campo
              rotulo="Stock mínimo"
              name="stockMinimo"
              inputMode="decimal"
              defaultValue={p && emQuantidade(p.stockMinimo)}
            />
          </>
        )}
      />
    </>
  );
}

const nomeDe = (categoria?: Esquemas['Categoria']) =>
  categoria ? `${categoria.nome}${categoria.activa ? '' : ' (desactivada)'}` : 'A actual';
