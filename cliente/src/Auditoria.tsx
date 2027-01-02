import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Campo, Titulo } from './comum';
import { usePedir, useSessao } from './contexto';
import { diaEHora } from './maputo';
import { Paginas } from './Paginas';
import type { Esquemas } from './servidor';

export function Auditoria() {
  const pedir = usePedir();
  const { pode } = useSessao();
  const [caminho, setCaminho] = useState('/auditoria');
  const utilizadores = useQuery({
    queryKey: ['utilizadores'],
    queryFn: () => pedir<Esquemas['Utilizador'][]>('GET', '/utilizadores'),
    enabled: pode('admin:ver_utilizadores'),
  });
  const autor = (id: string) => utilizadores.data?.find((u) => u.id === id)?.nomeUtilizador ?? id;
  return (
    <>
      <Titulo>Auditoria</Titulo>
      <form
        onSubmit={(evento) => {
          evento.preventDefault();
          const dados = new FormData(evento.currentTarget);
          const filtros = new URLSearchParams();
          for (const nome of ['entidade', 'entidadeId']) {
            const valor = String(dados.get(nome) ?? '').trim();
            if (valor) filtros.set(nome, valor);
          }
          setCaminho(filtros.size ? `/auditoria?${filtros}` : '/auditoria');
        }}
      >
        <Campo rotulo="Entidade" name="entidade" maxLength={50} />
        <Campo rotulo="Identificador do registo" name="entidadeId" maxLength={50} />
        <button type="submit">Filtrar</button>
      </form>
      <Paginas<Esquemas['FactoDeAuditoria']>
        key={caminho}
        caminho={caminho}
        pesquisavel={false}
        tabela={(factos) => (
          <table aria-label="Factos registados">
            <thead>
              <tr>
                {['Data', 'Entidade', 'Registo', 'Operação', 'Autor', 'Dados'].map((nome) => (
                  <th key={nome} scope="col">
                    {nome}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {factos.map((f) => (
                <tr key={f.id}>
                  <th scope="row">{diaEHora(f.registadoEm)}</th>
                  <td>{f.entidade}</td>
                  <td>{f.entidadeId}</td>
                  <td>{f.operacao}</td>
                  <td>{f.autor ? autor(f.autor) : 'Renovação automática'}</td>
                  <td>
                    <details>
                      <summary>Antes e depois</summary>
                      {f.antes && <p>Antes: {JSON.stringify(f.antes)}</p>}
                      {f.depois && <p>Depois: {JSON.stringify(f.depois)}</p>}
                    </details>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      />
    </>
  );
}
