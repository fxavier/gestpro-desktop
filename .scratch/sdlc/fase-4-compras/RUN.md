# RUN: fase 4, Compras (frente F4, só preparação)

Orquestrador: `orq-compras`. Base: c103b99. Início: 2027-01-01. **Sem código do produto.** A implementação espera que a fase 2 feche; a integração, pela pista B da fase 3.

| Pista | Agente | Ramo e pasta | Estado |
| --- | --- | --- | --- |
| Regras (`regras/compras.md`) | revisor ae6e91c23b8c4ff4b | fase-2/planos | fechada: revista contra o gespro e corrigida (d361672) |
| Contratos (`contratos/`) | revisor a93633e02581668ad | fase-2/planos | três voltas, as três CHANGES NEEDED, sem bloqueantes desde a 2.ª. Correcções da 3.ª em b762d06, com a prova SQL (16 recusas, 4 aceites) mas **sem releitura**: a quarta volta não se faz |
| Cenário de paridade | executor ac695f5b10e4a48fd, revisor a2c59c6b03f3b7106 | pista/fase4/paridade-compras, `.claude/worktrees/fase4-paridade` | 192 passos, 49 recusas. Voltas 1 e 2 CHANGES NEEDED, corrigidas em 3f8f26f e bf82d89; **volta 3 APPROVED** sobre bf82d89. Push em 857490b, com a645dd4. CI leve verde (53170519530): Servidor e Cliente em Ubuntu; o resto é saltado nos ramos `pista/**` |

Comparação repetida pelo orquestrador numa cópia nova do gespro (3f8f26f): saída 0, com fatura, stock, pos e compras iguais. Outra vez em bf82d89, depois de regravar: saída 0.

**`paridade/gerar.sh` não foi alterado.** Tudo isto correu com uma cópia temporária dele, posta em `paridade/` só durante a corrida e nunca em commit. O verdadeiro ainda não conhece Compras: altera-o o coordenador, junto com o da F3. O que muda:
- o ciclo de cópia passa a `for f in fatura operacoes defeitos compras`;
- a seguir à bancada: `cp "$RAIZ/paridade/bancada-compras.ts" "$APP/test/integration/paridade-bancada-compras.ts"`;
- os dois ciclos finais passam a `for c in fatura stock pos compras`;
- `case $c in stock | pos) TESTE=operacoes ;; *) TESTE=$c ;; esac`, e `correr "$TESTE" …`.

## Retomar
1. Coordenador: `paridade/gerar.sh`, e as respostas às decisões 10 a 16.
2. `docs/contratos/paridade.md`: as diferenças de Compras entram no PR do Java, cada uma com o seu teste.

## Execução (2027-01-02)
A implementação arrancou por indicação do coordenador, sobre a base comum da fase 3. Briefings em `execucao.md`. Integração: `fase-4/integracao`.

| Pista | Ramo | Executor | Estado |
| --- | --- | --- | --- |
| A. Dívidas e pagamentos | pista/fase4/dividas | a7efec6fed195cc51 | **integrada** (93e3d6b). Volta 2 APPROVED sobre 6cf004f; 4947083 só junta a base, CI leve verde |
| B. Circuitos, requisições, cotações | pista/fase4/requisicoes | a5be782b5f185fa04 | **integrada** (b057ee1; testes em a9d142b). APPROVED sobre 70e844a. 580dc61: 13 mutações mortas, CI leve verde |
| C. Pedidos, conversão, recepção | pista/fase4/pedidos | a765750c1271f9cb6 | **integrada** (6093def e f6fc6a4). APPROVED sobre 94193aa, fac2561 e 745b970 (`JsonEstrito`), CI leve verde em 745b970 |
| E. Ecrãs | pista/fase4/ecras | ada943a12f43c9f39 | **fechada e integrada** (d35b34c). APPROVED sobre e56db7d e bfda98b (revisor aa400925eb1a582bc). O relógio do Posto só avisa; quem recusa datas é o servidor |
| J. Percurso com a janela | pista/fase4/janela-compras | ada943a12f43c9f39 | **fechada e integrada** (d35b34c). bfda98b: 53297835611 verde, com a janela; junta uma linha a 5% sem produto, depois de retirar outra (409,47) |
| F. Paridade em Java | pista/fase4/paridade-java | abc97388aadeb9f62 | **fechada e integrada** (c12c4e0). APPROVED na volta 3 sobre 93e34e4 (revisor a85b12761cd832af7). CI 53303548844 e Paridade 53303548976 verdes em 19eeb8f. 58 linhas: 29 corridas, 29 com a marca «lido, não corrido» |
| G. Fecho verdadeiro | pista/fase4/fecho-verdadeiro | a7efec6fed195cc51 | **fechada e integrada** (c12c4e0). APPROVED sobre 62b89b6 (revisor a944c08a219088896). CI 53302016562 verde. Nenhum substituto em Compras nem nas dívidas; o mês de hoje fechado prova-se recuando o relógio 3 minutos |

C junta A e B; F junta C. Ordem para integrar: A, B, C, F, E e J. a9d142b ficou provado em 6095c3b. Depois, percurso de ponta a ponta. **Combinação final: c12c4e0**, `fase-4/integracao`, com 179348b dentro. CI leve 53306112622 verde (servidor, cliente e janela) e Paridade 53306112629 verde. Falta: o coordenador decidir a ordem das matrizes (nenhum PR antes), a matriz completa, e as respostas do contabilista a 9, 10, 13 e 16. Textos para a zona em série: `paridade.md:59` e `periodos.md:9` ainda falam de Compras como futura.

