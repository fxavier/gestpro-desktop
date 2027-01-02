// Uma compra inteira: do circuito de aprovação ao pagamento, com a cotação, duas recepções e a dívida. Com a janela
// verdadeira, pelos ecrãs; com SO_API=1, os mesmos passos pela API. No fim confere-se pela API, com valores calculados
// aqui a partir do que se encomendou, recebeu e pagou, e nunca copiados do ecrã.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { writeFileSync } from 'node:fs';
import path from 'node:path';
import { inflateRawSync } from 'node:zlib';
import { centimos, ecraDe, lerCsv, somar } from './ecra.mjs';

/** Os preços são os do vencedor. Na farinha o IVA de cada entrega não é exacto: o cêntimo acerta-se na segunda. */
const LINHAS = [
  { sku: 'FAR-25', nome: 'Farinha de milho 25 kg', categoriaIva: 'NORMAL', taxa: 16n, pedida: 10n, estimado: '300,00', preco: '287,33', outroPreco: '291,00', aceite: 5n, rejeitada: 1n },
  { sku: 'SAL-1', nome: 'Sal grosso 1 kg', categoriaIva: 'ISENTA', taxa: 0n, pedida: 7n, estimado: '12,50', preco: '12,33', outroPreco: '12,00', aceite: 3n, rejeitada: 0n },
];
const VENCEDOR = { codigo: 'FOR-71', nome: 'Moagem do Sul, Lda', nuit: '400000053', diasPagamento: 45 };
const OUTRO = { codigo: 'FOR-72', nome: 'Armazéns do Limpopo, Lda', nuit: '400000061', diasPagamento: 30 };
const MARTA = { nomeUtilizador: 'marta', nome: 'Marta' };
const ARMAZEM = { codigo: 'COMP', nome: 'Armazém das compras' };
const BANCO = 'Banco das compras';
const FUNDO = 100_000n;
const PELO_BANCO = 100_000n;

/** Cêntimos como no contrato, «1703.50», e como se escrevem e lêem no ecrã, «1703,50». */
const naApi = (valor) => `${valor / 100n}.${String(valor % 100n).padStart(2, '0')}`;
const escrito = (valor) => naApi(valor).replace('.', ',');
const decimal = (texto) => texto.replace(',', '.');
const arredondar = (valor, divisor) => (valor + divisor / 2n) / divisor;

/** Base e IVA destas quantidades, cada um arredondado uma só vez, sobre a soma. */
function valorDe(quantidades) {
  const bases = LINHAS.map((l, i) => quantidades[i] * centimos(l.preco));
  return { base: somar(bases), iva: arredondar(somar(bases.map((b, i) => b * LINHAS[i].taxa)), 100n) };
}

/** Um ficheiro de um zip, pelo directório do fim. */
function doZip(zip, nome) {
  let p = zip.readUInt32LE(zip.lastIndexOf('PK\x05\x06', undefined, 'latin1') + 16);
  while (zip.readUInt32LE(p) === 0x02014b50) {
    const tamanhoDoNome = zip.readUInt16LE(p + 28);
    if (zip.toString('utf8', p + 46, p + 46 + tamanhoDoNome) === nome) {
      const local = zip.readUInt32LE(p + 42);
      const inicio = local + 30 + zip.readUInt16LE(local + 26) + zip.readUInt16LE(local + 28);
      const dados = zip.subarray(inicio, inicio + zip.readUInt32LE(p + 20));
      return zip.readUInt16LE(p + 10) ? inflateRawSync(dados) : dados;
    }
    p += 46 + tamanhoDoNome + zip.readUInt16LE(p + 30) + zip.readUInt16LE(p + 32);
  }
  throw new Error(`O zip não traz ${nome}`);
}

/**
 * @param prova o que a janela.mjs já sabe fazer. `recusaDe` dá o código de uma recusa; `apiDe` faz um pedido de outra pessoa
 * @param terminal o código do Terminal POS deste Posto, com o caixa fechado
 */
