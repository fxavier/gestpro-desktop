import { screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = ['clientes:criar', 'fornecedores:criar', 'inventario:ver', 'inventario:movimentar', 'admin:ver_auditoria', 'admin:ver_utilizadores'];

function servidor(permissoes = TUDO) {
  const simulador = new Simulador();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ INVENTARIO: 'ACTIVO' }));
  for (const rota of ['POST /clientes/importacao', 'POST /fornecedores/importacao', 'POST /stock/importacao'] as const) {
    simulador.rotas[rota] = (pedido) => {
      const { simular } = pedido.corpo as Esquemas['Importacao'];
      return resposta(200, { linhas: 2, gravadas: simular ? 0 : 2, erros: [] });
    };
  }
  simulador.rotas['GET /utilizadores'] = () =>
    resposta(200, [{ id: 'u1', nomeUtilizador: 'ana', nome: 'Ana', papeis: ['ADMIN'], activo: true, bloqueado: false }]);
  simulador.rotas['GET /auditoria'] = () =>
    resposta(200, {
      itens: [
        {
          id: 'a1',
          entidade: 'Cliente',
          entidadeId: 'c1',
          operacao: 'ALTERAR',
          antes: { nome: 'Antes, Lda' },
          depois: { nome: 'Depois, Lda' },
          autor: 'u1',
          registadoEm: '2026-03-10T22:30:00.000Z',
        },
      ],
      total: 1,
    });
  comSessao(simulador, comPermissoes(permissoes));
  return simulador;
}

async function abrirEm(simulador: Simulador, area: string) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: area }));
  expect(await screen.findByRole('heading', { level: 1, name: area })).toHaveFocus();
  return utilizador;
}

const ficheiro = () => new File(['nome;tipo;nuit\nEva;empresa;100000022\n'], 'clientes.csv', { type: 'text/csv' });
const enviados = (simulador: Simulador, caminho: string) =>
  simulador.pedidos.filter((p) => p.caminho === caminho && p.metodo === 'POST').map((p) => p.corpo as Esquemas['Importacao']);