**Saídas de Compras que têm de levar «SEM VALOR FISCAL: DOCUMENTO DE ENSAIO» numa base de ensaio** (para a pista da marca; aqui não se fez):
- exportação integral: os ficheiros `compras-*` e os das contas a pagar e pagamentos;
- os comprovativos e resumos de caixa que mostrem um pagamento a fornecedor em numerário.
Nenhum ecrã de Compras imprime nem gera PDF, e nenhum tem exportação própria. Um pedido impresso para o fornecedor não está no contrato: se vier a existir, entra nesta lista.

## Percurso de Compras, pela janela e contra o servidor verdadeiro
Execuções 53284718947 (a714d07) e 53292763457 (6095c3b, com as correcções dos ecrãs), Ubuntu, `cliente/e2e/compras.mjs`. O dia de loja corre antes, inteiro. Passos:
1. circuito de aprovação activo; requisição criada e submetida, à espera;
2. aprovada pela aprovadora do nível, que não é quem pediu;
3. cotação com a resposta de dois fornecedores, adjudicada à mais barata;
4. convertida em pedido, enviado, confirmado e posto em trânsito;
5. recepção de parte, com um saco rejeitado, e depois do resto, cada uma com a sua dívida;
6. a primeira dívida paga em duas vezes: 1000,00 por transferência e 703,50 em numerário do caixa;
7. saldos conferidos pela API: por pagar 1715,84; banco −1000,00; caixa −703,50; mercadorias 2959,61; IVA em 44311 459,73; balancete equilibrado; stock e custo de cada produto;
8. recusa: um pedido a um fornecedor desactivado não se envia e fica em rascunho.

Conta à parte: 2959,61 + 459,73 = 3419,34 = 1703,50 pago + 1715,84 por pagar.

## Quando a pista B da F3 entrar: o que se troca
Feito em 592f6e3. O mês fechado e o IVA apurado eram substitutos. Passaram a fazer-se pelas operações de `/contabilidade/periodos` (apurar, declarar, fechar, reabrir), como em `faturacao/CenarioDePeriodos`. Caminhos em `servidor/src/test/java/mz/gestpro/`.

| Teste | Substituto | Troca |
| --- | --- | --- |
| `nucleo/dividas/MesFechadoDeTeste` | `Lancamentos` falso com um mês dado por fechado | apaga-se |
| `nucleo/dividas/DividasComMesFechadoTest` | usa-o em três testes | fecha Dezembro pela API. Em `cancelarUmaContaDeUmMesFechadoEstornaHoje`, o mês de hoje fechado pode não ser alcançável pela API: ver então se a linha sai |
| `nucleo/dividas/DividasComIvaApuradoTest` | `apurar()` insere em `apuramento_iva` | `POST …/{mes}/iva`; conferir se a API deixa apurar Dezembro com Novembro saltado |
| `compras/RecepcoesComIvaApuradoTest` | o mesmo SQL | a mesma troca |
| `compras/RecepcoesEPeriodosTest` | `Lancamentos` em proxy (`MesFechado`) | fecha Dezembro pela API. `esperaPeloMesSemPrenderOStockNemASerie` usa a tranca verdadeira e fica |

Lido em 25bffee (pista B da F3), ensaio de junção com a9d142b: só dois conflitos, `servidor.md` e `AuditoriaDasOperacoesTest`. O que a API verdadeira impõe aos testes:
- o mês corrente não se fecha nem se apura (`PERIODO_POR_TERMINAR`): o relógio do teste vai para o mês seguinte;
- Dezembro não se apura com movimentos em Novembro por apurar (`PERIODO_ANTERIOR_POR_APURAR`): em `DividasComIvaApuradoTest`, a conta `antiga` de Novembro impede o salto. O mês saltado prova-se com um Novembro vazio.

A juntar nessa altura, porque só com o código verdadeiro se prova:
- apurar um mês com compras: o IVA de 44311 entra no apuramento e o saldo bate certo (84221b1 na F3);
- receber e registar contas enquanto o mês se fecha, nas duas ordens, sem impasse (como `FecharEnquantoSeVendeTest`);
- o fecho não conta nada de Compras como impedimento (`compras.md` §4, ponto 6).

Ficheiros mexidos dos dois lados, a ver na junção: `AuditoriaDasOperacoesTest`, `compras.md`, `servidor.md`, `paridade.md`, `api-v1.yaml` e o cliente gerado. Não mudam: `PosComPeriodosTest`, `MesFechadoTest`, `PeriodosTest` e `MigracoesDasFases3E4Test`, que são da F3.

## Decisões
- MAIORIA: metade arredondada para cima, como no gespro (2 em 4 chega). Decidido pelo utilizador, diz o coordenador.
- 1 a 9 da secção 7: aceites pelo utilizador. A 9 falta confirmar com o contabilista.
- 10 a 16 (`contratos/compras.md`, secção 9): seguem por recomendação nossa, sem resposta do utilizador. 9, 10 e 13 por confirmar pelo contabilista.
- Nenhum tipo de documento da fase 2 repete número por nascer com prefixo simples; a correcção de `criarSeFaltar` entra com o primeiro tipo novo, de qualquer fase (`contratos/compras.md`, secção 3, com o teste).
