import { screen, within } from '@testing-library/react';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, MENSAGENS_LIGACAO } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { adiada, modulos, recusa, resposta, Simulador } from './testes/simulador';

const GUARDADO = '/home/ana/Transferências/gestpro-exportacao-1798710000.zip';
const ECRA = 'Exportar os dados';
const BOTAO = 'Exportar tudo';

function servidor(permissoes = ['core_tenancy:ver', 'core_tenancy:configurar']) {
  const simulador = new Simulador();
  simulador.rotas['GET /exportacao'] = () => Promise.resolve({ estado: 200, corpo: { ficheiro: GUARDADO } });
  comSessao(simulador, comPermissoes(permissoes));
  return simulador;
}

async function abrirEcra(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: ECRA }));
  await screen.findByRole('heading', { name: ECRA });
  return utilizador;
}

it('exporta, diz onde ficou e avisa do que o ficheiro é e do que não é', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  expect(screen.getByText(/Não é uma cópia de segurança e não serve para repor/)).toBeVisible();
  expect(screen.getByText(/dados pessoais/)).toBeVisible();
  await utilizador.click(screen.getByRole('button', { name: BOTAO }));
  expect(await screen.findByText(GUARDADO, { exact: false })).toHaveAttribute('role', 'status');
  const pedidos = simulador.pedidos.filter((p) => p.caminho === '/exportacao');
  expect(pedidos).toMatchObject([{ metodo: 'GET', testemunho: 'testemunho-1' }]);
});

it('enquanto corre diz que corre, não aceita outra, e sobrevive a mudar de ecrã', async () => {
  const simulador = servidor();
  const { promessa, entregar } = adiada();
  simulador.rotas['GET /exportacao'] = () => promessa;
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(screen.getByRole('button', { name: BOTAO }));
  await utilizador.click(screen.getByRole('button', { name: BOTAO }));
  expect(screen.getByText(/A exportar/)).toHaveAttribute('role', 'status');

  await utilizador.click(screen.getByRole('link', { name: 'Início' }));
  await utilizador.click(screen.getByRole('link', { name: ECRA }));
  expect(await screen.findByText(/A exportar/)).toBeVisible();
  entregar({ estado: 200, corpo: { ficheiro: GUARDADO } });
  expect(await screen.findByText(GUARDADO, { exact: false })).toBeVisible();
  expect(simulador.pedidos.filter((p) => p.caminho === '/exportacao')).toHaveLength(1);
});

it.each([
  ['outra a decorrer', () => recusa('EXPORTACAO_EM_CURSO', 409), MENSAGENS_ERRO.EXPORTACAO_EM_CURSO],
  ['sem espaço', () => Promise.reject({ codigo: 'DOCUMENTO_NAO_GUARDADO' }), MENSAGENS_LIGACAO.DOCUMENTO_NAO_GUARDADO],
] as const)('se falhar, diz porquê e nada se dá por guardado: %s', async (_nome, rota, mensagem) => {
  const simulador = servidor();
  simulador.rotas['GET /exportacao'] = rota;
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(screen.getByRole('button', { name: BOTAO }));
  expect(await screen.findByRole('alert')).toHaveTextContent(mensagem);
  expect(screen.queryByText(/Ficheiro guardado/)).not.toBeInTheDocument();
});

it('uma exportação cortada a meio diz que não ficou nada', async () => {
  const simulador = servidor();
  simulador.rotas['GET /exportacao'] = () => Promise.reject({ codigo: 'SERVIDOR_INACESSIVEL' });
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(screen.getByRole('button', { name: BOTAO }));
  await utilizador.click(await screen.findByRole('button', { name: /Tentar/ }));
  expect(await screen.findByText(/A ligação ao servidor caiu e a exportação não ficou guardada/)).toBeVisible();
});

it('em Leitura, o aviso e o módulo levam à exportação', async () => {
  const simulador = servidor();
  simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_EM_LEITURA, motivo: 'SEM_FICHEIRO' });
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'LEITURA' }));
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  expect(await screen.findByText(/Um administrador exporta tudo em «Exportar os dados»/)).toBeVisible();
  await utilizador.click(await screen.findByRole('link', { name: 'Faturação (só leitura)' }));
  await utilizador.click(within(screen.getByRole('main')).getByRole('link', { name: ECRA }));
  await utilizador.click(await screen.findByRole('button', { name: BOTAO }));
  expect(await screen.findByText(/Ficheiro guardado/)).toBeVisible();
});

it('sem permissão de configurar não há exportação, e o módulo em leitura diz quem a faz', async () => {
  const simulador = servidor(['core_tenancy:ver']);
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'LEITURA' }));
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Faturação (só leitura)' }));
  expect(await screen.findByText(/Um administrador pode exportar/)).toBeVisible();
  expect(screen.queryByRole('link', { name: ECRA })).not.toBeInTheDocument();
});
