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
import { Armazens } from './Armazens';
import { Auditoria } from './Auditoria';
import { ZonaDeAvisos } from './Avisos';
import { Caixa, SessaoDeCaixa } from './Caixa';
import { ProvedorDeVenda } from './carrinho';
import { Categorias } from './Categorias';
import { Circuitos } from './Circuitos';
import { Clientes } from './Clientes';
import { Contingencia } from './Contingencia';
import { Balancete, Lancamento, LancamentosDaConta } from './Contabilidade';
import { ContaCorrente } from './ContaCorrente';
import { AntiguidadeDasContas, ContaAPagar, ContasAPagar } from './ContasAPagar';
import { ContasBancarias } from './ContasBancarias';
import { Erro, Espera, Titulo } from './comum';
import { Conta } from './Conta';
import { Contagem, Contagens } from './Contagens';
import { avisosDasCopias, Copias, useCopias } from './Copias';
import { DocumentosDoMes } from './DocumentosDoMes';
import { useModulos, useOferece } from './consultas';
import { ContextoSessao, usePedir, useSessao } from './contexto';
import { CotacaoDeCompra, Cotacoes } from './Cotacoes';
import { ProvedorDeEmissao } from './emissao';
import { Empresa } from './Empresa';
import { Exportacao, OndeExportar, ProvedorDaExportacao, usePodeExportar } from './Exportacao';
import { Factura, Facturas } from './Facturas';
import { Fornecedores } from './Fornecedores';
import { Historico } from './Historico';
import { ImpressoraDoPosto } from './Impressora';
import { Importacao } from './Importacao';
import { Integridade, useAvisoDaIntegridade, useVeIntegridade } from './Integridade';
import { Licenca } from './Licenca';
import { Modulos } from './Modulos';
import { NotaDeCredito, NotasDeCredito } from './NotasDeCredito';
import { NotaDeDebito, NotasDeDebito } from './NotasDeDebito';
import { NovaFactura } from './NovaFactura';
import { Numeracao, useRegisto } from './Numeracao';
import { Mes, Periodos } from './Periodos';
import { MeuPin } from './Pin';
import { PedidoDeCompra, PedidosDeCompra } from './PedidosDeCompra';
import { Pos } from './Pos';
import { Postos } from './Postos';
import { Produtos } from './Produtos';
import { Recuperacao, useCodigo } from './Recuperacao';
import { RequisicaoDeCompra, Requisicoes } from './Requisicoes';
import type { Esquemas } from './servidor';
import { Movimentos, Stock } from './Stock';
import { Taxas } from './Taxas';
import { Terminais } from './Terminais';
import { Utilizadores } from './Utilizadores';
import { VendaDoPos, Vendas } from './Vendas';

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
    <ContextoSessao value={{ ...inicial, utilizador }}>
      <ProvedorDeEmissao>
        <ProvedorDeVenda>
          <ProvedorDaExportacao>
            <RouterProvider router={router} />
          </ProvedorDaExportacao>
        </ProvedorDeVenda>
      </ProvedorDeEmissao>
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
      rota('/taxas', Taxas),
      rota('/postos', Postos),
      rota('/numeracao', Numeracao),
      rota('/copias', Copias),
      rota('/copias/codigo', Recuperacao),
      rota('/exportacao', Exportacao),
      rota('/impressora', ImpressoraDoPosto),
      rota('/terminais', Terminais),
      rota('/caixa', Caixa),
      rota('/caixa/$id', SessaoDeCaixa),
      rota('/pos', Pos),
      rota('/pos/vendas', Vendas),
      rota('/pos/vendas/$id', VendaDoPos),
      rota('/utilizadores', Utilizadores),
      rota('/conta', Conta),
      rota('/pin', MeuPin),
      rota('/empresa', Empresa),
      rota('/clientes', Clientes),
      rota('/produtos', Produtos),
      rota('/categorias', Categorias),
      rota('/balancete', Balancete),
      rota('/balancete/$de/$ate', Balancete),
      rota('/balancete/$de/$ate/$codigo', LancamentosDaConta),
      rota('/periodos', Periodos),
      rota('/periodos/$mes', Mes),
      rota('/lancamentos/$id', Lancamento),
      rota('/integridade', Integridade),
      rota('/facturas', Facturas),
      rota('/facturas/nova', NovaFactura),
      rota('/facturas/contingencia', Contingencia),
      rota('/facturas/$id', Factura),
      rota('/notas-credito', NotasDeCredito),
      rota('/notas-credito/$id', NotaDeCredito),
      rota('/notas-debito', NotasDeDebito),
      rota('/notas-debito/$id', NotaDeDebito),
      rota('/documentos-do-mes', DocumentosDoMes),
      rota('/armazens', Armazens),
      rota('/importacao', Importacao),
      rota('/auditoria', Auditoria),
      rota('/clientes/$id/conta-corrente', ContaCorrente),
      rota('/clientes/$id/historico', Historico),
      rota('/fornecedores', Fornecedores),
      rota('/contas-a-pagar', ContasAPagar),
      rota('/contas-a-pagar/antiguidade', AntiguidadeDasContas),
      rota('/contas-a-pagar/$id', ContaAPagar),
      rota('/compras/circuitos', Circuitos),
      rota('/compras/requisicoes', Requisicoes),
      rota('/compras/requisicoes/$id', RequisicaoDeCompra),
      rota('/compras/cotacoes', Cotacoes),
      rota('/compras/cotacoes/$id', CotacaoDeCompra),
      rota('/compras/pedidos', PedidosDeCompra),
      rota('/compras/pedidos/$id', PedidoDeCompra),
      rota('/contas-bancarias', ContasBancarias),
      rota('/stock', Stock),
      rota('/movimentos', Movimentos),
      rota('/contagens', Contagens),
      rota('/contagens/$id', Contagem),
    ]),
    // Não há barra de endereço: o caminho não precisa de sair da memória.
    history: createMemoryHistory({ initialEntries: ['/'] }),
  });
}

