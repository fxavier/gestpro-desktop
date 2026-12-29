import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createRootRoute, createRoute, createRouter, RouterProvider } from '@tanstack/react-router';

const raiz = createRootRoute();
const inicio = createRoute({ getParentRoute: () => raiz, path: '/', component: () => <h1>GestPro</h1> });
const router = createRouter({ routeTree: raiz.addChildren([inicio]) });
const consultas = new QueryClient();

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router;
  }
}

export function Aplicacao() {
  return (
    <QueryClientProvider client={consultas}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  );
}
