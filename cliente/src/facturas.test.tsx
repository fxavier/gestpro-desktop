import { focusManager } from '@tanstack/react-query';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import type { Pedido } from './ligacao/contrato';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, MENSAGENS_LIGACAO, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { CIMENTO, comPermissoes, FACTURA, IMPRESSORA, JOSE, LICENCA_EM_LEITURA, TAXAS } from './testes/dados';
import { adiada, LICENCA_VALIDA, modulos, recusa, resposta, Simulador } from './testes/simulador';

const TUDO = ['faturacao:ver', 'faturacao:fatura:emitir', 'clientes:ver', 'produtos:ver'];

function servidor(permissoes = TUDO, faturacao: 'ACTIVO' | 'LEITURA' = 'ACTIVO') {
  const simulador = new Simulador();
  simulador.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: faturacao }));
  simulador.rotas['GET /faturas'] = () => resposta(200, { itens: [FACTURA], total: 1 });
  simulador.rotas['GET /faturas/{id}'] = (_pedido, id) => resposta(200, { ...FACTURA, id });
  simulador.rotas['GET /faturas/{id}/pdf'] = () => resposta(200);
  simulador.rotas['POST /faturas'] = (pedido) =>
    resposta(201, { ...FACTURA, id: (pedido.corpo as Esquemas['PedidoDeFatura']).id });
  simulador.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE], total: 1 });
  simulador.rotas['GET /produtos'] = () => resposta(200, { itens: [CIMENTO], total: 1 });
  simulador.rotas['GET /taxas'] = () => resposta(200, TAXAS);
  comSessao(simulador, comPermissoes(permissoes));
  return simulador;
}

async function abrirFacturas(simulador: Simulador) {
  const utilizador = abrir(simulador);
  await entrar(utilizador);
  await utilizador.click(await screen.findByRole('link', { name: 'Facturas' }));
  await screen.findByRole('rowheader', { name: FACTURA.numero });
  return utilizador;
}

