import { screen, waitFor, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, REGISTO_ILEGIVEL, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar } from './testes/apoio';
import { comPermissoes, LICENCA_EM_LEITURA } from './testes/dados';
import { adiada, modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = ['core_tenancy:ver', 'core_tenancy:configurar'];
type Registo = Esquemas['RegistoDeSeries'];

const EM_DIA: Registo = {
  situacao: 'EM_DIA',
  podeContinuar: false,
  series: [
    { serie: 'FAT/2027', encerrada: false, base: 12, registo: 12 },
    { serie: 'VND/2026', encerrada: true, base: 3 },
  ],
};
const POR_CONFIRMAR: Registo = {
  situacao: 'POR_CONFIRMAR',
  motivo: 'BASE_ATRASADA',
  detectadoEm: '2026-12-31T06:00:00.000Z',
  copiaDe: '2026-12-30T20:00:00.000Z',
  podeContinuar: true,
  series: [{ serie: 'FAT/2027', encerrada: false, base: 10, registo: 12 }],
};

function servidor(registo = POR_CONFIRMAR, permissoes = TUDO) {
  const simulador = new Simulador();
  comSessao(simulador, comPermissoes(permissoes));
  simulador.rotas['GET /series/registo'] = () => resposta(200, registo);
  simulador.rotas['POST /series/decisao'] = () => resposta(204);
  return simulador;
}

async function abrirEcra(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Numeração' }));
  await screen.findByRole('heading', { level: 1, name: 'Numeração' });
  return utilizador;
}

const CONTINUAR = 'Continuar';
const ENCERRAR = 'Encerrar as séries e abrir outras';

async function decidir(utilizador: UserEvent, botao = CONTINUAR) {
  await utilizador.click(await screen.findByRole('button', { name: botao }));
  await utilizador.click(within(await screen.findByRole('alertdialog')).getByRole('button', { name: `Sim: ${botao.toLowerCase()}` }));
}

/** A situação muda com a decisão, e não antes: antes dela o ecrã relê. */
function aoDecidir(
  simulador: Simulador,
  depois: NonNullable<Simulador['rotas']['GET /series/registo']>,
  resultado = simulador.rotas['POST /series/decisao'],
) {
  simulador.rotas['POST /series/decisao'] = (...args) => {
    simulador.rotas['GET /series/registo'] = depois;
    return resultado?.(...args) ?? resposta(204);
  };
}

const decisoes = (simulador: Simulador) =>
  simulador.pedidos.filter((p) => p.caminho === '/series/decisao').map((p) => p.corpo);

const recusar = (codigo: CodigoErro, estado: number, detalhes?: Record<string, string>) => () => ({
  estado,
  corpo: { ...recusa(codigo, estado).corpo, detalhes },
});

it('em dia: mostra cada série na base e no registo, sem nada para decidir', async () => {
  await abrirEcra(servidor(EM_DIA));
  expect(await screen.findByText(/^Em dia: em todas as séries abertas/)).toBeVisible();
  expect(screen.getByRole('row', { name: /FAT\/2027/ })).toHaveTextContent('FAT/20271212Aberta');
  expect(screen.getByRole('row', { name: /VND\/2026/ })).toHaveTextContent('VND/20263—Encerrada');
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
});

it('atrasado: diz que se acerta sozinho', async () => {
  await abrirEcra(servidor({ ...EM_DIA, situacao: 'ATRASADO' }));
  expect(await screen.findByText(/acerta-se sozinho na emissão seguinte/)).toBeVisible();
});

it.each([
  ['REPOSICAO', false, /^Repôs-se uma cópia/],
  ['BASE_ATRASADA', false, /^A base de dados voltou atrás/],
  ['REGISTO_EM_FALTA', false, /não existe ou não se consegue aproveitar/],
  ['REGISTO_DIVERGENTE', false, /não são da mesma história/],
  ['REPOSICAO', true, /^Quando se detectou, tinha-se reposto uma cópia/],
  ['BASE_ATRASADA', true, /^Quando se detectou, a base de dados tinha voltado atrás/],
  ['REGISTO_EM_FALTA', true, /^Quando se detectou.*faltava.*agora na pasta de dados prova/],
  ['REGISTO_DIVERGENTE', true, /^Quando se detectou.*não eram da mesma história/],
] as const)('por confirmar (%s, pode continuar: %s): explica o que aconteceu', async (motivo, podeContinuar, texto) => {
  await abrirEcra(servidor({ ...POR_CONFIRMAR, motivo, podeContinuar }));
  expect(await screen.findByText(texto)).toBeVisible();
  expect(screen.getByText(/as cópias de segurança e as consultas continuam a funcionar/)).toBeVisible();
});

const EM_FALTA: Registo = { ...POR_CONFIRMAR, motivo: 'REGISTO_EM_FALTA', podeContinuar: false };

it.each([
  ['REGISTO_EM_FALTA', /foi movido, reponha-o na pasta de dados antes de decidir.*Só se não o conseguir recuperar/],
  ['REGISTO_DIVERGENTE', /o mais recente desta Instalação.*nunca uma cópia antiga.*Só se não o tiver/],
  ['REPOSICAO', /o mais recente desta Instalação.*Só se não o tiver/],
] as const)('sem prova (%s) não oferece continuar e diz o que tentar antes de encerrar', async (motivo, texto) => {
  await abrirEcra(servidor({ ...EM_FALTA, motivo }));
  expect(await screen.findByRole('button', { name: ENCERRAR })).toBeVisible();
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  expect(screen.getByText(/Não se pode continuar/)).toHaveTextContent(texto);
});

it.each(['REPOSICAO', 'REGISTO_DIVERGENTE'] as const)('desmentido pelo disco das cópias (%s): diz que só se pode encerrar', async (motivo) => {
  await abrirEcra(servidor({ ...EM_FALTA, motivo, soEncerrar: 'DESMENTIDO' }));
  expect(await screen.findByRole('button', { name: ENCERRAR })).toBeVisible();
  expect(screen.getByText(/disco das cópias.*números mais recentes/)).toBeVisible();
  expect(screen.getByText(/Só se pode encerrar/)).toHaveTextContent('Tirar o disco, ligar outro ou trocar o ficheiro do registo não muda isto');
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  expect(screen.queryByText(/ponha-o na pasta de dados|não são da mesma história/)).not.toBeInTheDocument();
});

it('com o disco das cópias sem responder, manda ligá-lo antes de encerrar', async () => {
  const simulador = servidor({ ...POR_CONFIRMAR, podeContinuar: false, soEncerrar: 'DESTINO_SEM_RESPOSTA' });
  const utilizador = await abrirEcra(simulador);
  expect(await screen.findByText(/o disco das cópias não responde/)).toHaveTextContent('Ligue-o ao computador do Servidor e volte a verificar');
  expect(screen.getByText(/^Quando se detectou, a base de dados tinha voltado atrás/)).toBeVisible();
  expect(screen.queryByText(/não prova os últimos números/)).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  simulador.rotas['GET /series/registo'] = () => resposta(200, POR_CONFIRMAR);
  await utilizador.click(screen.getByRole('button', { name: 'Voltar a verificar' }));
  expect(await screen.findByRole('button', { name: CONTINUAR })).toBeVisible();
});

const DA_OUTRA: Registo = { ...POR_CONFIRMAR, podeContinuar: false, soEncerrar: 'OUTRA_NATUREZA' };

it('com séries da outra natureza no registo, explica e só oferece encerrar', async () => {
  const simulador = servidor(DA_OUTRA);
  const utilizador = await abrirEcra(simulador);
  expect(await screen.findByText(/^Não se pode continuar/)).toHaveTextContent(/séries abertas que não condizem com esta base de dados.*Encerre as séries/);
  expect(screen.getByText(/^Quando se detectou, a base de dados tinha voltado atrás/)).toBeVisible();
  expect(screen.queryByText(/Licença certa|não prova os últimos números/)).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  aoDecidir(simulador, () => resposta(200, EM_DIA));
  await decidir(utilizador, ENCERRAR);
  expect(await screen.findByText('Decisão registada.')).toBeVisible();
  expect(decisoes(simulador)).toEqual([{ decisao: 'ENCERRAR' }]);
});

const saude = (ensaio: boolean) => () => resposta<Esquemas['Saude']>(200, { servidor: 'OK', baseDados: 'OK', versao: '0.1.0', ensaio });

it('ao encerrar, diz se a base fica de ensaio, mesmo que a Licença se tenha importado agora mesmo', async () => {
  const simulador = servidor();
  simulador.rotas['GET /saude'] = saude(false);
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(await screen.findByRole('button', { name: ENCERRAR }));
  expect(await screen.findByRole('alertdialog')).not.toHaveTextContent('ensaio');
  simulador.rotas['GET /saude'] = saude(true);
  await utilizador.click(screen.getByRole('button', { name: ENCERRAR }));
  await waitFor(() => expect(screen.getByRole('alertdialog')).toHaveTextContent(/fica de ensaio para sempre.*não tem valor fiscal.*Isto não se desfaz/));
  expect(decisoes(simulador)).toEqual([]);
});

it('se não conseguir saber se a base fica de ensaio, não pede a confirmação', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  const encerrar = await screen.findByRole('button', { name: ENCERRAR });
  simulador.rotas['GET /saude'] = recusar('ERRO_INTERNO', 500);
  await utilizador.click(encerrar);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
  expect(decisoes(simulador)).toEqual([]);
});

