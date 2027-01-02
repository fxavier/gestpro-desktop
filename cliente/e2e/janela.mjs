// Prova ponta a ponta: a janela Tauri verdadeira contra o servidor verdadeiro, por HTTPS, com PostgreSQL 18.
// Só em Linux: usa o WebKitWebDriver (pacote webkit2gtk-driver) e, como leitor de códigos, o xdotool. Precisa das
// variáveis GESTPRO_BD_*, de GESTPRO_POSTGRES_BIN (o pg_dump das cópias; só para a janela) e, antes, de
//   servidor/gradlew prepararServidorDeProva   e   pnpm tauri build --debug --no-bundle
// Corre com: xvfb-run -a node e2e/janela.mjs   (SO_API=1 prova só o servidor, em qualquer sistema)
import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import https from 'node:https';
import { tmpdir } from 'node:os';
import path from 'node:path';
import process from 'node:process';
import { createInterface } from 'node:readline';
import { setTimeout as esperar } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { constants, inflateSync } from 'node:zlib';
import { diaDeLoja } from './loja.mjs';

const raiz = fileURLToPath(new URL('../..', import.meta.url));
const pasta = mkdtempSync(path.join(tmpdir(), 'gestpro-prova-'));
const DRIVER = 'http://127.0.0.1:4444';
const DIA = 86_400;
const PALAVRA_PASSE = 'palavra-passe boa';
const soApi = process.env.SO_API === '1';
const passo = (texto) => console.log(`✓ ${texto}`);
/** Só com a janela: o destino configura-se no serviço, e a pasta só se marca quando a prova lá chega. */
const COPIAS = path.join(pasta, 'copias');

// ---------------------------------------------------------------- servidor

const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin/java') : 'java';

function arrancarServidor(pasta) {
  const processo = spawn(java, [`@${path.join(raiz, 'servidor/build/servidor-de-prova.args')}`, pasta], {
    cwd: path.join(raiz, 'servidor'),
    stdio: ['ignore', 'pipe', 'inherit'],
    // A primeira cópia automática calhava um minuto depois de arrancar, às vezes em cima da que a prova pede, que era recusada.
    env: soApi ? process.env : { ...process.env, GESTPRO_COPIAS: COPIAS, GESTPRO_COPIAS_VERIFICAR_CADA: '10h' },
  });
  const linhas = [];
  const pronto = new Promise((resolver, rejeitar) => {
    processo.once('error', rejeitar);
    processo.once('exit', (codigo) => rejeitar(new Error(`O servidor terminou (${codigo}):\n${linhas.join('\n')}`)));
    createInterface({ input: processo.stdout }).on('line', (linha) => {
      linhas.push(linha);
      if (linha.startsWith('PRONTO ')) resolver(JSON.parse(linha.slice(7)));
    });
  });
  return { processo, pronto, linhas };
}

/** O segredo do Posto desta prova. */
let posto;

/** Um pedido directo à API, só ao servidor com a impressão digital esperada. Um `segredo` nulo não leva Posto. */
function pedir(metodo, caminho, { testemunho, corpo, segredo = posto, aprovacao } = {}) {
  return new Promise((resolver, rejeitar) => {
    const texto = corpo === undefined ? undefined : JSON.stringify(corpo);
    const pedido = https.request(
      `${endereco}/api/v1${caminho}`,
      {
        method: metodo,
        agent: false,
        timeout: 30_000,
        rejectUnauthorized: false, // confirma-se a impressão digital, antes de enviar seja o que for
        headers: {
          'Content-Type': 'application/json',
          'Content-Length': Buffer.byteLength(texto ?? ''),
          ...(segredo && { 'X-GestPro-Posto': segredo }),
          ...(testemunho && { Authorization: `Bearer ${testemunho}` }),
          ...(aprovacao && { 'X-GestPro-Aprovador': aprovacao.utilizador, 'X-GestPro-Aprovacao': aprovacao.pin }),
        },
      },
      (resposta) => {
        const partes = [];
        resposta.on('data', (parte) => partes.push(parte));
        resposta.on('end', () => {
          const recebido = Buffer.concat(partes);
          const pdf = resposta.headers['content-type'] === 'application/pdf';
          resolver({
            estado: resposta.statusCode,
            corpo: pdf ? recebido : recebido.length ? JSON.parse(recebido) : null,
          });
        });
      },
    );
    pedido.on('socket', (ligacao) =>
      ligacao.once('secureConnect', () => {
        const chave = ligacao.getPeerX509Certificate().publicKey.export({ type: 'spki', format: 'der' });
        if (createHash('sha256').update(chave).digest('hex') !== impressao) pedido.destroy(new Error('Outro certificado'));
        else pedido.end(texto);
      }),
    );
    pedido.on('timeout', () => pedido.destroy(new Error(`Sem resposta: ${metodo} ${caminho}`)));
    pedido.on('error', rejeitar);
  });
}

async function sessaoDirecta() {
  const { estado, corpo } = await pedir('POST', '/sessao', {
    corpo: { nomeUtilizador: 'dona.ana', palavraPasse: PALAVRA_PASSE },
  });
  assert.equal(estado, 201);
  return corpo.testemunho;
}

/** Confirma o que a API responde: null se aceitou, ou o código da recusa. */
async function confirmar(testemunho, metodo, caminho, codigo) {
  const { estado, corpo } = await pedir(metodo, caminho, { testemunho });
  assert.equal(estado < 300 ? null : corpo?.codigo, codigo, `${metodo} ${caminho}`);
}

/** Um pedido que tem de ser aceite. Devolve o corpo. */
async function aceite(testemunho, metodo, caminho, corpo) {
  const resposta = await pedir(metodo, caminho, { testemunho, corpo });
  assert.ok(resposta.estado < 300, `${metodo} ${caminho}: ${JSON.stringify(resposta.corpo)}`);
  return resposta.corpo;
}

/** Como a ligação nativa: cria-o antes de falar com o servidor. */
const novoSegredo = () => randomBytes(32).toString('base64url');
const adiantar = (segundos) => writeFileSync(path.join(pasta, 'adianto'), String(segundos));
/** O segredo que a ligação nativa guardou no computador onde a janela está. */
function postoDaJanela() {
  const { identifier } = JSON.parse(readFileSync(path.join(raiz, 'cliente/src-tauri/tauri.conf.json'), 'utf8'));
  return JSON.parse(readFileSync(path.join(doComputador, identifier, 'ligacao.json'), 'utf8')).posto;
}
async function parar(processo) {
  processo.removeAllListeners('exit');
  if (processo.exitCode !== null) return;
  const terminou = new Promise((resolver) => processo.once('exit', resolver));
  processo.kill();
  await terminou;
}
const ficheiro = (nome) => path.join(pasta, `${nome}.lic`);

// ---------------------------------------------------------------- janela

let sessao;

async function webdriver(metodo, caminho, corpo) {
  const resposta = await fetch(`${DRIVER}${caminho}`, { method: metodo, body: corpo && JSON.stringify(corpo) });
  const { value } = await resposta.json();
  if (!resposta.ok) throw new Error(`${metodo} ${caminho}: ${value.error} ${value.message}`);
  return value;
}
const janela = (metodo, caminho, corpo) => webdriver(metodo, `/session/${sessao}${caminho}`, corpo);
const texto = () => janela('POST', '/execute/sync', { script: 'return document.body.innerText', args: [] });

async function ate(descricao, tentativa) {
  const prazo = Date.now() + 90_000; // abrir a janela no CI chega a demorar 30 s
  let ultima;
  while (Date.now() < prazo) {
    try {
      const valor = await tentativa();
      if (valor) return valor;
    } catch (erro) {
      ultima = erro;
    }
    await esperar(150);
  }
  throw new Error(`Não aconteceu: ${descricao}${ultima ? ` (${ultima.message})` : ''}\n--- no ecrã ---\n${await texto()}`);
}

const ver = (esperado) => ate(`ver «${esperado}»`, async () => (await texto()).includes(esperado));

/** Como o WebDriver escreve um elemento nos argumentos de um script. */
const ELEMENTO = 'element-6066-11e4-a52e-4f735466cecf';

/** O elemento visível: os ecrãs escondidos continuam montados. */
const elemento = (xpath) =>
  ate(`encontrar ${xpath}`, async () => {
    for (const encontrado of await janela('POST', '/elements', { using: 'xpath', value: xpath })) {
      const id = Object.values(encontrado)[0];
      if (await janela('GET', `/element/${id}/displayed`)) return id;
    }
  });
