// Repetir sem duplicar, e os outros achados da revisão dos ecrãs.
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import type { UserEvent } from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { doCampo } from './maputo';
import type { Esquemas } from './servidor';
import { abrir, comSessao, entrar, preencher } from './testes/apoio';
import { CIMENTO, comPermissoes, FACTURA, JOSE, TAXAS } from './testes/dados';
import { adiada, modulos, recusa, resposta, Simulador } from './testes/simulador';

const F: Esquemas['Fatura'] = { ...FACTURA, emAberto: '6381.80' };
const REC = { id: 'r1', valor: '100.00', recebidoEm: '2026-03-12T10:00:00.000Z', meio: 'TRANSFERENCIA', lancamento: 'l', autor: 'u', anulado: false } as Esquemas['Recebimento'];
const PERM = ['faturacao:ver', 'faturacao:leitura', 'clientes:ver', 'clientes:editar', 'produtos:ver', 'faturacao:fatura:pagar', 'faturacao:nc:emitir', 'faturacao:nc:liquidar', 'faturacao:nd:emitir',
  'financas:banca:escrita', 'financas:banca:contas:leitura', 'inventario:ver', 'inventario:movimentar', 'inventario:contagens:ver', 'inventario:contagens:registar', 'inventario:contagens:reconciliar'];
const ARMAZENS = [{ id: 'a1', codigo: 'S', nome: 'Sede', activo: true }, { id: 'a2', codigo: 'P', nome: 'Porto', activo: true }, { id: 'a3', codigo: 'V', nome: 'Velho', activo: false }];
const NC = { id: 'n1', numero: 'NC/1', fatura: F.id, faturaNumero: F.numero, clienteNome: JOSE.nome, cliente: JOSE.id, clienteNuit: JOSE.nuit, dataEmissao: '2026-03-12T10:00:00.000Z', motivo: 'x', subtotal: '1.00', ivaTotal: '0.00', total: '1.00', estado: 'EMITIDA', hash: 'h', lancamento: 'l', linhas: [], liquidacoes: [] } as Esquemas['NotaDeCredito'];

function servidor() {
  const s = new Simulador();
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO', INVENTARIO: 'ACTIVO' }));
  s.rotas['GET /faturas'] = () => resposta(200, { itens: [F], total: 1 });
  s.rotas['GET /faturas/{id}'] = () => resposta(200, F);
  s.rotas['GET /faturas/{id}/recebimentos'] = () => resposta(200, { itens: [] });
  s.rotas['GET /contas-bancarias'] = () => resposta(200, { itens: [{ id: 'b1', activa: true, nome: 'BIM', tipo: 'BANCO', conta: '121' }] });
  s.rotas['GET /notas-credito'] = () => resposta(200, { itens: [], total: 0 });
  s.rotas['GET /notas-debito'] = () => resposta(200, { itens: [], total: 0 });
  s.rotas['GET /taxas'] = () => resposta(200, TAXAS);
  s.rotas['GET /clientes'] = () => resposta(200, { itens: [JOSE], total: 1 });
  s.rotas['GET /armazens'] = () => resposta(200, { itens: ARMAZENS });
  s.rotas['GET /produtos'] = () => resposta(200, { itens: [CIMENTO], total: 1 });
  s.rotas['GET /stock/movimentos'] = () => resposta(200, { itens: [], total: 0 });
  comSessao(s, comPermissoes(PERM));
  return s;
}
const perdida = () => Promise.reject({ codigo: 'RESPOSTA_INVALIDA' });
const corpos = (s: Simulador, caminho: string) => s.pedidos.filter((p) => p.metodo !== 'GET' && p.caminho === caminho).map((p) => p.corpo as Record<string, string>);
const clicar = async (u: UserEvent, nome: string | RegExp) => u.click(await screen.findByRole('button', { name: nome }));
const area = async (u: UserEvent, nome: string) => {
  await u.click(await screen.findByRole('link', { name: nome }));
  await screen.findByRole('heading', { level: 1, name: nome });
};
const factura = async (u: UserEvent) => {
  await area(u, 'Facturas');
  await u.click(await screen.findByRole('link', { name: F.numero }));
  await screen.findByRole('heading', { level: 1, name: `Factura ${F.numero}` });
};

