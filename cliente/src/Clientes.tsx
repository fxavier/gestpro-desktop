import { Link } from '@tanstack/react-router';
import { Campo, Escolha } from './comum';
import { useEmLeitura, useModulos } from './consultas';
import { useSessao } from './contexto';
import { com2Casas, emDinheiro } from './dinheiro';
import { decimalDe } from './operacao';
import { opcionais, recusaDoCampo } from './formularios';
import { Registos } from './Registos';
import type { Esquemas } from './servidor';

const TIPOS: Record<Esquemas['Cliente']['tipo'], string> = {
  FISICA: 'Pessoa singular',
  JURIDICA: 'Pessoa colectiva',
  REVENDEDOR: 'Revendedor',
};

export function Clientes() {
  const { pode } = useSessao();
  const emLeitura = useEmLeitura('FATURACAO');
  const activa = useModulos().data?.find((m) => m.codigo === 'FATURACAO')?.estado === 'ACTIVO';
  const comConta = (activa || emLeitura) && pode('faturacao:leitura');
  return (
    <Registos<Esquemas['Cliente']>
      titulo="Clientes"
      singular="cliente"
      comMotivo
      caminho="/clientes"
      permissoes={{ criar: 'clientes:criar', editar: 'clientes:editar', activacao: 'clientes:desativar' }}
      colunas={[
        ['Nome', (c) => c.nome],
        ['Código', (c) => c.codigo],
        ['NUIT', (c) => c.nuit],
        ['Cidade', (c) => c.cidade],
        ['Limite de crédito (MT)', (c) => c.limiteCredito && emDinheiro(com2Casas(c.limiteCredito))],
      ]}
      acoes={
        comConta
          ? (c) => (
              <>
                <Link to="/clientes/$id/conta-corrente" params={{ id: c.id }} aria-label={`Conta-corrente de ${c.nome}`}>
                  Conta-corrente
                </Link>{' '}
                <Link to="/clientes/$id/historico" params={{ id: c.id }} aria-label={`Histórico de ${c.nome}`}>
                  Histórico
                </Link>{' '}
              </>
            )
          : undefined
      }
      corpo={(dados, actual) => {
        const limite = decimalDe(dados, 'limiteCredito');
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
          // Ausente fica como está: apagar o campo de quem tinha limite tem de mandar «0».
          ...((limite && com2Casas(limite)) !== (actual?.limiteCredito ? com2Casas(actual.limiteCredito) : '') && {
            limiteCredito: limite || '0',
          }),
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
          <Campo
            rotulo="Limite de crédito (MT)"
            name="limiteCredito"
            inputMode="decimal"
            defaultValue={c?.limiteCredito && com2Casas(c.limiteCredito).replace('.', ',')}
            ajuda="Só avisa. Vazio ou 0: sem limite."
          />
        </>
      )}
    />
  );
}