async function abrirNova(simulador: Simulador) {
  const utilizador = await abrirFacturas(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Nova factura' }));
  await screen.findByRole('heading', { level: 1, name: 'Nova factura' });
  return utilizador;
}

const linha = (n: number) => within(screen.getByRole('group', { name: `Linha ${n}` }));

async function escolherCliente(utilizador: UserEvent) {
  await preencher(utilizador, { 'Pesquisar cliente': 'José' });
  await utilizador.click(await screen.findByRole('button', { name: `Escolher ${JOSE.nome}` }));
}

async function escreverLinha(utilizador: UserEvent, n: number, campos: Record<string, string>) {
  for (const [rotulo, valor] of Object.entries(campos)) {
    const campo = linha(n).getByLabelText(rotulo);
    await utilizador.clear(campo);
    await utilizador.type(campo, valor);
  }
}

async function preencherFactura(utilizador: UserEvent) {
  await escolherCliente(utilizador);
  await escreverLinha(utilizador, 1, { Descrição: 'Serviço', Quantidade: '1', 'Preço unitário (MT)': '100' });
}

async function confirmar(utilizador: UserEvent) {
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Confirmar e emitir' }));
}

const repetir = async (utilizador: UserEvent) => utilizador.click(await screen.findByRole('button', { name: 'Repetir' }));

/** Faz as consultas voltarem a ler, como quando a janela recupera o foco. */
const reler = () =>
  act(async () => {
    focusManager.setFocused(false);
    focusManager.setFocused(true);
  });

async function emDuvida(utilizador: UserEvent) {
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  await screen.findByText(/Não se sabe se a factura foi emitida/);
}

const emissoes = (simulador: Simulador) =>
  simulador.pedidos
    .filter((p) => p.metodo === 'POST' && p.caminho === '/faturas')
    .map((p) => p.corpo as Esquemas['PedidoDeFatura']);

it('lista as facturas, com as vencidas, e consulta uma com o PDF', async () => {
  const simulador = servidor();
  const utilizador = await abrirFacturas(simulador);
  const fila = screen.getByRole('rowheader', { name: FACTURA.numero }).parentElement;
  // Os dias são os de Maputo: 22h30 UTC já é o dia seguinte.
  expect(fila).toHaveTextContent('11/03/2026');
  expect(fila).toHaveTextContent('Vencida');
  expect(fila).toHaveTextContent('6381,80');

  await utilizador.click(screen.getByRole('link', { name: FACTURA.numero }));
  expect(await screen.findByRole('heading', { level: 1, name: `Factura ${FACTURA.numero}` })).toHaveFocus();
  expect(screen.getByRole('rowheader', { name: /Livro escolar/ }).parentElement).toHaveTextContent(
    /Isento nos termos do Código do IVA.*3.*250,00.*0,00.*0%.*750,00/,
  );
  expect(screen.getByText(FACTURA.hash)).toBeVisible();
  expect(screen.getByText('776,80', { selector: 'dd' })).toBeVisible();

  await utilizador.click(screen.getByRole('button', { name: 'Abrir PDF' }));
  expect(simulador.pedidos.at(-1)).toMatchObject({ caminho: `/faturas/${FACTURA.id}/pdf`, testemunho: 'testemunho-1' });

  simulador.rotas['GET /faturas/{id}/pdf'] = () => recusa('PDF_ALTERADO', 409);
  await utilizador.click(screen.getByRole('button', { name: 'Abrir PDF' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.PDF_ALTERADO);

  simulador.falha = 'DOCUMENTO_NAO_ABERTO';
  await utilizador.click(screen.getByRole('button', { name: 'Abrir PDF' }));
  expect(await screen.findByText(MENSAGENS_LIGACAO.DOCUMENTO_NAO_ABERTO)).toBeVisible();
});

it('emite: escolhe cliente e produto, mostra a estimativa, confirma e abre a factura', async () => {
  const simulador = servidor();
  const antes = Date.now();
  const utilizador = await abrirNova(simulador);
  await escolherCliente(utilizador);

  await utilizador.type(linha(1).getByLabelText('Pesquisar produto'), 'cim');
  await utilizador.click(await linha(1).findByRole('button', { name: `Escolher ${CIMENTO.nome}` }));
  expect(linha(1).getByLabelText('Descrição')).toHaveValue(CIMENTO.nome);
  expect(linha(1).getByLabelText('Preço unitário (MT)')).toHaveValue('485,50');
  expect(linha(1).getByLabelText('Taxa de IVA')).toHaveValue('0.16');
  await escreverLinha(utilizador, 1, { Quantidade: '10' });

  await utilizador.click(screen.getByRole('button', { name: 'Juntar linha' }));
  await escreverLinha(utilizador, 2, { Descrição: 'Livro escolar', Quantidade: '3,0', 'Preço unitário (MT)': '250' });
  expect(linha(2).queryByLabelText('Motivo de isenção')).not.toBeInTheDocument();
  await utilizador.selectOptions(linha(2).getByLabelText('Taxa de IVA'), '0');
  await escreverLinha(utilizador, 2, { 'Motivo de isenção': 'Isento nos termos do Código do IVA' });
  await preencher(utilizador, { Observações: 'Entrega na obra' });

  const estimativa = screen.getByRole('region', { name: 'Totais (estimativa)' });
  expect(estimativa).toHaveTextContent(`Subtotal${(5605).toLocaleString('pt-PT')},00`);
  expect(estimativa).toHaveTextContent('IVA776,80');
  expect(estimativa).toHaveTextContent(`Total${(6381).toLocaleString('pt-PT')},80`);

  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  const pergunta = await screen.findByRole('alertdialog', { name: 'Emitir esta factura?' });
  expect(pergunta).toHaveFocus();
  expect(pergunta).toHaveTextContent('não se pode alterar');
  expect(emissoes(simulador)).toHaveLength(0);
  expect(linha(1).getByLabelText('Quantidade')).toBeDisabled();
  await utilizador.click(within(pergunta).getByRole('button', { name: 'Voltar a editar' }));
  expect(linha(1).getByLabelText('Quantidade')).toBeEnabled();
  await confirmar(utilizador);

  expect(await screen.findByRole('heading', { level: 1, name: `Factura ${FACTURA.numero}` })).toBeVisible();
  expect(screen.getByRole('status')).toHaveTextContent(`Factura ${FACTURA.numero} emitida.`);
  const [pedido] = emissoes(simulador);
  expect(pedido).toEqual({
    id: expect.stringMatching(/^[0-9a-f-]{36}$/),
    cliente: JOSE.id,
    dataEmissao: expect.any(String),
    dataVencimento: expect.any(String),
    observacoes: 'Entrega na obra',
    linhas: [
      { produto: CIMENTO.id, descricao: CIMENTO.nome, quantidade: '10', precoUnitario: '485.50', taxaIva: '0.16' },
      {
        descricao: 'Livro escolar',
        quantidade: '3.0',
        precoUnitario: '250',
        taxaIva: '0',
        motivoIsencao: 'Isento nos termos do Código do IVA',
      },
    ],
  });
  const emissao = Date.parse(pedido?.dataEmissao ?? '');
  expect(emissao).toBeGreaterThanOrEqual(antes);
  expect(emissao).toBeLessThanOrEqual(Date.now());
  expect(Date.parse(pedido?.dataVencimento ?? '') - emissao).toBe(JOSE.diasPagamento * 86_400_000);

  // A seguinte é outra factura, em branco.
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Nova factura' }));
  expect(await screen.findByLabelText('Pesquisar cliente')).toHaveValue('');
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  await screen.findByRole('status');
  expect(emissoes(simulador)[1]?.id).not.toBe(pedido?.id);
});

it('a data de emissão é a hora de Maputo e o vencimento acompanha-a', async () => {
  const simulador = servidor();
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  fireEvent.change(screen.getByLabelText('Data de emissão (hora de Maputo)'), { target: { value: '2026-03-10T00:30' } });
  expect(screen.getByLabelText('Data de vencimento')).toHaveValue('2026-04-09');
  await confirmar(utilizador);
  await screen.findByRole('status');
  expect(emissoes(simulador)[0]?.dataEmissao).toBe('2026-03-09T22:30:00.000Z');
  expect(emissoes(simulador)[0]?.dataVencimento).toBe('2026-04-08T22:30:00.000Z');
});

it('a taxa de um produto é a da sua categoria no dia da emissão, até alguém escolher outra', async () => {
  const simulador = servidor();
  simulador.rotas['GET /taxas'] = () =>
    resposta(200, {
      ...TAXAS,
      iva: [
        { categoria: 'NORMAL', taxa: '0.17', desde: '2026-03-10' },
        { categoria: 'NORMAL', taxa: '0.16', desde: '2023-01-01', ate: '2026-03-09' },
        { categoria: 'ISENTA', taxa: '0', desde: '2008-01-01' },
      ],
    });
  const utilizador = await abrirNova(simulador);
  await escolherCliente(utilizador);
  await utilizador.type(linha(1).getByLabelText('Pesquisar produto'), 'cim');
  await utilizador.click(await linha(1).findByRole('button', { name: `Escolher ${CIMENTO.nome}` }));
  await escreverLinha(utilizador, 1, { Quantidade: '1' });
  const emitirAs = (quando: string) =>
    fireEvent.change(screen.getByLabelText('Data de emissão (hora de Maputo)'), { target: { value: quando } });
  const taxa = () => linha(1).getByLabelText('Taxa de IVA');
  emitirAs('2026-03-10T00:00');
  expect(taxa()).toHaveValue('0.17');
  emitirAs('2026-03-09T23:59');
  expect(taxa()).toHaveValue('0.16');
  // Retirar o produto não muda o que se vê na linha.
  await utilizador.click(linha(1).getByRole('button', { name: 'Retirar produto' }));
  expect(taxa()).toHaveValue('0.16');
  await confirmar(utilizador);
  await screen.findByRole('status');
  expect(emissoes(simulador)[0]?.linhas[0]?.taxaIva).toBe('0.16');
});

it('um produto sem taxa no dia da emissão não chega a seguir', async () => {
  const simulador = servidor();
  simulador.rotas['GET /produtos'] = () =>
    resposta(200, { itens: [{ ...CIMENTO, categoriaIva: 'REDUZIDA', taxaIva: undefined }], total: 1 });
  simulador.rotas['GET /taxas'] = () => resposta(200, { ...TAXAS, iva: TAXAS.iva.filter((t) => t.categoria !== 'REDUZIDA') });
  const utilizador = await abrirNova(simulador);
  await escolherCliente(utilizador);
  await utilizador.type(linha(1).getByLabelText('Pesquisar produto'), 'cim');
  await utilizador.click(await linha(1).findByRole('button', { name: `Escolher ${CIMENTO.nome}` }));
  await escreverLinha(utilizador, 1, { Quantidade: '1' });
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  await screen.findByRole('alert');
  expect(linha(1).getByLabelText('Taxa de IVA')).toHaveAccessibleDescription(MENSAGENS_ERRO.TAXA_IVA_SEM_VIGENCIA);
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
});

it('dois cliques seguidos dão um só pedido', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /faturas'] = () => lenta.promessa;
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  const botao = await screen.findByRole('button', { name: 'Confirmar e emitir' });
  // No mesmo «act», o segundo clique chega antes de o ecrã se redesenhar.
  act(() => {
    botao.click();
    botao.click();
  });
  expect(emissoes(simulador)).toHaveLength(1);
  // Sair e voltar ao formulário a meio não deixa pedir outra vez.
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Nova factura' }));
  expect(await screen.findByRole('button', { name: 'Emitir factura' })).toBeDisabled();
  lenta.entregar(resposta(201, FACTURA));
  // Quem ficou no formulário encontra-o limpo.
  expect(await screen.findByText(/Factura FAT\/2026\/000001 emitida/)).toBeVisible();
  expect(emissoes(simulador)).toHaveLength(1);
});

it('depois de uma falha de rede repete com o mesmo id e os mesmos dados, mesmo saindo do ecrã', async () => {
  const simulador = servidor();
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  simulador.falha = 'SERVIDOR_INACESSIVEL';
  await confirmar(utilizador);
  await screen.findByRole('alertdialog', { name: 'Servidor indisponível' });
  simulador.falha = null;
  await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
  expect(await screen.findByText(/Não se sabe se a factura foi emitida/)).toHaveTextContent('sem risco');

  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Nova factura' }));
  expect(await screen.findByText(/Não se sabe se a factura foi emitida/)).toBeVisible();
  await repetir(utilizador);
  await screen.findByRole('status');
  const [primeiro, segundo] = emissoes(simulador);
  expect(segundo).toEqual(primeiro);
});

it.each(['ERRO_INTERNO', 'BASE_DADOS_INDISPONIVEL'] as const)('com %s também não se sabe se emitiu', async (codigo) => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () => recusa(codigo, 500);
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  expect(await screen.findByText(/Não se sabe se a factura foi emitida/)).toBeInTheDocument();
});

it.each([
  'EMPRESA_POR_PREENCHER',
  'NAO_ENCONTRADO',
  'CLIENTE_NAO_ATIVO',
  'TAXA_IVA_SEM_VIGENCIA',
  'MOTIVO_ISENCAO_EM_FALTA',
  'DESCONTO_EXCEDE_A_LINHA',
  'VENCIMENTO_ANTERIOR_A_EMISSAO',
  'SERIE_NAO_ENCONTRADA',
  'DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE',
  'VALOR_DEMASIADO_GRANDE',
  'SEM_PERMISSAO',
  'INSTALACAO_EM_LEITURA',
  'RELOGIO_RECUADO',
  'MODULO_DESLIGADO',
  'MODULO_INDISPONIVEL',
  'MODULO_EM_LEITURA',
] satisfies CodigoErro[])('emissão recusada: %s', async (codigo) => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () => recusa(codigo, 409);
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO[codigo]);
  expect(screen.queryByText(/Não se sabe se a factura foi emitida/)).not.toBeInTheDocument();
  // O que se escreveu fica, e a tentativa seguinte é a mesma factura.
  expect(linha(1).getByLabelText('Descrição')).toHaveValue('Serviço');
  await confirmar(utilizador);
  await screen.findByRole('alert');
  expect(emissoes(simulador)[1]?.id).toBe(emissoes(simulador)[0]?.id);
});

