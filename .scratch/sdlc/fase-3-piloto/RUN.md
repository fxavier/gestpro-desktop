# RUN da F3 (só o orq-fase3 escreve)

Plano: `plano.md`, secção 5.4. Briefing: `../orquestrador.md`. Início: 2027-01-01.
Base de todas as pistas: a645dd4 (= c103b99 + CI leve). Só ficheiros novos. Nada se integra na fase 2. Migrações da fase 3: a partir da V24. Quota: 2 executores e 1 revisor.
Decisões 4.1 a 4.4: aceites pelo utilizador (`../ORQUESTRACAO.md`). O contabilista ainda não validou R20 a R24.

| Pista | Ramo e worktree | Último commit | Agente | Estado |
| --- | --- | --- | --- | --- |
| 1 Contratos | `contratos/` em planos | — | orq-fase3 | a escrever |
| 2 Apuramento | pista/fase3/apuramento, fase3-apuramento | 88391f7 | ac977408383c5044a (opus) | feito, 46 testes; CI 53170679960; em 1.ª revisão |
| 3 Paridade do fecho | pista/fase3/paridade-fecho, fase3-paridade-fecho | 4608d08 | a0e57ebed8decc933 (opus) | 1.ª revisão (a61a48c8b1bf99d0f): 2 passos sem `diferenca`; a corrigir |
| 4 Ensaio do actualizador | pista/fase3/ensaio-actualizador, fase3-ensaio-actualizador | a645dd4 | opus | lançado; nunca se integra |
| 5 Carga | pista/fase3/carga, fase3-carga | a645dd4 | por lançar | à espera de vaga |
| 6 Guias | pista/fase3/guias, fase3-guias | 13ac071 | a7c4117f0376edfc0 (sonnet) | feito; por rever |

## Achados que mudam o plano
- **R21 e R22 contradizem-se.** No gespro um mês só de devoluções apura zero e o IVA a favor fica esquecido na 44331 (96,00 na bancada). A função salda todas as contas seja qual for o sinal: Fevereiro −96,00, Março 80,00 em vez de 176,00. Diferença deliberada, a validar pelo contabilista.
- R15: por omissão o gespro recusa com `SISTEMA_INVENTARIO_POR_ESCOLHER`; `INVENTARIO_NAO_REGULARIZADO` só depois de escolher `PERIODICO`.
- Servidor novo: o certificado não vai na cópia, e todos os Postos se emparelham outra vez. A única entrada é «Repor o acesso do administrador» (lido no código, não ensaiado).
- Compras (fase 4): IVA na 44311 até chegar a fatura do fornecedor; a função recusa 4431x com saldo. Decidir então.