it('NATUREZA_DIFERENTE ao continuar não manda importar outra Licença; ao encerrar, manda', async () => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = recusar('NATUREZA_DIFERENTE', 409);
  const utilizador = await abrirEcra(simulador);
  await decidir(utilizador, ENCERRAR);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.NATUREZA_DIFERENTE);
  aoDecidir(simulador, () => resposta(200, DA_OUTRA));
  await decidir(utilizador);
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(/^Nada se decidiu.*Só se pode encerrar/));
  expect(screen.getByRole('alert')).not.toHaveTextContent(/Licença/);
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
});

const RELOGIO: Registo = { ...EM_DIA, soEncerrar: 'RELOGIO_ADIANTADO' };

it('encerrado com o relógio adiantado: explica e deixa encerrar outra vez', async () => {
  const simulador = servidor(RELOGIO);
  const utilizador = await abrirEcra(simulador);
  expect(await screen.findByText(/relógio do Servidor adiantado/)).toHaveTextContent(/Confirme primeiro que o relógio está certo.*já tenha saído com data futura.*só volta a emitir a partir dessa data/);
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  aoDecidir(simulador, () => resposta(200, EM_DIA));
  await decidir(utilizador, ENCERRAR);
  expect(await screen.findByText('Decisão registada.')).toBeVisible();
  expect(decisoes(simulador)).toEqual([{ decisao: 'ENCERRAR' }]);
  expect(screen.queryByRole('button', { name: ENCERRAR })).not.toBeInTheDocument();
});