it('se o servidor diz que a taxa não vigora, relê as taxas e a tentativa seguinte leva a nova', async () => {
  const simulador = servidor();
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  simulador.rotas['POST /faturas'] = () => recusa('TAXA_IVA_SEM_VIGENCIA', 422);
  simulador.rotas['GET /taxas'] = () => resposta(200, { ...TAXAS, iva: [{ categoria: 'NORMAL', taxa: '0.17', desde: '2008-01-01' }] });
  await confirmar(utilizador);
  await screen.findByRole('alert');
  await confirmar(utilizador);
  await screen.findByRole('alert');
  expect(emissoes(simulador).map((e) => e?.linhas[0]?.taxaIva)).toEqual(['0.16', '0.17']);
});

it('com FATURA_JA_EMITIDA mostra a factura já emitida e só troca o id a pedido', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () => recusa('FATURA_JA_EMITIDA', 409);
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.FATURA_JA_EMITIDA);
  expect(screen.queryByRole('button', { name: /Emitir factura|Repetir/ })).not.toBeInTheDocument();
  expect(linha(1).getByLabelText('Descrição')).toBeDisabled();
  const antigo = emissoes(simulador)[0]?.id;
  await utilizador.click(screen.getByRole('link', { name: 'Ver a factura já emitida' }));
  await screen.findByRole('heading', { level: 1, name: `Factura ${FACTURA.numero}` });
  expect(simulador.pedidos.some((p) => p.caminho === `/faturas/${antigo}`)).toBe(true);
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Nova factura' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Emitir outra factura' }));
  expect(linha(1).getByLabelText('Descrição')).toBeEnabled();
  await confirmar(utilizador);
  await screen.findByRole('alert');
  expect(emissoes(simulador)[1]?.id).not.toBe(antigo);
});

it('os erros por campo do servidor ficam ligados aos campos da linha certa', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () =>
    recusa('PEDIDO_INVALIDO', 400, { 'linhas[0].quantidade': 'Tem de ser maior do que zero.', cliente: 'Não existe.' });
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  const alerta = await screen.findByRole('alert');
  expect(alerta).toHaveTextContent('Linha 1, Quantidade: Tem de ser maior do que zero.');
  const quantidade = linha(1).getByLabelText('Quantidade');
  expect(quantidade).toHaveAttribute('aria-invalid', 'true');
  expect(quantidade).toHaveAccessibleDescription('Tem de ser maior do que zero.');
  expect(screen.getByRole('group', { name: 'Cliente' })).toHaveAccessibleDescription('Não existe.');
});

it('sem cliente não pergunta nada', async () => {
  const simulador = servidor();
  const utilizador = await abrirNova(simulador);
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Cliente: Escolha um cliente.');
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
});

it('assinala o campo que passa os limites do contrato', async () => {
  const utilizador = await abrirNova(servidor());
  await preencherFactura(utilizador);
  await escreverLinha(utilizador, 1, { 'Desconto (MT)': '100,01' });
  expect(linha(1).getByLabelText('Desconto (MT)')).toHaveAccessibleDescription('O desconto não pode exceder o valor da linha.');
  await escreverLinha(utilizador, 1, { 'Desconto (MT)': '0', Quantidade: '1,00001' });
  expect(linha(1).getByLabelText('Quantidade')).toHaveAttribute('aria-invalid', 'true');
  await escreverLinha(utilizador, 1, { Quantidade: '100', 'Preço unitário (MT)': '99999999999' });
  expect(linha(1).getByLabelText('Quantidade')).toHaveAccessibleDescription('O valor da linha é demasiado grande.');
  // Cada linha cabe, a soma das duas já não.
  await escreverLinha(utilizador, 1, { Quantidade: '70' });
  await utilizador.click(screen.getByRole('button', { name: 'Juntar linha' }));
  await escreverLinha(utilizador, 2, { Quantidade: '70', 'Preço unitário (MT)': '99999999999' });
  expect(screen.getByRole('region', { name: 'Totais (estimativa)' })).toHaveTextContent(
    'O total chega a 10 biliões: o servidor não o aceita.',
  );
});