/**
 * Desloca até ao elemento, como quem roda a roda do rato: perto do fim do que rola o WebKitWebDriver não o faz sozinho e
 * diz «element not interactable». No menu rola só o próprio menu, nunca a página: fora de vista, tem de falhar.
 */
const DESLOCAR = `
  const alvo = arguments[0].closest('select') ?? arguments[0];
  if (alvo.closest('main')) return void alvo.scrollIntoView({ block: 'nearest' });
  const menu = alvo.closest('nav')?.parentElement;
  if (!menu || getComputedStyle(menu).overflowY !== 'auto') return;
  const [a, m] = [alvo.getBoundingClientRect(), menu.getBoundingClientRect()];
  if (a.top < m.top) menu.scrollTop -= m.top - a.top;
  if (a.bottom > m.bottom) menu.scrollTop += a.bottom - m.bottom;`;

async function aVista(xpath) {
  const id = await elemento(xpath);
  await janela('POST', '/execute/sync', { script: DESLOCAR, args: [{ [ELEMENTO]: id }] });
  return id;
}

async function clicar(xpath) {
  const id = await aVista(xpath);
  await janela('POST', `/element/${id}/click`, {}).catch((erro) => {
    throw new Error(`Não se consegue clicar em ${xpath}: ${erro.message}`);
  });
}
const botao = (nome) => clicar(`//button[normalize-space()="${nome}" and not(@disabled)]`);
const ligacao = (nome) => clicar(`//nav//a[normalize-space()="${nome}"]`);

/** O título de um PDF marcado acaba em «(2.ª via)». Está num objecto comprimido, em hexadecimal por causa do «ª». */
function segundaVia(pdf) {
  const partes = [pdf.toString('latin1')];
  for (let i = pdf.indexOf('stream'); i >= 0; i = pdf.indexOf('stream', i + 6)) {
    const inicio = i + (pdf[i + 6] === 13 ? 8 : 7);
    try {
      partes.push(inflateSync(pdf.subarray(inicio), { finishFlush: constants.Z_SYNC_FLUSH }).toString('latin1'));
    } catch {
      // Não é um objecto comprimido.
    }
  }
  return /\/Title\s*<[0-9A-F]*28322EAA2076696129>/i.test(partes.join('\n'));
}

const ABERTO = path.join(pasta, 'aberto.pdf');
/** Faz as vezes do programa de PDF do sistema: guarda o ficheiro que lhe mandam abrir. */
function programaDePdf() {
  const bin = path.join(pasta, 'bin');
  mkdirSync(bin, { recursive: true });
  writeFileSync(path.join(bin, 'xdg-open'), `#!/bin/sh\ncp "$1" "${ABERTO}.parte" && mv "${ABERTO}.parte" "${ABERTO}"\n`, { mode: 0o755 });
  return `${bin}:${process.env.PATH}`;
}

async function preencher(campos) {
  for (const [rotulo, valor] of Object.entries(campos)) {
    const id = await aVista(`//input[@id=//label[normalize-space()="${rotulo}"]/@for]`);
    await janela('POST', `/element/${id}/clear`, {});
    await janela('POST', `/element/${id}/value`, { text: valor });
  }
}

let driver;
/** Onde a janela guarda o que é seu: outra pasta faz as vezes de outro computador. */
let doComputador = pasta;
function arrancarDriver() {
  const transferencias = path.join(doComputador, 'Transferências');
  mkdirSync(transferencias, { recursive: true });
  // Como o sistema o escreve na conta de cada utilizador.
  writeFileSync(path.join(doComputador, 'user-dirs.dirs'), `XDG_DOWNLOAD_DIR="${transferencias}"\n`);
  driver = spawn('WebKitWebDriver', ['--port=4444', '--host=127.0.0.1'], {
    stdio: 'inherit',
    env: { ...process.env, PATH: programaDePdf(), TAURI_WEBVIEW_AUTOMATION: 'true', XDG_CONFIG_HOME: doComputador, XDG_DATA_HOME: doComputador },
  });
}

async function mudarDeComputador(nome) {
  await fecharJanela();
  const terminou = new Promise((resolver) => driver.once('exit', resolver));
  driver.kill();
  await terminou;
  doComputador = path.join(pasta, nome);
  arrancarDriver();
  await abrirJanela();
}

async function abrirJanela() {
  const binary = path.join(raiz, 'cliente/src-tauri/target/debug/gestpro-cliente');
  const criada = await quandoEscutar(() =>
    webdriver('POST', '/session', {
      capabilities: { alwaysMatch: { 'webkitgtk:browserOptions': { binary, args: [] } } },
    }),
  );
  sessao = criada.sessionId;
}

/** O driver leva um momento a escutar. */
async function quandoEscutar(tentativa) {
  for (let i = 0; ; i++) {
    try {
      return await tentativa();
    } catch (erro) {
      if (i === 40 || erro.cause?.code !== 'ECONNREFUSED') throw erro;
      await esperar(250);
    }
  }
}

async function fecharJanela() {
  await webdriver('DELETE', `/session/${sessao}`);
  sessao = undefined;
}

async function entrar() {
  await preencher({ 'Nome de utilizador': 'dona.ana', 'Palavra-passe': PALAVRA_PASSE });
  await botao('Entrar');
}

/** Depois de a sessão da janela ter acabado no servidor. */
async function voltarAEntrar() {
  await ligacao('Lista de módulos');
  await ver('A sessão terminou. Entre novamente.');
  await entrar();
  await ver('Escolha um módulo no menu.');
}

/** Passa por outro ecrã: só uma mudança de ecrã pede dados novos e tira as mensagens antigas. */
async function irPara(nome) {
  await ligacao('Lista de módulos');
  await elemento('//h1[normalize-space()="Lista de módulos"]');
  await ligacao(nome);
}

async function importar(nome, esperado) {
  await irPara('Licença');
  // O campo de ficheiro está transparente debaixo do rótulo: basta que exista.
  const campo = await ate('haver campo de ficheiro', async () => {
    const using = { using: 'xpath', value: '//label[contains(.,"Importar Licença")]/input[not(@disabled)]' };
    return Object.values((await janela('POST', '/elements', using))[0] ?? {})[0];
  });
  await janela('POST', `/element/${campo}/value`, { text: ficheiro(nome) });
  await ver(esperado);
}

const menu = () =>
  janela('POST', '/execute/sync', {
    script: `return [...document.querySelectorAll('nav[aria-label="Módulos"] li')].map((li) => li.textContent)`,
    args: [],
  });
const verMenu = (esperado) =>
  ate(`menu ${esperado.join(', ')}`, async () => JSON.stringify(await menu()) === JSON.stringify(esperado));

// ---------------------------------------------------------------- a prova

let endereco;
let impressao;