/** Preenche e envia; o mesmo dado de cada vez, como quem repete. */
const OPERACOES: Record<string, { caminho: string; rota: string; fazer: (u: UserEvent) => Promise<void> }> = {
  recebimento: {
    caminho: `/faturas/${F.id}/recebimentos`, rota: 'POST /faturas/{id}/recebimentos',
    fazer: async (u) => {
      await factura(u);
      await clicar(u, 'Receber');
      await preencher(u, { 'Valor (MT)': '100' });
      await screen.findByRole('option', { name: 'BIM' });
      await clicar(u, 'Registar recebimento');
    },
  },
  'nota de crédito': {
    caminho: '/notas-credito', rota: 'POST /notas-credito',
    fazer: async (u) => {
      await factura(u);
      await clicar(u, 'Emitir nota de crédito');
      await preencher(u, { Motivo: 'Devolução', 'Quantidade a creditar, linha 1 (Cimento 50 kg)': '1' });
      await clicar(u, 'Rever a nota de crédito');
      await clicar(u, 'Confirmar e emitir');
    },
  },
  'nota de débito': {
    caminho: '/notas-debito', rota: 'POST /notas-debito',
    fazer: async (u) => {
      await factura(u);
      await clicar(u, 'Emitir nota de débito');
      await preencher(u, { Motivo: 'Juros', Descrição: 'Juros', Quantidade: '1', 'Preço unitário (MT)': '100' });
      await clicar(u, 'Rever a nota de débito');
      await clicar(u, 'Confirmar e emitir');
    },
  },
  'entrada de stock': {
    caminho: '/stock/entradas', rota: 'POST /stock/entradas',
    fazer: async (u) => {
      await area(u, 'Movimentos de stock');
      await clicar(u, 'Nova entrada');
      await preencher(u, { 'Pesquisar produto': 'CIM' });
      await clicar(u, `Escolher ${CIMENTO.nome}`);
      await screen.findByLabelText('Armazém');
      await preencher(u, { Quantidade: '5' });
      await clicar(u, 'Registar entrada');
    },
  },
  'saída de stock': {
    caminho: '/stock/saidas', rota: 'POST /stock/saidas',
    fazer: async (u) => {
      await area(u, 'Movimentos de stock');
      await clicar(u, 'Nova saída');
      await preencher(u, { 'Pesquisar produto': 'CIM' });
      await clicar(u, `Escolher ${CIMENTO.nome}`);
      await screen.findByLabelText('Armazém');
      await preencher(u, { Quantidade: '5', Motivo: 'Partidos' });
      await clicar(u, 'Registar saída');
    },
  },
  'transferência de stock': {
    caminho: '/stock/transferencias', rota: 'POST /stock/transferencias',
    fazer: async (u) => {
      await area(u, 'Movimentos de stock');
      await clicar(u, 'Nova transferência');
      await preencher(u, { 'Pesquisar produto': 'CIM' });
      await clicar(u, `Escolher ${CIMENTO.nome}`);
      await screen.findByLabelText('Armazém de origem');
      await preencher(u, { Quantidade: '5', Motivo: 'Reposição' });
      await clicar(u, 'Transferir stock');
    },
  },
};

const ENVIAR = /^(Registar recebimento|Confirmar e emitir|Registar entrada|Registar saída|Transferir stock)$/;

