import { Campo, Escolha } from './comum';
import { opcionais, recusaDoCampo } from './formularios';
import { Registos } from './Registos';
import type { Esquemas } from './servidor';

const TIPOS: Record<Esquemas['Cliente']['tipo'], string> = {
  FISICA: 'Pessoa singular',
  JURIDICA: 'Pessoa colectiva',
  REVENDEDOR: 'Revendedor',
};

export function Clientes() {
  return (
    <Registos<Esquemas['Cliente']>
      titulo="Clientes"
      singular="cliente"
      caminho="/clientes"
      permissoes={{ criar: 'clientes:criar', editar: 'clientes:editar', activacao: 'clientes:desativar' }}
      colunas={[
        ['Nome', (c) => c.nome],
        ['Código', (c) => c.codigo],
        ['NUIT', (c) => c.nuit],
        ['Cidade', (c) => c.cidade],
      ]}
      corpo={(dados) => {
        const dias = dados('diasPagamento').trim();
        if (!/^\d+$/.test(dias) || Number(dias) > 365) {
          throw recusaDoCampo('diasPagamento', 'Um número inteiro de 0 a 365.');
        }
        return {
          nome: dados('nome').trim(),
          tipo: dados('tipo'),
          nuit: dados('nuit').trim(),
          diasPagamento: Number(dias),
          ...opcionais(dados, 'email', 'telefone', 'endereco', 'cidade'),
        };
      }}
      campos={(c) => (
        <>
          <Campo rotulo="Nome" name="nome" defaultValue={c?.nome} maxLength={200} />
          <Escolha rotulo="Tipo" name="tipo" defaultValue={c?.tipo ?? 'FISICA'}>
            {Object.entries(TIPOS).map(([tipo, nome]) => (
              <option key={tipo} value={tipo}>
                {nome}
              </option>
            ))}
          </Escolha>
          <Campo rotulo="NUIT" name="nuit" defaultValue={c?.nuit} inputMode="numeric" ajuda="9 algarismos" />
          <Campo rotulo="E-mail" name="email" type="email" defaultValue={c?.email} maxLength={200} />
          <Campo rotulo="Telefone" name="telefone" type="tel" defaultValue={c?.telefone} maxLength={20} />
          <Campo rotulo="Endereço" name="endereco" defaultValue={c?.endereco} maxLength={200} />
          <Campo rotulo="Cidade" name="cidade" defaultValue={c?.cidade} maxLength={100} />
          <Campo
            rotulo="Dias para pagamento"
            name="diasPagamento"
            inputMode="numeric"
            defaultValue={c?.diasPagamento ?? 30}
          />
        </>
      )}
    />
  );
}
