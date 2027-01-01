# RUN da F3 (só o orq-fase3 escreve)

Plano: `plano.md`, secção 5.4. Briefing: `../orquestrador.md`. Início: 2027-01-01.
Base de todas as pistas: a645dd4 (= c103b99 + CI leve). Só ficheiros novos. Nada se integra na fase 2. Migrações da fase 3: a partir da V24. Quota: 2 executores e 1 revisor.
Decisões 4.1 a 4.4: aceites pelo utilizador (`../ORQUESTRACAO.md`). O contabilista ainda não validou R20 a R24.

| Pista | Ramo e worktree | Último commit | Agente | Estado |
| --- | --- | --- | --- | --- |
| 1 Contratos | `contratos/` em planos | ver git log | orq-fase3 | **aprovados** à 3.ª volta (a349defd38063815a) |
| 2 Apuramento | pista/fase3/apuramento, fase3-apuramento (base a645dd4) | 11e5271 | ac977408383c5044a (opus) | **aprovado** à 2.ª volta (a208f54438a57e262); CI leve 53187017560 verde |
| 3 Paridade do fecho | pista/fase3/paridade-fecho, fase3-paridade-fecho (base a645dd4) | 9d527b9 | a0e57ebed8decc933 (opus) | **aprovada** à 2.ª volta (a61a48c8b1bf99d0f); CI leve 53171904867 verde |
| 4 Ensaio do actualizador | pista/fase3/ensaio-actualizador, fase3-ensaio-actualizador | c8e5489 | ab19a44b411ce1870 (opus) | **fechado**: `ensaio-actualizador.md`; nunca se integra |
| 5 Carga | pista/fase3/carga, fase3-carga (base 0a05f08) | 1c87ee7 | a32dc16ad9f599f32 (sonnet) | **aprovada** depois de 3 devoluções (ab787f04a710daff8); CI leve 53194711533 a correr |
| 6 Guias | pista/fase3/guias, fase3-guias (base 0a05f08) | 4bedc92 | a7c4117f0376edfc0 (sonnet) | **aprovados** à 2.ª volta (a6424ce2cd02f4b32); CI leve 53188683598 verde |

Pedidos para as zonas em série, quando a fase 2 fechar:
- `docs/contratos/paridade.md`: sai a linha do período fechado; muda a do custo das vendas; entram as tabelas do fecho (abaixo). Com isso, o passo que `FaturaParidadeTest` salta passa a correr e `SemFechoDePeriodosTest` sai, no commit que cria os períodos.
- `paridade/gerar-fecho.sh` fica à parte de `gerar.sh`; ligá-lo ao CI.
- CI: correr `node --test carga/*.test.mjs`.
- `cliente/src-tauri/Cargo.toml`: `rust-version` 1.92 e `tauri-plugin-updater` `=2.14.1` sem funcionalidades por omissão, na pista D.
- Compras: `periodos:passados` antes de `periodo:`, e `exigirPeriodoAberto(data, fiscal)` em vez de `contas` (`contratos/periodos.md`).

## Achados que mudam o plano
- **R21 e R22 contradizem-se.** No gespro um mês só de devoluções apura zero e o IVA a favor fica esquecido na 44331 (96,00 na bancada). A função salda todas as contas seja qual for o sinal: Fevereiro −96,00, Março 80,00 em vez de 176,00. Diferença deliberada, a validar pelo contabilista.
- R15: por omissão o gespro recusa com `SISTEMA_INVENTARIO_POR_ESCOLHER`; `INVENTARIO_NAO_REGULARIZADO` só depois de escolher `PERIODICO`.
- Servidor novo: o certificado não vai na cópia, e todos os Postos se emparelham outra vez. A única entrada é «Repor o acesso do administrador» (lido no código, não ensaiado).
- Compras (fase 4): IVA na 44311 até chegar a fatura do fornecedor; a função recusa 4431x com saldo. Decidir então.

## Linhas para docs/contratos/paridade.md

Linha do custo das vendas: `| Custo das vendas | Acerto mensal do inventário | Não há: faltam as compras. O fecho grava sem_custo_das_vendas |`

| Diferença | gespro | Aqui |
| --- | --- | --- |
| Stock movimentado no mês | Impede o fecho: `SISTEMA_INVENTARIO_POR_ESCOLHER` ou `INVENTARIO_NAO_REGULARIZADO` | Não impede |
| Mês com operações isentas ou a 5% | `PRORATA_NAO_SUPORTADO` | Apura-se. Só se recusa se uma conta 4432x tiver saldo |
| Conta do IVA com o saldo do lado contrário (devoluções acima das vendas) | Fica por saldar e o crédito perde-se | Salda-se, passa a 4438 e entra no mês seguinte |
| Histórico das partidas do apuramento | Nulo | «Apuramento do IVA» |
| Saldo na 4432 ou 4433 sem subconta | Ignora | Salda |
| Saldo do mês na 443, 4431x, 4434, 44343, 4435 ou 4438 | Ignora | Recusa |
| Mês por acabar | Apura-se e fecha-se | `PERIODO_POR_TERMINAR` |
| Mês anterior por fechar | Só conta dentro do mesmo ano | Conta também de um ano para o outro |
| Apurar e estornar fora de ordem | Aceita | Recusa |
| Reabrir | Qualquer mês fechado | Só o último |
| Impedimentos do fecho | Uma lista, sem código | `PERIODO_COM_IMPEDIMENTOS`, com a lista |
| Estornar ou declarar fora de estado | `TRANSICAO_INVALIDA` | `IVA_JA_DECLARADO` ou `PERIODO_NAO_APURADO` |
| Exercício e período 13 | Criam-se | Não existem |
| Lançamentos à mão | Há | Não há |
| Devolução no POS | Número próprio (NDV), que entra no motivo da nota e nos históricos | Sem número: o motivo é o do pedido |

Passos que o teste Java trata à parte (numeração de 9d527b9). Cenário A: saltar 9 e 57; no 10 e no 58 mandar o motivo `Devolução NDV/2026/000001: DEFEITO` (e `000002`); valores próprios em 11, 13-16, 66-69, 71-78, 80-85 e 87-92. Cenário B: 1, 6, 7, 9, 11, 17, 18, 24, 26, 27 e 28. Não comparar `periodosCriados`, `regularizacoesInventario` nem `devolucoes`; os balancetes com `diferenca` têm valores próprios.

## Acertos pequenos por fazer (não bloqueiam)
- Guias: o Posto em macOS pede a versão 13; quem vê «Documentos do mês»; cancelar um documento muda o ficheiro já entregue.
- Paridade: notas dos balancetes de Abril a Agosto (herdam também `SO_NC`), e o comentário de `cenario_fecho.py:53`.
- Carga, LEIA-ME: num corte de corrente a janela abre 20 a 60 s depois do corte.