describe.each(Object.entries(OPERACOES))('%s com a resposta perdida', (_, op) => {
  it('em dúvida, PEDIDO_INVALIDO (campo por preencher) não faz esquecer o id', async () => {
    const s = servidor();
    const rota = op.rota as 'POST /notas-credito';
    s.rotas[rota] = perdida;
    const u = abrir(s);
    await entrar(u);
    await op.fazer(u);
    await screen.findByRole('alert');
    s.rotas[rota] = () => recusa('PEDIDO_INVALIDO', 400);
    await clicar(u, ENVIAR);
    await waitFor(() => expect(corpos(s, op.caminho)).toHaveLength(2));
    await waitFor(() => expect(screen.getByRole('alert')).not.toHaveTextContent(/resposta/i));
    await area(u, 'Clientes');
    s.rotas[rota] = perdida;
    await op.fazer(u);
    await waitFor(() => expect(corpos(s, op.caminho)).toHaveLength(3));
    const c = corpos(s, op.caminho);
    expect(c[2]?.id).toBe(c[0]?.id);
  });

  it('mudar de ecrã e repetir manda o mesmo id', async () => {
    const s = servidor();
    s.rotas[op.rota as 'POST /notas-credito'] = perdida;
    const u = abrir(s);
    await entrar(u);
    await op.fazer(u);
    await screen.findByRole('alert');
    await area(u, 'Clientes');
    await op.fazer(u);
    await waitFor(() => expect(corpos(s, op.caminho)).toHaveLength(2));
    const [a, b] = corpos(s, op.caminho);
    expect(b?.id).toBe(a?.id);
  });

  it('a sessão que expira na repetição não perde o id', async () => {
    const s = servidor();
    s.rotas[op.rota as 'POST /notas-credito'] = perdida;
    const u = abrir(s);
    await entrar(u);
    await op.fazer(u);
    await screen.findByRole('alert');
    s.rotas[op.rota as 'POST /notas-credito'] = () => recusa('SESSAO_INVALIDA', 401);
    await clicar(u, ENVIAR);
    await screen.findByRole('button', { name: 'Entrar' });
    s.rotas[op.rota as 'POST /notas-credito'] = perdida;
    await entrar(u);
    await op.fazer(u);
    await waitFor(() => expect(corpos(s, op.caminho)).toHaveLength(3));
    const ids = corpos(s, op.caminho).map((c) => c.id);
    expect(ids[2]).toBe(ids[0]);
  });

  it('o ecrã diz que pode ter ficado feito', async () => {
    const s = servidor();
    s.rotas[op.rota as 'POST /notas-credito'] = perdida;
    const u = abrir(s);
    await entrar(u);
    await op.fazer(u);
    await screen.findByRole('alert');
    expect(screen.getByRole('main')).toHaveTextContent(/não se sabe/i);
  });
});

it('a recusa tardia de um pedido antigo não apaga o id novo em dúvida', async () => {
  const s = servidor();
  const { promessa, entregar } = adiada();
  s.rotas['POST /stock/entradas'] = () => promessa;
  const u = abrir(s);
  await entrar(u);
  await OPERACOES['entrada de stock']?.fazer(u);
  await area(u, 'Clientes');
  await area(u, 'Movimentos de stock');
  await clicar(u, 'Nova entrada');
  await clicar(u, 'Registar como novo');
  s.rotas['POST /stock/entradas'] = perdida;
  await OPERACOES['entrada de stock']?.fazer(u).catch(() => {});
  await waitFor(() => expect(corpos(s, '/stock/entradas')).toHaveLength(2));
  entregar(recusa('NAO_ENCONTRADO', 404));
  await new Promise((r) => setTimeout(r, 20));
  await area(u, 'Clientes');
  await OPERACOES['entrada de stock']?.fazer(u);
  await waitFor(() => expect(corpos(s, '/stock/entradas')).toHaveLength(3));
  const c = corpos(s, '/stock/entradas');
  expect(c[2]?.id).toBe(c[1]?.id);
});

it('duplo clique em Registar recebimento manda um só pedido', async () => {
  const s = servidor();
  const u = abrir(s);
  await entrar(u);
  await factura(u);
  await clicar(u, 'Receber');
  await screen.findByRole('option', { name: 'BIM' });
  const { promessa, entregar } = adiada();
  s.rotas['POST /faturas/{id}/recebimentos'] = () => promessa;
  await u.dblClick(screen.getByRole('button', { name: 'Registar recebimento' }));
  expect(corpos(s, `/faturas/${F.id}/recebimentos`)).toHaveLength(1);
  entregar(resposta(201, REC));
  expect(await screen.findByText('Recebimento registado.')).toBeVisible();
});

