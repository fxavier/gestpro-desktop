# Pista B, entrega B1: períodos no servidor

Lê primeiro `../comum.md` (regras, com as correcções abaixo) e, no teu worktree, `CLAUDE.md`, `GLOSSARY.md`, `docs/contratos/periodos.md`, `docs/contratos/servidor.md` e as operações `/contabilidade/periodos*` de `docs/contratos/api-v1.yaml`, com os seus esquemas. **Estes contratos mandam**: se algo neste briefing ou em `plano.md` disser outra coisa, vale o contrato do teu ramo.

- Worktree: `/Users/xavier/dev/code/workspace/2026/gestpro-desktop/.claude/worktrees/fase3-periodos`. Ramo: `pista/fase3/periodos`. Base: `a916936`.
- Base de dados: `source ../env.sh` e depois `export GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:54318/gestpro_f3_periodos`. `suite.sh` respeita essa variável.
- Testes: `../suite.sh <worktree>/servidor --tests '…'` (já usa a tranca única). **Nunca a suite completa nesta máquina**: corre no CI leve, com o teu push.
- Não lances subagentes. Não uses as skills agentic-sdlc, agentic-engineering nem superpowers:*.

## O que já existe (lê antes de escrever)

Em `nucleo/contabilidade/`: `Periodos` (trancas e estado), `LancamentosNaBase` (`exigirPeriodoAberto`, `registarDoApuramento`, `estornarDoApuramento`) e `ApuramentoDoIva` (função pura, com testes). `DocumentosComIva.basePorTaxa`, implementada em `faturacao/IvaDosDocumentos`. Tabelas V25 e jOOQ gerado. Todos os `CodigoErro`, `contratos.Impedimento`, `Recusa(impedimentos)` e `contratos.Pessoas` (confirma se já tem implementação; se não tiver, é tua). As chamadas a `exigirPeriodoAberto` na Faturação já estão feitas.

## O que fazes

1. Listar, consultar, apurar, estornar, declarar, fechar, reabrir e o mapa em CSV, tal como no contrato, com auditoria na mesma transacção onde as outras operações do género a fazem. O histórico do lançamento do apuramento é «Apuramento IVA AAAA-MM», igual ao do gespro.
2. `ImpedimentosDoFecho`: o Núcleo junta os seus aos de quem a implementa; Faturação (integridade) e Caixa (sessões abertas) implementam-na. Conta com o módulo desligado ou em Leitura.
3. Tirar `x-por-construir` só das operações que ficarem feitas. É a única alteração permitida em `api-v1.yaml`.
4. `SemFechoDePeriodosTest` sai **no mesmo commit que cria o fecho**, e no mesmo commit o passo «período fechado» de `FaturaParidadeTest` deixa de se saltar, se o cenário o permitir pela API.
5. Paridade do fecho: um teste Java que corre `fecho-so-16` e `fecho-com-isenta` pela API contra as referências guardadas. Os passos que se tratam à parte, e porquê, estão em `RUN.md` («Linhas para docs/contratos/paridade.md»): confirma cada um, não o copies sem ver. Cada diferença fica com uma razão escrita no teste e uma asserção do que acontece aqui. As referências e os cenários não se alteram.
6. Juntar «4421» a `recusaOSaldoQueNaoSabeTratar` em `ApuramentoDoIvaTest`.

## Provas obrigatórias

Todas as da secção «Provas que não podem faltar» de `periodos.md`, uma por teste com nome claro. E ainda:
- uma venda POS que atravessa a meia-noite do fim do mês: começa às 23:59:59 de Maputo, o fecho espera por ela, e ela fica dentro do balancete;
- fechar com vendas e contingência a entrar ao mesmo tempo, com transacções verdadeiras em várias ligações: cada documento fica dentro ou é recusado, e o balancete gravado é igual ao recalculado. Nenhum impasse;
- repetir o fecho com o mesmo `id` devolve o que existe; o mesmo `id` noutro mês não pode devolver o fecho errado;
- cada recusa do contrato e cada permissão, incluindo `integridadeAceite` sem `financas:periodo:reabrir`;
- Leitura: não apura nem fecha, mas consulta e exporta o mapa.

«Um mês com recepções e contas à mão com IVA» depende de Compras, que ainda não existe. Prova-o até onde for possível com um lançamento em 44311 por `Lancamentos`, e diz no relatório o que fica por provar.

Os testes de concorrência provam a espera: não dependem de `sleep` para acertar, e têm de falhar se a tranca for retirada. Mostra isso uma vez para cada um (retirar, ver vermelho, repor) e diz no relatório o que viste.

## Não tocas

Migrações, `src/main/jooq`, `api-v1.yaml` (salvo o ponto 3), `CodigoErro`, `docs/contratos/`, `GLOSSARY.md`, `api/` do ponto único, `cliente/`, CI, dependências. Se precisares, acaba o que não depende disso e devolve o pedido com o **texto exacto**. Se um contrato se contradisser ou não chegar, não inventes: devolve a pergunta.

Diz à parte se alteraste `Lancamentos`, `LancamentosNaBase`, `Periodos` ou `Series`: a frente de Compras trabalha em cima deles.

## Commits

Pequenos, verdes, em português, com a linha de co-autoria de `comum.md`. Push só para `origin pista/fase3/periodos`, sem força. Não abras PR. Depois do último push indica o número da execução do CI leve; não fiques à espera dela.
