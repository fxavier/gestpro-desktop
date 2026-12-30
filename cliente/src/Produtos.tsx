import { Campo, Escolha, Espera } from './comum';
import { useTaxas } from './consultas';
import { decimalDigitado, emDinheiro, emPercentagem } from './dinheiro';
import { Registos } from './Registos';
import type { Esquemas } from './servidor';

export function Produtos() {
  const { taxas, erro, repetir } = useTaxas();
  return (
    <>
      {erro && <Espera erro={erro} repetir={repetir} />}
      <Registos<Esquemas['Produto']>
        titulo="Produtos"
        singular="produto"
        caminho="/produtos"
        permissoes={{ criar: 'produtos:criar', editar: 'produtos:editar', activacao: 'produtos:editar' }}
        colunas={[
          ['Código', (p) => p.sku],
          ['Nome', (p) => p.nome],
          ['Unidade', (p) => p.unidadeMedida],
          ['Preço (MT)', (p) => emDinheiro(p.precoVenda)],
          ['IVA', (p) => emPercentagem(p.taxaIva)],
        ]}
        corpo={(dados) => ({
          sku: dados('sku').trim(),
          nome: dados('nome').trim(),
          unidadeMedida: dados('unidadeMedida').trim(),
          precoVenda: decimalDigitado(dados('precoVenda')),
          taxaIva: dados('taxaIva'),
        })}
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
            {/* A chave repõe a escolha quando as taxas chegam depois do formulário. */}
            <Escolha key={taxas.length} rotulo="Taxa de IVA" name="taxaIva" defaultValue={p?.taxaIva ?? taxas[0]}>
              {comTaxa(taxas, p?.taxaIva).map((taxa) => (
                <option key={taxa} value={taxa}>
                  {emPercentagem(taxa)}
                </option>
              ))}
            </Escolha>
          </>
        )}
      />
    </>
  );
}

/** A taxa de um produto antigo pode já não vigorar: mostra-se na mesma, e o servidor decide. */
export const comTaxa = (taxas: string[], actual?: string) =>
  actual && !taxas.includes(actual) ? [...taxas, actual] : taxas;