it('em dúvida, uma recusa que não fala do id não muda o instante do pedido', async () => {
  const s = servidor();
  s.rotas['POST /faturas/{id}/recebimentos'] = perdida;
  const u = abrir(s);
  await entrar(u);
  await OPERACOES.recebimento?.fazer(u);
  await screen.findByRole('alert');
  s.rotas['POST /faturas/{id}/recebimentos'] = () => recusa('SEM_PERMISSAO', 403);
  await clicar(u, 'Registar recebimento');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Não tem permissão'));
  await new Promise((r) => setTimeout(r, 5));
  s.rotas['POST /faturas/{id}/recebimentos'] = perdida;
  await clicar(u, 'Registar recebimento');
  await waitFor(() => expect(corpos(s, `/faturas/${F.id}/recebimentos`)).toHaveLength(3));
  const [a, , c] = corpos(s, `/faturas/${F.id}/recebimentos`);
  expect(c).toEqual(a);
});

it('em dúvida, uma recusa que não fala do id não tira o aviso da nota', async () => {
  const s = servidor();
  s.rotas['POST /notas-credito'] = perdida;
  const u = abrir(s);
  await entrar(u);
  await OPERACOES['nota de crédito']?.fazer(u);
  expect(await screen.findByText(/Não se sabe se o documento/)).toBeVisible();
  s.rotas['POST /notas-credito'] = () => recusa('SEM_PERMISSAO', 403);
  await clicar(u, 'Confirmar e emitir');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Não tem permissão'));
  expect(screen.queryByText(/Não se sabe se o documento/)).toBeInTheDocument();
});

it('um pedido que não chegou a sair não é dado como em dúvida', async () => {
  const s = servidor();
  s.rotas['POST /notas-credito'] = () => Promise.reject({ codigo: 'PEDIDO_RECUSADO' });
  const u = abrir(s);
  await entrar(u);
  await OPERACOES['nota de crédito']?.fazer(u);
  await screen.findByRole('alert');
  expect(screen.queryByText(/Não se sabe se o documento/)).not.toBeInTheDocument();
});

it('alterar um cliente sem tocar no limite não manda o limite que se leu antes', async () => {
  const s = servidor();
  s.rotas['GET /clientes'] = () => resposta(200, { itens: [{ ...JOSE, limiteCredito: '5000.00' }], total: 1 });
  s.rotas['PUT /clientes/{id}'] = () => resposta(200, JOSE);
  const u = abrir(s);
  await entrar(u);
  await area(u, 'Clientes');
  await clicar(u, `Alterar ${JOSE.nome}`);
  // Entretanto outro Posto mudou o limite para 9000.
  await preencher(u, { Telefone: '840000000' });
  await clicar(u, 'Gravar alterações');
  await waitFor(() => expect(corpos(s, `/clientes/${JOSE.id}`)).toHaveLength(1));
  expect(corpos(s, `/clientes/${JOSE.id}`)[0]).not.toHaveProperty('limiteCredito');
});

it('de um armazém desactivado pode-se tirar o que lá ficou', async () => {
  const s = servidor();
  const u = abrir(s);
  await entrar(u);
  await area(u, 'Movimentos de stock');
  await clicar(u, 'Nova saída');
  expect(within(await screen.findByLabelText('Armazém')).getAllByRole('option').map((o) => o.textContent)).toContain('Velho (desactivado)');
});

