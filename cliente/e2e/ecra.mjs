// O que os percursos da janela têm em comum: encontrar as coisas no ecrã pelo papel e pelo nome acessível, e fazer contas.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

/** «1126,36» ou «1126.36»; uma célula vazia é zero. */
export const centimos = (valor) => BigInt(valor.replace(/[.,]/, ''));
export const somar = (valores) => valores.reduce((soma, valor) => soma + valor, 0n);

/** Um CSV dos nossos (docs/contratos/exportacao.md): uma linha por objecto, com os nomes das colunas. */
export function lerCsv(ficheiro) {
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

/** @param prova o que a janela.mjs já sabe fazer: falar com a API e com a janela */
export function ecraDe({ api, janela, ELEMENTO, ate, elemento, aVista, clicar, preencher }, palavraPasse) {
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

  async function escolher(rotulo, opcao, dentro = '') {
    await clicar(`${dentro}${controlo(rotulo)}/option[normalize-space()="${opcao}"]`);
    const marcada = await janela('POST', '/execute/sync', {
      script: 'return arguments[0].selectedOptions[0]?.textContent',
      args: [{ [ELEMENTO]: await elemento(dentro + controlo(rotulo)) }],
    });
    assert.equal(marcada, opcao, `«${rotulo}» não ficou com a opção escolhida`);
  }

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

  const saldos = async (armazem) =>
    Object.fromEntries((await api('GET', `/stock/saldos?armazem=${armazem}`)).itens.map((s) => [s.sku, s.saldo]));

  return {
    nome,
    regiao,
    carregar,
    seguir,
    titulo,
    abrir,
    diz,
    controlo,
    valorDe,
    marcar,
    linha,
    dado,
    escolher,
    escreverData,
    colunas,
    noEcra,
    entrarComPalavraPasse,
    sair,
    saldos,
  };
}
