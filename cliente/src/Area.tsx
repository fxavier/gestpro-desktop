import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  createMemoryHistory,
  createRootRoute,
  createRoute,
  createRouter,
  Link,
  Outlet,
  RouterProvider,
  useRouterState,
} from '@tanstack/react-router';
import { useEffect, useState } from 'react';
import { Avisos } from './Avisos';
import { Espera, Titulo } from './comum';
import { Conta } from './Conta';
import { useModulos } from './consultas';
import { ContextoSessao, usePedir, useSessao } from './contexto';
import { Licenca } from './Licenca';
import { Modulos } from './Modulos';
import type { Esquemas } from './servidor';
import { Utilizadores } from './Utilizadores';

/** O que se vê com sessão aberta. */
export function Area() {
  const inicial = useSessao();
  const pedir = usePedir();
  // As permissões mudam com o estado dos módulos: voltam a ler-se.
  const { data: utilizador } = useQuery({
    queryKey: ['sessao'],
    queryFn: () => pedir<Esquemas['UtilizadorAutenticado']>('GET', '/sessao'),
    initialData: inicial.utilizador,
  });
  const [router] = useState(criarRouter);
  return (
    <ContextoSessao value={{ utilizador, sair: inicial.sair }}>
      <RouterProvider router={router} />
    </ContextoSessao>
  );
}

function criarRouter() {
  const raiz = createRootRoute({ component: Moldura });
  const rota = (path: string, component: () => React.ReactNode) =>
    createRoute({ getParentRoute: () => raiz, path, component });
  return createRouter({
    routeTree: raiz.addChildren([
      rota('/', Inicio),
      rota('/modulo/$codigo', PaginaDoModulo),
      rota('/modulos', Modulos),
      rota('/licenca', Licenca),
      rota('/utilizadores', Utilizadores),
      rota('/conta', Conta),
    ]),
    // Não há barra de endereço: o caminho não precisa de sair da memória.
    history: createMemoryHistory({ initialEntries: ['/'] }),
  });
}

function Moldura() {
  const { utilizador, sair, pode } = useSessao();
  const consultas = useQueryClient();
  const caminho = useRouterState({ select: (estado) => estado.location.pathname });
  // Cada mudança de ecrã relê o estado: é calculado pelo servidor no momento.
  useEffect(() => void consultas.invalidateQueries(), [consultas, caminho]);

  return (
    <div className="moldura">
      <header>
        <strong>GestPro</strong>
        <span className="quem">{utilizador.nome}</span>
        <button type="button" className="secundario" onClick={() => void sair()}>
          Sair
        </button>
      </header>
      <div className="lateral">
        <MenuDeModulos />
        <nav aria-label="Administração">
          <ul>
            <li>
              <Link to="/">Início</Link>
            </li>
            <li>
              <Link to="/modulos">Lista de módulos</Link>
            </li>
            <li>
              <Link to="/licenca">Licença</Link>
            </li>
            {pode('admin:ver_utilizadores') && (
              <li>
                <Link to="/utilizadores">Utilizadores</Link>
              </li>
            )}
            <li>
              <Link to="/conta">A minha palavra-passe</Link>
            </li>
          </ul>
        </nav>
      </div>
      <main>
        <Avisos />
        <Outlet />
      </main>
    </div>
  );
}

function MenuDeModulos() {
  const { data, error, refetch } = useModulos();
  return (
    <nav aria-label="Módulos">
      {!data ? (
        <Espera erro={error} repetir={refetch} />
      ) : (
        <ul>
          {data
            .filter((modulo) => modulo.estado === 'ACTIVO' || modulo.estado === 'LEITURA')
            .map((modulo) => (
              <li key={modulo.codigo}>
                <Link to="/modulo/$codigo" params={{ codigo: modulo.codigo }}>
                  {modulo.estado === 'LEITURA' ? `${modulo.nome} (só leitura)` : modulo.nome}
                </Link>
              </li>
            ))}
        </ul>
      )}
    </nav>
  );
}

function Inicio() {
  return (
    <>
      <Titulo>Início</Titulo>
      <p>Escolha um módulo no menu.</p>
    </>
  );
}

function PaginaDoModulo() {
  const { codigo } = useRouterState({ select: (estado) => ({ codigo: estado.location.pathname.split('/').at(-1) }) });
  const { data, error, refetch } = useModulos();
  if (!data) return <Espera erro={error} repetir={refetch} />;
  const modulo = data.find((m) => m.codigo === codigo);
  if (!modulo || (modulo.estado !== 'ACTIVO' && modulo.estado !== 'LEITURA')) {
    return (
      <>
        <Titulo key="indisponivel">Módulo não disponível</Titulo>
        <p>Este módulo já não está disponível.</p>
      </>
    );
  }
  return (
    <>
      <Titulo key={modulo.codigo}>{modulo.nome}</Titulo>
      {modulo.estado === 'LEITURA' && (
        <p className="aviso">Módulo em Leitura: pode consultar e exportar, mas não gravar.</p>
      )}
      <p>Os ecrãs deste módulo chegam numa fase posterior.</p>
    </>
  );
}