/** Outra Instalação, com a base dela: a natureza de uma base nunca muda, e a da prova é normal. */
async function provarEnsaio() {
  const outra = mkdtempSync(path.join(tmpdir(), 'gestpro-ensaio-'));
  const servidor = arrancarServidor(outra);
  try {
    const { porto, dados } = await servidor.pronto;
    endereco = `https://127.0.0.1:${porto}`;
    impressao = readFileSync(path.join(dados, 'impressao-digital.txt'), 'utf8').trim();
    posto = novoSegredo();
    const codigoArranque = readFileSync(path.join(dados, 'arranque/codigo-administrador.txt'), 'utf8').trim();
    await aceite(undefined, 'POST', '/arranque/administrador', { codigoArranque, nomeUtilizador: 'dona.ana', nome: 'Ana', palavraPasse: PALAVRA_PASSE });
    const ana = await sessaoDirecta();
    const ensaio = async () => (await pedir('GET', '/saude', { segredo: null })).corpo.ensaio;
    const aplicar = (nome) => aceite(ana, 'PUT', '/licenca', { ficheiro: readFileSync(path.join(outra, `${nome}.lic`), 'utf8') });
    assert.equal(await ensaio(), false);
    await aplicar('demonstracao');
    assert.equal(await ensaio(), true);

    await aceite(ana, 'PUT', '/empresa', { endereco: 'Av. 24 de Julho, 100', cidade: 'Maputo', provincia: 'Maputo', regimeIva: 'NORMAL' });
    const cliente = await aceite(ana, 'POST', '/clientes', { nome: 'Mercearia da Prova', tipo: 'JURIDICA', nuit: '400000011', diasPagamento: 30 });
    const factura = () => {
      const agora = new Date();
      const linhas = [{ descricao: 'Cimento 50 kg', quantidade: '1', precoUnitario: '485.50', taxaIva: '0.16' }];
      return { id: randomUUID(), cliente: cliente.id, dataEmissao: agora, dataVencimento: new Date(agora.getTime() + 30 * DIA * 1000), linhas };
    };
    const emitida = await aceite(ana, 'POST', '/faturas', factura());
    assert.match(emitida.numero, /^ENS-FAT\/\d{4}\/000001$/);
    const talao = await aceite(ana, 'POST', `/faturas/${emitida.id}/impressoes`, { id: randomUUID(), colunas: 32, paginaDeCodigo: { nome: 'windows-1252', numero: 16 } });
    assert.equal(Buffer.from(talao.conteudo, 'base64').toString('latin1').split('DOCUMENTO DE ENSAIO').length, 3, 'a marca, no topo e no fim');
    assert.equal((await pedir('GET', `/faturas/${emitida.id}/pdf`, { testemunho: ana })).estado, 200);

    await aplicar('revisao-5');
    assert.equal((await pedir('POST', '/faturas', { testemunho: ana, corpo: factura() })).corpo.codigo, 'NATUREZA_DIFERENTE');
    assert.equal(await ensaio(), true);
    passo('Com uma Licença de demonstração tudo sai marcado, e a base já não emite com uma de produção');
  } catch (erro) {
    console.error(`--- fim dos registos do servidor de ensaio ---\n${servidor.linhas.slice(-40).join('\n')}`);
    throw erro;
  } finally {
    await parar(servidor.processo);
    rmSync(outra, { recursive: true, force: true });
  }
}

