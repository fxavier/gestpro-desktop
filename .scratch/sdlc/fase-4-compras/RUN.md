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
| A. Dívidas e pagamentos | pista/fase4/dividas | a7efec6fed195cc51 | 6cf004f, CI leve verde; revisor aceca083fee6f2a96: volta 1 CHANGES NEEDED, volta 2 a correr |
| B. Circuitos, requisições, cotações | pista/fase4/requisicoes | a5be782b5f185fa04 | 70e844a, CI leve verde; **por rever** |
| C. Pedidos, conversão, recepção | pista/fase4/pedidos | a765750c1271f9cb6 | 94193aa APPROVED (revisor a0e300dc3ada90ac0); quatro testes em falta a fazer |
| E. Ecrãs | pista/fase4/ecras | ada943a12f43c9f39 | ab4ce11, CI leve verde; **por rever**; nunca correram contra um servidor verdadeiro |
| F. Paridade em Java | pista/fase4/paridade-java | abc97388aadeb9f62 | 700b299: 192 passos; **por rever**; quatro diferenças por decidir, pedidas ao coordenador |

C junta A e B; F junta C. Ordem para integrar: A, B, C, F, E. Depois, percurso de ponta a ponta. Entrar em `fase-3/integracao` só depois da pista B da F3, e a matriz completa só com o acordo do coordenador.

**Saídas de Compras que têm de levar «SEM VALOR FISCAL: DOCUMENTO DE ENSAIO» numa base de ensaio** (para a pista da marca; aqui não se fez):
- exportação integral: os ficheiros `compras-*` e os das contas a pagar e pagamentos;
- os comprovativos e resumos de caixa que mostrem um pagamento a fornecedor em numerário.
Nenhum ecrã de Compras imprime nem gera PDF, e nenhum tem exportação própria. Um pedido impresso para o fornecedor não está no contrato: se vier a existir, entra nesta lista.

## Decisões
- 1 a 9 da secção 7: aceites pelo utilizador. A 9 falta confirmar com o contabilista.
- 10 a 16 (`contratos/compras.md`, secção 9): seguem por recomendação nossa, sem resposta do utilizador. 9, 10 e 13 por confirmar pelo contabilista.
- Nenhum tipo de documento da fase 2 repete número por nascer com prefixo simples; a correcção de `criarSeFaltar` entra com o primeiro tipo novo, de qualquer fase (`contratos/compras.md`, secção 3, com o teste).