function Moldura() {
  const { utilizador, sair, pode, porPin } = useSessao();
  const podeExportar = usePodeExportar();
  const consultas = useQueryClient();
  const caminho = useRouterState({ select: (estado) => estado.location.pathname });
  // Sem a lista, o que chega depois empurrava as ligações e um clique rápido caía na vizinha. Uma falha também conta.
  const { isFetched: menuConhecido } = useModulos();
  const veIntegridade = useVeIntegridade();
  // Cada mudança de ecrã relê o estado: é calculado pelo servidor no momento.
  useEffect(() => void consultas.invalidateQueries(), [consultas, caminho]);

  return (
    <div className="moldura">
      <header>
        <strong>GestPro</strong>
        <ZonaDeAvisos />
        <span className="quem">{utilizador.nome}</span>
        <button type="button" className="secundario" onClick={sair}>
          {porPin ? 'Trocar de operador' : 'Sair'}
        </button>
      </header>
      <div className="lateral">
        {!menuConhecido ? (
          <p role="status">A carregar…</p>
        ) : (
          <>
            {!porPin && <MenuDeModulos />}
            <MenuDeAreas />
            <nav aria-label="Administração">
              <ul>
                <li>
                  <Link to="/">Início</Link>
                </li>
                <li>
                  <Link to="/impressora">Impressora</Link>
                </li>
                {!porPin && (
                  <>
                    <li>
                      <Link to="/modulos">Lista de módulos</Link>
                    </li>
                    <li>
                      <Link to="/licenca">Licença</Link>
                    </li>
                    <li>
                      <Link to="/taxas">Taxas</Link>
                    </li>
                    {pode('core_tenancy:ver') && (
                      <li>
                        <Link to="/postos">Postos</Link>
                      </li>
                    )}
                    {pode('core_tenancy:ver') && (
                      <li>
                        <Link to="/numeracao">Numeração</Link>
                      </li>
                    )}
                    {pode('core_tenancy:ver') && (
                      <li>
                        <Link to="/copias">Cópias de segurança</Link>
                      </li>
                    )}
                    {podeExportar && (
                      <li>
                        <Link to="/exportacao">Exportar os dados</Link>
                      </li>
                    )}
                    {veIntegridade && (
                      <li>
                        <Link to="/integridade">Integridade das facturas</Link>
                      </li>
                    )}
                    {pode('admin:ver_utilizadores') && (
                      <li>
                        <Link to="/utilizadores">Utilizadores</Link>
                      </li>
                    )}
                    <li>
                      <Link to="/conta">A minha palavra-passe</Link>
                    </li>
                    <li>
                      <Link to="/pin">O meu PIN</Link>
                    </li>
                  </>
                )}
              </ul>
            </nav>
          </>
        )}
      </div>
      <main tabIndex={-1}>
        <Outlet />
      </main>
    </div>
  );
}