const servidor = arrancarServidor(pasta);
/** O que se mostrou ao criar o primeiro administrador. */
let codigoDeRecuperacao;
let falhou = false;
try {
  const { porto, dados } = await servidor.pronto;
  endereco = `https://127.0.0.1:${porto}`;
  impressao = readFileSync(path.join(dados, 'impressao-digital.txt'), 'utf8').trim();
  const codigoArranque = readFileSync(path.join(dados, 'arranque/codigo-administrador.txt'), 'utf8').trim();
  assert.equal((await pedir('GET', '/saude')).corpo.baseDados, 'OK');
  passo('O servidor responde por HTTPS com a impressão digital da pasta de dados');

  let directa;
  const semLicencaNaApi = async () => {
    await confirmar(directa, 'GET', '/teste/RH', null);
    await confirmar(directa, 'POST', '/teste/RH', 'INSTALACAO_EM_LEITURA');
    await confirmar(directa, 'POST', '/teste/emissao', 'INSTALACAO_EM_LEITURA');
    await confirmar(directa, 'POST', '/utilizadores', 'INSTALACAO_EM_LEITURA');
  };
  const semLicencaNaJanela = async () => {
    if (soApi) return;
    await irPara('Início');
    await ver('Instalação em Leitura.');
    await ver('Ainda não há Licença.');
  };

  if (soApi) {
    const corpo = { codigoArranque, nomeUtilizador: 'dona.ana', nome: 'Ana', palavraPasse: PALAVRA_PASSE };
    posto = novoSegredo();
    assert.equal((await pedir('POST', '/arranque/administrador', { corpo })).estado, 201);
    directa = await sessaoDirecta();
    await semLicencaNaApi();
  } else {
    arrancarDriver();
    await abrirJanela();
    await ver('Ligar ao servidor');
    await preencher({ 'Endereço do servidor': endereco, 'Impressão digital do certificado': '0'.repeat(64) });
    await botao('Ligar');
    await ver('O certificado apresentado não é o desta Instalação.');
    passo('Critério 10: a janela recusa um certificado que não é o fixado');

    await preencher({ 'Impressão digital do certificado': impressao });
    await botao('Ligar');
    await ver('Criar o primeiro administrador');
    await preencher({
      'Código de arranque': codigoArranque,
      'Nome de utilizador': 'dona.ana',
      Nome: 'Ana',
      'Palavra-passe': PALAVRA_PASSE,
      'Repetir a palavra-passe': PALAVRA_PASSE,
    });
    await botao('Criar administrador');
    await ver('Guarde o Código de recuperação');
    codigoDeRecuperacao = /(?:\w{4}-){5}\w{4}/.exec(await texto())[0];
    await clicar('//label[contains(.,"Já guardei")]/input');
    await botao('Continuar');
    await preencher({ 'Nome de utilizador': 'dona.ana', 'Palavra-passe': 'não é esta' });
    await botao('Entrar');
    await ver('Nome de utilizador ou palavra-passe errados.');
    // Um Posto só tem uma sessão: primeiro a desta prova, depois a da janela.
    posto = postoDaJanela();
    directa = await sessaoDirecta();
    await semLicencaNaApi();
    await entrar();
    await ver('Escolha um módulo no menu.');
    passo('Critério 9: primeiro administrador criado e login local feito na janela');
  }

  const importarNaApi = async (nome) => {
    const { estado, corpo } = await pedir('PUT', '/licenca', {
      testemunho: directa,
      corpo: { ficheiro: readFileSync(ficheiro(nome), 'utf8') },
    });
    return estado === 200 ? null : corpo.codigo;
  };
  const aplicar = async (nome) =>
    soApi ? assert.equal(await importarNaApi(nome), null) : importar(nome, 'Licença aplicada.');

  await semLicencaNaJanela();
  passo('Critério 5: sem licença só se consulta');

  const conjuntos = [
    ['revisao-1', ['Núcleo', 'Faturação', 'Recursos Humanos (só leitura)'], ['FATURACAO']],
    [
      'revisao-2',
      ['Núcleo', 'Faturação', 'Inventário', 'Caixa', 'Vendas e POS', 'Recursos Humanos (só leitura)'],
      ['FATURACAO', 'INVENTARIO', 'CAIXA', 'VENDAS_POS'],
    ],
    ['revisao-3', ['Núcleo', 'Tesouraria', 'Recursos Humanos'], ['TESOURARIA', 'RH']],
    [
      'revisao-4',
      ['Núcleo', 'Faturação', 'Inventário', 'Caixa', 'Vendas e POS', 'Compras', 'Recursos Humanos (só leitura)', 'Produção'],
      ['FATURACAO', 'INVENTARIO', 'CAIXA', 'VENDAS_POS', 'COMPRAS', 'PRODUCAO'],
    ],
  ];
  await aplicar('revisao-1');

  // Só com Licença cabe um segundo Posto. Este fica para a prova, e a janela volta a entrar no seu.
  directa = await sessaoDirecta();
  const { codigo } = await aceite(directa, 'POST', '/postos/codigos');
  assert.equal((await pedir('GET', '/sessao', { testemunho: directa, segredo: null })).corpo.codigo, 'POSTO_NAO_EMPARELHADO');
  const emparelhar = (segredo) => pedir('POST', '/postos', { segredo, corpo: { codigo, nome: 'Balcão da prova' } });
  posto = novoSegredo();
  const emparelhado = await emparelhar(posto);
  assert.equal(emparelhado.estado, 201);
  assert.equal((await emparelhar(posto)).corpo.id, emparelhado.corpo.id, 'repetir devolve o mesmo Posto');
  assert.equal((await emparelhar(novoSegredo())).corpo.codigo, 'CODIGO_EMPARELHAMENTO_INVALIDO');
  await confirmar(directa, 'GET', '/sessao', 'SESSAO_INVALIDA');
  directa = await sessaoDirecta();
  if (!soApi) await voltarAEntrar();
  passo('Um segundo Posto emparelha com um código de uso único, e um testemunho só serve no seu Posto');

  const VENDIDOS =
    'FATURACAO INVENTARIO ATIVOS CAIXA VENDAS_POS COMPRAS SERVICOS TESOURARIA RH PROJETOS PRODUCAO TRANSPORTE TICKETS ANALYTICS';
  for (const [nome, visiveis, comDireito] of conjuntos) {
    if (nome !== 'revisao-1') await aplicar(nome);
    if (!soApi) await verMenu(visiveis);
    for (const modulo of VENDIDOS.split(' ')) {
      const recusa = comDireito.includes(modulo) ? null : modulo === 'RH' ? 'MODULO_EM_LEITURA' : 'MODULO_INDISPONIVEL';
      await confirmar(directa, 'POST', `/teste/${modulo}`, recusa);
    }
  }
  assert.equal(servidor.processo.exitCode, null);
  passo('Critérios 3 e 6: quatro licenças, quatro conjuntos de módulos, o mesmo processo; a API recusa o resto');

  // Uma factura a crédito, do cadastro ao PDF. Na janela, tudo pelos ecrãs.
  const NUIT = '400000011';
  if (soApi) {
    await aceite(directa, 'PUT', '/empresa', { endereco: 'Av. 24 de Julho, 100', cidade: 'Maputo', provincia: 'Maputo', regimeIva: 'NORMAL' });
    await aceite(directa, 'POST', '/clientes', { nome: 'Mercearia da Prova', tipo: 'JURIDICA', nuit: NUIT, diasPagamento: 30 });
    await aceite(directa, 'POST', '/produtos', { sku: 'CIM-50', nome: 'Cimento 50 kg', unidadeMedida: 'un', precoVenda: '485.50', categoriaIva: 'NORMAL' });
  } else {
    await ligacao('Empresa');
    await preencher({ Endereço: 'Av. 24 de Julho, 100', Cidade: 'Maputo', Província: 'Maputo' });
    await botao('Gravar');
    await ate('empresa gravada', async () => (await aceite(directa, 'GET', '/empresa')).cidade === 'Maputo');
    await ligacao('Clientes');
    await preencher({ Nome: 'Mercearia da Prova', NUIT });
    await botao('Criar cliente');
    await ver('Mercearia da Prova');
    await ligacao('Produtos');
    await preencher({ 'Código (SKU)': 'CIM-50', Nome: 'Cimento 50 kg', 'Preço de venda (MT)': '485,50' });
    await botao('Criar produto');
    await ver('CIM-50');
  }
  const cliente = await ate('cliente', async () => (await aceite(directa, 'GET', `/clientes?pesquisa=${NUIT}`)).itens[0]);
  const produto = await ate('produto', async () => (await aceite(directa, 'GET', '/produtos?pesquisa=CIM-50')).itens[0]);
  const linha = { descricao: 'Cimento 50 kg', quantidade: '10', precoUnitario: '485.50', taxaIva: '0.16', produto: produto.id };
  const nova = (linhas) => {
    const agora = new Date();
    return { id: randomUUID(), cliente: cliente.id, dataEmissao: agora, dataVencimento: new Date(agora.getTime() + 30 * DIA * 1000), linhas };
  };
  if (soApi) {
    await aceite(directa, 'POST', '/faturas', nova([linha]));
  } else {
    await ligacao('Facturas');
    await clicar('//main//*[self::a or self::button][normalize-space()="Nova factura"]');
    await preencher({ 'Pesquisar cliente': 'Mercearia' });
    await clicar('//button[@aria-label="Escolher Mercearia da Prova"]');
    await preencher({ 'Pesquisar produto': 'CIM' });
    await clicar('//button[@aria-label="Escolher Cimento 50 kg"]');
    await preencher({ Quantidade: '10' });
    await botao('Emitir factura');
    await ver('total estimado de 5631,80 MT');
    await botao('Confirmar e emitir');
    await ver('/000001 emitida.');
  }
  const [primeira] = (await aceite(directa, 'GET', '/faturas')).itens;
  assert.match(primeira.numero, /^FAT\/\d{4}\/000001$/);
  assert.equal(primeira.total, '5631.80');
  const isenta = { descricao: 'Livro escolar', quantidade: '3', precoUnitario: '250', taxaIva: '0', motivoIsencao: 'Isento nos termos do Código do IVA' };
  const segunda = await aceite(directa, 'POST', '/faturas', nova([linha, isenta]));
  assert.equal(segunda.numero, primeira.numero.replace('000001', '000002'));
  assert.deepEqual([segunda.subtotal, segunda.ivaTotal, segunda.total], ['5605.00', '776.80', '6381.80']);
  const lancamento = await aceite(directa, 'GET', `/contabilidade/lancamentos/${segunda.lancamento}`);
  assert.deepEqual(
    lancamento.partidas.map((p) => `${p.conta} ${p.lado} ${p.valor}`),
    ['411 DEBITO 6381.80', '711 CREDITO 5605.00', '44331 CREDITO 776.80'],
  );
  assert.deepEqual(await aceite(directa, 'GET', '/faturas/integridade'), { verificadas: 2, falhas: [] });
  if (!soApi) {
    await botao('Abrir PDF');
    await ate('o PDF aberto', async () => existsSync(ABERTO));
  }
  // A primeira entrega é o ficheiro que o servidor guardou; as seguintes são cópias dele com «2.ª via».
  const pdf = soApi ? await aceite(directa, 'GET', `/faturas/${primeira.id}/pdf`) : readFileSync(ABERTO);
  assert.equal(pdf.subarray(0, 5).toString(), '%PDF-');
  const guardado = () => readFileSync(path.join(dados, `faturas/${primeira.id}.pdf`));
  assert.ok(pdf.equals(guardado()), 'A primeira entrega não é o PDF guardado');
  assert.ok(!segundaVia(pdf), 'A primeira entrega saiu marcada');
  assert.ok(segundaVia(await aceite(directa, 'GET', `/faturas/${primeira.id}/pdf`)), 'A segunda entrega saiu sem marca');
  assert.ok(pdf.equals(guardado()), 'Marcar uma cópia mudou o PDF guardado');
  passo('Factura a crédito: cadastro, emissão, numeração, lançamento, hash e PDF');

  const imprimir = (fatura, id = randomUUID()) => aceite(directa, 'POST', `/faturas/${fatura}/impressoes`, { id, colunas: 42, paginaDeCodigo: { nome: 'IBM860', numero: 3 } });
  const idDoTalao = randomUUID();
  const talao = await imprimir(segunda.id, idDoTalao);
  assert.equal(talao.segundaVia, false);
  const papel = Buffer.from(talao.conteudo, 'base64');
  assert.ok(papel.subarray(0, 2).equals(Buffer.from('\x1b@')) && papel.includes(segunda.numero), 'O talão não é ESC/POS desta factura');
  assert.deepEqual(await imprimir(segunda.id, idDoTalao), talao, 'Repetir o pedido deu outro talão');
  await aceite(directa, 'PUT', `/impressoes/${idDoTalao}/resultado`, { resultado: 'IMPRESSA' });
  assert.equal((await imprimir(segunda.id)).segundaVia, true);
  passo('Talão: primeira via, repetição igual, resultado e 2.ª via');

  // Os pedidos que os outros ecrãs fazem, com os mesmos corpos; repetir com o mesmo id não duplica.
  if (soApi) {
    const armazem = await aceite(directa, 'POST', '/armazens', { codigo: 'PROVA', nome: 'Armazém da prova' });
    const entrada = { id: randomUUID(), produto: produto.id, armazem: armazem.id, quantidade: '20', razao: 'Manual' };
    await aceite(directa, 'POST', '/stock/entradas', entrada);
    assert.equal((await aceite(directa, 'POST', '/stock/entradas', entrada)).saldo, '20.0000');
    passo('Entrada de stock, repetida sem duplicar');

    const contagem = await aceite(directa, 'POST', '/contagens', { armazem: armazem.id, cega: true });
    assert.equal(contagem.itens[0].saldoSistema, undefined, 'a contagem cega não mostra o saldo');
    const item = `/contagens/${contagem.id}/itens/${produto.id}`;
    await aceite(directa, 'PUT', item, { id: randomUUID(), quantidade: '19' });
    await aceite(directa, 'POST', `/contagens/${contagem.id}/reconciliacao`);
    assert.equal((await aceite(directa, 'POST', `/contagens/${contagem.id}/conclusao`)).estado, 'CONCLUIDA');
    assert.equal((await aceite(directa, 'GET', `/stock/saldos?armazem=${armazem.id}`)).itens[0].saldo, '19.0000');
    passo('Contagem cega: abrir, contar, reconciliar e concluir');

    const pedidoDeNota = {
      id: randomUUID(),
      fatura: primeira.id,
      motivo: 'Devolução da prova',
      dataEmissao: new Date(),
      linhas: [{ ordem: 0, quantidade: '1' }],
    };
    const nota = await aceite(directa, 'POST', '/notas-credito', pedidoDeNota);
    assert.equal((await aceite(directa, 'POST', '/notas-credito', pedidoDeNota)).numero, nota.numero);
    assert.equal((await aceite(directa, 'POST', `/notas-credito/${nota.id}/liquidacao`, {})).estado, 'LIQUIDADA');
    assert.equal((await aceite(directa, 'GET', `/notas-credito/${nota.id}/pdf`)).subarray(0, 5).toString(), '%PDF-');
    passo('Nota de crédito por linha da factura, liquidada, com PDF');

    const banco = await aceite(directa, 'POST', '/contas-bancarias', { nome: 'Banco da prova', tipo: 'BANCO', conta: '121' });
    const recebimento = {
      id: randomUUID(),
      valor: '100',
      recebidoEm: new Date(),
      meio: 'TRANSFERENCIA',
      contaBancaria: banco.id,
    };
    const antes = (await aceite(directa, 'GET', `/faturas/${primeira.id}`)).emAberto;
    await aceite(directa, 'POST', `/faturas/${primeira.id}/recebimentos`, recebimento);
    await aceite(directa, 'POST', `/faturas/${primeira.id}/recebimentos`, recebimento);
    const depois = (await aceite(directa, 'GET', `/faturas/${primeira.id}`)).emAberto;
    assert.equal(BigInt(antes.replace('.', '')) - BigInt(depois.replace('.', '')), 10000n);
    assert.equal((await aceite(directa, 'GET', `/clientes/${cliente.id}/conta-corrente`)).itens.length > 2, true);
    passo('Recebimento por transferência, repetido sem duplicar, na conta-corrente');

    const csv = Buffer.from('nome;tipo;nuit\nImportada, Lda;empresa;400000029\n').toString('base64');
    const importacao = { nomeFicheiro: 'clientes.csv', conteudo: csv };
    const simulada = await aceite(directa, 'POST', '/clientes/importacao', { ...importacao, simular: true });
    assert.deepEqual([simulada.linhas, simulada.gravadas, simulada.erros], [1, 0, []]);
    assert.equal((await aceite(directa, 'POST', '/clientes/importacao', { ...importacao, simular: false })).gravadas, 1);
    const repetida = await pedir('POST', '/clientes/importacao', { testemunho: directa, corpo: { ...importacao, simular: false } });
    assert.equal(repetida.corpo.codigo, 'IMPORTACAO_REPETIDA');
    passo('Importação: simular, gravar e recusar o mesmo ficheiro');

    const cru = (metodo, caminho, corpo) => pedir(metodo, caminho, { testemunho: directa, corpo });
    const codigoDe = async (metodo, caminho, corpo) => (await cru(metodo, caminho, corpo)).corpo?.codigo;
    const saldoEm = async (onde) => (await aceite(directa, 'GET', `/stock/saldos?armazem=${onde.id}`)).itens[0].saldo;

    const saida = { id: randomUUID(), produto: produto.id, armazem: armazem.id, quantidade: '1.5', razao: 'Manual', motivo: 'Uso interno' };
    await aceite(directa, 'POST', '/stock/saidas', saida);
    assert.equal((await aceite(directa, 'POST', '/stock/saidas', saida)).saldo, '17.5000');
    assert.equal(await codigoDe('POST', '/stock/saidas', { ...saida, quantidade: '2' }), 'MOVIMENTO_JA_REGISTADO');
    assert.equal(await codigoDe('POST', '/stock/saidas', { ...saida, id: randomUUID(), quantidade: '999' }), 'STOCK_INSUFICIENTE');
    const segundo = await aceite(directa, 'POST', '/armazens', { codigo: 'PROVA2', nome: 'Segundo' });
    const transferencia = { id: randomUUID(), produto: produto.id, quantidade: '4', origem: armazem.id, destino: segundo.id, motivo: 'Reposição' };
    await aceite(directa, 'POST', '/stock/transferencias', transferencia);
    await aceite(directa, 'POST', '/stock/transferencias', transferencia);
    assert.deepEqual([await saldoEm(armazem), await saldoEm(segundo)], ['13.5000', '4.0000']);
    await aceite(directa, 'DELETE', `/armazens/${segundo.id}/activacao`);
    const sobra = { ...saida, id: randomUUID(), armazem: segundo.id, quantidade: '1' };
    assert.equal((await aceite(directa, 'POST', '/stock/saidas', sobra)).saldo, '3.0000', 'sai do armazém desactivado');
    passo('Saída e transferência, repetidas sem duplicar, e saída de um armazém desactivado');

    const terminal = await aceite(directa, 'POST', '/terminais-pos', { codigo: 'T1', nome: 'Caixa 1' });
    await aceite(directa, 'PUT', `/terminais-pos/${terminal.id}/posto`, { posto: emparelhado.corpo.id });
    const caixa = await aceite(directa, 'POST', '/caixa/sessoes', { id: randomUUID(), terminal: terminal.id, fundoInicial: '100' });
    assert.deepEqual((await aceite(directa, 'GET', '/caixa/sessoes?estado=ABERTA')).itens.map((s) => s.id), [caixa.id]);
    const centimos = (v) => BigInt(v.replace('.', ''));
    const emAberto = async () => (await aceite(directa, 'GET', `/faturas/${segunda.id}`)).emAberto;
    const emDinheiro = { id: randomUUID(), valor: '200.50', recebidoEm: new Date(), meio: 'DINHEIRO', sessaoCaixa: caixa.id };
    const recebido = await aceite(directa, 'POST', `/faturas/${segunda.id}/recebimentos`, emDinheiro);
    await aceite(directa, 'POST', `/faturas/${segunda.id}/recebimentos`, emDinheiro);
    assert.equal(await emAberto(), '6181.30');
    const anulacao = { motivo: 'Engano no valor', sessaoCaixa: caixa.id };
    assert.equal((await aceite(directa, 'POST', `/recebimentos/${recebido.id}/anulacao`, anulacao)).anulado, true);
    assert.equal(await codigoDe('POST', `/recebimentos/${recebido.id}/anulacao`, anulacao), 'RECEBIMENTO_JA_ANULADO');
    assert.equal(await emAberto(), '6381.80');
    passo('Recebimento em dinheiro, repetido sem duplicar, e a sua anulação');

    // Uma factura passada em papel numa paragem, hoje em Maputo, com parte já recebida.
    const hoje = new Date(Date.now() + 2 * 3600 * 1000).toISOString().slice(0, 10);
    const emPapel = {
      id: randomUUID(),
      numero: 'a 17',
      cliente: cliente.id,
      dataEmissao: hoje,
      dataVencimento: hoje,
      total: '563.18',
      linhas: [{ ...linha, quantidade: '1' }],
      recebimentos: [{ id: randomUUID(), valor: '63.18', recebidoEm: new Date(), meio: 'DINHEIRO', sessaoCaixa: caixa.id }],
    };
    const esperadoNoCaixa = async () => centimos((await aceite(directa, 'GET', `/caixa/sessoes/${caixa.id}`)).esperado);
    const antesDoPapel = await esperadoNoCaixa();
    const contingencia = await aceite(directa, 'POST', '/faturas/contingencia', emPapel);
    assert.deepEqual([contingencia.numero, contingencia.contingencia, contingencia.total, contingencia.emAberto], ['A 17', true, '563.18', '500.00']);
    assert.deepEqual(await aceite(directa, 'POST', '/faturas/contingencia', emPapel), contingencia, 'Repetir o pedido deu outra factura');
    assert.equal((await esperadoNoCaixa()) - antesDoPapel, 6318n, 'O dinheiro entrou uma só vez no caixa');
    assert.equal(await codigoDe('POST', '/faturas/contingencia', { ...emPapel, id: randomUUID(), recebimentos: [] }), 'PAPEL_JA_REGISTADO');
    const doMes = (await aceite(directa, 'GET', `/faturacao/documentos-do-mes?mes=${hoje.slice(0, 7)}`)).itens;
    assert.deepEqual(doMes.filter((d) => d.contingencia).map((d) => [d.id, d.numero, d.total]), [[emPapel.id, 'A 17', '563.18']]);
    assert.ok(doMes.some((d) => d.id === primeira.id), 'As nossas continuam nos documentos do mês');
    assert.deepEqual((await aceite(directa, 'GET', '/faturas/integridade')).falhas, []);
    passo('Factura de contingência com numerário, repetida sem duplicar, nos documentos do mês');

    // O mês passado, sem movimento: apura-se a zero e fecha-se sem mexer no relógio. No fim fica aberto, como estava.
    const mesPassado = new Date(Date.parse(`${hoje.slice(0, 7)}-01`) - DIA * 1000).toISOString().slice(0, 7);
    const doPeriodo = `/contabilidade/periodos/${mesPassado}`;
    const porFechar = await aceite(directa, 'GET', doPeriodo);
    assert.deepEqual([porFechar.estado, porFechar.impedimentos.map((i) => i.codigo)], ['ABERTO', ['IVA_POR_APURAR']]);
    const recusado = await pedir('POST', `${doPeriodo}/fecho`, { testemunho: directa, corpo: { id: randomUUID() } });
    assert.deepEqual([recusado.corpo.codigo, recusado.corpo.impedimentos], ['PERIODO_COM_IMPEDIMENTOS', porFechar.impedimentos]);
    assert.equal((await aceite(directa, 'POST', `${doPeriodo}/iva`)).saldo, '0.00');
    const fechoDoMes = { id: randomUUID() };
    const mesFechado = await aceite(directa, 'POST', `${doPeriodo}/fecho`, fechoDoMes);
    assert.deepEqual([mesFechado.estado, mesFechado.fecho.id], ['FECHADO', fechoDoMes.id]);
    assert.deepEqual(await aceite(directa, 'POST', `${doPeriodo}/fecho`, fechoDoMes), mesFechado, 'Repetir o pedido deu outro fecho');
    assert.equal((await aceite(directa, 'POST', `${doPeriodo}/reabertura`, { motivo: 'Fim da prova do fecho' })).estado, 'IVA_APURADO');
    assert.equal(await codigoDe('POST', `${doPeriodo}/fecho`, fechoDoMes), 'OPERACAO_JA_REGISTADA', 'Com o id já gasto não fecha');
    assert.equal((await aceite(directa, 'POST', `${doPeriodo}/iva/estorno`, { motivo: 'Fim da prova do fecho' })).estado, 'ABERTO');
    passo('Apurar, fechar sem duplicar, reabrir e estornar o mês passado');

    const porLiquidar = await aceite(directa, 'POST', '/notas-credito', {
      id: randomUUID(),
      fatura: segunda.id,
      motivo: 'Livro devolvido',
      dataEmissao: new Date(),
      linhas: [{ ordem: 1, quantidade: '1' }],
    });
    const tudo = { ...emDinheiro, id: randomUUID(), valor: await emAberto() };
    assert.equal(await codigoDe('POST', `/faturas/${segunda.id}/recebimentos`, tudo), 'PAGAMENTO_EXCEDE_SALDO');
    const cancelamento = { motivo: 'Emitida por engano' };
    assert.equal((await aceite(directa, 'POST', `/notas-credito/${porLiquidar.id}/cancelamento`, cancelamento)).estado, 'CANCELADA');

    const debito = {
      id: randomUUID(),
      cliente: cliente.id,
      natureza: 'JUROS_MORA',
      motivo: 'Juros',
      dataEmissao: new Date(),
      linhas: [{ descricao: 'Juros', quantidade: '1', precoUnitario: '100', desconto: '0', taxaIva: '0.16' }],
    };
    const notaDeDebito = await aceite(directa, 'POST', '/notas-debito', debito);
    assert.equal((await aceite(directa, 'POST', '/notas-debito', debito)).numero, notaDeDebito.numero);
    const pelaNota = { ...emDinheiro, id: randomUUID(), valor: notaDeDebito.total, recebidoEm: new Date() };
    await aceite(directa, 'POST', `/notas-debito/${notaDeDebito.id}/recebimentos`, pelaNota);
    await aceite(directa, 'POST', `/notas-debito/${notaDeDebito.id}/recebimentos`, pelaNota);
    assert.equal((await aceite(directa, 'GET', `/notas-debito/${notaDeDebito.id}`)).estado, 'LIQUIDADA');
    const outra = await aceite(directa, 'POST', '/notas-debito', { ...debito, id: randomUUID(), dataEmissao: new Date() });
    assert.equal((await aceite(directa, 'POST', `/notas-debito/${outra.id}/cancelamento`, cancelamento)).estado, 'CANCELADA');
    passo('Nota de débito recebida pelo total, e cancelamentos de notas');

    await aceite(directa, 'PUT', `/pos/terminais/${terminal.id}/armazem`, { armazem: armazem.id });
    const noPos = await aceite(directa, 'POST', '/pos/sessoes', { terminal: terminal.id });
    const achados = (await aceite(directa, 'GET', `/pos/produtos?terminal=${terminal.id}&pesquisa=${produto.sku}`)).itens;
    assert.deepEqual(achados.map((p) => p.id), [produto.id]);
    const aoBalcao = (valor) => ({
      id: randomUUID(),
      sessaoPos: noPos.id,
      linhas: [{ produto: produto.id, quantidade: '2' }],
      pagamentos: [{ meio: 'DINHEIRO', valor }],
    });
    const errada = (await cru('POST', '/pos/vendas', aoBalcao('1'))).corpo;
    assert.equal(errada.codigo, 'PAGAMENTOS_NAO_BATEM_TOTAL');
    const aVender = aoBalcao(errada.detalhes.total);
    const venda = await aceite(directa, 'POST', '/pos/vendas', aVender);
    assert.deepEqual(await aceite(directa, 'POST', '/pos/vendas', aVender), venda);
    assert.equal(venda.faturaTipo, 'FATURA_RECIBO');
    assert.equal(await saldoEm(armazem), '11.5000');
    const devolucao = { id: randomUUID(), motivo: 'Devolvida na prova', devolucao: [{ meio: 'DINHEIRO', valor: venda.total }] };
    const anulada = await aceite(directa, 'POST', `/pos/vendas/${venda.id}/devolucoes`, devolucao);
    assert.deepEqual(await aceite(directa, 'POST', `/pos/vendas/${venda.id}/devolucoes`, devolucao), anulada);
    assert.deepEqual([anulada.anulada, anulada.devolucoes.length, await saldoEm(armazem)], [true, 1, '13.5000']);
    passo('Venda ao balcão e a sua anulação, repetidas sem duplicar, com o stock de volta');

    // Devolver como o ecrã: primeiro sem meios, o servidor diz quanto, e repete-se o mesmo id com o valor.
    const devolver = async (vendida, pedido) => {
      const semMeios = (await cru('POST', `/pos/vendas/${vendida.id}/devolucoes`, pedido)).corpo;
      assert.equal(semMeios.codigo, 'PAGAMENTOS_NAO_BATEM_TOTAL', JSON.stringify(semMeios));
      const devolucao = [{ meio: 'DINHEIRO', valor: semMeios.detalhes.aDevolver }];
      return aceite(directa, 'POST', `/pos/vendas/${vendida.id}/devolucoes`, { ...pedido, devolucao });
    };
    const aDevolverEmParte = await aceite(directa, 'POST', '/pos/vendas', aoBalcao(errada.detalhes.total));
    const emParte = await devolver(aDevolverEmParte, { id: randomUUID(), motivo: 'Um saco rasgado', linhas: [{ ordem: 0, quantidade: '1' }], devolucao: [] });
    assert.deepEqual([emParte.anulada, emParte.devolucoes.length, await saldoEm(armazem)], [false, 1, '12.5000']);
    const resto = await devolver(aDevolverEmParte, { id: randomUUID(), motivo: 'E o outro também', devolucao: [] });
    assert.deepEqual([resto.anulada, resto.devolucoes.length, await saldoEm(armazem)], [true, 2, '13.5000']);
    passo('Devolução de parte e anulação do resto: o servidor diz quanto se devolve');

    const comLimite = (limiteCredito) =>
      aceite(directa, 'PUT', `/clientes/${cliente.id}`, { nome: cliente.nome, tipo: cliente.tipo, nuit: cliente.nuit, diasPagamento: cliente.diasPagamento, limiteCredito });
    await comLimite('1');
    const aCredito = await aceite(directa, 'POST', '/pos/vendas', {
      ...aoBalcao(errada.detalhes.total),
      cliente: cliente.id,
      pagamentos: [{ meio: 'CREDITO', valor: errada.detalhes.total }],
    });
    assert.equal(aCredito.faturaTipo, 'FATURA');
    assert.equal(aCredito.avisoDeCredito?.limite, '1.00', JSON.stringify(aCredito));
    // Nada foi pago, nada se devolve: o corpo do ecrã leva a lista vazia.
    const semDinheiro = await aceite(directa, 'POST', `/pos/vendas/${aCredito.id}/devolucoes`, { id: randomUUID(), motivo: 'Engano na venda', devolucao: [] });
    assert.deepEqual([semDinheiro.anulada, await saldoEm(armazem)], [true, '13.5000']);
    await comLimite('0');
    passo('Venda a crédito acima do limite avisa, e anula-se sem nada a devolver');

    const fornecedor = { codigo: 'FOR-9', nome: 'Areias', tipo: 'JURIDICA', nuit: '400000037', diasPagamento: 30 };
    const criado = await aceite(directa, 'POST', '/fornecedores', fornecedor);
    const alterado = await aceite(directa, 'PUT', `/fornecedores/${criado.id}`, { ...fornecedor, nome: 'Areias, Lda', diasPagamento: 15 });
    assert.deepEqual([alterado.nome, alterado.diasPagamento], ['Areias, Lda', 15]);
    await aceite(directa, 'DELETE', `/fornecedores/${criado.id}/activacao`);
    await aceite(directa, 'PUT', `/fornecedores/${criado.id}/activacao`);
    assert.equal(await codigoDe('POST', '/fornecedores', { ...fornecedor, nuit: '400000045' }), 'FORNECEDOR_EM_USO');
    const doCliente = { nome: 'Mercearia da Prova', tipo: 'JURIDICA', nuit: NUIT, diasPagamento: 30 };
    const limites = [];
    for (const extra of [{ limiteCredito: '5000.5' }, {}, { limiteCredito: '0' }]) {
      limites.push((await aceite(directa, 'PUT', `/clientes/${cliente.id}`, { ...doCliente, ...extra })).limiteCredito);
    }
    assert.deepEqual(limites, ['5000.50', '5000.50', undefined], 'ausente não muda o limite, «0» tira-o');
    passo('Fornecedores e limite de crédito');

    // Os pedidos dos ecrãs de Postos.
    const postos = await aceite(directa, 'GET', '/postos');
    const proprio = postos.itens.find((p) => p.esteProprio);
    const outroPosto = postos.itens.find((p) => !p.esteProprio && p.activo);
    assert.equal(proprio.id, emparelhado.corpo.id);
    assert.equal(await codigoDe('DELETE', `/postos/${proprio.id}/activacao`), 'POSTO_EM_USO');
    const convite = await aceite(directa, 'POST', '/postos/codigos');
    assert.equal(convite.impressaoDigital, impressao);
    assert.ok(convite.enderecos.length > 0);
    await aceite(directa, 'DELETE', `/postos/${outroPosto.id}/activacao`);
    assert.equal((await aceite(directa, 'GET', '/postos')).itens.find((p) => p.id === outroPosto.id).activo, false);
    passo('Postos: listar, gerar o convite, desactivar outro e não o próprio');

    // Os dos ecrãs de Terminais POS e de sessões de caixa.
    assert.equal((await aceite(directa, 'GET', '/terminais-pos')).itens.find((t) => t.id === terminal.id).destePosto, true);
    const reforco = { id: randomUUID(), valor: '50', motivo: 'Trocos' };
    const antesDoReforco = (await aceite(directa, 'GET', `/caixa/sessoes/${caixa.id}`)).esperado;
    await aceite(directa, 'POST', `/caixa/sessoes/${caixa.id}/reforcos`, reforco);
    const reforcado = await aceite(directa, 'POST', `/caixa/sessoes/${caixa.id}/reforcos`, reforco);
    assert.equal(centimos(reforcado.esperado) - centimos(antesDoReforco), 5000n);
    const sangria = { id: randomUUID(), valor: '999999', motivo: 'Depósito' };
    assert.equal(await codigoDe('POST', `/caixa/sessoes/${caixa.id}/sangrias`, sangria), 'SALDO_DE_CAIXA_INSUFICIENTE');
    await aceite(directa, 'POST', `/caixa/sessoes/${caixa.id}/sangrias`, { ...sangria, valor: '20' });
    assert.ok((await aceite(directa, 'GET', `/caixa/sessoes/${caixa.id}/movimentos`)).total >= 3);
    assert.equal(await codigoDe('POST', `/caixa/sessoes/${caixa.id}/cancelamento`, { motivo: 'Aberto por engano' }), 'CAIXA_COM_MOVIMENTOS');
    passo('Caixa: reforço repetido sem duplicar, sangria, movimentos e cancelamento recusado');

    // Os do PIN: definir, entrar, o que a sessão não passa, bloqueio e aprovação do supervisor.
    assert.equal(await codigoDe('PUT', '/sessao/pin', { palavraPasse: PALAVRA_PASSE, pin: '1234' }), 'PIN_FRACO');
    await aceite(directa, 'PUT', '/sessao/pin', { palavraPasse: PALAVRA_PASSE, pin: '2580' });
    const rui = await aceite(directa, 'POST', '/utilizadores', { nomeUtilizador: 'rui', nome: 'Rui', palavraPasse: PALAVRA_PASSE, papeis: ['OPERADOR'] });
    const doRui = await aceite(null, 'POST', '/sessao', { nomeUtilizador: 'rui', palavraPasse: PALAVRA_PASSE });
    await aceite(doRui.testemunho, 'PUT', '/sessao/pin', { palavraPasse: PALAVRA_PASSE, pin: '9753' });
    const operadores = (await aceite(null, 'GET', '/sessao/operadores')).itens;
    const ana = operadores.find((o) => o.nome === 'Ana').id;
    assert.deepEqual(operadores.map((o) => o.nome), ['Ana', 'Rui']);
    const porPin = await aceite(null, 'POST', '/sessao/pin', { utilizador: rui.id, pin: '9753' });
    assert.equal((await pedir('GET', '/utilizadores', { testemunho: porPin.testemunho })).corpo.codigo, 'EXIGE_PALAVRA_PASSE');
    const fecho = { testemunho: porPin.testemunho, corpo: { contado: '100' } };
    const fechar = async (aprovacao) => pedir('POST', `/caixa/sessoes/${caixa.id}/fecho`, { ...fecho, aprovacao });
    assert.equal((await fechar()).corpo.codigo, 'APROVACAO_NECESSARIA');
    assert.equal((await fechar({ utilizador: ana, pin: '0852' })).corpo.codigo, 'PIN_ERRADO');
    const fechado = (await fechar({ utilizador: ana, pin: '2580' })).corpo;
    assert.equal(fechado.estado, 'FECHADA', JSON.stringify(fechado));
    assert.equal(centimos(fechado.diferenca), 10000n - centimos(fechado.esperado));
    for (let i = 0; i < 5; i++) await pedir('POST', '/sessao/pin', { corpo: { utilizador: rui.id, pin: '1111' } });
    const bloqueado = await pedir('POST', '/sessao/pin', { corpo: { utilizador: rui.id, pin: '9753' } });
    assert.equal(bloqueado.corpo.codigo, 'PIN_BLOQUEADO');
    await aceite(null, 'POST', '/sessao', { nomeUtilizador: 'rui', palavraPasse: PALAVRA_PASSE });
    await aceite(null, 'POST', '/sessao/pin', { utilizador: rui.id, pin: '9753' });
    directa = await sessaoDirecta();
    await aceite(directa, 'DELETE', `/utilizadores/${rui.id}/pin`);
    assert.deepEqual((await aceite(null, 'GET', '/sessao/operadores')).itens.map((o) => o.nome), ['Ana']);
    passo('PIN: definir, entrar, só o do POS, bloqueio, palavra-passe que desbloqueia e fecho aprovado por supervisor');

    // O pedido do ecrã «Numeração».
    {
      const registo = await aceite(directa, 'GET', '/series/registo');
      assert.equal(registo.situacao, 'EM_DIA', JSON.stringify(registo));
      assert.ok(registo.series.length > 0 && registo.series.every((s) => s.encerrada || s.base === s.registo));
      passo('Numeração: a base de dados e o Registo externo de séries em dia');
    }
  }

  // Os mesmos ecrãs, mas pela janela e como numa loja.
  if (!soApi) {
    await diaDeLoja(
      {
        api: (metodo, caminho, corpo) => aceite(directa, metodo, caminho, corpo),
        janela,
        ELEMENTO,
        ate,
        elemento,
        aVista,
        clicar,
        preencher,
        texto,
        passo,
        pasta,
        endereco,
        mudarDeComputador,
        transferencias: () => path.join(doComputador, 'Transferências'),
        destinoDasCopias: COPIAS,
        /** Os dos dois Postos e o testemunho de uma sessão aberta. */
        segredosEmUso: () => [posto, postoDaJanela(), directa],
        // O comando de quem administra o servidor; a janela não o pode dar.
        prepararDestinoDasCopias: () => {
          const [classes] = readFileSync(path.join(raiz, 'servidor/build/servidor-de-prova.args'), 'utf8').split('\n');
          const argumentos = path.join(pasta, 'ferramenta.args');
          writeFileSync(argumentos, `${classes}\nmz.gestpro.GestProServidor\n`);
          execFileSync(java, [`@${argumentos}`, 'destino', COPIAS], { env: { ...process.env, GESTPRO_DADOS: dados }, stdio: ['ignore', 'pipe', 'inherit'] });
        },
      },
      { codigoDeRecuperacao, palavraPasse: PALAVRA_PASSE, cliente, produto },
    );
  }

  const recusas = {
    alterada: ['ASSINATURA_INVALIDA', 'O ficheiro foi alterado ou não é autêntico.'],
    'sem-assinatura': ['ASSINATURA_INVALIDA', 'O ficheiro foi alterado ou não é autêntico.'],
    'kid-desconhecido': ['CHAVE_DESCONHECIDA', 'O ficheiro não foi emitido para este produto'],
    'outra-instalacao': ['OUTRA_INSTALACAO', 'O ficheiro pertence a outra Instalação.'],
    'sem-validade': ['SEM_VALIDADE', 'A Licença do ficheiro não tem data de fim.'],
    'revisao-1': ['REVISAO_INFERIOR', 'Já foi aplicada uma Revisão mais recente da Licença.'],
  };
  for (const [nome, [codigo, mensagem]] of Object.entries(recusas)) {
    assert.equal(await importarNaApi(nome), codigo, nome);
    if (!soApi) await importar(nome, mensagem);
  }
  await confirmar(directa, 'POST', '/teste/PRODUCAO', null);
  passo('Critério 7: as seis licenças más são recusadas e a boa continua');

  // As sessões acabam com o salto no tempo: entra-se de novo, como faria o utilizador.
  const saltarPara = async (segundos) => {
    adiantar(segundos);
    directa = await sessaoDirecta();
    if (!soApi) await voltarAEntrar();
  };
  const situacao = async (esperada, dias) => {
    const { corpo } = await pedir('GET', '/licenca', { testemunho: directa });
    assert.deepEqual([corpo.situacao, corpo.diasRestantes], [esperada, dias]);
  };
  const tudoActivo = async () => {
    for (const modulo of conjuntos[3][2]) await confirmar(directa, 'POST', `/teste/${modulo}`, null);
    await confirmar(directa, 'POST', '/teste/emissao', null);
  };
  await saltarPara(60 * DIA + 3600);
  await situacao('TOLERANCIA', 15);
  await tudoActivo();
  if (!soApi) await ver('Tolerância: faltam 15 dias para a Instalação passar a Leitura.');
  adiantar(75 * DIA - 3600);
  directa = await sessaoDirecta();
  await situacao('TOLERANCIA', 1);
  await tudoActivo();
  await saltarPara(75 * DIA + 3600);
  await situacao('LEITURA', undefined);
  for (const modulo of conjuntos[3][2]) await confirmar(directa, 'POST', `/teste/${modulo}`, 'INSTALACAO_EM_LEITURA');
  await confirmar(directa, 'POST', '/teste/emissao', 'INSTALACAO_EM_LEITURA');
  await confirmar(directa, 'POST', '/utilizadores', 'INSTALACAO_EM_LEITURA');
  await confirmar(directa, 'GET', '/teste/RH', null);
  await confirmar(directa, 'GET', '/utilizadores', null);
  assert.equal((await pedir('POST', '/faturas', { testemunho: directa, corpo: nova([linha]) })).corpo.codigo, 'INSTALACAO_EM_LEITURA');
  assert.ok(segundaVia(await aceite(directa, 'GET', `/faturas/${primeira.id}/pdf`)));
  assert.ok(pdf.equals(guardado()), 'O PDF guardado mudou');
  assert.equal((await imprimir(primeira.id)).segundaVia, true);
  await confirmar(directa, 'GET', `/faturas/${segunda.id}/pdf`, null);
  if (!soApi) await ver('A Licença terminou e a Tolerância passou.');
  adiantar(10 * DIA);
  await situacao('LEITURA', undefined);
  await confirmar(directa, 'POST', '/teste/FATURACAO', 'INSTALACAO_EM_LEITURA');
  adiantar(75 * DIA + 3600);
  await aplicar('revisao-5');
  await confirmar(directa, 'POST', '/teste/FATURACAO', null);
  if (!soApi) await verMenu(conjuntos[3][1]);
  assert.equal(servidor.processo.exitCode, null);
  passo('Critério 4: Tolerância, Leitura (mesmo atrasando o relógio) e volta à escrita com a Revisão superior, sem reiniciar');

  adiantar(75 * DIA);
  await confirmar(directa, 'POST', '/teste/emissao', 'RELOGIO_RECUADO');
  await confirmar(directa, 'GET', '/teste/FATURACAO', null);
  if (!soApi) {
    await irPara('Início');
    await ver('O relógio do servidor está atrasado');
  }
  adiantar(75 * DIA + 3600);
  await confirmar(directa, 'POST', '/teste/emissao', null);
  passo('Critério 8: com o relógio recuado a emissão pára e a leitura continua');

  rmSync(path.join(dados, 'licenca/licenca.lic'));
  await semLicencaNaApi();
  if (!soApi) {
    // Sem Licença o menu encolhe mesmo, e é certo: espera-se pelo novo antes de carregar noutra ligação dele.
    await ligacao('Lista de módulos');
    await verMenu(['Núcleo', ...['Faturação', 'Inventário', 'Caixa', 'Vendas e POS', 'Recursos Humanos'].map((m) => `${m} (só leitura)`)]);
  }
  await semLicencaNaJanela();
  await aplicar('revisao-5');
  await confirmar(directa, 'POST', '/teste/FATURACAO', null);
  passo('Critério 5: apagar o ficheiro da licença não desbloqueia nada');

  if (!soApi) {
    await fecharJanela();
    await esperar(1000);
    assert.equal((await pedir('GET', '/saude')).estado, 200);
    await abrirJanela();
    await ver('Repor o acesso do administrador');
    passo('Critério 2: o servidor responde com a janela fechada, e a janela volta a ligar-se sozinha');
  }

  for (let i = 0; i < 10; i++) {
    const corpo = { nomeUtilizador: 'dona.ana', palavraPasse: 'não é esta' };
    assert.equal((await pedir('POST', '/sessao', { corpo })).corpo.codigo, 'CREDENCIAIS_INVALIDAS');
  }
  const certa = { nomeUtilizador: 'dona.ana', palavraPasse: PALAVRA_PASSE };
  assert.equal((await pedir('POST', '/sessao', { corpo: certa })).corpo.codigo, 'CONTA_BLOQUEADA');
  if (!soApi) {
    await entrar();
    await ver('Esta conta está bloqueada');
  }
  // Que se guarda com Argon2id prova-o PrimeiroAdministradorTest, que lê a base.
  passo('Critério 9: ao fim de 10 falhas a conta bloqueia, mesmo com a palavra-passe certa');
  if (soApi) await provarEnsaio();
} catch (erro) {
  falhou = true;
  // O que se via: muitas falhas de um clique só assim se percebem.
  if (sessao && process.env.IMAGEM_DA_FALHA) {
    await janela('GET', '/screenshot').then((png) => writeFileSync(process.env.IMAGEM_DA_FALHA, png, 'base64'), () => undefined);
  }
  console.error(erro);
  console.error(`--- fim dos registos do servidor ---\n${servidor.linhas.slice(-40).join('\n')}`);
} finally {
  if (sessao) await fecharJanela().catch(() => undefined);
  driver?.kill();
  await parar(servidor.processo);
  rmSync(pasta, { recursive: true, force: true });
}
process.exitCode = falhou ? 1 : 0;
