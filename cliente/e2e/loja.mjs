// Um dia de loja pelos ecrãs da fase 2, como o faria quem lá trabalha: a gerente (Ana) prepara tudo, o operador (Rui)
// vende e fecha o caixa, e a gerente trata das facturas e das cópias. Só corre com a janela verdadeira (janela.mjs).
// O que os ecrãs dizem confirma-se na API, com valores calculados aqui e não copiados do ecrã.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';

const PIN_DA_ANA = '2580';
const PIN_DO_RUI = '9753';
const ARROZ = { sku: 'ARR-25', nome: 'Arroz 25 kg', barras: '5601234567890' }; // 1450,00 + 16% = 1682,00
const OLEO = { sku: 'OLE-1', nome: 'Óleo alimentar 1 L', barras: '5601234567906' }; // 172,41 + 16% = 200,00
const CODIGO_DE_RECUPERACAO = /(?:[2-9A-HJ-NP-Z]{4}-){5}[2-9A-HJ-NP-Z]{4}/;

/** «1126,36» ou «1126.36»; uma célula vazia é zero. */
const centimos = (valor) => BigInt(valor.replace(/[.,]/, ''));
const somar = (valores) => valores.reduce((soma, valor) => soma + valor, 0n);

/** Um CSV dos nossos (docs/contratos/exportacao.md): uma linha por objecto, com os nomes das colunas. */
function lerCsv(ficheiro) {
  const conteudo = readFileSync(ficheiro, 'utf8');
  assert.ok(conteudo.startsWith('\uFEFF') && conteudo.endsWith('\r\n'), `${ficheiro} não tem o formato do contrato`);
  const linhas = [[]];
  for (const [, comAspas, simples, fim] of conteudo.slice(1).matchAll(/(?:"((?:[^"]|"")*)"|([^";\r\n]*))(;|\r\n)/g)) {
    linhas.at(-1).push(comAspas?.replaceAll('""', '"') ?? simples);
    if (fim !== ';') linhas.push([]);
  }
  const [cabecalho, ...resto] = linhas.slice(0, -1);
  return resto.map((celulas) => {
    assert.equal(celulas.length, cabecalho.length, `${ficheiro}: uma linha com outras colunas`);
    return Object.fromEntries(cabecalho.map((coluna, i) => [coluna, celulas[i]]));
  });
}

/**
 * @param prova o que a janela.mjs já sabe fazer: falar com a API e com a janela
 * @param codigoDeRecuperacao o que se mostrou ao criar o primeiro administrador
 */