it('retirar uma linha não troca os dados das outras', async () => {
  const utilizador = await abrirNova(servidor());
  await escreverLinha(utilizador, 1, { Descrição: 'primeira' });
  await utilizador.click(screen.getByRole('button', { name: 'Juntar linha' }));
  await escreverLinha(utilizador, 2, { Descrição: 'segunda' });
  await utilizador.click(screen.getByRole('button', { name: 'Retirar linha 1' }));
  expect(linha(1).getByLabelText('Descrição')).toHaveValue('segunda');
  expect(screen.queryByRole('button', { name: /Retirar linha/ })).not.toBeInTheDocument();
});

it('só com faturacao:ver não se emite', async () => {
  await abrirFacturas(servidor(['faturacao:ver']));
  expect(screen.queryByRole('button', { name: 'Nova factura' })).not.toBeInTheDocument();
});

it.each([
  ['Instalação em Leitura', 'LEITURA', LICENCA_EM_LEITURA, MENSAGENS_ERRO.INSTALACAO_EM_LEITURA],
  ['módulo em Leitura', 'LEITURA', LICENCA_VALIDA, MENSAGENS_ERRO.MODULO_EM_LEITURA],
  ['relógio recuado', 'ACTIVO', { ...LICENCA_VALIDA, relogioRecuado: true }, MENSAGENS_ERRO.RELOGIO_RECUADO],
] as const)('%s: emitir aparece indisponível, com a razão, e consulta-se', async (_nome, estado, licenca, razao) => {
  // Em Leitura, o servidor tira a permissão de emitir das efectivas.
  const simulador = servidor(estado === 'LEITURA' ? ['faturacao:ver'] : TUDO, estado);
  simulador.rotas['GET /licenca'] = () => resposta(200, licenca);
  const utilizador = await abrirFacturas(simulador);
  const botao = screen.getByRole('button', { name: 'Nova factura' });
  expect(botao).toBeDisabled();
  expect(botao).toHaveAccessibleDescription(razao);
  await utilizador.click(screen.getByRole('link', { name: FACTURA.numero }));
  expect(await screen.findByRole('button', { name: 'Abrir PDF' })).toBeEnabled();
});

it('se a Leitura chegar com o formulário aberto, emitir fica indisponível', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () => {
    simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_EM_LEITURA);
    return recusa('INSTALACAO_EM_LEITURA', 409);
  };
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  const botao = await screen.findByRole('button', { name: 'Emitir factura' });
  await screen.findByText(/Instalação em Leitura\./);
  expect(botao).toBeDisabled();
  expect(botao).toHaveAccessibleDescription(MENSAGENS_ERRO.INSTALACAO_EM_LEITURA);
});

it('a dúvida mantém-se se a repetição for recusada antes de o servidor olhar para o id', async () => {
  const simulador = servidor();
  let vezes = 0;
  simulador.rotas['POST /faturas'] = () => recusa(++vezes === 1 ? 'ERRO_INTERNO' : 'RELOGIO_RECUADO', vezes === 1 ? 500 : 409);
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  await screen.findByText(/Não se sabe se a factura foi emitida/);
  await repetir(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.RELOGIO_RECUADO);
  expect(screen.getByText(/Não se sabe se a factura foi emitida/)).toBeVisible();
});

it('«Voltar a editar» devolve o foco ao botão de emitir', async () => {
  const utilizador = await abrirNova(servidor());
  await preencherFactura(utilizador);
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  await utilizador.click(screen.getByRole('button', { name: 'Voltar a editar' }));
  expect(screen.getByRole('button', { name: 'Emitir factura' })).toHaveFocus();
});

it('retirar uma linha tira os erros que eram pelo número da linha', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () => recusa('PEDIDO_INVALIDO', 400, { 'linhas[1].quantidade': 'Errada.' });
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await utilizador.click(screen.getByRole('button', { name: 'Juntar linha' }));
  await utilizador.click(screen.getByRole('button', { name: 'Juntar linha' }));
  await confirmar(utilizador);
  await screen.findByRole('alert');
  await utilizador.click(screen.getByRole('button', { name: 'Retirar linha 1' }));
  expect(linha(2).getByLabelText('Quantidade')).not.toHaveAttribute('aria-invalid');
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});

it('quem volta ao formulário a meio da emissão pode começar outra', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /faturas'] = () => lenta.promessa;
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Nova factura' }));
  lenta.entregar(resposta(201, FACTURA));
  await utilizador.click(await screen.findByRole('button', { name: 'Emitir outra' }));
  expect(screen.getByLabelText('Pesquisar cliente')).toHaveValue('');
});

it('se o relógio recuar com a pergunta aberta, ela fecha-se e o pedido antigo não segue', async () => {
  const simulador = servidor();
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  await screen.findByRole('alertdialog');
  simulador.rotas['GET /licenca'] = () => resposta(200, { ...LICENCA_VALIDA, relogioRecuado: true });
  await reler();
  await screen.findAllByText(MENSAGENS_ERRO.RELOGIO_RECUADO);
  await escreverLinha(utilizador, 1, { Quantidade: '20' });
  simulador.rotas['GET /licenca'] = () => resposta(200, LICENCA_VALIDA);
  await reler();
  await screen.findByRole('button', { name: 'Emitir factura' });
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
  await confirmar(utilizador);
  await screen.findByRole('status');
  expect(emissoes(simulador).map((p) => p.linhas[0]?.quantidade)).toEqual(['20']);
});

it('em dúvida, os campos ficam bloqueados: só se repete ou se vêem as facturas', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await abrirNova(simulador);
  await emDuvida(utilizador);
  expect(linha(1).getByLabelText('Quantidade')).toBeDisabled();
  expect(screen.getByLabelText('Data de vencimento')).toBeDisabled();
  expect(screen.queryByRole('button', { name: 'Emitir factura' })).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Repetir' })).toBeEnabled();
  expect(screen.getByRole('link', { name: 'Ver facturas' })).toBeVisible();
  // Uma recusa que só o servidor, depois de olhar para o id, podia dar desfaz a dúvida.
  simulador.rotas['POST /faturas'] = () => recusa('CLIENTE_NAO_ATIVO', 409);
  await repetir(utilizador);
  expect(await screen.findByRole('button', { name: 'Emitir factura' })).toBeEnabled();
  expect(screen.queryByText(/Não se sabe se a factura foi emitida/)).not.toBeInTheDocument();
});