it('contar com o id já usado noutra quantidade oferece saída', async () => {
  const s = servidor();
  const c = { id: 'c1', numero: 'CNT/1', armazem: 'a1', cega: true, estado: 'EM_CONTAGEM', abertaPor: 'u', abertaEm: '2026-03-10T08:00:00.000Z', itens: [{ produto: CIMENTO.id, sku: 'CIM50', nome: CIMENTO.nome, estado: 'PENDENTE' }] } as Esquemas['Contagem'];
  s.rotas['GET /contagens'] = () => resposta(200, { itens: [c], total: 1 });
  s.rotas['GET /contagens/{id}'] = () => resposta(200, c);
  s.rotas['GET /categorias'] = () => resposta(200, { itens: [] });
  s.rotas['PUT /contagens/{id}/itens/{produto}'] = perdida;
  const u = abrir(s);
  await entrar(u);
  await area(u, 'Contagens');
  await u.click(await screen.findByRole('link', { name: 'CNT/1' }));
  await clicar(u, `Contar ${CIMENTO.nome}`);
  await preencher(u, { 'Quantidade contada': '8' });
  await clicar(u, 'Registar contagem');
  await screen.findByRole('alert');
  s.rotas['PUT /contagens/{id}/itens/{produto}'] = () => recusa('OPERACAO_JA_REGISTADA', 409);
  await preencher(u, { 'Quantidade contada': '9' });
  await clicar(u, 'Registar contagem');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('já foi registada'));
  expect(screen.queryByRole('button', { name: 'Registar como novo' })).toBeInTheDocument();
});

it('o que se confirma na nota de crédito traz o total', async () => {
  const s = servidor();
  const u = abrir(s);
  await entrar(u);
  await factura(u);
  await clicar(u, 'Emitir nota de crédito');
  await preencher(u, { Motivo: 'Devolução', 'Quantidade a creditar, linha 1 (Cimento 50 kg)': '1' });
  await clicar(u, 'Rever a nota de crédito');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent('563,18');
});

it('a data que o ecrã mostra é a que segue, mesmo com o formulário aberto há uma hora', async () => {
  vi.useFakeTimers({ toFake: ['Date'] });
  try {
    const s = servidor();
    s.rotas['POST /faturas/{id}/recebimentos'] = () => resposta(201, REC);
    const u = abrir(s);
    await entrar(u);
    await factura(u);
    await clicar(u, 'Receber');
    await screen.findByRole('option', { name: 'BIM' });
    const mostrada = screen.getByLabelText<HTMLInputElement>(/Data do recebimento/).value;
    vi.setSystemTime(Date.now() + 3_600_000);
    await clicar(u, 'Registar recebimento');
    await waitFor(() => expect(corpos(s, `/faturas/${F.id}/recebimentos`)).toHaveLength(1));
    expect(corpos(s, `/faturas/${F.id}/recebimentos`)[0]?.recebidoEm).toBe(doCampo(mostrada));
  } finally {
    vi.useRealTimers();
  }
});

it('reaberto em dúvida uma hora depois, o recebimento repete-se igual', async () => {
  vi.useFakeTimers({ toFake: ['Date'] });
  try {
    const s = servidor();
    s.rotas['POST /faturas/{id}/recebimentos'] = perdida;
    const u = abrir(s);
    await entrar(u);
    await OPERACOES.recebimento?.fazer(u);
    await screen.findByRole('alert');
    vi.setSystemTime(Date.now() + 3_600_000);
    await area(u, 'Clientes');
    await OPERACOES.recebimento?.fazer(u);
    await waitFor(() => expect(corpos(s, `/faturas/${F.id}/recebimentos`)).toHaveLength(2));
    const [a, b] = corpos(s, `/faturas/${F.id}/recebimentos`);
    expect(b).toEqual(a);
  } finally {
    vi.useRealTimers();
  }
});

it('outro utilizador não vê o que ficou em dúvida', async () => {
  const s = servidor();
  s.rotas['POST /stock/entradas'] = perdida;
  const u = abrir(s);
  await entrar(u);
  await OPERACOES['entrada de stock']?.fazer(u);
  await screen.findByRole('alert');
  await clicar(u, 'Sair');
  comSessao(s, { ...comPermissoes(PERM), nomeUtilizador: 'rui' });
  await entrar(u);
  await area(u, 'Movimentos de stock');
  await clicar(u, 'Nova entrada');
  expect(screen.getByRole('main')).not.toHaveTextContent(/não se sabe/i);
  await OPERACOES['entrada de stock']?.fazer(u);
  await waitFor(() => expect(corpos(s, '/stock/entradas')).toHaveLength(2));
  const [a, b] = corpos(s, '/stock/entradas');
  expect(b?.id).not.toBe(a?.id);
});