it('só grava depois de simular sem erros; os erros vêm por linha', async () => {
  const simulador = servidor();
  simulador.rotas['POST /clientes/importacao'] = () =>
    resposta(200, { linhas: 2, gravadas: 0, erros: [{ linha: 3, coluna: 'nuit', mensagem: 'O NUIT tem 9 algarismos.' }] });
  const utilizador = await abrirEm(simulador, 'Importação');
  expect(screen.queryByRole('button', { name: /^Gravar/ })).not.toBeInTheDocument();
  await utilizador.upload(screen.getByLabelText('Escolher ficheiro CSV ou XLSX'), ficheiro());
  await utilizador.click(await screen.findByRole('button', { name: 'Simular' }));
  expect(await screen.findByRole('table', { name: 'Erros por linha' })).toHaveTextContent(/3.*nuit.*9 algarismos/);
  expect(screen.queryByRole('button', { name: /^Gravar/ })).not.toBeInTheDocument();

  simulador.rotas['POST /clientes/importacao'] = (pedido) =>
    resposta(200, { linhas: 2, gravadas: (pedido.corpo as Esquemas['Importacao']).simular ? 0 : 2, erros: [] });
  await utilizador.click(screen.getByRole('button', { name: 'Simular' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Gravar 2 linhas' }));
  expect(await screen.findByText('Importação feita: 2 linhas gravadas.')).toBeVisible();
  const [, simulada, gravada] = enviados(simulador, '/clientes/importacao');
  expect(simulada).toEqual({ nomeFicheiro: 'clientes.csv', conteudo: btoa('nome;tipo;nuit\nEva;empresa;100000022\n'), simular: true });
  expect(gravada).toEqual({ ...simulada, simular: false });
});

it('uma linha só diz-se no singular', async () => {
  const simulador = servidor();
  const erro = { linha: 2, coluna: 'nuit', mensagem: 'O NUIT tem 9 algarismos.' };
  simulador.rotas['POST /clientes/importacao'] = () => resposta(200, { linhas: 1, gravadas: 0, erros: [erro] });
  const utilizador = await abrirEm(simulador, 'Importação');
  await utilizador.upload(screen.getByLabelText('Escolher ficheiro CSV ou XLSX'), ficheiro());
  await utilizador.click(await screen.findByRole('button', { name: 'Simular' }));
  expect(await screen.findByText(/^1 linha lida, 1 erro\. Nada foi gravado/)).toBeVisible();

  simulador.rotas['POST /clientes/importacao'] = (pedido) =>
    resposta(200, { linhas: 1, gravadas: (pedido.corpo as Esquemas['Importacao']).simular ? 0 : 1, erros: [] });
  await utilizador.click(screen.getByRole('button', { name: 'Simular' }));
  expect(await screen.findByText('Simulação sem erros: 1 linha. Ainda nada foi gravado.')).toBeVisible();
  await utilizador.click(screen.getByRole('button', { name: 'Gravar 1 linha' }));
  expect(await screen.findByText('Importação feita: 1 linha gravada.')).toBeVisible();
});

it('o stock inicial diz que o custo não entra na contabilidade; a repetição é recusada pelo servidor', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Importação');
  await utilizador.selectOptions(screen.getByLabelText('O que importar'), 'stock');
  expect(screen.getByText(/ainda não entra na contabilidade/)).toBeVisible();
  await utilizador.upload(screen.getByLabelText('Escolher ficheiro CSV ou XLSX'), ficheiro());
  await utilizador.click(await screen.findByRole('button', { name: 'Simular' }));
  simulador.rotas['POST /stock/importacao'] = () => recusa('IMPORTACAO_REPETIDA', 409);
  await utilizador.click(await screen.findByRole('button', { name: 'Gravar 2 linhas' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.IMPORTACAO_REPETIDA);
});

it('só oferece o que as permissões deixam, e recusa um ficheiro grande demais sem o enviar', async () => {
  const simulador = servidor(['fornecedores:criar']);
  const utilizador = await abrirEm(simulador, 'Importação');
  expect([...screen.getByLabelText('O que importar').querySelectorAll('option')].map((o) => o.textContent)).toEqual(['Fornecedores']);
  await utilizador.upload(
    screen.getByLabelText('Escolher ficheiro CSV ou XLSX'),
    new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'grande.csv'),
  );
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.FICHEIRO_ILEGIVEL);
  expect(enviados(simulador, '/fornecedores/importacao')).toHaveLength(0);
});

it('em Leitura não se importa e o ecrã diz porquê', async () => {
  const simulador = servidor();
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  const utilizador = await abrirEm(simulador, 'Importação');
  await utilizador.upload(screen.getByLabelText('Escolher ficheiro CSV ou XLSX'), ficheiro());
  expect(await screen.findByRole('button', { name: 'Simular' })).toBeDisabled();
  expect(screen.getByText(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA, { selector: 'p' })).toBeVisible();
});

it('a auditoria lista com filtros e só se lê', async () => {
  const simulador = servidor();
  const utilizador = await abrirEm(simulador, 'Auditoria');
  const tabela = await screen.findByRole('table', { name: 'Factos registados' });
  expect(await screen.findByRole('cell', { name: 'ana' })).toBeVisible();
  expect(tabela).toHaveTextContent(/11\/03\/26.*Cliente.*c1.*ALTERAR/);
  expect(tabela).toHaveTextContent(/Antes, Lda.*Depois, Lda/);
  await preencher(utilizador, { Entidade: 'Cliente', 'Identificador do registo': 'c1' });
  await utilizador.click(screen.getByRole('button', { name: 'Filtrar' }));
  await screen.findByRole('table', { name: 'Factos registados' });
  expect(simulador.pedidos.at(-1)?.caminho).toBe('/auditoria?entidade=Cliente&entidadeId=c1');
  expect(simulador.pedidos.filter((p) => p.metodo !== 'GET' && p.caminho !== '/sessao')).toHaveLength(0);
});

it('a auditoria diz quando foi o próprio Servidor, na renovação automática', async () => {
  const simulador = servidor();
  simulador.rotas['GET /auditoria'] = () =>
    resposta(200, {
      itens: [{ id: 'a2', entidade: 'licenca_revisao', entidadeId: '3', operacao: 'IMPORTAR', depois: { revisao: 3 }, registadoEm: '2026-03-10T22:30:00.000Z' }],
      total: 1,
    });
  await abrirEm(simulador, 'Auditoria');
  expect(await screen.findByRole('cell', { name: 'Renovação automática' })).toBeVisible();
});

it('a auditoria mostra o erro e deixa tentar de novo', async () => {
  const simulador = servidor();
  simulador.rotas['GET /auditoria'] = () => recusa('SEM_PERMISSAO', 403);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Auditoria' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SEM_PERMISSAO);
  expect(screen.getByRole('button', { name: 'Tentar novamente' })).toBeVisible();
});