it('a repetição envia o pedido tal como foi, mesmo que as taxas tenham mudado', async () => {
  const simulador = servidor();
  let vezes = 0;
  simulador.rotas['POST /faturas'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await abrirNova(simulador);
  await emDuvida(utilizador);
  simulador.rotas['GET /taxas'] = () => (vezes++, resposta(200, { ...TAXAS, iva: [{ categoria: 'NORMAL', taxa: '0.17', desde: '2008-01-01' }] }));
  await reler();
  expect(vezes).toBeGreaterThan(0);
  await repetir(utilizador);
  await screen.findByRole('alert');
  const [primeiro, segundo] = emissoes(simulador);
  expect(segundo).toEqual(primeiro);
  expect(segundo?.linhas[0]?.taxaIva).toBe('0.16');
});

it.each(['em dúvida', 'a caminho'])('sair com uma emissão %s guarda-a para o mesmo utilizador', async (quando) => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /faturas'] = () => (quando === 'a caminho' ? lenta.promessa : recusa('ERRO_INTERNO', 500));
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  const sairEEntrar = async (nomeUtilizador: string) => {
    await utilizador.click(screen.getByRole('button', { name: 'Sair' }));
    comSessao(simulador, { ...comPermissoes(TUDO), nomeUtilizador });
    await entrar(utilizador);
    await utilizador.click(await screen.findByRole('link', { name: 'Facturas' }));
    await utilizador.click(await screen.findByRole('button', { name: 'Nova factura' }));
  };

  await sairEEntrar('outra');
  expect(await screen.findByLabelText('Pesquisar cliente')).toHaveValue('');
  expect(screen.queryByText(/Não se sabe/)).not.toBeInTheDocument();
  await preencher(utilizador, { Observações: 'da outra pessoa' });

  await sairEEntrar('ana');
  expect(await screen.findByText(/Não se sabe se a factura foi emitida/)).toBeVisible();
  expect(linha(1).getByLabelText('Descrição')).toHaveValue('Serviço');
  simulador.rotas['POST /faturas'] = () => resposta(201, FACTURA);
  await repetir(utilizador);
  await screen.findByRole('status');
  const [primeiro, segundo] = emissoes(simulador);
  expect(segundo).toEqual(primeiro);
  // Resolvida a dúvida, não volta.
  await sairEEntrar('ana');
  expect(screen.queryByText(/Não se sabe/)).not.toBeInTheDocument();
});

it('sem mexer na data, a emissão é a do momento em que se pede a confirmação, e a pergunta mostra-a', async () => {
  const simulador = servidor();
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await new Promise((r) => setTimeout(r, 20));
  const antes = Date.now();
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  const pergunta = await screen.findByRole('alertdialog');
  const emMaputo = (instante: number, opcoes: Intl.DateTimeFormatOptions = {}) =>
    new Date(instante).toLocaleDateString('pt-PT', { timeZone: 'Africa/Maputo', ...opcoes });
  expect(pergunta).toHaveTextContent(`Emissão: ${emMaputo(antes)}`);
  expect(pergunta).toHaveTextContent(`Vencimento: ${emMaputo(antes + 30 * 86_400_000)}`);
  await utilizador.click(within(pergunta).getByRole('button', { name: 'Confirmar e emitir' }));
  await screen.findByRole('status');
  expect(Date.parse(emissoes(simulador)[0]?.dataEmissao ?? '')).toBeGreaterThanOrEqual(antes);
});

it('antes de perguntar, valida o vencimento e o motivo de isenção de cada linha', async () => {
  const simulador = servidor();
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await utilizador.selectOptions(linha(1).getByLabelText('Taxa de IVA'), '0');
  fireEvent.change(screen.getByLabelText('Data de vencimento'), { target: { value: '2000-01-01' } });
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  await screen.findByRole('alert');
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
  expect(screen.getByLabelText('Data de vencimento')).toHaveAccessibleDescription(MENSAGENS_ERRO.VENCIMENTO_ANTERIOR_A_EMISSAO);
  expect(linha(1).getByLabelText('Motivo de isenção')).toHaveAttribute('aria-invalid', 'true');
});

it.each([
  ['CLIENTE_NAO_ATIVO', () => screen.getByRole('group', { name: 'Cliente' })],
  ['VENCIMENTO_ANTERIOR_A_EMISSAO', () => screen.getByLabelText('Data de vencimento')],
  ['DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE', () => screen.getByLabelText('Data de emissão (hora de Maputo)')],
] as const)('%s aparece junto do campo', async (codigo, campo) => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () => recusa(codigo, 409);
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  await screen.findByRole('alert');
  expect(campo()).toHaveAccessibleDescription(MENSAGENS_ERRO[codigo]);
});

it('na quantidade, «1.500» não é 1,5: pede a vírgula', async () => {
  const simulador = servidor();
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await escreverLinha(utilizador, 1, { Quantidade: '1.500' });
  const quantidade = linha(1).getByLabelText('Quantidade');
  expect(quantidade).toHaveAccessibleDescription('Use a vírgula para as casas decimais.');
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
  await escreverLinha(utilizador, 1, { Quantidade: '1,500' });
  await confirmar(utilizador);
  await screen.findByRole('status');
  expect(emissoes(simulador)[0]?.linhas[0]?.quantidade).toBe('1.500');
});