function MenuDeModulos() {
  const { data, error, refetch } = useModulos();
  // Voltar a pedir a lista limpa o erro: guarda-se o primeiro, para o menu não encolher a cada ecrã.
  const [falha, setFalha] = useState<unknown>(null);
  if (error && !falha) setFalha(error);
  return (
    <nav aria-label="Módulos">
      {!data ? (
        <Espera erro={falha} repetir={refetch} />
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

/** As áreas de trabalho: com a permissão e, nas de um módulo vendido, com o módulo utilizável. */
/** O que uma sessão por PIN vê. */
const DO_POS = ['/pos', '/pos/vendas', '/caixa'];

function MenuDeAreas() {
  const { pode, porPin, soVende } = useSessao();
  const modulos = useModulos().data;
  const usavel = (codigo: Esquemas['CodigoModulo']) => {
    const estado = modulos?.find((m) => m.codigo === codigo)?.estado;
    return estado === 'ACTIVO' || estado === 'LEITURA';
  };
  const faturacao = usavel('FATURACAO');
  const inventario = usavel('INVENTARIO');
  const caixa = usavel('CAIXA');
  const pos = usavel('VENDAS_POS');
  const compras = usavel('COMPRAS');
  const comPos = useOferece('VENDAS_POS');
  // Em Leitura o servidor tira a permissão de gravar, e o ecrã continua para dizer porquê.
  const comStock = useOferece('INVENTARIO');
  const areas = [
    { para: '/empresa', nome: 'Empresa', visivel: pode('core_tenancy:ver') },
    { para: '/clientes', nome: 'Clientes', visivel: pode('clientes:ver') },
    { para: '/produtos', nome: 'Produtos', visivel: pode('produtos:ver') },
    { para: '/categorias', nome: 'Categorias', visivel: !soVende && pode('produtos:ver') },
    { para: '/fornecedores', nome: 'Fornecedores', visivel: pode('fornecedores:ver') },
    // Com ou sem Compras: o que se deve paga-se sempre.
    { para: '/contas-a-pagar', nome: 'Contas a pagar', visivel: pode('fornecedores:ver') },
    { para: '/contas-bancarias', nome: 'Contas bancárias', visivel: pode('financas:banca:contas:leitura') },
    { para: '/balancete', nome: 'Balancete', visivel: !soVende && pode('financas:relatorios:leitura') },
    { para: '/periodos', nome: 'IVA e fecho do mês', visivel: !soVende && pode('financas:iva:mapas') },
    { para: '/facturas', nome: 'Facturas', visivel: faturacao && pode('faturacao:ver') },
    { para: '/notas-credito', nome: 'Notas de crédito', visivel: faturacao && pode('faturacao:leitura') },
    { para: '/notas-debito', nome: 'Notas de débito', visivel: faturacao && pode('faturacao:leitura') },
    { para: '/documentos-do-mes', nome: 'Documentos do mês', visivel: faturacao && pode('faturacao:exportar') },
    { para: '/pos', nome: 'POS', visivel: pos && comPos('pos:operar') },
    { para: '/pos/vendas', nome: 'Vendas do POS', visivel: pos && pode('vendas:ver') },
    { para: '/terminais', nome: 'Terminais POS', visivel: caixa && pode('caixa:leitura') },
    { para: '/caixa', nome: 'Sessões de caixa', visivel: caixa && pode('caixa:leitura') },
    { para: '/armazens', nome: 'Armazéns', visivel: inventario && pode('inventario:ver') },
    { para: '/stock', nome: 'Stock', visivel: inventario && pode('inventario:ver') },
    { para: '/movimentos', nome: 'Movimentos de stock', visivel: inventario && pode('inventario:ver') },
    { para: '/contagens', nome: 'Contagens', visivel: inventario && pode('inventario:contagens:ver') },
    { para: '/compras/requisicoes', nome: 'Requisições de compra', visivel: compras && pode('compras:ver') },
    { para: '/compras/cotacoes', nome: 'Cotações', visivel: compras && pode('compras:ver') },
    { para: '/compras/pedidos', nome: 'Pedidos de compra', visivel: compras && pode('compras:ver') },
    { para: '/compras/circuitos', nome: 'Circuitos de aprovação', visivel: compras && pode('compras:configurar') },
    {
      para: '/importacao',
      nome: 'Importação',
      visivel:
        ['clientes:criar', 'fornecedores:criar', 'produtos:criar'].some(pode) || (inventario && comStock('inventario:movimentar')),
    },
    { para: '/auditoria', nome: 'Auditoria', visivel: pode('admin:ver_auditoria') },
  ].filter((area) => area.visivel && (!porPin || DO_POS.includes(area.para)));
  if (!areas.length) return null;
  return (
    <nav aria-label="Áreas">
      <ul>
        {areas.map((area) => (
          <li key={area.para}>
            <Link to={area.para}>{area.nome}</Link>
          </li>
        ))}
      </ul>
    </nav>
  );
}

function Inicio() {
  const { pode, porPin } = useSessao();
  const { duvida, confirmar } = useCodigo();
  const consulta = !porPin && pode('core_tenancy:ver');
  const registo = useRegisto(consulta).data;
  const copias = useCopias({ activa: consulta }).data;
  const integridade = useAvisoDaIntegridade(useVeIntegridade());
  return (
    <>
      <Titulo>Início</Titulo>
      {!!duvida && !porPin && pode('core_tenancy:configurar') && (
        <>
          <Erro erro={duvida} semFoco />
          <p>
            <Link to="/copias/codigo">Gerar outro código</Link>{' '}
            <button type="button" onClick={confirmar}>
              Já tenho guardado o código que está a valer
            </button>
          </p>
        </>
      )}
      {registo?.situacao === 'POR_CONFIRMAR' && (
        <p className="aviso urgente">
          A numeração está por confirmar: não se emite nem se numera nada até se decidir.{' '}
          <Link to="/numeracao">Ver a numeração</Link>
        </p>
      )}
      {registo?.soEncerrar === 'RELOGIO_ADIANTADO' && (
        <p className="aviso urgente">
          Há séries que só aceitam datas futuras, porque se encerraram com o relógio adiantado.{' '}
          <Link to="/numeracao">Ver a numeração</Link>
        </p>
      )}
      {copias && avisosDasCopias(copias).some(({ grave }) => grave) && (
        <p className="aviso urgente">
          As cópias de segurança precisam de atenção. <Link to="/copias">Ver as cópias de segurança</Link>
        </p>
      )}
      {integridade && (
        <p className="aviso urgente">
          {integridade} <Link to="/integridade">Ver a integridade das facturas</Link>
        </p>
      )}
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
        <p className="aviso">Módulo em Leitura: pode consultar, mas não gravar. <OndeExportar /></p>
      )}
      {modulo.codigo === 'FATURACAO' ? (
        <p>
          Veja as <Link to="/facturas">Facturas</Link>.
        </p>
      ) : modulo.codigo === 'INVENTARIO' ? (
        <p>
          Veja o <Link to="/stock">Stock</Link>.
        </p>
      ) : modulo.codigo === 'CAIXA' ? (
        <p>
          Veja as <Link to="/caixa">Sessões de caixa</Link>.
        </p>
      ) : modulo.codigo === 'VENDAS_POS' ? (
        <p>
          Vá para o <Link to="/pos">POS</Link>.
        </p>
      ) : modulo.codigo === 'COMPRAS' ? (
        <p>
          Veja as <Link to="/compras/requisicoes">Requisições</Link>, as <Link to="/compras/cotacoes">Cotações</Link> e os{' '}
          <Link to="/compras/pedidos">Pedidos</Link>.
        </p>
      ) : (
        <p>Os ecrãs deste módulo chegam numa fase posterior.</p>
      )}
    </>
  );
}
