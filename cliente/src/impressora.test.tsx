import { screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import type { Impressora } from './ligacao/contrato';
import { MENSAGENS_LIGACAO } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { Simulador, resposta } from './testes/simulador';

const DE_REDE: Impressora = {
  ligacao: { tipo: 'REDE', endereco: '192.168.1.50', porta: 9100 },
  colunas: 42,
  paginaDeCodigo: { nome: 'IBM860', numero: 3 },
};

async function abrirEcra(preparar: (simulador: Simulador) => void = () => {}) {
  const simulador = new Simulador();
  comSessao(simulador);
  preparar(simulador);
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(screen.getByRole('link', { name: 'Impressora' }));
  await screen.findByRole('heading', { name: 'Impressora deste computador' });
  await screen.findByRole('button', { name: 'Guardar a impressora' });
  return { simulador, utilizador };
}

const guardar = () => screen.getByRole('button', { name: 'Guardar a impressora' });

it('guarda uma impressora de rede, com a porta 9100 por omissão, e mostra o estado', async () => {
  const { simulador, utilizador } = await abrirEcra((s) => (s.estadoDaImpressora = 'PRONTA'));
  expect(screen.getByText('Nenhuma impressora escolhida.')).toBeVisible();
  expect(screen.getByLabelText('Porta')).toHaveValue('9100');
  await preencher(utilizador, { 'Endereço da impressora': ' 192.168.1.50 ' });
  await utilizador.selectOptions(screen.getByLabelText('Colunas'), '42');
  await utilizador.selectOptions(screen.getByLabelText('Página de código'), 'IBM860');
  expect(screen.getByLabelText('Número da página de código')).toHaveValue('3');
  await utilizador.click(guardar());
  expect(await screen.findByText('Impressora guardada.')).toBeVisible();
  expect(simulador.impressora).toEqual(DE_REDE);
  expect(await screen.findByText('Estado: Pronta')).toBeVisible();
  expect(screen.getByText(/«impressa».*«enviada, sem confirmação»/)).toBeVisible();
});

it('escolhe uma fila do sistema e diz que nunca há confirmação', async () => {
  const { simulador, utilizador } = await abrirEcra((s) => (s.filas = ['Balcao', 'Escritorio']));
  await utilizador.click(screen.getByRole('radio', { name: 'Fila do sistema' }));
  await utilizador.selectOptions(await screen.findByLabelText('Fila'), 'Escritorio');
  await utilizador.click(guardar());
  await screen.findByText('Impressora guardada.');
  expect(simulador.impressora?.ligacao).toEqual({ tipo: 'FILA', nome: 'Escritorio' });
  expect(screen.getByText(/fica sempre «enviada, sem confirmação»/)).toBeVisible();
});

it('mostra a guardada, volta a ler o estado e esquece-a sem perder o foco', async () => {
  const { simulador, utilizador } = await abrirEcra((s) => {
    s.impressora = DE_REDE;
    s.estadoDaImpressora = 'SEM_PAPEL';
  });
  expect(screen.getByText('Rede 192.168.1.50:9100, 42 colunas, IBM860 (3)')).toBeVisible();
  expect(screen.getByLabelText('Endereço da impressora')).toHaveValue('192.168.1.50');
  expect(await screen.findByText('Estado: Sem papel')).toBeVisible();
  simulador.estadoDaImpressora = 'TAMPA_ABERTA';
  await utilizador.click(screen.getByRole('button', { name: 'Ver o estado outra vez' }));
  expect(await screen.findByText('Estado: Tampa aberta')).toBeVisible();
  await utilizador.click(screen.getByRole('button', { name: 'Esquecer a impressora' }));
  expect(await screen.findByText('Nenhuma impressora escolhida.')).toBeVisible();
  expect(simulador.impressora).toBeNull();
  expect(document.body).not.toHaveFocus();
});

it('uma recusa ao guardar mantém a anterior e o que se escreveu', async () => {
  const { simulador, utilizador } = await abrirEcra((s) => {
    s.impressora = DE_REDE;
    s.falhaAoGuardarImpressora = 'IMPRESSORA_INVALIDA';
  });
  await preencher(utilizador, { 'Endereço da impressora': 'http://x' });
  await utilizador.click(guardar());
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_LIGACAO.IMPRESSORA_INVALIDA);
  expect(screen.getByLabelText('Endereço da impressora')).toHaveValue('http://x');
  expect(simulador.impressora).toEqual(DE_REDE);
  expect(screen.queryByText('Impressora guardada.')).not.toBeInTheDocument();
});

it('não entrega à ligação uma porta ou um número que não são números', async () => {
  const { simulador, utilizador } = await abrirEcra();
  await preencher(utilizador, { 'Endereço da impressora': '10.0.0.2', Porta: '91x' });
  await utilizador.click(guardar());
  expect(await screen.findByRole('alert')).toHaveTextContent('A porta vai de 1 a 65535.');
  await preencher(utilizador, { Porta: '9100', 'Número da página de código': '256' });
  await utilizador.click(guardar());
  expect(await screen.findByText('O número da página de código vai de 0 a 255.')).toBeVisible();
  expect(simulador.impressora).toBeNull();
});

it('filas: erro com nova tentativa, e a lista vazia explica-se', async () => {
  const { simulador, utilizador } = await abrirEcra((s) => (s.falhaNasFilas = 'IMPRESSORA_INACESSIVEL'));
  await utilizador.click(screen.getByRole('radio', { name: 'Fila do sistema' }));
  await screen.findByRole('alert');
  simulador.falhaNasFilas = null;
  await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
  expect(await screen.findByText('Não há filas de impressão neste computador.')).toBeVisible();
  await utilizador.click(guardar());
  expect(await screen.findByText('Escolha a fila.')).toBeVisible();
});

it('imprime a folha de teste com a largura e a página guardadas', async () => {
  const { simulador, utilizador } = await abrirEcra((s) => {
    s.impressora = DE_REDE;
    s.rotas['POST /impressoes/prova'] = () => resposta(200, { conteudo: 'Zm9saGE=' });
  });
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir folha de teste' }));
  expect(await screen.findByText('Impresso.')).toBeVisible();
  expect(simulador.impressos).toEqual(['Zm9saGE=']);
  const pedido = simulador.pedidos.find((p) => p.caminho === '/impressoes/prova');
  expect(pedido?.corpo).toEqual({ colunas: 42, paginaDeCodigo: DE_REDE.paginaDeCodigo });
});

it('sem impressora guardada não há folha de teste; a falha da impressora diz-se', async () => {
  const { utilizador, simulador } = await abrirEcra();
  expect(screen.queryByRole('button', { name: 'Imprimir folha de teste' })).not.toBeInTheDocument();
  simulador.rotas['POST /impressoes/prova'] = () => resposta(200, { conteudo: 'Zm9saGE=' });
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  await preencher(utilizador, { 'Endereço da impressora': '192.168.1.50' });
  await utilizador.click(guardar());
  const prova = await screen.findByRole('button', { name: 'Imprimir folha de teste' });
  await utilizador.click(prova);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_LIGACAO.SEM_PAPEL);
  expect(prova).toHaveFocus();
});