it('se as taxas não se lerem, diz porquê e deixa tentar de novo', async () => {
  const simulador = servidor();
  simulador.rotas['GET /taxas'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await abrirNova(simulador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);
  simulador.rotas['GET /taxas'] = () => resposta(200, TAXAS);
  await utilizador.click(screen.getByRole('button', { name: 'Tentar novamente' }));
  expect(await linha(1).findByRole('option', { name: '16%' })).toBeInTheDocument();
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});

it('o foco segue para o controlo seguinte depois de escolher, mudar e retirar', async () => {
  const utilizador = await abrirNova(servidor());
  await escolherCliente(utilizador);
  expect(screen.getByLabelText('Data de emissão (hora de Maputo)')).toHaveFocus();
  await utilizador.click(screen.getByRole('button', { name: 'Mudar de cliente' }));
  expect(screen.getByLabelText('Pesquisar cliente')).toHaveFocus();

  await utilizador.type(linha(1).getByLabelText('Pesquisar produto'), 'cim');
  await utilizador.click(await linha(1).findByRole('button', { name: `Escolher ${CIMENTO.nome}` }));
  expect(linha(1).getByLabelText('Descrição')).toHaveFocus();
  await utilizador.click(linha(1).getByRole('button', { name: 'Retirar produto' }));
  expect(linha(1).getByLabelText('Pesquisar produto')).toHaveFocus();

  await utilizador.click(screen.getByRole('button', { name: 'Juntar linha' }));
  await utilizador.click(screen.getByRole('button', { name: 'Retirar linha 1' }));
  expect(linha(1).getByLabelText('Pesquisar produto')).toHaveFocus();
  await utilizador.click(screen.getByRole('button', { name: 'Juntar linha' }));
  await utilizador.click(screen.getByRole('button', { name: 'Retirar linha 2' }));
  expect(screen.getByRole('button', { name: 'Juntar linha' })).toHaveFocus();
});

it('uma factura que passa do limite de crédito avisa, sem impedir', async () => {
  const simulador = servidor();
  const avisoDeCredito = { utilizado: '6000.00', limite: '5000.00' };
  simulador.rotas['POST /faturas'] = (pedido) =>
    resposta(201, { ...FACTURA, id: (pedido.corpo as Esquemas['PedidoDeFatura']).id, avisoDeCredito });
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  await screen.findByRole('heading', { level: 1, name: `Factura ${FACTURA.numero}` });
  expect(await screen.findByText(/passa do limite de crédito: deve 6000,00 MT de um limite de 5000,00 MT/)).toBeVisible();
});

it('quem saiu e voltou ao formulário vê o aviso do limite de crédito', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /faturas'] = () => lenta.promessa;
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Nova factura' }));
  const [pedido] = emissoes(simulador);
  lenta.entregar(resposta(201, { ...FACTURA, id: pedido?.id, avisoDeCredito: { utilizado: '6000.00', limite: '5000.00' } }));
  expect(await screen.findByText(/passa do limite de crédito: deve 6000,00 MT/)).toBeVisible();
});

it('uma emissão com as séries por confirmar leva quem pode ao ecrã «Numeração»', async () => {
  const simulador = servidor([...TUDO, 'core_tenancy:ver']);
  simulador.rotas['POST /faturas'] = () => recusa('SERIES_POR_CONFIRMAR', 409);
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SERIES_POR_CONFIRMAR);
  await utilizador.click(screen.getByRole('link', { name: 'Ir para «Numeração»' }));
  expect(await screen.findByRole('heading', { level: 1, name: 'Numeração' })).toBeVisible();
});

it('sem permissão para a ver, a recusa não traz a ligação', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () => recusa('SERIES_POR_CONFIRMAR', 409);
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.SERIES_POR_CONFIRMAR);
  expect(screen.queryByRole('link', { name: /Numeração/ })).not.toBeInTheDocument();
});

const PEDIDA: Esquemas['ImpressaoPedida'] = { id: 'i1', segundaVia: false, conteudo: 'dGFsw6Nv' };
/** Como o servidor: a impressão tem o id que o Posto lhe deu. */
const pedida = (pedido: Pedido) =>
  resposta<Esquemas['ImpressaoPedida']>(201, { ...PEDIDA, id: (pedido.corpo as { id: string }).id });

function comImpressora(permissoes = TUDO) {
  const simulador = servidor(permissoes);
  simulador.impressora = IMPRESSORA;
  simulador.rotas['POST /faturas/{id}/impressoes'] = pedida;
  simulador.rotas['PUT /impressoes/{id}/resultado'] = () => resposta(204);
  return simulador;
}

async function abrirDetalhe(simulador: Simulador) {
  const utilizador = await abrirFacturas(simulador);
  await utilizador.click(screen.getByRole('link', { name: FACTURA.numero }));
  await screen.findByRole('heading', { level: 1, name: `Factura ${FACTURA.numero}` });
  return utilizador;
}

const talao = () => screen.findByRole('button', { name: /^Imprimir talão/ });
const impressoes = (simulador: Simulador) =>
  simulador.pedidos.filter((p) => p.caminho.endsWith('/impressoes') && p.metodo === 'POST').map((p) => p.corpo as { id: string });
const resultados = (simulador: Simulador) =>
  simulador.pedidos.filter((p) => p.caminho.endsWith('/resultado')).map((p) => ({ caminho: p.caminho, ...(p.corpo as object) }));
const doResultado = (id: string | undefined, resultado: string, motivo?: string) => ({
  caminho: `/impressoes/${id}/resultado`,
  resultado,
  ...(motivo && { motivo }),
});

it('imprime o talão: pede com a impressora do Posto, envia e diz IMPRESSA', async () => {
  const simulador = comImpressora();
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  expect(await screen.findByText('Talão impresso.')).toBeVisible();
  const [pedido] = impressoes(simulador);
  expect(simulador.pedidos.find((p) => p.caminho === `/faturas/${FACTURA.id}/impressoes`)).toBeDefined();
  expect(pedido).toEqual({ id: expect.stringMatching(/^[0-9a-f-]{36}$/), colunas: 42, paginaDeCodigo: IMPRESSORA.paginaDeCodigo });
  expect(simulador.impressos).toEqual([PEDIDA.conteudo]);
  expect(resultados(simulador)).toEqual([doResultado(pedido?.id, 'IMPRESSA')]);
  // Reimprimir é outra impressão.
  await utilizador.click(screen.getByRole('button', { name: 'Imprimir talão outra vez' }));
  await screen.findByText('Talão impresso.');
  expect(impressoes(simulador)[1]?.id).not.toBe(pedido?.id);
});

it('sem resposta do servidor, repetir manda o mesmo id', async () => {
  const simulador = comImpressora();
  simulador.rotas['POST /faturas/{id}/impressoes'] = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  expect(await screen.findByRole('alert')).toHaveTextContent('O documento está emitido');
  expect(simulador.impressos).toEqual([]);
  simulador.rotas['POST /faturas/{id}/impressoes'] = pedida;
  await utilizador.click(await talao());
  await screen.findByText('Talão impresso.');
  await utilizador.click(await talao());
  await screen.findByText('Talão impresso.');
  const [primeiro, repetido, outro] = impressoes(simulador);
  expect(repetido).toEqual(primeiro);
  expect(outro?.id).not.toBe(primeiro?.id);
});

it('um pedido que o servidor diz já registado não prende o id', async () => {
  const simulador = comImpressora();
  simulador.rotas['POST /faturas/{id}/impressoes'] = () => recusa('OPERACAO_JA_REGISTADA', 409);
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  await screen.findByRole('alert');
  simulador.rotas['POST /faturas/{id}/impressoes'] = pedida;
  await utilizador.click(await talao());
  await screen.findByText('Talão impresso.');
  const [primeiro, segundo] = impressoes(simulador);
  expect(segundo?.id).not.toBe(primeiro?.id);
});

