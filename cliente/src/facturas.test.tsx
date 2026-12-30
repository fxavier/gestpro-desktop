import { fireEvent, screen, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { MENSAGENS_ERRO, MENSAGENS_LIGACAO, type CodigoErro, type Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { CIMENTO, comPermissoes, FACTURA, JOSE, LICENCA_EM_LEITURA } from './testes/dados';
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
  simulador.rotas['GET /taxas-iva'] = () => resposta(200, ['0.16', '0']);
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

it('dois cliques seguidos dão um só pedido', async () => {
  const simulador = servidor();
  const lenta = adiada();
  simulador.rotas['POST /faturas'] = () => lenta.promessa;
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await utilizador.click(screen.getByRole('button', { name: 'Emitir factura' }));
  const botao = await screen.findByRole('button', { name: 'Confirmar e emitir' });
  // Dois cliques antes de o ecrã se redesenhar.
  fireEvent.click(botao);
  fireEvent.click(botao);
  await utilizador.dblClick(botao);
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
  await confirmar(utilizador);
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

it('com FATURA_JA_EMITIDA a tentativa seguinte é uma factura nova', async () => {
  const simulador = servidor();
  simulador.rotas['POST /faturas'] = () => recusa('FATURA_JA_EMITIDA', 409);
  const utilizador = await abrirNova(simulador);
  await preencherFactura(utilizador);
  await confirmar(utilizador);
  expect(await screen.findByRole('alert')).toHaveTextContent(MENSAGENS_ERRO.FATURA_JA_EMITIDA);
  await confirmar(utilizador);
  await screen.findByRole('alert');
  const [primeiro, segundo] = emissoes(simulador);
  expect(segundo?.id).not.toBe(primeiro?.id);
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
  await confirmar(utilizador);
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
