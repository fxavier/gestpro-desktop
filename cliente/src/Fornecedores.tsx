import { Campo, Escolha } from './comum';
import { opcionais, recusaDoCampo } from './formularios';
import { Registos } from './Registos';
import type { Esquemas } from './servidor';

export function Fornecedores() {
  return (
    <Registos<Esquemas['Fornecedor']>
      titulo="Fornecedores"
      singular="fornecedor"
      comMotivo
      caminho="/fornecedores"
      permissoes={{ criar: 'fornecedores:criar', editar: 'fornecedores:editar', activacao: 'fornecedores:arquivar' }}
      colunas={[
        ['Nome', (f) => f.nome],
        ['Código', (f) => f.codigo],
        ['NUIT', (f) => f.nuit],
        ['Cidade', (f) => f.cidade],
      ]}
      corpo={(dados) => {
        const dias = dados('diasPagamento').trim();
        if (!/^\d+$/.test(dias) || Number(dias) > 365) {
          throw recusaDoCampo('diasPagamento', 'Um número inteiro de 0 a 365.');
        }
        return {
          codigo: dados('codigo').trim(),
          nome: dados('nome').trim(),
          tipo: dados('tipo'),
          nuit: dados('nuit').trim(),
          diasPagamento: Number(dias),
          ...opcionais(dados, 'email', 'telefone', 'endereco', 'cidade'),
        };
      }}
      campos={(f) => (
        <>
          <Campo rotulo="Código" name="codigo" defaultValue={f?.codigo} maxLength={20} />
          <Campo rotulo="Nome" name="nome" defaultValue={f?.nome} maxLength={200} />
          <Escolha rotulo="Tipo" name="tipo" defaultValue={f?.tipo ?? 'JURIDICA'}>
            <option value="JURIDICA">Pessoa colectiva</option>
            <option value="FISICA">Pessoa singular</option>
          </Escolha>
          <Campo rotulo="NUIT" name="nuit" defaultValue={f?.nuit} inputMode="numeric" ajuda="9 algarismos" />
          <Campo rotulo="E-mail" name="email" type="email" defaultValue={f?.email} maxLength={200} />
          <Campo rotulo="Telefone" name="telefone" type="tel" defaultValue={f?.telefone} maxLength={20} />
          <Campo rotulo="Endereço" name="endereco" defaultValue={f?.endereco} maxLength={200} />
          <Campo rotulo="Cidade" name="cidade" defaultValue={f?.cidade} maxLength={100} />
          <Campo
            rotulo="Dias para pagamento"
            name="diasPagamento"
            inputMode="numeric"
            defaultValue={f?.diasPagamento ?? 30}
          />
        </>
      )}
    />
  );
}
