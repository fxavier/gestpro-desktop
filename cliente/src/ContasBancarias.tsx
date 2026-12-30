import { Campo, Escolha } from './comum';
import { Registos } from './Registos';
import type { Esquemas } from './servidor';

export const TIPOS_DE_CONTA: Record<Esquemas['ContaBancaria']['tipo'], string> = {
  BANCO: 'Banco',
  CARTEIRA_MOVEL: 'Carteira móvel',
};

export function ContasBancarias() {
  return (
    <Registos<Esquemas['ContaBancaria']>
      titulo="Contas bancárias"
      singular="conta bancária"
      novo="Nova"
      caminho="/contas-bancarias"
      lista={{ pesquisavel: false }}
      permissoes={{
        criar: 'financas:banca:contas:escrita',
        editar: 'financas:banca:contas:escrita',
        activacao: 'financas:banca:contas:escrita',
      }}
      colunas={[
        ['Nome', (c) => c.nome],
        ['Tipo', (c) => TIPOS_DE_CONTA[c.tipo]],
        ['Conta do plano', (c) => c.conta],
      ]}
      corpo={(dados) => ({ nome: dados('nome').trim(), tipo: dados('tipo'), conta: dados('conta').trim() })}
      campos={(c) => (
        <>
          <Campo rotulo="Nome" name="nome" defaultValue={c?.nome} maxLength={100} />
          <Escolha rotulo="Tipo" name="tipo" defaultValue={c?.tipo ?? 'BANCO'}>
            {Object.entries(TIPOS_DE_CONTA).map(([tipo, nome]) => (
              <option key={tipo} value={tipo}>
                {nome}
              </option>
            ))}
          </Escolha>
          <Campo
            rotulo="Conta do plano"
            name="conta"
            inputMode="numeric"
            defaultValue={c?.conta}
            maxLength={10}
            ajuda="Uma conta de depósitos (12) que aceite lançamentos."
          />
        </>
      )}
    />
  );
}