it('«Fechar» e «Registar como novo»: só o segundo dá outro id', async () => {
  const s = servidor();
  s.rotas['POST /stock/entradas'] = perdida;
  const u = abrir(s);
  await entrar(u);
  await OPERACOES['entrada de stock']?.fazer(u);
  await screen.findByRole('alert');
  await clicar(u, 'Fechar');
  await clicar(u, 'Nova entrada');
  expect(screen.getByRole('main')).toHaveTextContent(/não se sabe/i);
  await clicar(u, 'Registar como novo');
  expect(screen.getByRole('main')).not.toHaveTextContent(/não se sabe/i);
  await OPERACOES['entrada de stock']?.fazer(u);
  await waitFor(() => expect(corpos(s, '/stock/entradas')).toHaveLength(2));
  const [a, b] = corpos(s, '/stock/entradas');
  expect(b?.id).not.toBe(a?.id);
});

it('trocar de tipo de movimento a meio do envio não perde o id', async () => {
  const s = servidor();
  const { promessa, falhar } = adiada();
  s.rotas['POST /stock/entradas'] = () => promessa;
  const u = abrir(s);
  await entrar(u);
  await OPERACOES['entrada de stock']?.fazer(u);
  await clicar(u, 'Nova saída');
  falhar({ codigo: 'RESPOSTA_INVALIDA' });
  s.rotas['POST /stock/entradas'] = perdida;
  await OPERACOES['entrada de stock']?.fazer(u);
  await waitFor(() => expect(corpos(s, '/stock/entradas')).toHaveLength(2));
  const [a, b] = corpos(s, '/stock/entradas');
  expect(b?.id).toBe(a?.id);
});

it('passar a Leitura com o formulário aberto não perde o id', async () => {
  const s = servidor();
  s.rotas['POST /stock/entradas'] = perdida;
  const u = abrir(s);
  await entrar(u);
  await OPERACOES['entrada de stock']?.fazer(u);
  await screen.findByRole('alert');
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO', INVENTARIO: 'LEITURA' }));
  await area(u, 'Clientes');
  await area(u, 'Movimentos de stock');
  await waitFor(() => expect(screen.getByRole('button', { name: 'Nova entrada' })).toBeDisabled());
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ FATURACAO: 'ACTIVO', INVENTARIO: 'ACTIVO' }));
  await area(u, 'Clientes');
  await OPERACOES['entrada de stock']?.fazer(u);
  await waitFor(() => expect(corpos(s, '/stock/entradas')).toHaveLength(2));
  const [a, b] = corpos(s, '/stock/entradas');
  expect(b?.id).toBe(a?.id);
});

it('com notas de crédito por liquidar, a recusa do valor proposto diz porquê', async () => {
  const s = servidor();
  s.rotas['GET /notas-credito'] = () => resposta(200, { itens: [NC], total: 1 });
  s.rotas['POST /faturas/{id}/recebimentos'] = () => recusa('PAGAMENTO_EXCEDE_SALDO', 409);
  const u = abrir(s);
  await entrar(u);
  await OPERACOES.recebimento?.fazer(u);
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(/notas? de crédito por liquidar.*NC\/1/));
});

it('a confirmação da nota de crédito diz que não repõe stock', async () => {
  const s = servidor();
  const u = abrir(s);
  await entrar(u);
  await factura(u);
  await clicar(u, 'Emitir nota de crédito');
  await preencher(u, { Motivo: 'Devolução', 'Quantidade a creditar, linha 1 (Cimento 50 kg)': '1' });
  await clicar(u, 'Rever a nota de crédito');
  expect(await screen.findByRole('alertdialog')).toHaveTextContent(/não repõe stock/);
});

