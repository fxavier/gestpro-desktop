import { useQueryClient } from '@tanstack/react-query';
import { Erro, Espera, Titulo, useAccao } from './comum';
import { useModulos } from './consultas';
import { usePedir, useSessao } from './contexto';
import type { Esquemas } from './servidor';

const ESTADOS: Record<Esquemas['Modulo']['estado'], string> = {
  ACTIVO: 'Activo',
  DESLIGADO: 'Desligado',
  LEITURA: 'Módulo em Leitura',
  INDISPONIVEL: 'Indisponível',
};

export function Modulos() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { pode } = useSessao();
  const { data, error, refetch } = useModulos();
  const { aDecorrer, erro, executar } = useAccao();
  const configura = pode('core_tenancy:modulos:configurar');

  const mudar = (metodo: 'PUT' | 'DELETE', codigo: string) =>
    executar(async () => {
      await pedir(metodo, `/modulos/${codigo}/ligacao`);
      await consultas.invalidateQueries();
    });

  return (
    <>
      <Titulo>Lista de módulos</Titulo>
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <>
          <Erro erro={erro} />
          <table>
            <thead>
              <tr>
                <th scope="col">Módulo</th>
                <th scope="col">Estado</th>
                <th scope="col">Precisa de</th>
                {configura && <th scope="col">Acção</th>}
              </tr>
            </thead>
            <tbody>
              {data.map((modulo) => (
                <tr key={modulo.codigo}>
                  <th scope="row">{modulo.nome}</th>
                  <td>{ESTADOS[modulo.estado]}</td>
                  <td>{modulo.dependeDe.map((codigo) => data.find((m) => m.codigo === codigo)?.nome).join(', ')}</td>
                  {configura && (
                    <td>
                      {modulo.estado === 'DESLIGADO' && (
                        <button
                          type="button"
                          disabled={aDecorrer}
                          aria-label={`Ligar ${modulo.nome}`}
                          onClick={() => void mudar('PUT', modulo.codigo)}
                        >
                          Ligar
                        </button>
                      )}
                      {modulo.estado === 'ACTIVO' && modulo.codigo !== 'NUCLEO' && (
                        <button
                          type="button"
                          className="secundario"
                          disabled={aDecorrer}
                          aria-label={`Desligar ${modulo.nome}`}
                          onClick={() => void mudar('DELETE', modulo.codigo)}
                        >
                          Desligar
                        </button>
                      )}
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </>
      )}
    </>
  );
}
