# RUN da F3 (só o orq-fase3 escreve)

Plano: `plano.md`, secção 5.4. Briefing: `../orquestrador.md`. Início: 2027-01-01.
Base de todas as pistas: a645dd4 (= c103b99 + CI leve). Só ficheiros novos. Nada se integra na fase 2. Migrações da fase 3: a partir da V24. Quota: 2 executores e 1 revisor.
Decisões 4.1 a 4.4: aceites pelo utilizador (`../ORQUESTRACAO.md`). O contabilista ainda não validou R20 a R24.

Integração: `fase-3/integracao` (de cb4db7a; worktree fase3-integracao é do coordenador). Cada pista entra por PR, uma de cada vez, com o CI leve verde; a matriz que o PR de uma pista lança cancela-se ao juntar. PR em rascunho para `main` só com as quatro lá e depois da matriz de main (53217704335).

| Pista | Estado |
| --- | --- |
| 1 Contratos | do coordenador. Base comum em `fase-3/integracao` 7b6085f (#71). Contratos do piloto aprovados em d808f96, matriz 53250043415 a correr. Próxima migração livre: V33, pede-se ao coordenador |
| B1 servidor | `pista/fase3/periodos`, worktree `fase3-periodos`, BD `gestpro_f3_periodos`. 1f11ab0 com CI leve 53244534863 verde; DEVOLVIDA na 1.ª volta (divergência, três mutações, paridade). A corrigir pelo mesmo executor (ab2273ff7592509ed) |
| B2 ecrãs | `pista/fase3/periodos-ecras`, worktree `fase3-periodos-ecras`, 6a10821; 3c4f5f6 com CI leve 53247420695 verde. Em revisão (1.ª volta) no worktree `fase3-revisao-b1`. Junta-se a `pista/fase3/periodos` antes do PR |
| B, integração | um só PR para `fase-3/integracao`, com a matriz completa: **pedir vez ao coordenador**, com o commit já revisto |
| F1 séries e marca de ensaio | a correr: `pista/fase3/ensaio`, worktree `fase3-ensaio`, base d808f96, BD `gestpro_f3_ensaio` (`briefing-f1.md`). Espera a V33 |
| A, C, D, E | podem preparar-se de d808f96; depois de F1 |
| 2 Apuramento | integrada: PR #66, 089dcae; 84221b1, CI 53218802329 |
| 6 Guias | integrada: PR #67, a68007c; 786a751, CI 53219169602 |
| 3 Paridade do fecho | integrada: PR #68, ab7fe81; bcf5cb5, CI 53219264919 |
| 5 Carga | integrada: PR #69, 1de098e; 5e89d06, CI 53219862995 |
| 4 Ensaio do actualizador | fechado; nunca se integra. Segundo pacote de Windows aceite: pista D |

`fase-3/integracao` = 1de098e, só com ficheiros novos sobre cb4db7a. As matrizes que os PR das pistas lançaram foram canceladas ao juntar. A matriz completa corre no PR em rascunho para `main`.

PR #70 em rascunho para `main`; matriz completa 53225272824 verde. A de main (53217704335) ficou verde.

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
| Saldo do mês na 443, 4434, 44343, 4435 ou 4438 | Ignora | Recusa |
| Mês por acabar | Apura-se e fecha-se | `PERIODO_POR_TERMINAR` |
| Mês anterior por fechar | Só conta dentro do mesmo ano | Conta também de um ano para o outro |
| Apurar e estornar fora de ordem | Aceita | Recusa |
| Reabrir | Qualquer mês fechado | Só o último |
| Impedimentos do fecho | Uma lista, sem código | `PERIODO_COM_IMPEDIMENTOS`, com a lista |
| Estornar ou declarar fora de estado | `TRANSICAO_INVALIDA` | `IVA_JA_DECLARADO` ou `PERIODO_NAO_APURADO` |
| Exercício e período 13 | Criam-se | Não existem |
| Lançamentos à mão | Há | Não há |
| Devolução no POS | Número próprio (NDV), que entra no motivo da nota e nos históricos | Sem número: o motivo é o do pedido |

Passos que o teste Java trata à parte (numeração de bcf5cb5). Nos que só diferem em textos ou documentos comparam-se na mesma os valores: saltar o passo inteiro perdia-os.
- A: saltar 9 e 57; no 10 e no 58 mandar o motivo `Devolução NDV/2026/000001: DEFEITO` (e `000002`), senão o hash do 56 não bate; no 27 não comparar documentos nem históricos das partidas; no 18, 29, 33, 47 e 49 não comparar históricos das partidas; inventário 11, 13-16, 66, 67, 76, 80, 83, 87, 90; crédito das devoluções 68, 69, 71, 72; reabrir só o último 73, 74; lançamento à mão 75, 77, 78, 81, 82, 84, 85, 88, 89, 91, 92.
- B: saltar 1; no 20 e no 23 não comparar históricos das partidas; pro rata 6, 7, 9, 11, 17, 18; ano anterior 24; mês por acabar 26-28.
- Não comparar `periodosCriados`, `regularizacoesInventario` nem `devolucoes`. Balancetes com valores próprios: em A todos menos Janeiro; em B todos.
- O histórico do próprio lançamento é «Apuramento IVA 2026-01» no gespro: usar o mesmo evita mais uma diferença.

## Acertos pequenos por fazer (não bloqueiam)
- Apuramento: juntar «4421» a `recusaOSaldoQueNaoSabeTratar` (uma mutação da expressão sobrevive).

## Saídas com valores que a B cria (marca de ensaio)
- `GET /contabilidade/periodos/{mes}/iva/mapa`: CSV `gestpro-iva-AAAA-MM.csv`. Falta-lhe a marca; trata dela a F1, depois de a B se integrar.
- Ecrã do mês (`Periodos.tsx`): apuramento e balancete gravado. Basta a faixa. Não há papel nem impressão própria.

## Pendente da B nas zonas em série
- `mapa-do-iva.patch` (nesta pasta): comando nativo `guardar_mapa_do_iva`, sem o qual o ecrã não descarrega o mapa. Aplica-se sobre 3c4f5f6. O Rust não foi compilado e falta-lhe um teste em `src-tauri/tests/ligacao/main.rs`.