export async function percursoDeCompras(prova, { palavraPasse, terminal: codigoDoTerminal }) {
  const { api, apiDe, recusaDe, soApi, elemento, preencher, passo, pasta } = prova;
  const { regiao, carregar, seguir, titulo, abrir, diz, controlo, valorDe: valorNoEcra, marcar, linha, dado, escolher, escreverData, entrarComPalavraPasse, sair, saldos } =
    ecraDe(prova, palavraPasse);
  const fazer = (pelosEcras, pelaApi) => (soApi ? pelaApi() : pelosEcras());
  const grupo = (legenda) => `//fieldset[legend[normalize-space()="${legenda}"]]`;
  const diaDeMaputo = (dias) => new Date(Date.now() + (dias * 24 + 2) * 3600 * 1000).toISOString().slice(0, 10);

  // ---------------------------------------------------------------- o que já havia antes de comprar

  const { id: marta } = await api('POST', '/utilizadores', { ...MARTA, palavraPasse, papeis: ['GESTOR'] });
  const { id: armazem } = await api('POST', '/armazens', ARMAZEM);
  const { id: banco } = await api('POST', '/contas-bancarias', { nome: BANCO, tipo: 'BANCO', conta: '121' });
  const produtos = [];
  for (const { sku, nome, categoriaIva } of LINHAS) {
    produtos.push((await api('POST', '/produtos', { sku, nome, unidadeMedida: 'saco', precoVenda: '999', categoriaIva })).id);
  }
  const { id: vencedor } = await api('POST', '/fornecedores', { ...VENCEDOR, tipo: 'JURIDICA' });
  const { id: outro } = await api('POST', '/fornecedores', { ...OUTRO, tipo: 'JURIDICA' });
  const terminal = (await api('GET', '/terminais-pos')).itens.find((t) => t.codigo === codigoDoTerminal);

  /** O saldo de cada conta do plano, a débito, em cêntimos. */
  const contas = async () => {
    const balancete = await api('GET', `/contabilidade/balancete?de=${diaDeMaputo(0).slice(0, 7)}-01&ate=${diaDeMaputo(0)}`);
    assert.equal(balancete.totalDebitos, balancete.totalCreditos, 'O balancete não está equilibrado');
    return new Map(balancete.contas.map((c) => [c.codigo, centimos(c.debitos) - centimos(c.creditos)]));
  };
  const antes = await contas();

  // ---------------------------------------------------------------- 1 e 2. circuito, requisição e aprovação

  await fazer(
    async () => {
      await abrir('Circuitos de aprovação');
      await carregar('Novo circuito');
      await escolher('Para aprovar', 'Requisições de compra');
      await preencher({ 'Nome do circuito': 'Requisições da loja', 'Nome do nível': 'Gerência', 'De (MT)': '0', 'Até (MT)': '50000' });
      await escolher('Quem tem de aprovar', 'Basta um');
      await marcar(MARTA.nome);
      await carregar('Criar circuito');
      await diz('status', 'Circuito criado.');
      await linha('Circuitos de aprovação', 'Requisições da loja', 'Requisições de compra', `basta um: ${MARTA.nome}`, 'Activo');
    },
    () =>
      api('POST', '/compras/circuitos', {
        id: randomUUID(),
        tipo: 'REQUISICAO_COMPRA',
        nome: 'Requisições da loja',
        activo: true,
        niveis: [{ nivel: 1, nome: 'Gerência', minimo: '0', maximo: '50000', quorum: 'QUALQUER_UM', aprovadores: [marta] }],
      }),
  );
  const [circuito] = await api('GET', '/compras/circuitos');
  assert.deepEqual([circuito.activo, circuito.tipo, circuito.niveis[0].aprovadores.map((a) => a.id)], [true, 'REQUISICAO_COMPRA', [marta]]);

  await fazer(
    async () => {
      await abrir('Requisições de compra');
      await carregar('Nova requisição');
      await preencher({ Departamento: 'Loja', Justificação: 'Repor a mercearia seca' });
      for (const [i, l] of LINHAS.entries()) {
        if (i) await carregar('Juntar linha');
        const daLinha = grupo(`Linha ${i + 1}`);
        await preencher({ 'Pesquisar produto': l.sku }, daLinha);
        await carregar(`Escolher ${l.nome}`, daLinha);
        await preencher({ Quantidade: String(l.pedida), 'Preço estimado, sem IVA (MT)': l.estimado }, daLinha);
      }
      await carregar('Rever a requisição');
      await carregar('Confirmar e criar');
      await elemento('//main//h1[starts-with(normalize-space(),"Requisição ")]');
    },
    () =>
      api('POST', '/compras/requisicoes', {
        id: randomUUID(),
        data: new Date(),
        departamento: 'Loja',
        justificacao: 'Repor a mercearia seca',
        linhas: LINHAS.map((l, i) => ({ produto: produtos[i], descricao: l.nome, unidadeMedida: 'saco', quantidade: String(l.pedida), precoEstimado: decimal(l.estimado) })),
      }),
  );
  const { id: idDaRequisicao, numero: numeroDaRequisicao } = (await api('GET', '/compras/requisicoes')).itens[0];
  const requisicao = () => api('GET', `/compras/requisicoes/${idDaRequisicao}`);
  const criada = await requisicao();
  assert.deepEqual([criada.estado, criada.total], ['RASCUNHO', naApi(somar(LINHAS.map((l) => l.pedida * centimos(l.estimado))))]);
  assert.deepEqual(criada.linhas.map((l) => l.produto), produtos);
  await fazer(
    async () => {
      await carregar('Submeter');
      await diz('status', 'Requisição submetida.');
      await dado('Estado', 'Em aprovação');
    },
    () => api('POST', `/compras/requisicoes/${idDaRequisicao}/submissao`),
  );
  assert.equal((await requisicao()).estado, 'EM_APROVACAO');
  passo('Compras: circuito de aprovação activo, e a requisição criada e submetida fica à espera');

  await fazer(
    async () => {
      await sair();
      await entrarComPalavraPasse(MARTA.nomeUtilizador);
      await abrir('Requisições de compra');
      await seguir(numeroDaRequisicao);
      await titulo(`Requisição ${numeroDaRequisicao}`);
      await escolher('Decisão', 'Aprovar');
      await carregar('Registar decisão');
      await diz('status', 'Decisão registada.');
      await dado('Estado', 'Aprovada');
      await sair();
      await entrarComPalavraPasse('dona.ana');
    },
    () => apiDe(MARTA.nomeUtilizador, 'POST', `/compras/requisicoes/${idDaRequisicao}/decisao`, { nivel: 1, aprovada: true }),
  );
  const aprovada = await requisicao();
  assert.deepEqual([aprovada.estado, aprovada.niveis[0].decisoes.map((d) => [d.por, d.aprovada])], ['APROVADA', [[marta, true]]]);
  passo('Compras: a aprovadora do nível, que não é quem pediu, aprova a requisição');

  // ---------------------------------------------------------------- 3. cotação, duas respostas e adjudicação

  await fazer(
    async () => {
      await abrir('Requisições de compra');
      await seguir(numeroDaRequisicao);
      await titulo(`Requisição ${numeroDaRequisicao}`);
      await carregar('Pedir cotações');
      await escreverData('Válida até', diaDeMaputo(7));
      for (const { nome } of [VENCEDOR, OUTRO]) {
        await preencher({ 'Convidar fornecedor': nome });
        await carregar(`Escolher ${nome}`);
        await elemento(`//button[@aria-label="Retirar ${nome}"]`);
      }
      await carregar('Rever a cotação');
      await carregar('Confirmar e criar');
      await elemento('//main//h1[starts-with(normalize-space(),"Cotação ")]');
    },
    () =>
      api('POST', '/compras/cotacoes', {
        id: randomUUID(),
        requisicao: idDaRequisicao,
        validaAte: diaDeMaputo(7),
        fornecedores: [vencedor, outro],
        linhas: LINHAS.map((l, i) => ({ produto: produtos[i], descricao: l.nome, unidadeMedida: 'saco', quantidade: String(l.pedida) })),
      }),
  );
  const { id: idDaCotacao } = (await api('GET', `/compras/cotacoes?requisicao=${idDaRequisicao}`)).itens[0];
  const cotacao = () => api('GET', `/compras/cotacoes/${idDaCotacao}`);
  assert.deepEqual((await cotacao()).convidados.map((c) => c.fornecedor).sort(), [vencedor, outro].sort());
  await fazer(
    async () => {
      await carregar('Marcar como enviada');
      await diz('status', 'Cotação enviada.');
    },
    () => api('POST', `/compras/cotacoes/${idDaCotacao}/envio`),
  );
  assert.equal((await cotacao()).estado, 'ENVIADA');
  for (const [fornecedor, { nome, diasPagamento }, preco] of [[outro, OUTRO, 'outroPreco'], [vencedor, VENCEDOR, 'preco']]) {
    const condicoes = `${diasPagamento} dias`;
    await fazer(
      async () => {
        await carregar(`Registar a resposta de ${nome}`);
        const resposta = regiao(`Resposta de ${nome}`);
        await preencher({ 'Prazo de entrega (dias)': '5', 'Condições de pagamento': condicoes }, resposta);
        for (const [i, l] of LINHAS.entries()) {
          await preencher({ 'Preço unitário, sem IVA (MT)': l[preco] }, resposta + grupo(`${i + 1}. ${l.nome}`));
        }
        await carregar('Gravar resposta', resposta);
        await diz('status', `Resposta de ${nome} registada.`);
      },
      () =>
        api('PUT', `/compras/cotacoes/${idDaCotacao}/respostas/${fornecedor}`, {
          prazoEntregaDias: 5,
          condicoesPagamento: condicoes,
          linhas: LINHAS.map((l, i) => ({ ordem: i + 1, precoUnitario: decimal(l[preco]) })),
        }),
    );
    const { total } = (await cotacao()).convidados.find((c) => c.fornecedor === fornecedor);
    assert.equal(total, naApi(somar(LINHAS.map((l) => l.pedida * centimos(l[preco])))), `O total da resposta de ${nome}`);
  }
  await fazer(
    async () => {
      await carregar(`Adjudicar a ${VENCEDOR.nome}`);
      await carregar('Confirmar e adjudicar');
      await diz('status', 'Cotação adjudicada.');
    },
    () => api('POST', `/compras/cotacoes/${idDaCotacao}/adjudicacao`, { fornecedor: vencedor }),
  );
  const adjudicada = await cotacao();
  assert.deepEqual([adjudicada.estado, adjudicada.vencedor], ['ADJUDICADA', vencedor]);
  passo('Compras: cotação da requisição, com a resposta de dois fornecedores, adjudicada à mais barata');

  // ---------------------------------------------------------------- 4. pedido, envio, confirmação e trânsito

  await fazer(
    async () => {
      await carregar('Converter em pedido');
      await elemento('//main//h1[starts-with(normalize-space(),"Pedido de compra ")]');
    },
    () => api('POST', '/compras/pedidos/conversao', { id: randomUUID(), requisicao: idDaRequisicao, cotacao: idDaCotacao }),
  );
  const { id: idDoPedido, numero: numeroDoPedido } = (await api('GET', `/compras/pedidos?fornecedor=${vencedor}`)).itens[0];
  const pedido = () => api('GET', `/compras/pedidos/${idDoPedido}`);
  const tudo = valorDe(LINHAS.map((l) => l.pedida));
  const convertido = await pedido();
  assert.deepEqual([convertido.estado, convertido.total, convertido.condicoesPagamento], ['RASCUNHO', naApi(tudo.base + tudo.iva), `${VENCEDOR.diasPagamento} dias`]);
  assert.equal((await requisicao()).estado, 'CONVERTIDA');
  for (const [accao, mensagem, operacao, estado] of [
    ['Enviar', 'Pedido enviado.', 'envio', 'ENVIADO'],
    ['Confirmar pedido', 'Pedido confirmado.', 'confirmacao', 'CONFIRMADO'],
    ['Pôr em trânsito', 'Pedido a caminho.', 'transito', 'EM_TRANSITO'],
  ]) {
    await fazer(
      async () => {
        await carregar(accao);
        await diz('status', mensagem);
      },
      () => api('POST', `/compras/pedidos/${idDoPedido}/${operacao}`),
    );
    assert.equal((await pedido()).estado, estado);
  }
  assert.deepEqual(await contas(), antes, 'Até aqui nada se recebeu: a contabilidade não muda');
  passo('Compras: a cotação dá um pedido, que se envia, confirma e põe em trânsito');

  // ---------------------------------------------------------------- 5. recepção parcial, com rejeição, e o resto

  const receber = async (guia, recebidas) => {
    const conhecidas = new Set((await pedido()).recepcoes.map((r) => r.id));
    await fazer(
      async () => {
        await carregar('Receber mercadoria');
        await preencher({ 'Guia de remessa': guia });
        if (recebidas) {
          for (const [i, { aceite, rejeitada }] of recebidas.entries()) {
            await preencher(
              {
                Recebida: String(aceite + rejeitada),
                Aceite: String(aceite),
                Rejeitada: String(rejeitada),
                ...(rejeitada && { 'Motivo da rejeição': 'Saco rasgado' }),
              },
              grupo(`${i + 1}. ${LINHAS[i].nome}`),
            );
          }
        } else await carregar('Chegou tudo o que falta');
        await escolher('Armazém', ARMAZEM.nome);
        await carregar('Rever a recepção');
        await carregar('Confirmar e receber');
        await diz('status', 'Recepção registada. Nasceu a conta a pagar ');
      },
      async () => {
        const chegou = recebidas ?? (await pedido()).linhas.map((l) => ({ aceite: l.emFalta, rejeitada: 0n }));
        await api('POST', `/compras/pedidos/${idDoPedido}/recepcoes`, {
          id: randomUUID(),
          data: new Date(),
          armazem,
          guia,
          linhas: chegou.map(({ aceite, rejeitada }, i) => ({
            pedidoLinha: i + 1,
            recebida: rejeitada ? String(aceite + rejeitada) : String(aceite),
            aceite: String(aceite),
            rejeitada: String(rejeitada),
            ...(rejeitada && { motivoRejeicao: 'Saco rasgado' }),
          })),
        });
      },
    );
    const depois = await pedido();
    return { estado: depois.estado, linhas: depois.linhas, recepcao: depois.recepcoes.find((r) => !conhecidas.has(r.id)) };
  };
  const quantidades = (lista) => lista.map((q) => `${q}.0000`);
  const noArmazem = (lista) => Object.fromEntries(LINHAS.map((l, i) => [l.sku, quantidades(lista)[i]]));

  const aceites = LINHAS.map((l) => l.aceite);
  const primeira = valorDe(aceites);
  const parte = await receber('GR 101', LINHAS);
  assert.deepEqual([parte.estado, parte.recepcao.comDivergencia], ['RECEBIDO_PARCIAL', true]);
  assert.deepEqual(parte.linhas.map((l) => l.emFalta), quantidades(LINHAS.map((l) => l.pedida - l.aceite)), 'O rejeitado continua em falta');
  assert.equal(parte.recepcao.conta.valor, naApi(primeira.base + primeira.iva), 'Só se deve o aceite');
  assert.deepEqual(await saldos(armazem), noArmazem(aceites), 'O rejeitado não entra em stock');

  const resto = await receber('GR 102');
  const segunda = { base: tudo.base - primeira.base, iva: tudo.iva - primeira.iva };
  assert.deepEqual([resto.estado, resto.recepcao.comDivergencia], ['RECEBIDO_TOTAL', false]);
  assert.equal(resto.recepcao.conta.valor, naApi(segunda.base + segunda.iva));
  passo('Compras: recepção de parte, com um saco rejeitado, e depois do resto; cada uma com a sua dívida');

  // ---------------------------------------------------------------- 6. pagar a primeira, metade no banco e metade no caixa

  const divida = primeira.base + primeira.iva;
  const peloCaixa = divida - PELO_BANCO;
  const conta = parte.recepcao.conta;
  const daConta = () => api('GET', `/contas-a-pagar/${conta.id}`);
  await fazer(
    async () => {
      await abrir('Sessões de caixa');
      await preencher({ 'Fundo inicial (MT)': escrito(FUNDO) });
      await carregar('Abrir caixa');
      await diz('status', ' aberto.');
      await abrir('Pedidos de compra');
      await seguir(numeroDoPedido);
      await titulo(`Pedido de compra ${numeroDoPedido}`);
      await seguir(conta.numero);
      await titulo(`Conta a pagar ${conta.numero}`);
      await dado('Em falta', `${escrito(divida)} MT`);
      await carregar('Pagar');
      await preencher({ 'Valor (MT)': escrito(PELO_BANCO), Referência: 'TRF 0001' });
      await escolher('Meio de pagamento', 'Transferência');
      await escolher('Conta bancária', BANCO);
      await carregar('Rever o pagamento');
      await carregar('Confirmar e pagar');
      await diz('status', ' registado.');
      await dado('Em falta', `${escrito(peloCaixa)} MT`);
    },
    async () => {
      await api('POST', '/caixa/sessoes', { id: randomUUID(), terminal: terminal.id, fundoInicial: naApi(FUNDO) });
      await api('POST', `/contas-a-pagar/${conta.id}/pagamentos`, {
        id: randomUUID(),
        valor: naApi(PELO_BANCO),
        pagoEm: new Date(),
        meio: 'TRANSFERENCIA',
        contaBancaria: banco,
        referencia: 'TRF 0001',
      });
    },
  );
  const { id: idDoCaixa, numero: numeroDoCaixa } = (await api('GET', '/caixa/sessoes?estado=ABERTA')).itens.find((s) => s.terminal === terminal.id);
  const emParte = await daConta();
  assert.deepEqual([emParte.situacao, emParte.emFalta], ['PARCIALMENTE_PAGA', naApi(peloCaixa)]);
  await fazer(
    async () => {
      await carregar('Pagar');
      assert.equal(await valorNoEcra(controlo('Valor (MT)')), escrito(peloCaixa), 'O ecrã propõe o que falta');
      await escolher('Meio de pagamento', 'Dinheiro');
      await escolher('Sessão de caixa', terminal.nome);
      await carregar('Rever o pagamento');
      await carregar('Confirmar e pagar');
      await diz('status', ' registado.');
      await dado('Em falta', '0,00 MT');
      await dado('Situação', 'Paga');
      await linha('Pagamentos', 'Transferência', 'TRF 0001', 'Ana', escrito(PELO_BANCO));
      await linha('Pagamentos', 'Dinheiro', 'Ana', escrito(peloCaixa));
    },
    () =>
      api('POST', `/contas-a-pagar/${conta.id}/pagamentos`, {
        id: randomUUID(),
        valor: naApi(peloCaixa),
        pagoEm: new Date(),
        meio: 'DINHEIRO',
        sessaoCaixa: idDoCaixa,
      }),
  );
  const paga = await daConta();
  assert.deepEqual([paga.situacao, paga.emFalta, paga.pagamentos.length], ['PAGA', '0.00', 2]);
  passo('Compras: a primeira dívida paga em duas vezes, por transferência e em numerário do caixa');

  // ---------------------------------------------------------------- 7. as contas certas

  const porPagar = segunda.base + segunda.iva;
  const daAntiguidade = (await api('GET', '/contas-a-pagar/antiguidade')).find((f) => f.fornecedor === vencedor);
  assert.deepEqual([daAntiguidade.total, daAntiguidade.corrente], [naApi(porPagar), naApi(porPagar)], 'O que falta pagar ao fornecedor');
  const dividas = (await api('GET', `/contas-a-pagar?fornecedor=${vencedor}`)).itens;
  assert.equal(somar(dividas.map((c) => centimos(c.emFalta))), porPagar);
  // O vencimento são os dias do fornecedor, e não os das condições escritas.
  for (const c of dividas) assert.equal(Date.parse(c.venceEm) - Date.parse(c.emitidaEm), VENCEDOR.diasPagamento * 86_400_000);

  const sobra = FUNDO - peloCaixa;
  const caixa = await api('GET', `/caixa/sessoes/${idDoCaixa}`);
  assert.deepEqual([caixa.totalSaidas, caixa.esperado], [naApi(peloCaixa), naApi(sobra)], 'O que saiu do caixa');
  const saidas = (await api('GET', `/caixa/sessoes/${idDoCaixa}/movimentos`)).itens.filter((m) => m.tipo === 'PAGAMENTO');
  assert.deepEqual(saidas.map((m) => m.valor), [naApi(peloCaixa)]);

  const depois = await contas();
  const mudou = [...new Set([...antes.keys(), ...depois.keys()])].map((c) => [c, (depois.get(c) ?? 0n) - (antes.get(c) ?? 0n)]).filter(([, v]) => v);
  assert.deepEqual(
    Object.fromEntries(mudou),
    { 111: -peloCaixa, 121: -PELO_BANCO, 211: tudo.base, 421: -porPagar, 44311: tudo.iva },
    'Caixa, banco, mercadorias, fornecedores e IVA dedutível, e mais nenhuma conta',
  );

  assert.deepEqual(await saldos(armazem), noArmazem(LINHAS.map((l) => l.pedida)));
  // O custo de cada entrada só sai na exportação: nenhum ecrã nem outra operação o mostra.
  const ficheiro = path.join(pasta, 'stock-movimentos.csv');
  writeFileSync(ficheiro, doZip(await api('GET', '/exportacao'), 'dados/stock-movimentos.csv'));
  const entradas = lerCsv(ficheiro).filter((m) => m.armazem === armazem);
  for (const [i, l] of LINHAS.entries()) {
    assert.deepEqual(
      entradas.filter((m) => m.produto === produtos[i]).map((m) => [m.tipo, m.documento_tipo, m.quantidade, m.custo_unitario]),
      [l.aceite, l.pedida - l.aceite].map((q) => ['ENTRADA', 'RecebimentoCompra', `${q},0000`, `${l.preco}0000`]),
      `As entradas e o custo de ${l.nome}`,
    );
  }
  passo(
    `Compras: por pagar ${escrito(porPagar)}; banco -${escrito(PELO_BANCO)}; caixa -${escrito(peloCaixa)}; mercadorias ${escrito(tudo.base)}; IVA em 44311 ${escrito(tudo.iva)}; balancete equilibrado, e o stock e o custo de cada produto`,
  );

  await fazer(
    async () => {
      await abrir('Sessões de caixa');
      await seguir('Ver o caixa aberto');
      await titulo(`Caixa ${numeroDoCaixa}`);
      await carregar('Fechar o caixa');
      await preencher({ 'Dinheiro contado (MT)': escrito(sobra) });
      await carregar('Confirmar o fecho');
      await diz('status', 'Caixa fechado.');
      await dado('Saídas (MT)', escrito(peloCaixa));
    },
    () => api('POST', `/caixa/sessoes/${idDoCaixa}/fecho`, { contado: naApi(sobra) }),
  );
  const fechado = await api('GET', `/caixa/sessoes/${idDoCaixa}`);
  assert.deepEqual([fechado.estado, fechado.diferenca], ['FECHADA', '0.00']);

  // ---------------------------------------------------------------- 8. um fornecedor desactivado

  const [l] = LINHAS;
  await fazer(
    async () => {
      await abrir('Pedidos de compra');
      await carregar('Novo pedido');
      await preencher({ Fornecedor: OUTRO.nome });
      await carregar(`Escolher ${OUTRO.nome}`);
      await preencher({ 'Condições de pagamento': '30 dias', 'Prazo de entrega (dias)': '5', 'Endereço de entrega': 'Av. 24 de Julho, 100' });
      await preencher({ 'Pesquisar produto': l.sku });
      await carregar(`Escolher ${l.nome}`);
      await preencher({ Quantidade: '1', 'Preço unitário, sem IVA (MT)': l.outroPreco });
      await carregar('Rever o pedido');
      await carregar('Confirmar e criar');
      await elemento('//main//h1[starts-with(normalize-space(),"Pedido de compra ")]');
      await abrir('Fornecedores');
      await carregar(`Desactivar ${OUTRO.nome}`);
      await carregar('Desactivar', regiao(`Desactivar ${OUTRO.nome}?`));
      await elemento(`//button[@aria-label="Activar ${OUTRO.nome}"]`);
    },
    async () => {
      await api('POST', '/compras/pedidos', {
        id: randomUUID(),
        fornecedor: outro,
        data: new Date(),
        condicoesPagamento: '30 dias',
        prazoEntregaDias: 5,
        entregaPrevista: diaDeMaputo(5),
        enderecoEntrega: 'Av. 24 de Julho, 100',
        linhas: [{ produto: produtos[0], descricao: l.nome, unidadeMedida: 'saco', quantidade: '1', precoUnitario: decimal(l.outroPreco) }],
      });
      await api('DELETE', `/fornecedores/${outro}/activacao`);
    },
  );
  const { id: idDoRecusado, numero: numeroDoRecusado } = (await api('GET', `/compras/pedidos?fornecedor=${outro}`)).itens[0];
  await fazer(
    async () => {
      await abrir('Pedidos de compra');
      await seguir(numeroDoRecusado);
      await titulo(`Pedido de compra ${numeroDoRecusado}`);
      await carregar('Enviar');
      await diz('alert', `O fornecedor ${OUTRO.nome} está desactivado, e o pedido não se envia.`);
      await dado('Estado', 'Rascunho');
    },
    async () => assert.equal(await recusaDe('POST', `/compras/pedidos/${idDoRecusado}/envio`), 'FORNECEDOR_INACTIVO'),
  );
  assert.equal((await api('GET', `/compras/pedidos/${idDoRecusado}`)).estado, 'RASCUNHO');
  passo('Compras: um pedido a um fornecedor desactivado não se envia, e fica em rascunho');

  // ---------------------------------------------------------------- 9. uma linha por palavras, à taxa reduzida

  // Retira-se antes a primeira linha: a taxa que se escolheu na segunda tem de ir com ela.
  const livros = { descricao: 'Livro de receitas', unidadeMedida: 'un', quantidade: '3', preco: '129,99' };
  await fazer(
    async () => {
      await abrir('Pedidos de compra');
      await carregar('Novo pedido');
      await preencher({ Fornecedor: VENCEDOR.nome });
      await carregar(`Escolher ${VENCEDOR.nome}`);
      await preencher({ 'Condições de pagamento': '30 dias', 'Prazo de entrega (dias)': '5', 'Endereço de entrega': 'Av. 24 de Julho, 100' });
      await preencher({ Descrição: 'Engano', Unidade: 'un', Quantidade: '1', 'Preço unitário, sem IVA (MT)': '1' }, grupo('Linha 1'));
      await carregar('Juntar linha');
      const segundaLinha = grupo('Linha 2');
      await preencher(
        { Descrição: livros.descricao, Unidade: livros.unidadeMedida, Quantidade: livros.quantidade, 'Preço unitário, sem IVA (MT)': livros.preco },
        segundaLinha,
      );
      await escolher('Taxa de IVA', '5%', segundaLinha);
      await carregar('Retirar linha 1');
      await carregar('Rever o pedido');
      await diz('alertdialog', `${livros.descricao}: IVA a 5%`);
      await carregar('Confirmar e criar');
      await elemento('//main//h1[starts-with(normalize-space(),"Pedido de compra ")]');
      await linha('Linhas', livros.descricao, '5%');
    },
    () =>
      api('POST', '/compras/pedidos', {
        id: randomUUID(),
        fornecedor: vencedor,
        data: new Date(),
        condicoesPagamento: '30 dias',
        prazoEntregaDias: 5,
        entregaPrevista: diaDeMaputo(5),
        enderecoEntrega: 'Av. 24 de Julho, 100',
        linhas: [{ descricao: livros.descricao, unidadeMedida: livros.unidadeMedida, quantidade: livros.quantidade, precoUnitario: decimal(livros.preco), taxaIva: '0.05' }],
      }),
  );
  const aCincoPorCento = (await api('GET', `/compras/pedidos?fornecedor=${vencedor}&estado=RASCUNHO`)).itens;
  assert.equal(aCincoPorCento.length, 1);
  const reduzido = await api('GET', `/compras/pedidos/${aCincoPorCento[0].id}`);
  const baseDosLivros = BigInt(livros.quantidade) * centimos(livros.preco);
  assert.deepEqual(
    [reduzido.linhas.map((l) => [l.descricao, l.produto, Number(l.taxaIva)]), reduzido.subtotal, reduzido.iva, reduzido.total],
    [
      [[livros.descricao, undefined, 0.05]],
      naApi(baseDosLivros),
      naApi(arredondar(baseDosLivros * 5n, 100n)),
      naApi(arredondar(baseDosLivros * 105n, 100n)),
    ],
    'A taxa e o total da linha por palavras',
  );
  // Um pedido por receber não mexe na contabilidade: os saldos são os que já se conferiram.
  assert.deepEqual(await contas(), depois);
  passo(`Compras: uma linha por palavras a 5%, depois de se retirar outra, fica com essa taxa e ${escrito(centimos(reduzido.total))} de total`);
}