it.each([['Saiu, seguir', 'SEM_CONFIRMACAO', undefined]])('sem confirmação da impressora, «%s» é que diz o resultado', async (botao, resultado, motivo) => {
  const simulador = comImpressora();
  simulador.resultadoDaImpressora = 'SEM_CONFIRMACAO';
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  const pergunta = await screen.findByRole('group', { name: 'O talão saiu?' });
  expect(pergunta).toHaveFocus();
  expect(screen.queryByRole('button', { name: /^Imprimir/ })).not.toBeInTheDocument();
  expect(resultados(simulador)).toEqual([]);
  await utilizador.click(within(pergunta).getByRole('button', { name: botao }));
  expect(await talao()).toHaveFocus();
  expect(resultados(simulador)).toEqual([doResultado(impressoes(simulador)[0]?.id, resultado, motivo)]);
});

const FILA = { ...IMPRESSORA, ligacao: { tipo: 'FILA' as const, nome: 'talões' } };
const DA_FILA = 'O talão pode estar na fila e sair mais tarde.';
const DA_REDE = 'O talão pode sair mais tarde, por exemplo quando se puser papel ou se fechar a tampa.';

it.each([
  [FILA, DA_FILA, 'Apaguei-o da fila', 'FALHOU', 'O operador apagou-o da fila.', 'Ficou registado que o talão não saiu.'],
  [FILA, DA_FILA, 'Não tenho a certeza', 'SEM_CONFIRMACAO', undefined, 'A próxima cópia sai com «2.ª via».'],
  [IMPRESSORA, DA_REDE, 'Não vai sair', 'FALHOU', 'O operador disse que não vai sair.', 'Ficou registado que o talão não saiu.'],
  [IMPRESSORA, DA_REDE, 'Não tenho a certeza', 'SEM_CONFIRMACAO', undefined, 'A próxima cópia sai com «2.ª via».'],
])('«Não saiu» pede a certeza antes de dar o talão por falhado (%#)', async (impressora, nome, botao, resultado, motivo, fica) => {
  const simulador = comImpressora();
  simulador.impressora = impressora;
  simulador.resultadoDaImpressora = 'SEM_CONFIRMACAO';
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  await utilizador.click(await screen.findByRole('button', { name: 'Não saiu' }));
  const confirmacao = screen.getByRole('group', { name: nome });
  expect(within(confirmacao).getByRole('button', { name: 'Não tenho a certeza' })).toHaveFocus();
  const [primeira, segunda] = within(confirmacao).getAllByRole('button') as [HTMLElement, HTMLElement];
  expect(primeira).toHaveTextContent('Não tenho a certeza');
  // O segundo clique de um duplo clique em «Não saiu» não responde a nada.
  fireEvent.click(segunda, { detail: 2 });
  fireEvent.click(primeira, { detail: 2 });
  expect(resultados(simulador)).toEqual([]);
  await utilizador.click(within(confirmacao).getByRole('button', { name: botao }));
  expect(await talao()).toHaveFocus();
  expect(screen.getByText(fica)).toBeVisible();
  expect(resultados(simulador)).toEqual([doResultado(impressoes(simulador)[0]?.id, resultado, motivo)]);
});

it('o botão só diz «outra vez» depois de o conteúdo ir mesmo à impressora', async () => {
  const simulador = comImpressora();
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  await screen.findByRole('alert');
  expect(screen.getByRole('button', { name: 'Imprimir talão' })).toBeVisible();
  simulador.falhaAoImprimir = null;
  await utilizador.click(await talao());
  expect(await screen.findByRole('button', { name: 'Imprimir talão outra vez' })).toBeVisible();
});

it('se o resultado não se conseguir dizer, a pergunta fica e pode-se repetir', async () => {
  const simulador = comImpressora();
  simulador.resultadoDaImpressora = 'SEM_CONFIRMACAO';
  simulador.rotas['PUT /impressoes/{id}/resultado'] = () => recusa('ERRO_INTERNO', 500);
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  await utilizador.click(await screen.findByRole('button', { name: 'Não saiu' }));
  await utilizador.click(screen.getByRole('button', { name: 'Não vai sair' }));
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.ERRO_INTERNO);
  simulador.rotas['PUT /impressoes/{id}/resultado'] = () => resposta(204);
  await utilizador.click(screen.getByRole('button', { name: 'Não vai sair' }));
  expect(await talao()).toBeVisible();
  expect(resultados(simulador)).toHaveLength(2);
});

it.each(['SEM_PAPEL', 'TAMPA_ABERTA', 'IMPRESSORA_INACESSIVEL'] as const)(
  'nada enviado (%s): diz FALHOU, e o documento está emitido',
  async (codigo) => {
    const simulador = comImpressora();
    simulador.falhaAoImprimir = codigo;
    const utilizador = await abrirDetalhe(simulador);
    await utilizador.click(await talao());
    const erro = await screen.findByRole('alert');
    expect(erro).toHaveTextContent(MENSAGENS_LIGACAO[codigo]);
    expect(erro).toHaveTextContent('O documento está emitido');
    expect(resultados(simulador)).toEqual([doResultado(impressoes(simulador)[0]?.id, 'FALHOU', codigo)]);
  },
);

it('uma falha que não diz se algo saiu não se dá por falhada', async () => {
  const simulador = comImpressora();
  simulador.falhaAoImprimir = 'ALGO_NOVO';
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  await screen.findByRole('alert');
  expect(resultados(simulador)).toEqual([]);
});

it('sair do ecrã com o pedido a caminho não perde o talão nem o id gasto', async () => {
  const simulador = comImpressora();
  const lenta = adiada();
  simulador.rotas['POST /faturas/{id}/impressoes'] = () => lenta.promessa;
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  lenta.entregar(pedida(simulador.pedidos.filter((p) => p.caminho.endsWith('/impressoes'))[0] ?? { metodo: 'POST', caminho: '' }));
  await waitFor(() => expect(resultados(simulador)).toHaveLength(1));
  simulador.rotas['POST /faturas/{id}/impressoes'] = pedida;
  await utilizador.click(await screen.findByRole('link', { name: FACTURA.numero }));
  await utilizador.click(await talao());
  await screen.findByText('Talão impresso.');
  const [primeiro, segundo] = impressoes(simulador);
  expect(segundo?.id).not.toBe(primeiro?.id);
});