it('a nota de débito propõe a taxa da categoria no dia, e relê as taxas quando a sua deixou de vigorar', async () => {
  const s = servidor();
  s.rotas['POST /notas-debito'] = () => recusa('TAXA_IVA_SEM_VIGENCIA', 409);
  const u = abrir(s);
  await entrar(u);
  await factura(u);
  await clicar(u, 'Emitir nota de débito');
  await waitFor(() => expect(screen.getByLabelText('Taxa de IVA')).toHaveValue('0.16'));
  fireEvent.change(screen.getByLabelText(/Data de emissão/), { target: { value: '2022-06-01T10:00' } });
  expect(screen.getByLabelText('Taxa de IVA')).toHaveValue('0.17');
  await preencher(u, { Motivo: 'Juros', Descrição: 'Juros', Quantidade: '1', 'Preço unitário (MT)': '100' });
  await clicar(u, 'Rever a nota de débito');
  const lidas = () => s.pedidos.filter((p) => p.caminho === '/taxas').length;
  const antes = lidas();
  await clicar(u, 'Confirmar e emitir');
  await waitFor(() => expect(lidas()).toBeGreaterThan(antes));
});

it('a importação de produtos vai para a sua rota', async () => {
  const s = servidor();
  comSessao(s, comPermissoes(['produtos:criar']));
  s.rotas['POST /produtos/importacao'] = () => resposta(200, { linhas: 1, gravadas: 0, erros: [] });
  const u = abrir(s);
  await entrar(u);
  await area(u, 'Importação');
  expect(screen.getByRole('main')).toHaveTextContent('codigo, nome, unidade, preco');
  await u.upload(screen.getByLabelText(/Escolher ficheiro/), new File(['codigo;nome'], 'p.csv'));
  await clicar(u, 'Simular');
  expect(await screen.findByRole('status')).toHaveTextContent('Simulação sem erros');
});

it('liquidar uma nota que devolve dinheiro diz quanto antes de se confirmar', async () => {
  const s = servidor();
  s.rotas['GET /notas-credito'] = () => resposta(200, { itens: [NC], total: 1 });
  s.rotas['GET /notas-credito/{id}'] = () => resposta(200, NC);
  const u = abrir(s);
  await entrar(u);
  await area(u, 'Notas de crédito');
  await u.click(await screen.findByRole('link', { name: 'NC/1' }));
  await clicar(u, 'Liquidar');
  await u.selectOptions(screen.getByLabelText('Meio de pagamento'), 'TRANSFERENCIA');
  expect(screen.getByRole('main')).toHaveTextContent(/A devolver: /);
});

it('o foco não se perde ao escolher o produto nem ao voltar da revisão', async () => {
  const s = servidor();
  const u = abrir(s);
  await entrar(u);
  await area(u, 'Movimentos de stock');
  await clicar(u, 'Nova saída');
  await preencher(u, { 'Pesquisar produto': 'CIM' });
  await clicar(u, `Escolher ${CIMENTO.nome}`);
  const escolha = document.activeElement?.tagName;
  await factura(u);
  await clicar(u, 'Emitir nota de crédito');
  await preencher(u, { Motivo: 'x', 'Quantidade a creditar, linha 1 (Cimento 50 kg)': '1' });
  await clicar(u, 'Rever a nota de crédito');
  await clicar(u, 'Voltar');
  expect([escolha, document.activeElement?.tagName]).not.toContain('BODY');
  expect(document.activeElement?.tagName).not.toBe('BODY');
});

it('em Leitura do Inventário a Importação continua no menu', async () => {
  const s = servidor();
  s.rotas['GET /modulos'] = () => resposta(200, modulos({ INVENTARIO: 'LEITURA' }));
  comSessao(s, comPermissoes(['inventario:ver']));
  const u = abrir(s);
  await entrar(u);
  await screen.findByRole('link', { name: 'Stock' });
  expect(await screen.findByRole('link', { name: 'Importação' })).toBeInTheDocument();
});