export async function diaDeLoja(prova, { codigoDeRecuperacao, palavraPasse, cliente, produto }) {
  const { api, janela, ELEMENTO, ate, elemento, aVista, clicar, preencher, texto, passo, pasta } = prova;

  // ---------------------------------------------------------------- o ecrã, por papel e nome acessível

  const nome = (n) => `(@aria-label="${n}" or (not(@aria-label) and normalize-space()="${n}"))`;
  const activo = 'not(@disabled) and not(@aria-disabled="true")';
  const regiao = (n) => `//*[(self::section or @role="dialog" or @role="alertdialog" or @role="group") and (@aria-label="${n}" or @aria-labelledby=//*[normalize-space()="${n}"]/@id)]`;
  const carregar = (n, dentro = '') => clicar(`${dentro}//button[${nome(n)} and ${activo}]`);
  const seguir = (n) => clicar(`//main//a[${nome(n)}]`);
  const titulo = (t) => elemento(`//main//h1[normalize-space()="${t}"]`);
  const abrir = async (n, t = n) => {
    await clicar(`//nav//a[normalize-space()="${n}"]`);
    await titulo(t);
  };
  const diz = (papel, t) => elemento(`//*[@role="${papel}" and contains(normalize-space(),"${t}")]`);
  const controlo = (rotulo) => `//*[self::input or self::select][@id=//label[normalize-space()="${rotulo}"]/@for or @aria-label="${rotulo}"]`;
  const valorDe = async (xpath) => janela('GET', `/element/${await elemento(xpath)}/property/value`);
  const marcar = (rotulo) => clicar(`//label[contains(normalize-space(),"${rotulo}")]/input`);
  /** A linha de uma tabela que tem todos estes textos. */
  const linha = (tabela, ...celulas) =>
    elemento(`//table[@aria-label="${tabela}"]//tr[${celulas.map((c) => `*[contains(normalize-space(),"${c}")]`).join(' and ')}]`);
  /** O valor de um termo numa lista de dados. */
  const dado = (termo, valor) => elemento(`//main//dl/div[dt[normalize-space()="${termo}"] and dd[normalize-space()="${valor}"]]`);

  async function escolher(rotulo, opcao) {
    await clicar(`${controlo(rotulo)}/option[normalize-space()="${opcao}"]`);
    const marcada = await janela('POST', '/execute/sync', {
      script: 'return arguments[0].selectedOptions[0]?.textContent',
      args: [{ [ELEMENTO]: await elemento(controlo(rotulo)) }],
    });
    assert.equal(marcada, opcao, `«${rotulo}» não ficou com a opção escolhida`);
  }

  async function teclas(...lista) {
    await janela('POST', '/actions', {
      actions: [
        { type: 'key', id: 'teclado', actions: lista.flatMap((value) => [{ type: 'keyDown', value }, { type: 'keyUp', value }]) },
      ],
    });
  }
  /**
   * O leitor de códigos é um teclado rápido que acaba em Enter, e aqui é-o mesmo, pelo servidor X: o WebDriver só
   * manda a tecla seguinte quando a página tratou a anterior, e um leitor não espera por ninguém. Sem pausa pedida
   * entre teclas: numa máquina carregada o xdotool acordava tarde e partia a leitura, o que um leitor não faz. No xvfb
   * não há gestor de janelas que dê o foco do teclado à janela, por isso dá-se aqui.
   */
  const ler = (codigo) =>
    execFileSync('xdotool', [
      ...['search', '--onlyvisible', '--name', '^GestPro$', 'windowfocus', '--sync'],
      ...['type', '--delay', '0', '--args', '1', codigo, 'key', 'Return'],
    ], { timeout: 30_000 });

  async function porFicheiro(nomeDoFicheiro, conteudo) {
    const ficheiro = path.join(pasta, nomeDoFicheiro);
    writeFileSync(ficheiro, conteudo);
    // O campo de ficheiro está transparente debaixo do rótulo: basta que exista.
    const campo = await ate('haver campo de ficheiro', async () => {
      const value = '//label[contains(.,"Escolher ficheiro")]/input[not(@disabled)]';
      return Object.values((await janela('POST', '/elements', { using: 'xpath', value }))[0] ?? {})[0];
    });
    await janela('POST', `/element/${campo}/value`, { text: ficheiro });
    await ate(`o ficheiro ${nomeDoFicheiro} escolhido`, async () => (await texto()).includes(`Ficheiro: ${nomeDoFicheiro}`));
  }

  const entrarComPalavraPasse = async (nomeUtilizador) => {
    await titulo('Entrar');
    await preencher({ 'Nome de utilizador': nomeUtilizador, 'Palavra-passe': palavraPasse });
    await carregar('Entrar');
    await titulo('Início');
  };
  const sair = async (botao = 'Sair') => {
    await carregar(botao);
    await titulo('Entrar');
  };
  async function definirPin(pin) {
    await abrir('O meu PIN');
    await preencher({ 'Palavra-passe actual': palavraPasse, 'Novo PIN': pin, 'Repetir o PIN': pin });
    await carregar('Definir o PIN');
    await diz('status', 'PIN definido.');
  }

  const saldos = async (armazem) =>
    Object.fromEntries((await api('GET', `/stock/saldos?armazem=${armazem}`)).itens.map((s) => [s.sku, s.saldo]));

  // ---------------------------------------------------------------- 1. preparar a loja

  // A gerente gera o convite no computador dela e vai com ele ao computador do balcão.
  await abrir('Postos');
  await carregar('Gerar código de emparelhamento');
  const convite = await janela('GET', `/element/${await elemento(regiao('Convite de emparelhamento'))}/text`);
  const impressao = /[0-9a-f]{64}/.exec(convite)?.[0];
  const codigo = /(?:[2-9A-HJ-NP-Z]{4}-)+[2-9A-HJ-NP-Z]{4}/.exec(convite)?.[0];
  assert.ok(impressao && codigo, `O convite não traz o código e a impressão digital:\n${convite}`);
  await prova.mudarDeComputador('balcao');
  await ate('o ecrã de ligação', async () => (await texto()).includes('Ligar ao servidor'));
  await preencher({ 'Endereço do servidor': prova.endereco, 'Impressão digital do certificado': impressao });
  await carregar('Ligar');
  await titulo('Emparelhar este computador');
  await preencher({ 'Código de emparelhamento': codigo, 'Nome deste computador': 'Balcão da loja' });
  await carregar('Emparelhar');
  await diz('status', 'Este computador ficou emparelhado.');
  await entrarComPalavraPasse('dona.ana');
  await abrir('Postos');
  await linha('Postos', 'Balcão da loja (este computador)', 'Activo');
  passo('Loja: um computador novo emparelha-se com o código do ecrã «Postos»');

  await abrir('Armazéns');
  await preencher({ Código: 'LOJA', Nome: 'Armazém da loja' });
  await carregar('Criar armazém');
  await elemento('//main//tr[th[normalize-space()="LOJA"] and td[normalize-space()="Armazém da loja"]]');
  const armazem = (await api('GET', '/armazens')).itens.find((a) => a.codigo === 'LOJA').id;

  await abrir('Terminais POS');
  await preencher({ Código: 'L1', Nome: 'Caixa da loja' });
  await carregar('Criar Terminal POS');
  await carregar('Armazém de Caixa da loja');
  await escolher('Vende do armazém', 'Armazém da loja');
  await carregar('Gravar o armazém');
  await diz('status', 'Armazém gravado.');
  await abrir('Postos');
  await escolher('Terminal POS', 'L1 — Caixa da loja');
  await escolher('Passa a funcionar em', 'Balcão da loja');
  await carregar('Ligar o Terminal POS');
  await diz('status', 'Terminal POS ligado.');
  await linha('Postos', 'Balcão da loja (este computador)', 'L1 — Caixa da loja');
  const terminal = (await api('GET', '/terminais-pos')).itens.find((t) => t.codigo === 'L1');
  assert.equal((await api('GET', `/pos/terminais/${terminal.id}/armazem`)).armazem, armazem);
  passo('Loja: armazém e Terminal POS criados e ligados a este computador');

  await abrir('Importação');
  await porFicheiro(
    'produtos.csv',
    `codigo;nome;unidade;preco;iva;codigo de barras;stock minimo\n${ARROZ.sku};${ARROZ.nome};un;1450,00;normal;${ARROZ.barras};5\n${OLEO.sku};${OLEO.nome};un;172,41;normal;${OLEO.barras};\n`,
  );
  await carregar('Simular');
  await diz('status', 'Simulação sem erros: 2 linhas. Ainda nada foi gravado.');
  await carregar('Gravar 2 linhas');
  await diz('status', 'Importação feita: 2 linhas gravadas.');
  await escolher('O que importar', 'Stock inicial');
  await porFicheiro('stock.csv', `codigo;armazem;quantidade\n${OLEO.sku};LOJA;24\n`);
  await carregar('Simular');
  await carregar('Gravar 1 linha');
  await diz('status', 'Importação feita: 1 linha gravada.');
  await abrir('Movimentos de stock');
  await carregar('Nova entrada');
  await preencher({ 'Pesquisar produto': 'Arroz' });
  await carregar(`Escolher ${ARROZ.nome}`, regiao('Entrada de stock'));
  await escolher('Armazém', 'Armazém da loja');
  await preencher({ Quantidade: '10' });
  await carregar('Registar entrada');
  await diz('status', 'Entrada registada. Saldo: 10 un.');
  await linha('Movimentos', 'Entrada', ARROZ.sku, 'Armazém da loja', '10');
  assert.deepEqual(await saldos(armazem), { [ARROZ.sku]: '10.0000', [OLEO.sku]: '24.0000' });
  passo('Loja: produtos e stock inicial por CSV, e uma entrada de stock à mão');

  // ---------------------------------------------------------------- 2. o operador vende

  await definirPin(PIN_DA_ANA);
  await abrir('Utilizadores');
  await preencher({ 'Nome de utilizador': 'rui', Nome: 'Rui', 'Palavra-passe': palavraPasse, 'Repetir a palavra-passe': palavraPasse });
  await marcar('Operador');
  await carregar('Criar utilizador');
  await elemento('//main//tr[th[normalize-space()="rui"] and td[normalize-space()="Operador"]]');
  await sair();
  await entrarComPalavraPasse('rui');
  await definirPin(PIN_DO_RUI);
  await sair();
  await carregar('Entrar com PIN: Rui');
  await preencher({ PIN: PIN_DO_RUI });
  await carregar('Entrar com o PIN');
  await titulo('Início');
  const menu = async () => janela('POST', '/execute/sync', { script: `return [...document.querySelectorAll('nav[aria-label="Áreas"] a')].map((a) => a.textContent)`, args: [] });
  await ate('o menu de quem entra por PIN', async () => (await menu()).length > 0);
  assert.deepEqual(await menu(), ['POS', 'Vendas do POS', 'Sessões de caixa'], 'Por PIN só se vê o do POS');
  passo('Loja: o operador define o PIN, entra com ele e só vê o do POS');

  await abrir('Sessões de caixa');
  await preencher({ 'Fundo inicial (MT)': '500' });
  await carregar('Abrir caixa');
  await diz('status', ' aberto.');
  const aberto = (await api('GET', '/caixa/sessoes?estado=ABERTA')).itens.find((s) => s.terminal === terminal.id);
  assert.equal(aberto.fundoInicial, '500.00');
  const caixa = () => api('GET', `/caixa/sessoes/${aberto.id}`);

  await abrir('POS');
  await carregar('Abrir sessão POS');
  await elemento(controlo('Código ou nome do produto (F2)'));
  const quantidade = (p, q) =>
    ate(`${q} de ${p.nome} no carrinho`, async () => (await valorDe(`//input[@aria-label="Quantidade de ${p.nome}"]`)) === q);
  await ler(ARROZ.barras);
  await quantidade(ARROZ, '1');
  await ler(OLEO.barras);
  await quantidade(OLEO, '1');
  await ler(OLEO.barras);
  await quantidade(OLEO, '2');
  await ler('9999999999994');
  await diz('alert', 'Código desconhecido: 9999999999994');
  await diz('status', 'Total a pagar: 2081,99 MT');
  assert.equal(await valorDe(controlo('Código ou nome do produto (F2)')), '', 'O leitor deixou restos no campo do código');
  await teclas('\uE034'); // F4
  const focado = Object.values(await janela('GET', '/element/active'))[0];
  assert.equal(focado, await elemento(controlo('Dinheiro entregue (F4)')), 'F4 não levou ao dinheiro');
  await janela('POST', `/element/${focado}/value`, { text: '2100' });
  await ate('o troco', async () => (await texto()).includes('Troco: 18,01 MT'));
  await teclas('\uE039'); // F9
  await elemento(regiao('Venda concluída'));
  await dado('Total (MT)', '2081,99');
  await dado('Troco (MT)', '18,01');
  const vendas = async () => (await api('GET', '/pos/vendas')).itens;
  const primeira = await api('GET', `/pos/vendas/${(await vendas())[0].id}`);
  assert.deepEqual([primeira.total, primeira.ivaTotal, primeira.faturaTipo], ['2081.99', '287.17', 'FATURA_RECIBO']);
  assert.deepEqual(primeira.pagamentos.map((p) => [p.meio, p.valor, p.troco]), [['DINHEIRO', '2081.99', '18.01']]);
  // Não há impressora neste computador: diz-se, e a venda fica.
  await diz('alert', `O talão da venda ${primeira.numero} não saiu. A venda está feita: não a repita. Este Posto não tem impressora de talões.`);
  await carregar('Imprimir talão');
  await diz('alert', 'Este Posto não tem impressora de talões. A venda está feita: não a repita.');
  assert.equal((await vendas()).length, 1, 'A falta da impressora não mexe nas vendas');
  passo('Loja: venda com o leitor, dinheiro e troco; sem impressora o ecrã diz que a venda está feita');

  await carregar('Nova venda');
  await ler(OLEO.barras);
  await quantidade(OLEO, '1');
  await preencher({ 'M-Pesa': '200' });
  await preencher({ 'Referência — M-Pesa': 'MP-0001' });
  await carregar('Concluir a venda (F9)');
  await elemento(regiao('Venda concluída'));
  await dado('Total (MT)', '200,00');
  const segunda = await api('GET', `/pos/vendas/${(await vendas())[0].id}`);
  assert.deepEqual(segunda.pagamentos.map((p) => [p.meio, p.valor, p.referencia]), [['MPESA', '200.00', 'MP-0001']]);
  assert.deepEqual(await saldos(armazem), { [ARROZ.sku]: '9.0000', [OLEO.sku]: '21.0000' });
  assert.equal((await caixa()).esperado, '2581.99', 'O M-Pesa não entra na gaveta');
  passo('Loja: venda por M-Pesa, que baixa o stock e não entra na gaveta');

  // ---------------------------------------------------------------- 3. devolver e fechar

  await abrir('Vendas do POS');
  await seguir(primeira.numero);
  await titulo(`Venda ${primeira.numero}`);
  await carregar('Devolver artigos');
  await preencher({ Motivo: 'Garrafa rachada', [`Devolver de ${OLEO.nome}`]: '1' });
  // Primeiro o valor, que o servidor diz; só depois se chama quem aprova, uma vez, e a ver quanto.
  await carregar('Confirmar a devolução');
  await diz('alert', 'A devolver: 200,00 MT.');
  assert.equal(await valorDe(controlo('Devolver em Dinheiro (MT)')), '200,00');
  await carregar('Confirmar a devolução');
  const aprovacao = regiao('Aprovação do supervisor');
  await elemento(`${aprovacao}//p[contains(.,"Devolução na venda ${primeira.numero}: nota de crédito de 200,00 MT. A devolver: 200,00 MT em Dinheiro.")]`);
  assert.equal((await api('GET', `/pos/vendas/${primeira.id}`)).devolucoes.length, 0, 'Devolveu-se sem aprovação');
  await escolher('Supervisor', 'Ana');
  await preencher({ 'PIN do supervisor': PIN_DA_ANA });
  await carregar('Aprovar', aprovacao);
  await diz('status', 'Devolução registada.');
  await diz('alert', 'A gaveta não abriu. Ainda não se escolheu a impressora de talões deste Posto. A operação ficou registada: não a repita.');
  await elemento('//main//li[contains(.,"Garrafa rachada") and contains(.,"(aprovada por um supervisor)")]');
  const devolvida = await api('GET', `/pos/vendas/${primeira.id}`);
  assert.deepEqual(devolvida.devolucoes.map((d) => [d.total, d.anulacao]), [['200.00', false]]);
  assert.deepEqual([devolvida.anulada, (await saldos(armazem))[OLEO.sku]], [false, '22.0000']);
  assert.equal((await caixa()).esperado, '2381.99');
  passo('Loja: devolução de parte da venda, aprovada com o PIN da supervisora');

  await abrir('POS');
  await carregar('Nova venda'); // a última continua à vista
  await carregar('Fechar a sessão POS');
  await elemento(`//button[${nome('Abrir sessão POS')}]`);
  await abrir('Sessões de caixa');
  await seguir('Ver o caixa aberto');
  await titulo(`Caixa ${aberto.numero}`);
  await carregar('Reforçar');
  await preencher({ 'Valor (MT)': '150', Motivo: 'Trocos' });
  await carregar('Registar reforço');
  await diz('status', 'Reforço registado.');
  await linha('Movimentos do caixa', 'Reforço', 'Trocos', '150,00');
  await carregar('Fechar o caixa');
  await elemento(controlo('Dinheiro contado (MT)'));
  const aContar = await texto();
  assert.ok(!aContar.includes('Esperado no caixa') && !aContar.includes('2531,99'), 'Quem conta vê o que se espera');
  await preencher({ 'Dinheiro contado (MT)': '2530', Observações: 'Faltam moedas' });
  await carregar('Confirmar o fecho');
  await diz('status', 'Caixa fechado.');
  await dado('Esperado no caixa (MT)', '2531,99');
  await dado('Diferença (MT)', '-1,99 (falta dinheiro)');
  const fechado = await caixa();
  assert.deepEqual([fechado.estado, fechado.esperado, fechado.contado, fechado.diferenca], ['FECHADA', '2531.99', '2530.00', '-1.99']);
  await sair('Trocar de operador');
  passo('Loja: reforço e fecho do caixa às cegas, com a diferença à vista só depois');

  // ---------------------------------------------------------------- 4. factura, cheque devolvido e nota de crédito

  await entrarComPalavraPasse('dona.ana');
  await abrir('Contas bancárias');
  await preencher({ Nome: 'Banco da loja', 'Conta do plano': '121' });
  await carregar('Criar conta bancária');
  await elemento('//main//tr[th[normalize-space()="Banco da loja"]]');

  await abrir('Facturas');
  await carregar('Nova factura');
  await titulo('Nova factura');
  await preencher({ 'Pesquisar cliente': cliente.nome });
  await carregar(`Escolher ${cliente.nome}`);
  await preencher({ 'Pesquisar produto': produto.sku });
  await carregar(`Escolher ${produto.nome}`);
  await preencher({ Quantidade: '2' });
  await carregar('Emitir factura');
  await carregar('Confirmar e emitir');
  await diz('status', ' emitida.');
  const resumo = (await api('GET', '/faturas')).itens[0];
  assert.deepEqual([resumo.total, resumo.emAberto, resumo.clienteNome], ['1126.36', '1126.36', cliente.nome]);
  const fatura = () => api('GET', `/faturas/${resumo.id}`);
  await titulo(`Factura ${resumo.numero}`);
  await carregar('Receber');
  await escolher('Meio de pagamento', 'Cheque');
  await escolher('Conta bancária', 'Banco da loja');
  await preencher({ Observações: 'Cheque 000123' });
  await carregar('Registar recebimento');
  await diz('status', 'Recebimento registado.');
  await linha('Recebimentos', 'Cheque', '1126,36', 'Registado');
  await dado('Em aberto', '0,00');
  assert.equal((await fatura()).emAberto, '0.00');
  await clicar('//button[starts-with(@aria-label,"Anular recebimento de 1126,36 MT") and not(@disabled)]');
  await preencher({ 'Motivo da anulação': 'O cheque voltou sem cobertura' });
  await marcar('O dinheiro nunca chegou a entrar');
  await carregar('Confirmar anulação');
  await diz('status', 'Recebimento anulado.');
  await linha('Recebimentos', 'Cheque', 'Anulado, não foi cobrado: O cheque voltou sem cobertura');
  await dado('Em aberto', '1126,36');
  const [cheque] = (await api('GET', `/faturas/${resumo.id}/recebimentos`)).itens;
  assert.deepEqual([cheque.meio, cheque.anulado, cheque.naoCobrado, (await fatura()).emAberto], ['CHEQUE', true, true, '1126.36']);
  passo('Loja: factura recebida por cheque, que não foi cobrado e volta a ficar em aberto');

  await carregar('Emitir nota de crédito');
  await preencher({ Motivo: 'Um saco devolvido', [`Quantidade a creditar, linha 1 (${produto.nome})`]: '1' });
  await carregar('Rever a nota de crédito');
  await ate('o total estimado da nota', async () => (await texto()).includes('total estimado de 563,18 MT'));
  await carregar('Confirmar e emitir');
  await elemento('//main//h1[starts-with(normalize-space(),"Nota de crédito ")]');
  await carregar('Liquidar');
  await diz('status', 'A devolver: 0,00 MT (em aberto na factura: 1126,36 MT).');
  await carregar('Confirmar liquidação');
  await diz('status', 'Nota de crédito liquidada.');
  const nota = (await api('GET', `/notas-credito?fatura=${resumo.id}`)).itens[0];
  assert.deepEqual([nota.total, nota.estado, (await fatura()).emAberto], ['563.18', 'LIQUIDADA', '563.18']);
  passo('Loja: nota de crédito de uma linha, abatida no que a factura tinha em aberto');

  // ---------------------------------------------------------------- 5. o papel de uma paragem

  const hoje = new Date(Date.now() + 2 * 3600 * 1000).toISOString().slice(0, 10); // em Maputo
  await abrir('Facturas');
  await carregar('Registar factura de contingência');
  await titulo('Registar factura de contingência');
  await preencher({ 'Pesquisar cliente': cliente.nome });
  await carregar(`Escolher ${cliente.nome}`);
  await preencher({ 'Número do papel': 'L 17' });
  await escreverData('Data do papel', hoje);
  await preencher({ 'Pesquisar produto': produto.sku });
  await carregar(`Escolher ${produto.nome}`);
  await preencher({ Quantidade: '1', 'Total do papel, com IVA (MT)': '563,18' });
  await carregar('Juntar pagamento');
  await escolher('Meio de pagamento', 'Transferência');
  await escolher('Conta bancária', 'Banco da loja');
  await preencher({ 'Valor (MT)': '63,18' });
  await carregar('Conferir');
  await carregar('Confirmar e registar');
  await diz('status', 'Factura L 17 registada.');
  const papel = (await api('GET', '/faturas')).itens.find((f) => f.numero === 'L 17');
  assert.deepEqual([papel.contingencia, papel.total, papel.emAberto], [true, '563.18', '500.00']);
  passo('Loja: factura de contingência copiada do papel, com parte já paga');

  /**
   * Escrita à mão: a ordem das partes é a do idioma da janela, e a seta passa à seguinte. O idioma é o que o Intl usa por
   * omissão, e não o navigator.language: com LANG=C.UTF-8, como na CI, este diz «C», que o Intl recusa.
   */
  async function escreverData(rotulo, data) {
    const campo = await aVista(controlo(rotulo));
    const [year, month, day] = data.split('-');
    const ordem = await janela('POST', '/execute/sync', {
      script: "return new Intl.DateTimeFormat().formatToParts().map((p) => p.type).filter((t) => t !== 'literal')",
      args: [],
    });
    const partes = ordem.map((parte) => ({ year, month, day })[parte]);
    await janela('POST', `/element/${campo}/value`, { text: partes.join('\uE014') });
    await ate(`«${rotulo}» com ${data}`, async () => (await janela('GET', `/element/${campo}/property/value`)) === data);
  }

  // ---------------------------------------------------------------- 6. as cópias

  await prova.prepararDestinoDasCopias();
  await abrir('Cópias de segurança');
  await ate('o aviso de que falta a escolha', async () => (await texto()).includes('falta dizer se nós também as podemos abrir'));
  await seguir('Código de recuperação e a nossa chave');
  await titulo('Código de recuperação');
  await marcar('Não autorizo');
  await carregar('Guardar a escolha');
  await diz('status', 'Escolha guardada.');
  await preencher({ 'Código actual': codigoDeRecuperacao, 'A sua palavra-passe': palavraPasse });
  await carregar('Gerar um código novo');
  await titulo('Guarde o Código de recuperação');
  const novo = CODIGO_DE_RECUPERACAO.exec(await texto())?.[0];
  assert.ok(novo && novo !== codigoDeRecuperacao, 'O código novo não está no ecrã');
  await marcar('Já guardei');
  await carregar('Continuar');
  await diz('status', 'O código novo está a valer.');
  await abrir('Cópias de segurança');
  await carregar('Copiar agora');
  await diz('status', 'Cópia feita, ');
  const copias = await api('GET', '/copias');
  assert.deepEqual([copias.situacao, copias.ultimaTentativa.erro, copias.atrasada], ['ACTIVAS', undefined, false]);
  const noDisco = readdirSync(path.join(prova.destinoDasCopias, copias.ultimaCopia.pasta));
  for (const f of ['base.cms', 'chave.p8', 'manifesto.json']) assert.ok(noDisco.includes(f), `Falta ${f} na cópia: ${noDisco}`);
  await seguir('Código de recuperação e a nossa chave');
  const experimentar = regiao('Experimentar o código');
  await preencher({ 'Código de recuperação': codigoDeRecuperacao });
  await carregar('Experimentar', experimentar);
  await diz('alert', 'Este código não abre a cópia mais recente.');
  await preencher({ 'Código de recuperação': novo });
  await carregar('Experimentar', experimentar);
  await diz('status', 'Este código abre a cópia mais recente.');
  passo('Loja: código de recuperação novo, cópia feita no destino, e só o código novo a abre');

  // ---------------------------------------------------------------- 7. consultar

  /** O texto destas colunas, linha a linha e pela ordem do ecrã; sem os espaços dos milhares. */
  const colunas = (tabela, ...titulos) =>
    janela('POST', '/execute/sync', {
      script: `
        const t = document.querySelector('table[aria-label="' + arguments[0] + '"]');
        const cabecalhos = [...t.querySelectorAll('thead th')].map((c) => c.textContent.trim());
        return [...t.querySelectorAll('tbody tr, tfoot tr')].map((l) => arguments[1].map((c) => l.cells[cabecalhos.indexOf(c)]?.textContent.replace(/\\s/g, '') ?? 'sem coluna ' + c));`,
      args: [tabela, titulos],
    });
  const noEcra = (valor) => (valor ?? '').replace('.', ',');
  /** Carrega no botão e devolve o caminho que o ecrã diz, que tem de estar nas Transferências. */
  async function guardar(botao, extensao) {
    await carregar(botao);
    await diz('status', 'Ficheiro guardado em ');
    const caminho = new RegExp(`Ficheiro guardado em (.+\\.${extensao})`).exec(await texto())?.[1];
    assert.equal(path.dirname(caminho), prova.transferencias());
    assert.ok(existsSync(caminho), `O ecrã diz que guardou ${caminho}, e não está lá`);
    return caminho;
  }
  await abrir('Clientes');
  await seguir(`Histórico de ${cliente.nome}`);
  await titulo('Histórico do cliente');
  await linha('Histórico', 'Factura', resumo.numero, '1126,36');
  await linha('Histórico', 'Nota de crédito', nota.numero, '563,18');
  await linha('Histórico', 'Compensação', `Abateu 563,18 MT à factura ${resumo.numero}`);
  await linha('Histórico', 'Anulação de recebimento', '1126,36');
  await linha('Histórico', 'Factura', 'L 17', '563,18');
  const factos = (await api('GET', `/clientes/${cliente.id}/historico`)).itens;
  assert.deepEqual(await colunas('Histórico', 'Débito (MT)', 'Crédito (MT)'), factos.map((f) => [noEcra(f.debito), noEcra(f.credito)]));

  await abrir('Documentos do mês');
  await linha('Documentos do mês', 'Factura-recibo', primeira.faturaNumero, '2081,99', 'Emitido');
  await linha('Documentos do mês', 'Nota de crédito', nota.numero, resumo.numero, '563,18');
  await linha('Documentos do mês', 'L 17 (Contingência)', '563,18');
  const mes = hoje.slice(0, 7);
  const doMes = (await api('GET', `/faturacao/documentos-do-mes?mes=${mes}`)).itens;
  assert.deepEqual(
    await colunas('Documentos do mês', 'Subtotal (MT)', 'IVA (MT)', 'Total (MT)'),
    doMes.map((d) => [noEcra(d.subtotal), noEcra(d.ivaTotal), noEcra(d.total)]),
  );
  passo('Loja: histórico do cliente e documentos do mês, iguais aos da API');

  const csv = lerCsv(await guardar('Guardar para o contabilista (CSV)', 'csv'));
  const efeitoDe = (d) => (d.cancelado ? 0n : d.tipo === 'NOTA_CREDITO' ? -1n : 1n);
  assert.deepEqual(
    csv.map((l) => [l.numero, l.subtotal, l.iva_total, l.total, l.efeito]),
    doMes.map((d) => [d.numero, noEcra(d.subtotal), noEcra(d.ivaTotal), noEcra(d.total), String(efeitoDe(d))]),
  );
  const doCsv = (numero) => csv.find((l) => l.numero === numero);
  assert.deepEqual([primeira.faturaNumero, resumo.numero, nota.numero, 'L 17'].map((n) => doCsv(n).efeito), ['1', '1', '-1', '1']);
  assert.deepEqual(csv.filter((l) => l.refere === primeira.faturaNumero).map((l) => [l.total, l.efeito]), [['200,00', '-1']], 'A devolução do POS');
  const somaDoCsv = (coluna) => somar(csv.map((l) => centimos(l[coluna]) * BigInt(l.efeito)));
  assert.equal(somaDoCsv('total'), somar(doMes.map((d) => centimos(d.total) * efeitoDe(d))));
  passo('Loja: o CSV do mês tem as linhas e a soma da API, com as notas de crédito a descontar');

  await abrir('Integridade das facturas');
  await carregar('Verificar agora');
  await diz('status', 'Verificado agora.');
  await diz('status', `Está tudo certo. Foram verificados ${doMes.length} documentos.`);
  const { resultado, automatica } = await api('GET', '/faturas/integridade/ultima');
  assert.deepEqual([automatica, resultado.verificadas, resultado.falhas], [false, doMes.length, []]);
  passo('Loja: a integridade das facturas, verificada a pedido, está toda certa');

  await abrir('Categorias');
  await preencher({ Nome: 'Mercearia seca' });
  await carregar('Criar categoria');
  await carregar('Conta de vendas de Mercearia seca');
  await preencher({ 'Conta de vendas': '712' });
  await carregar('Gravar a conta');
  await diz('status', 'Conta de vendas gravada.');
  await elemento('//main//tr[th[normalize-space()="Mercearia seca"] and td[normalize-space()="712"]]');
  const categoria = (await api('GET', '/categorias')).itens.find((c) => c.nome === 'Mercearia seca');
  assert.equal(categoria.contaVendas, '712');
  passo('Loja: categoria criada, com outra conta de vendas');

  await abrir('Balancete');
  await linha('Balancete', 'Totais');
  const periodo = `de=${mes}-01&ate=${hoje}`;
  const balancete = await api('GET', `/contabilidade/balancete?${periodo}`);
  assert.deepEqual(await colunas('Balancete', 'Débitos (MT)', 'Créditos (MT)'), [
    ...balancete.contas.map((c) => [noEcra(c.debitos), noEcra(c.creditos)]),
    [noEcra(balancete.totalDebitos), noEcra(balancete.totalCreditos)],
  ]);
  assert.equal(balancete.totalDebitos, balancete.totalCreditos);
  assert.equal(somar(balancete.contas.map((c) => centimos(c.debitos))), centimos(balancete.totalDebitos));
  // As contas de vendas (71) têm de dar o que dá o CSV do contabilista, que vem dos documentos e não dos lançamentos.
  const vendido = balancete.contas.filter((c) => c.codigo.startsWith('71')).map((c) => centimos(c.creditos) - centimos(c.debitos));
  assert.equal(somar(vendido), somaDoCsv('subtotal'));
  const clientes = balancete.contas.find((c) => c.codigo === '411');
  await seguir(`${clientes.codigo} ${clientes.nome}`);
  await titulo('Conta 411');
  const daConta = (await api('GET', `/contabilidade/contas/411/lancamentos?${periodo}`)).itens;
  const { lancamento } = await fatura();
  const daFactura = daConta.find((l) => l.lancamento === lancamento);
  const nomeDoLancamento = `${daFactura.diario} ${daFactura.periodo}/${daFactura.numero}`;
  await linha('Lançamentos da conta 411', nomeDoLancamento, '1126,36');
  const somas = async (tabela) => {
    const valores = await colunas(tabela, 'Débito (MT)', 'Crédito (MT)');
    return [0, 1].map((lado) => somar(valores.map((v) => centimos(v[lado]))));
  };
  assert.deepEqual(await somas('Lançamentos da conta 411'), [centimos(clientes.debitos), centimos(clientes.creditos)]);
  await seguir(nomeDoLancamento);
  await titulo(`Lançamento ${nomeDoLancamento}`);
  await linha('Partidas', '411 ', '1126,36');
  assert.deepEqual(await somas('Partidas'), [centimos(resumo.total), centimos(resumo.total)]);
  passo('Loja: balancete, conta e lançamento, com débitos iguais a créditos e as vendas iguais às do CSV');

  await abrir('Facturas');
  await seguir(resumo.numero);
  await titulo(`Factura ${resumo.numero}`);
  const pdfAberto = path.join(pasta, 'aberto.pdf'); // onde a janela.mjs deixa o que se manda abrir
  const abrirPdf = async () => {
    rmSync(pdfAberto, { force: true });
    await carregar('Abrir PDF');
    await ate('o PDF aberto', async () => existsSync(pdfAberto));
    return readFileSync(pdfAberto);
  };
  const primeiraVia = await abrirPdf();
  assert.ok(!primeiraVia.equals(await abrirPdf()), 'A segunda abertura deu a primeira via');
  await carregar('Ver o registo de impressões');
  await linha('Registo de impressões', 'PDF', '1.ª via', 'Entregue', 'Ana', 'Balcão da loja');
  await linha('Registo de impressões', 'PDF', '2.ª via', 'Entregue', 'Ana', 'Balcão da loja');
  const impressoes = (await api('GET', `/faturas/${resumo.id}/impressoes`)).itens;
  assert.deepEqual(impressoes.map((i) => [i.formato, i.segundaVia]), [['A4', false], ['A4', true]]);
  assert.equal((await colunas('Registo de impressões', 'Via')).length, 2);
  passo('Loja: o registo de impressões de uma factura diz as duas vias, quem as pediu e onde');

  await abrir('Exportar os dados');
  const pacote = path.join(pasta, 'exportado');
  mkdirSync(pacote);
  execFileSync('python3', ['-I', '-m', 'zipfile', '-e', await guardar('Exportar tudo', 'zip'), pacote]);
  execFileSync('sha256sum', ['--check', '--quiet', '--strict', 'manifesto.sha256'], { cwd: pacote });
  const exportado = (nome) => lerCsv(path.join(pacote, 'dados', `${nome}.csv`));
  const valores = (linhas) => linhas.map((l) => `${l.numero} ${noEcra(l.total)}`).sort();
  assert.deepEqual(valores(exportado('vendas')), valores([primeira, segunda]));
  assert.deepEqual(valores(exportado('facturas')), valores((await api('GET', '/faturas')).itens));
  assert.ok(readFileSync(path.join(pacote, `documentos/facturas/${resumo.numero.replaceAll('/', '-')}.pdf`)).equals(primeiraVia), 'O PDF exportado não é o da primeira via');
  const { versao } = await api('GET', '/saude');
  assert.deepEqual(exportado('origem'), [{ teste: versao.endsWith('-teste') ? 'sim' : 'não' }]);
  const emUso = prova.segredosEmUso();
  assert.ok(emUso.every((s) => s?.length > 20) && new Set(emUso).size === 3, 'Faltam segredos para procurar');
  // O servidor trabalha os códigos sem hífenes.
  const codigos = [codigoDeRecuperacao, novo].flatMap((c) => [c, c.replaceAll('-', '')]);
  const segredos = [palavraPasse, ...codigos, ...emUso, `"${PIN_DA_ANA}"`, `"${PIN_DO_RUI}"`, '$argon2', 'PRIVATE KEY'];
  for (const f of readdirSync(path.join(pacote, 'dados'))) {
    const conteudo = readFileSync(path.join(pacote, 'dados', f), 'utf8');
    assert.deepEqual(segredos.filter((s) => conteudo.includes(s)), [], `${f} traz segredos`);
    assert.doesNotMatch(conteudo.split('\r\n')[0], /palavra_passe|segredo|testemunho|(^|;|_)pin(;|_|$)/, `${f} tem uma coluna de segredos`);
  }
  passo('Loja: exportação integral com as vendas, as facturas, o PDF e a origem, e sem segredos');

  await abrir('Licença');
  const guardado = await guardar('Guardar o diagnóstico', 'zip');
  assert.equal(readFileSync(guardado).subarray(0, 2).toString(), 'PK', 'O diagnóstico não é um zip');
  passo('Loja: diagnóstico guardado nas Transferências');
}
