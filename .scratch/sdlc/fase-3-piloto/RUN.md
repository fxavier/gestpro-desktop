# RUN da F3 (só o orq-fase3 escreve)

Plano: `plano.md`, secção 5.4. Briefing: `../orquestrador.md`. Início: 2027-01-01.
Base de todas as pistas: a645dd4 (= c103b99 + CI leve). Só ficheiros novos. Nada se integra na fase 2. Migrações da fase 3: a partir da V24. Quota: 2 executores e 1 revisor.
Decisões 4.1 a 4.4: aceites pelo utilizador (`../ORQUESTRACAO.md`). O contabilista ainda não validou R20 a R24.

| Pista | Ramo e worktree | Último commit | Agente | Estado |
| --- | --- | --- | --- | --- |
| 1 Contratos | `contratos/` em planos | ver git log | orq-fase3 | **aprovados** à 3.ª volta (a349defd38063815a) |
| 2 Apuramento | pista/fase3/apuramento, fase3-apuramento | 11e5271 | ac977408383c5044a (opus) | 48 testes; CI leve 53187017560; correcção por confirmar pelo revisor a208f54438a57e262 |
| 3 Paridade do fecho | pista/fase3/paridade-fecho, fase3-paridade-fecho | 9d527b9 | a0e57ebed8decc933 (opus) | **aprovada** à 2.ª volta; CI leve 53171904867 verde |
| 4 Ensaio do actualizador | pista/fase3/ensaio-actualizador, fase3-ensaio-actualizador | c8e5489 | ab19a44b411ce1870 (opus) | **fechado**: `ensaio-actualizador.md`; nunca se integra |
| 5 Carga | pista/fase3/carga, fase3-carga (base 0a05f08) | b405cea | a32dc16ad9f599f32 (sonnet) | corrigida; CI leve 53189406668; por rever a 2.ª volta (ab787f04a710daff8) |
| 6 Guias | pista/fase3/guias, fase3-guias (base 0a05f08) | 4bedc92 | a7c4117f0376edfc0 (sonnet) | corrigidos; CI leve 53188683598; por rever a 2.ª volta (a6424ce2cd02f4b32) |

## Achados que mudam o plano
- **R21 e R22 contradizem-se.** No gespro um mês só de devoluções apura zero e o IVA a favor fica esquecido na 44331 (96,00 na bancada). A função salda todas as contas seja qual for o sinal: Fevereiro −96,00, Março 80,00 em vez de 176,00. Diferença deliberada, a validar pelo contabilista.
- R15: por omissão o gespro recusa com `SISTEMA_INVENTARIO_POR_ESCOLHER`; `INVENTARIO_NAO_REGULARIZADO` só depois de escolher `PERIODICO`.
- Servidor novo: o certificado não vai na cópia, e todos os Postos se emparelham outra vez. A única entrada é «Repor o acesso do administrador» (lido no código, não ensaiado).
- Compras (fase 4): IVA na 44311 até chegar a fatura do fornecedor; a função recusa 4431x com saldo. Decidir então.
