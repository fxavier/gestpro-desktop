# RUN da F3 (só o orq-fase3 escreve)

Plano: `plano.md`, secção 5.4. Briefing: `../orquestrador.md`. Início: 2027-01-01.
Base de todas as pistas: a645dd4 (= c103b99 + CI leve). Só ficheiros novos. Nada se integra na fase 2. Migrações da fase 3: a partir da V24. Quota: 2 executores e 1 revisor.
Decisões 4.1 a 4.4: aceites pelo utilizador (`../ORQUESTRACAO.md`). O contabilista ainda não validou R20 a R24.

| Pista | Ramo e worktree | Último commit | Agente | Estado |
| --- | --- | --- | --- | --- |
| 1 Contratos | `contratos/` em planos | 3d94317 | orq-fase3 | escritos; por rever |
| 2 Apuramento | pista/fase3/apuramento, fase3-apuramento | 88391f7 | ac977408383c5044a (opus) | 46 testes; CI leve 53170679960 verde; em 1.ª revisão |
| 3 Paridade do fecho | pista/fase3/paridade-fecho, fase3-paridade-fecho | 9d527b9 | a0e57ebed8decc933 (opus) | corrigida; CI leve 53171904867 verde; por rever a 2.ª volta (revisor a61a48c8b1bf99d0f) |
| 4 Ensaio do actualizador | pista/fase3/ensaio-actualizador, fase3-ensaio-actualizador | c8e5489 | ab19a44b411ce1870 (opus) | **fechado**: `ensaio-actualizador.md`; o plugin serve; nunca se integra |
| 5 Carga | pista/fase3/carga, fase3-carga (base 0a05f08) | 0a05f08 | sonnet | lançado |
| 6 Guias | pista/fase3/guias, fase3-guias | 1ae8569 (com 0a05f08) | a7c4117f0376edfc0 (sonnet) | 13ac071 feito; por rever |

## Achados que mudam o plano
- **R21 e R22 contradizem-se.** No gespro um mês só de devoluções apura zero e o IVA a favor fica esquecido na 44331 (96,00 na bancada). A função salda todas as contas seja qual for o sinal: Fevereiro −96,00, Março 80,00 em vez de 176,00. Diferença deliberada, a validar pelo contabilista.
- R15: por omissão o gespro recusa com `SISTEMA_INVENTARIO_POR_ESCOLHER`; `INVENTARIO_NAO_REGULARIZADO` só depois de escolher `PERIODICO`.
- Servidor novo: o certificado não vai na cópia, e todos os Postos se emparelham outra vez. A única entrada é «Repor o acesso do administrador» (lido no código, não ensaiado).
- Compras (fase 4): IVA na 44311 até chegar a fatura do fornecedor; a função recusa 4431x com saldo. Decidir então.