it('o Início avisa das séries presas ao relógio adiantado', async () => {
  await entrar(abrir(servidor(RELOGIO)));
  expect(await screen.findByText(/Há séries que só aceitam datas futuras/)).toBeVisible();
});

it.each(['DESMENTIDO', 'OUTRA_NATUREZA', 'DESTINO_SEM_RESPOSTA', 'SEM_PROVA'] as const)('o Início não culpa o relógio quando a razão é outra (%s)', async (soEncerrar) => {
  await entrar(abrir(servidor({ ...POR_CONFIRMAR, podeContinuar: false, soEncerrar })));
  expect(await screen.findByText(/A numeração está por confirmar/)).toBeVisible();
  expect(screen.queryByText(/Há séries que só aceitam datas futuras/)).not.toBeInTheDocument();
});

it('cada botão tem por cima o efeito dele', async () => {
  await abrirEcra(servidor());
  const caixa = (nome: string) => screen.getByRole('button', { name: nome }).parentElement;
  await screen.findByRole('button', { name: CONTINUAR });
  expect(caixa(CONTINUAR)).toHaveTextContent('Segue do último número que o registo prova');
  expect(caixa(ENCERRAR)).toHaveTextContent('Fecha todas as séries abertas');
});

it('antes de pedir a confirmação relê: mostra o que mudou entretanto', async () => {
  const simulador = servidor(EM_FALTA);
  const utilizador = await abrirEcra(simulador);
  const encerrar = await screen.findByRole('button', { name: ENCERRAR });
  simulador.rotas['GET /series/registo'] = () => resposta(200, POR_CONFIRMAR);
  await utilizador.click(encerrar);
  expect(await screen.findByRole('alertdialog')).toHaveTextContent('já se pode continuar sem encerrar');
  expect(screen.getByRole('button', { name: CONTINUAR })).toBeVisible();
  expect(decisoes(simulador)).toEqual([]);
});

it.each([
  [CONTINUAR, EM_DIA, 'já não há nada por decidir'],
  [ENCERRAR, EM_DIA, 'já não há nada por decidir'],
  [CONTINUAR, { ...POR_CONFIRMAR, podeContinuar: false }, 'já não se pode continuar'],
])('«%s» que deixou de ser possível não se confirma, e diz-se (%#)', async (botao, depois, texto) => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  const carregar = await screen.findByRole('button', { name: botao });
  simulador.rotas['GET /series/registo'] = () => resposta(200, depois);
  await utilizador.click(carregar);
  expect(await screen.findByRole('alert')).toHaveTextContent(`A situação mudou: ${texto}. Não se decidiu nada.`);
  expect(screen.getByRole('alert')).toHaveFocus();
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
  expect(decisoes(simulador)).toEqual([]);
});