it('sem impressora diz o que fazer, e o PDF continua', async () => {
  const simulador = comImpressora();
  simulador.impressora = null;
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  expect(await screen.findByRole('alert')).toHaveTextContent('Este Posto não tem impressora de talões');
  expect(screen.getByRole('alert')).toHaveTextContent('PDF');
  expect(screen.getByRole('button', { name: 'Abrir PDF' })).toBeEnabled();
  expect(impressoes(simulador)).toEqual([]);
  await utilizador.click(screen.getByRole('link', { name: 'Escolher a impressora' }));
  expect(await screen.findByRole('heading', { name: 'Impressora deste computador' })).toBeVisible();
});

it('o PDF avisa que um novo pedido sai com «2.ª via»', async () => {
  await abrirDetalhe(comImpressora());
  expect(screen.getByRole('button', { name: 'Abrir PDF' })).toHaveAccessibleDescription(/novo pedido sai com «2\.ª via»/);
});

const ocupado = () => screen.getByRole('button', { name: /^Imprimir talão/ });
const voltarAFactura = async (utilizador: UserEvent) => {
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('link', { name: FACTURA.numero }));
  await screen.findByRole('heading', { level: 1, name: `Factura ${FACTURA.numero}` });
};

it('sair e voltar a meio do pedido: o botão está ocupado e não sai segundo original', async () => {
  const simulador = comImpressora();
  const lenta = adiada();
  simulador.rotas['POST /faturas/{id}/impressoes'] = () => lenta.promessa;
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  await voltarAFactura(utilizador);
  expect(ocupado()).toHaveAttribute('aria-disabled', 'true');
  await utilizador.click(ocupado());
  expect(impressoes(simulador)).toHaveLength(1);
  const enviado = simulador.pedidos.find((p) => p.caminho.endsWith('/impressoes'));
  await act(async () => lenta.entregar(pedida(enviado ?? { metodo: 'POST', caminho: '' })));
  expect(await screen.findByText('Talão impresso.')).toBeVisible();
  expect(simulador.impressos).toHaveLength(1);
  expect(ocupado()).not.toHaveAttribute('aria-disabled');
});

it('sair e voltar com a impressora ainda a trabalhar: ocupado; e a pergunta espera por quem volta', async () => {
  const simulador = comImpressora();
  let acabar: (saida: 'SEM_CONFIRMACAO') => void = () => {};
  const enviados: string[] = [];
  simulador.imprimir = (conteudo) => {
    enviados.push(conteudo);
    return new Promise((resolver) => (acabar = resolver));
  };
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  await voltarAFactura(utilizador);
  expect(ocupado()).toHaveAttribute('aria-disabled', 'true');
  await utilizador.click(ocupado());
  expect(impressoes(simulador)).toHaveLength(1);
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await act(async () => acabar('SEM_CONFIRMACAO'));
  await utilizador.click(await screen.findByRole('link', { name: FACTURA.numero }));
  expect(await screen.findByRole('group', { name: 'O talão saiu?' })).toBeVisible();
  expect(enviados).toHaveLength(1);
});

it('dois cliques seguidos dão um só talão', async () => {
  const simulador = comImpressora();
  await abrirDetalhe(simulador);
  const botao = await talao();
  // No mesmo «act», o segundo clique chega antes de o ecrã se redesenhar.
  act(() => {
    botao.click();
    botao.click();
  });
  await screen.findByText('Talão impresso.');
  expect(impressoes(simulador)).toHaveLength(1);
  expect(simulador.impressos).toHaveLength(1);
});

it('depois de o conteúdo ir à impressora, a impressão seguinte leva id novo, mesmo tendo falhado', async () => {
  const simulador = comImpressora();
  simulador.falhaAoImprimir = 'ALGO_NOVO';
  const utilizador = await abrirDetalhe(simulador);
  await utilizador.click(await talao());
  await screen.findByRole('alert');
  simulador.falhaAoImprimir = null;
  await utilizador.click(await talao());
  await screen.findByText('Talão impresso.');
  const [primeiro, segundo] = impressoes(simulador);
  expect(segundo?.id).not.toBe(primeiro?.id);
});

it('emitir uma factura não imprime o talão sozinho', async () => {
  const simulador = comImpressora();
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  await screen.findByRole('heading', { level: 1, name: `Factura ${FACTURA.numero}` });
  await talao();
  expect(impressoes(simulador)).toEqual([]);
});

it('o talão que falha avisa na zona fixa, fora da área, até se fechar ou sair bem', async () => {
  const simulador = comImpressora();
  const utilizador = await abrirDetalhe(simulador);
  const botao = await talao();
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  await utilizador.click(botao);
  const alerta = await screen.findByRole('alert');
  expect(screen.getAllByRole('alert')).toHaveLength(1);
  expect(screen.getByRole('banner')).toContainElement(alerta);
  expect(alerta).toHaveTextContent(`Talão da factura ${FACTURA.numero}: ${MENSAGENS_LIGACAO.SEM_PAPEL}`);
  expect(botao).toHaveFocus();

  // Continua depois de sair do documento, e outra falha anuncia-se de novo sem se duplicar.
  await utilizador.click(screen.getByRole('link', { name: 'Início' }));
  expect(screen.getByRole('alert')).toHaveTextContent(MENSAGENS_LIGACAO.SEM_PAPEL);
  await utilizador.click(screen.getByRole('link', { name: 'Facturas' }));
  await utilizador.click(await screen.findByRole('link', { name: FACTURA.numero }));
  const antes = screen.getByRole('alert');
  await utilizador.click(await talao());
  await waitFor(() => expect(screen.getByRole('alert')).not.toBe(antes));
  expect(screen.getAllByRole('alert')).toHaveLength(1);

  simulador.falhaAoImprimir = null;
  await utilizador.click(await talao());
  await screen.findByText('Talão impresso.');
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});

it('quando não se sabe se o talão da factura saiu, o aviso não afirma que não saiu', async () => {
  const simulador = comImpressora();
  const utilizador = await abrirDetalhe(simulador);
  simulador.imprimir = () => Promise.reject(new Error('caiu a meio'));
  await utilizador.click(await talao());
  const alerta = await screen.findByRole('alert');
  expect(alerta).toHaveTextContent(`Talão da factura ${FACTURA.numero}: pode ter saído, veja o papel.`);
  expect(alerta).toHaveTextContent('O documento está emitido: não o repita.');
  expect(alerta).not.toHaveTextContent('não saiu');
});

it('o aviso do talão fecha-se à mão', async () => {
  const simulador = comImpressora();
  const utilizador = await abrirDetalhe(simulador);
  simulador.falhaAoImprimir = 'SEM_PAPEL';
  await utilizador.click(await talao());
  await utilizador.click(await screen.findByRole('button', { name: 'Fechar o aviso' }));
  expect(screen.queryByRole('alert')).not.toBeInTheDocument();
});
