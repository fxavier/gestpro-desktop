# RUN: fase 4, Compras (frente F4, só preparação)

Orquestrador: `orq-compras`. Base: c103b99. Início: 2027-01-01. **Sem código do produto.** A implementação espera que a fase 2 feche; a integração, pela pista B da fase 3.

| Pista | Agente | Ramo e pasta | Estado |
| --- | --- | --- | --- |
| Regras (`regras/compras.md`) | revisor ae6e91c23b8c4ff4b | fase-2/planos | fechada: revista contra o gespro e corrigida (d361672) |
| Contratos (`contratos/`) | revisor a93633e02581668ad | fase-2/planos | três voltas, as três CHANGES NEEDED, sem bloqueantes desde a 2.ª. Correcções da 3.ª em b762d06, com a prova SQL (16 recusas, 4 aceites) mas **sem releitura**: a quarta volta não se faz |
| Cenário de paridade | executor ac695f5b10e4a48fd, revisor a2c59c6b03f3b7106 | pista/fase4/paridade-compras, `.claude/worktrees/fase4-paridade` | volta 1 CHANGES NEEDED; 9 correcções no commit `wip:` 95e810d; **provas do executor à espera da tranca; sem volta 2 e sem push** |

## Retomar
1. Receber o executor do cenário, repetir a comparação (fatura, stock, pos e compras com saída 0) e mandar rever (volta 2).
2. Juntar a645dd4 (CI leve) ao ramo, push e CI leve.
3. `paridade/gerar.sh`: **não foi alterado**. As provas correm com uma cópia temporária (`paridade/gerar.novo.sh`, `paridade/gerar.so-compras.sh`), que nunca entra em commit. O coordenador altera o verdadeiro, junto com o da F3, quando a pista estiver aprovada.

## Decisões
- 1 a 9 da secção 7: aceites pelo utilizador. A 9 falta confirmar com o contabilista.
- 10 a 16 (`contratos/compras.md`, secção 9): seguem por recomendação nossa, sem resposta do utilizador. 9, 10 e 13 por confirmar pelo contabilista.
- Nenhum tipo de documento da fase 2 repete número por nascer com prefixo simples; a correcção de `criarSeFaltar` entra com o primeiro tipo novo, de qualquer fase (`contratos/compras.md`, secção 3, com o teste).
