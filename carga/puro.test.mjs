// node --test carga/puro.test.mjs
import assert from 'node:assert/strict';
import fs, { appendFileSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { abrirDiario, despejarPasta, gravarJson, lerDiario } from './diario.mjs';
import { aleatorio, centimos, comparar, dinheiro, falhasDeNumeracao, idDe, juntar, percentil, vigiaDeCortes } from './puro.mjs';

test('percentis pela posição mais próxima', () => {
  const cem = Array.from({ length: 100 }, (_, i) => 100 - i);
  assert.deepEqual([50, 95, 99].map((p) => percentil(cem, p)), [50, 95, 99]);
  assert.equal(percentil([7], 99), 7);
  assert.equal(percentil([], 50), null);
});

test('falhas e repetidos na numeração de cada série', () => {
  assert.deepEqual(falhasDeNumeracao(['FAT/2026/000001', 'FAT/2026/000002', 'NC/2026/000001', 'FAT/2027/000001']), []);
  assert.deepEqual(falhasDeNumeracao(['FAT/2026/000002', 'FAT/2026/000004', 'FAT/2026/000004']), [
    'FAT/2026: falta o 1',
    'FAT/2026: falta o 3',
    'FAT/2026: o 4 está repetido',
  ]);
});

test('dinheiro em cêntimos, sem vírgula flutuante', () => {
  assert.equal(centimos('1234567.05'), 123456705);
  assert.equal(centimos('3'), 300);
  assert.equal(dinheiro(5), '0.05');
  assert.equal(dinheiro(-12345), '-123.45');
});

test('a semente fixa dá sempre o mesmo', () => {
  const a = aleatorio('s'), b = aleatorio('s');
  assert.deepEqual([a(), a(), a()], [b(), b(), b()]);
  assert.equal(idDe('venda', 1), idDe('venda', 1));
  assert.notEqual(idDe('venda', 1), idDe('venda', 2));
  assert.match(idDe('x'), /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-8[0-9a-f]{3}-[0-9a-f]{12}$/);
});

const comPasta = (fazer) => () => {
  const pasta = mkdtempSync(path.join(os.tmpdir(), 'carga-'));
  try {
    fazer(path.join(pasta, 'posto-1.jsonl'));
  } finally {
    rmSync(pasta, { recursive: true });
  }
};
const ler = (ficheiro) => {
  const linhas = [];
  return { ...lerDiario(ficheiro, (l) => linhas.push(l)), linhas };
};

test('retoma um diário com a última linha cortada a meio', comPasta((ficheiro) => {
  let diario = abrirDiario(ficheiro);
  diario.escrever({ f: 'pede', id: 'a' });
  diario.fechar();
  appendFileSync(ficheiro, '{"n":2,"f":"resp","id":"a","est');
  assert.deepEqual([ler(ficheiro).linhas.length, ler(ficheiro).erros], [1, []]);
  diario = abrirDiario(ficheiro);
  diario.escrever({ f: 'resp', id: 'a' });
  diario.fechar();
  assert.deepEqual([ler(ficheiro).linhas.map((l) => l.n), ler(ficheiro).erros], [[1, 2], []]);
}));

test('uma linha retirada ou estragada no meio do diário é um erro', comPasta((ficheiro) => {
  const diario = abrirDiario(ficheiro);
  for (const id of ['a', 'b', 'c']) diario.escrever({ f: 'pede', id });
  diario.fechar();
  const todas = readFileSync(ficheiro, 'utf8').split('\n');
  writeFileSync(ficheiro, [todas[0], todas[2], ''].join('\n'));
  assert.match(ler(ficheiro).erros.join(), /falta a linha 2/);
  writeFileSync(ficheiro, [todas[0], 'lixo', todas[2], ''].join('\n'));
  assert.match(ler(ficheiro).erros.join(), /ilegível/);
}));

// Um dia pequeno: uma venda em numerário, outra por M-Pesa, e a devolução de um artigo da primeira.
const venda = (id, meio, valor, numero) => [
  { f: 'pede', id, tipo: 'venda', caminho: '/pos/vendas', meta: { sessaoCaixa: 'cx' }, corpo: { id, pagamentos: [{ meio, valor }] } },
  { f: 'resp', id, estado: 201, corpo: { id, numero: `VD/2026/${numero}`, faturaNumero: `FR/2026/${numero}`, total: valor, devolucoes: [] } },
];
const diarios = () => [
  ...venda('v1', 'DINHEIRO', '232.00', '000001'),
  ...venda('v2', 'MPESA', '116.00', '000002'),
  { f: 'pede', id: 'd1', tipo: 'devolucao', caminho: '/pos/vendas/v1/devolucoes', meta: { sessaoCaixa: 'cx', venda: 'v1' }, corpo: { id: 'd1', devolucao: [{ meio: 'DINHEIRO', valor: '116.00' }] } },
  { f: 'resp', id: 'd1', estado: 201, corpo: { id: 'v1', devolucoes: [{ id: 'd1', notaCredito: 'NC/2026/000001', total: '116.00' }] } },
];
const servidor = () => ({
  vendas: [
    { id: 'v1', numero: 'VD/2026/000001', faturaNumero: 'FR/2026/000001', total: '232.00', anulada: false },
    { id: 'v2', numero: 'VD/2026/000002', faturaNumero: 'FR/2026/000002', total: '116.00', anulada: false },
  ],
  faturas: [{ numero: 'FR/2026/000001', total: '232.00' }, { numero: 'FR/2026/000002', total: '116.00' }],
  notas: [{ numero: 'NC/2026/000001', total: '116.00' }],
  devolucoes: new Map([['v1', [{ id: 'd1', notaCredito: 'NC/2026/000001', total: '116.00' }]]]),
  caixas: new Map([['cx', { fundoInicial: '1000.00', esperado: '1116.00' }]]),
  integridade: { verificadas: 2, falhas: [] },
});
const conferir = (linhas, s = servidor(), opcoes) => {
  const operacoes = new Map();
  linhas.forEach((l) => juntar(operacoes, l));
  return comparar(operacoes, s, opcoes).join('\n');
};

test('o que o Posto viu confirmado bate com o servidor', () => assert.equal(conferir(diarios()), ''));

test('apanha uma linha alterada, uma operação retirada e um número repetido', () => {
  const alterada = diarios();
  alterada[1].corpo.total = '231.00';
  assert.match(conferir(alterada), /v1: total 231\.00 no diário e 232\.00 no servidor/);
  const pedidoAlterado = diarios();
  pedidoAlterado[0].corpo.pagamentos[0].valor = '200.00';
  assert.match(conferir(pedidoAlterado), /v1: os pagamentos pedidos somam 200\.00/);
  assert.match(conferir(diarios().slice(2, 4)), /a venda VD\/2026\/000001 do servidor não está em nenhum diário/);
  const repetido = servidor();
  repetido.vendas[1].numero = 'VD/2026/000001';
  assert.match(conferir(diarios(), repetido), /VD\/2026: o 1 está repetido/);
});

test('apanha o que se perdeu no servidor, o caixa que não bate e a integridade', () => {
  const s = servidor();
  s.vendas.pop();
  s.devolucoes.set('v1', []);
  s.caixas.get('cx').esperado = '1000.00';
  s.integridade.falhas.push({ numero: 'FR/2026/000001', motivo: 'HASH_NAO_BATE' });
  const erros = conferir(diarios(), s);
  assert.match(erros, /v2: confirmada ao Posto e não existe no servidor/);
  assert.match(erros, /devolução d1: confirmada ao Posto e aparece 0 vezes/);
  assert.match(erros, /caixa cx: o servidor espera 1000\.00 e os diários dão 1116\.00/);
  assert.match(erros, /integridade: FR\/2026\/000001 HASH_NAO_BATE/);
});

test('o que ficou sem resposta ou foi recusado não pode contar como venda', () => {
  assert.match(conferir(diarios().slice(0, 3)), /v2: sem resposta/);
  const recusada = diarios();
  recusada[3] = { f: 'resp', id: 'v2', estado: 409, corpo: { codigo: 'STOCK_INSUFICIENTE' } };
  assert.match(conferir(recusada), /a venda VD\/2026\/000002 do servidor não está em nenhum diário/);
});

test('uma factura a mais, em falta, partilhada ou com outro total é um erro', () => {
  const aMais = servidor();
  aMais.faturas.push({ numero: 'FR/2026/000003', total: '50.00' });
  assert.match(conferir(diarios(), aMais), /há 3 facturas e 2 vendas/);
  const partilhada = servidor();
  partilhada.vendas[1].faturaNumero = 'FR/2026/000001';
  assert.match(conferir(diarios(), partilhada), /a factura FR\/2026\/000001 é de duas vendas/);
  const outroTotal = servidor();
  outroTotal.faturas[1].total = '100.00';
  assert.match(conferir(diarios(), outroTotal), /FR\/2026\/000002: total 100\.00 e a venda diz 116\.00/);
});

test('a devolução confirmada compara-se por número, total e venda', () => {
  const s = servidor();
  s.devolucoes.get('v1')[0].notaCredito = 'NC/2026/000009';
  assert.match(conferir(diarios(), s), /devolução d1: nota NC\/2026\/000001 no diário e NC\/2026\/000009 no servidor/);
  const semNota = servidor();
  semNota.notas[0].total = '1.00';
  assert.match(conferir(diarios(), semNota), /a nota NC\/2026\/000001 na lista tem 1\.00/);
  const outraVenda = diarios();
  outraVenda[5].corpo.id = 'v2';
  assert.match(conferir(outraVenda), /devolução d1: pedida para a venda v1 e respondida para a v2/);
});

test('antes de repetir só se exige o confirmado, que pode haver o de quem não teve resposta', () => {
  const pendente = diarios().slice(0, 3); // v2 sem resposta, e o servidor já a tem
  assert.equal(conferir(pendente.slice(0, 3), { ...servidor(), notas: [], devolucoes: new Map(), caixas: new Map([['cx', { fundoInicial: '1000.00', esperado: '1232.00' }]]) }, { parcial: true }), '');
  const perdida = { ...servidor(), vendas: [], faturas: [] };
  assert.match(conferir(pendente, perdida, { parcial: true }), /v1: confirmada ao Posto e não existe/);
});

test('um número que não se lê é um erro, e não NaN', () => {
  assert.deepEqual(falhasDeNumeracao(['FAT/2026/000001', 'FAT/2026/abc', 'semserie', 'FAT/2026/']), [
    'número ilegível: FAT/2026/abc',
    'número ilegível: semserie',
    'número ilegível: FAT/2026/',
  ]);
});

/** Conta os despejos de pastas, e deixa-os acontecer. */
function pastasDespejadas(t) {
  const original = fs.fsyncSync;
  const vistas = [];
  t.mock.method(fs, 'fsyncSync', (descritor) => {
    if (fs.fstatSync(descritor).isDirectory()) vistas.push(descritor);
    return original(descritor);
  });
  return vistas;
}

test('a pasta vai para o disco depois de criar o diário e depois de trocar o estado', (t) =>
  comPasta((ficheiro) => {
    const vistas = pastasDespejadas(t);
    abrirDiario(ficheiro).fechar();
    assert.equal(vistas.length, 1);
    gravarJson(`${ficheiro}.estado`, { a: 1 });
    assert.equal(vistas.length, 2);
    assert.deepEqual(JSON.parse(readFileSync(`${ficheiro}.estado`, 'utf8')), { a: 1 });
  })());

test('só no Windows, e só a recusa de despejar uma pasta, é que se deixa passar', (t) =>
  comPasta((ficheiro) => {
    let codigo = 'EPERM';
    t.mock.method(fs, 'fsyncSync', () => {
      throw Object.assign(new Error(codigo), { code: codigo });
    });
    const pasta = path.dirname(ficheiro);
    despejarPasta(pasta, 'win32');
    assert.throws(() => despejarPasta(pasta, 'linux'), /EPERM/);
    codigo = 'EIO';
    assert.throws(() => despejarPasta(pasta, 'win32'), /EIO/);
  })());

const MIN = 60_000;

test('um corte começa quando metade dos Postos activos perde a ligação, e acaba na primeira venda', () => {
  const vigia = vigiaDeCortes(() => 5);
  vigia.perdida(1, 10);
  vigia.perdida(1, 11);
  vigia.perdida(2, 12);
  assert.deepEqual(vigia.janelas(), [], 'dois em cinco não chegam');
  vigia.perdida(3, 13);
  vigia.ligou(1, 20);
  vigia.venda(25);
  vigia.venda(30);
  assert.deepEqual(vigia.janelas(), [{ inicio: 10, fim: 25 }]);
});

test('com um ou dois Postos têm de cair todos, e o que já voltou não conta', () => {
  const vigia = vigiaDeCortes(() => 2);
  vigia.perdida(1, 10);
  vigia.ligou(1, 11);
  vigia.perdida(2, 12);
  assert.deepEqual(vigia.janelas(), []);
  vigia.perdida(1, 13);
  assert.deepEqual(vigia.janelas(), [{ inicio: 12, fim: Infinity }]);
});

test('sem vendas, a janela fecha dez minutos depois de o servidor voltar a aceitar ligações', () => {
  const vigia = vigiaDeCortes(() => 1);
  vigia.perdida(1, 0);
  vigia.ligou(1, MIN);
  vigia.venda(30 * MIN);
  assert.deepEqual(vigia.janelas(), [{ inicio: 0, fim: 11 * MIN }]);
  vigia.perdida(1, 40 * MIN);
  assert.equal(vigia.janelas().length, 2);
});