it('enquanto relê não há confirmação, e se não conseguir reler não se decide', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  const carregar = await screen.findByRole('button', { name: CONTINUAR });
  const lenta = adiada();
  simulador.rotas['GET /series/registo'] = () => lenta.promessa;
  await utilizador.click(carregar);
  expect(screen.getByText('A verificar a situação…')).toBeVisible();
  expect(carregar).toHaveFocus();
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
  lenta.entregar(recusa('ERRO_INTERNO', 500));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
});

it('«Voltar a verificar» relê a situação', async () => {
  const simulador = servidor(EM_FALTA);
  const utilizador = await abrirEcra(simulador);
  const verificar = await screen.findByRole('button', { name: 'Voltar a verificar' });
  simulador.rotas['GET /series/registo'] = () => resposta(200, POR_CONFIRMAR);
  await utilizador.click(verificar);
  expect(await screen.findByRole('button', { name: CONTINUAR })).toBeVisible();
  expect(verificar).toHaveFocus();
});

it('ao voltar ao ecrã não se decide sobre a situação guardada', async () => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  await screen.findByRole('button', { name: CONTINUAR });
  await utilizador.click(await screen.findByRole('link', { name: 'Início' }));
  const lenta = adiada();
  simulador.rotas['GET /series/registo'] = () => lenta.promessa;
  await utilizador.click(await screen.findByRole('link', { name: 'Numeração' }));
  await screen.findByRole('table', { name: 'Séries' });
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  lenta.entregar(resposta(200, EM_DIA));
  expect(await screen.findByText(/^Em dia/)).toBeVisible();
});

it('com a decisão a caminho não há nada em que carregar', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /series/decisao'] = () => lenta.promessa;
  const utilizador = await abrirEcra(simulador);
  await decidir(utilizador);
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: ENCERRAR })).not.toBeInTheDocument();
  lenta.entregar(resposta(204));
  expect(await screen.findByText('Decisão registada.')).toBeVisible();
});

it('decidido sem o ficheiro se ler: não manda repetir o que não é preciso', async () => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = recusar('REGISTO_DE_SERIES_INDISPONIVEL', 503, { falha: 'leitura', decidido: 'sim' });
  const utilizador = await abrirEcra(simulador);
  await decidir(utilizador);
  const erro = await screen.findByRole('alert');
  expect(erro).toHaveTextContent('não é preciso decidir outra vez');
  expect(erro).toHaveTextContent('veja se a conta do serviço o pode ler');
  expect(erro).not.toHaveTextContent('repita o pedido');
});

it.each([
  [CONTINUAR, 'CONTINUAR'],
  [ENCERRAR, 'ENCERRAR'],
])('«%s» pede confirmação e só então decide', async (botao, decisao) => {
  const simulador = servidor();
  const utilizador = await abrirEcra(simulador);
  await utilizador.click(await screen.findByRole('button', { name: botao }));
  expect(await screen.findByRole('alertdialog')).toHaveTextContent('não se desfaz');
  await utilizador.click(screen.getByRole('button', { name: 'Voltar' }));
  expect(screen.getByRole('button', { name: botao })).toHaveFocus();
  expect(decisoes(simulador)).toEqual([]);
  aoDecidir(simulador, () => resposta(200, EM_DIA));
  await decidir(utilizador, botao);
  expect(await screen.findByText('Decisão registada.')).toBeVisible();
  expect(await screen.findByText(/^Em dia/)).toBeVisible();
  expect(decisoes(simulador)).toEqual([{ decisao }]);
});

it('SEM_PROVA: diz porquê e relê, já sem «Continuar»', async () => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = recusar('SEM_PROVA', 409);
  const utilizador = await abrirEcra(simulador);
  await screen.findByRole('button', { name: CONTINUAR });
  aoDecidir(simulador, () => resposta(200, { ...POR_CONFIRMAR, podeContinuar: false }));
  await decidir(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SEM_PROVA);
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
});

it('NAO_ENCONTRADO: já não há nada por decidir', async () => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = recusar('NAO_ENCONTRADO', 404);
  const utilizador = await abrirEcra(simulador);
  await screen.findByRole('button', { name: CONTINUAR });
  aoDecidir(simulador, () => resposta(200, EM_DIA));
  await decidir(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent('Já não há nada por decidir: veja a situação actual.');
  expect(await screen.findByText(/^Em dia/)).toBeVisible();
});

