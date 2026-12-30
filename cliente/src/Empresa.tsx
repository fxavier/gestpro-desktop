import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Campo, Escolha, Espera, Formulario, Titulo } from './comum';
import { useIndisponivel } from './consultas';
import { usePedir, useSessao } from './contexto';
import { opcionais } from './formularios';
import type { Esquemas } from './servidor';

const REGIMES: Record<NonNullable<Esquemas['Empresa']['regimeIva']>, string> = {
  NORMAL: 'Normal',
  SIMPLIFICADO: 'Simplificado',
  ISENTO: 'Isento',
};

export function Empresa() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { pode } = useSessao();
  const razao = useIndisponivel('gravar');
  const [gravada, setGravada] = useState(false);
  const { data, error, refetch } = useQuery({
    queryKey: ['empresa'],
    queryFn: () => pedir<Esquemas['Empresa']>('GET', '/empresa'),
  });
  const configura = pode('core_tenancy:configurar');

  const daLicenca: [string, string?][] = [
    ['Nome', data?.nome],
    ['NUIT', data?.nuit],
  ];
  const preenchidos: [string, string?][] = [
    ['Endereço', data?.endereco],
    ['Cidade', data?.cidade],
    ['Província', data?.provincia],
    ['Telefone', data?.telefone],
    ['E-mail', data?.email],
    ['Regime de IVA', data?.regimeIva && REGIMES[data.regimeIva]],
  ];

  return (
    <>
      <Titulo>Empresa</Titulo>
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          <Dados linhas={daLicenca} />
          <p>
            <small>O nome e o NUIT vêm da Licença. Para os mudar, peça-nos uma Licença nova.</small>
          </p>
          {!configura ? (
            <Dados linhas={preenchidos} />
          ) : (
            <Formulario
              botao="Gravar"
              indisponivel={razao}
              enviar={async (dados) => {
                setGravada(false);
                await pedir('PUT', '/empresa', {
                  endereco: dados('endereco').trim(),
                  cidade: dados('cidade').trim(),
                  provincia: dados('provincia').trim(),
                  regimeIva: dados('regimeIva'),
                  ...opcionais(dados, 'telefone', 'email'),
                });
                await consultas.invalidateQueries();
                setGravada(true);
              }}
            >
              <Campo rotulo="Endereço" name="endereco" defaultValue={data.endereco} maxLength={200} />
              <Campo rotulo="Cidade" name="cidade" defaultValue={data.cidade} maxLength={100} />
              <Campo rotulo="Província" name="provincia" defaultValue={data.provincia} maxLength={100} />
              <Campo rotulo="Telefone" name="telefone" type="tel" defaultValue={data.telefone} maxLength={20} />
              <Campo rotulo="E-mail" name="email" type="email" defaultValue={data.email} maxLength={200} />
              <Escolha rotulo="Regime de IVA" name="regimeIva" defaultValue={data.regimeIva ?? 'NORMAL'}>
                {Object.entries(REGIMES).map(([regime, nome]) => (
                  <option key={regime} value={regime}>
                    {nome}
                  </option>
                ))}
              </Escolha>
            </Formulario>
          )}
          {gravada && <p role="status">Dados da empresa gravados.</p>}
        </>
      )}
    </>
  );
}

function Dados({ linhas }: { linhas: [string, string?][] }) {
  return (
    <dl>
      {linhas.map(([termo, valor]) => (
        <div key={termo}>
          <dt>{termo}</dt>
          <dd>{valor || '—'}</dd>
        </div>
      ))}
    </dl>
  );
}