it.each([
  [{ falha: 'gravacao' }, ['Nada se decidiu.', MENSAGENS_ERRO.REGISTO_DE_SERIES_INDISPONIVEL]],
  [{ falha: 'leitura' }, ['Nada se decidiu.', REGISTO_ILEGIVEL]],
  [{ falha: 'gravacao', decidido: 'sim' }, ['A decisão ficou tomada', 'acerta-se na próxima emissão']],
  [{ falha: 'gravacao', decidido: 'sim', repetir: 'sim' }, ['A decisão ficou tomada', 'repita a decisão']],
])('registo indisponível ao decidir (%o)', async (detalhes, textos) => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = recusar('REGISTO_DE_SERIES_INDISPONIVEL', 503, detalhes);
  const utilizador = await abrirEcra(simulador);
  await decidir(utilizador, ENCERRAR);
  const erro = await screen.findByRole('alert');
  for (const texto of textos) expect(erro).toHaveTextContent(texto);
});

it.each([
  ['resposta ilegível', () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' })],
  ['com um erro do servidor', () => Promise.resolve(recusa('ERRO_INTERNO', 500))],
])('uma decisão em dúvida (%s) relê a situação antes de se poder repetir', async (_caso, falha) => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = falha;
  const utilizador = await abrirEcra(simulador);
  await screen.findByRole('button', { name: CONTINUAR });
  const lenta = adiada();
  aoDecidir(simulador, () => lenta.promessa);
  await decidir(utilizador);
  expect(await screen.findByText(/Não se sabe se a decisão ficou tomada/)).toBeVisible();
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  // A releitura falha: continua sem se poder repetir, e há como tentar outra vez.
  lenta.entregar(recusa('ERRO_INTERNO', 500));
  const reler = await screen.findByRole('button', { name: 'Voltar a verificar' });
  expect(screen.queryByRole('button', { name: CONTINUAR })).not.toBeInTheDocument();
  simulador.rotas['GET /series/registo'] = () => resposta(200, POR_CONFIRMAR);
  await utilizador.click(reler);
  expect(await screen.findByRole('button', { name: CONTINUAR })).toBeEnabled();
  expect(decisoes(simulador)).toHaveLength(1);
});

it('sem resposta do servidor, ao voltar a ligação a situação é relida e a dúvida continua dita', async () => {
  const simulador = servidor();
  simulador.rotas['POST /series/decisao'] = () => {
    simulador.rotas['GET /series/registo'] = () => resposta(200, EM_DIA);
    return Promise.reject({ codigo: 'SERVIDOR_INACESSIVEL' });
  };
  const utilizador = await abrirEcra(simulador);
  await decidir(utilizador);
  await utilizador.click(await screen.findByRole('button', { name: 'Tentar novamente' }));
  // A releitura pode chegar antes de a área deixar de estar escondida.
  await waitFor(() => expect(screen.getByText(/^Em dia/)).toBeVisible());
  expect(screen.getByText(/Não se sabe se a decisão ficou tomada/)).toBeVisible();
  expect(decisoes(simulador)).toHaveLength(1);
});

it('quem só consulta não decide', async () => {
  await abrirEcra(servidor(POR_CONFIRMAR, ['core_tenancy:ver']));
  expect(await screen.findByText(/voltado atrás/)).toBeVisible();
  expect(screen.queryByRole('button', { name: new RegExp(`${CONTINUAR}|Encerrar`) })).not.toBeInTheDocument();
  expect(screen.getByText(/Quem pode configurar a empresa/)).toBeVisible();
});

it('em Leitura decide-se na mesma', async () => {
  const simulador = servidor();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos());
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
  const utilizador = await abrirEcra(simulador);
  await decidir(utilizador);
  expect(await screen.findByText('Decisão registada.')).toBeVisible();
});

it('o Início avisa quando a numeração está por confirmar, e só a quem a pode ver', async () => {
  const utilizador = abrir(servidor());
  await entrar(utilizador);
  expect(await screen.findByText(/A numeração está por confirmar/)).toBeVisible();
  await utilizador.click(screen.getByRole('link', { name: 'Ver a numeração' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Numeração' })).toBeVisible();
});

it('sem permissão não se consulta nem há ecrã', async () => {
  const simulador = servidor(POR_CONFIRMAR, []);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await screen.findByText('Escolha um módulo no menu.');
  expect(screen.queryByRole('link', { name: 'Numeração' })).not.toBeInTheDocument();
  expect(screen.queryByText(/por confirmar/)).not.toBeInTheDocument();
  expect(simulador.pedidos.filter((p) => p.caminho.startsWith('/series'))).toEqual([]);
});
