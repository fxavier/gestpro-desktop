# Pista B, entrega B3: fecho da pista (ecrãs, comando nativo, contrato)

Regras de `../comum.md` e de `briefing-b2.md`, com estas diferenças.

- **Worktree: `/Users/xavier/dev/code/workspace/2026/gestpro-desktop/.claude/worktrees/fase3-periodos`. Ramo: `pista/fase3/periodos`. Base: `b80a5e5`**, que já tem servidor, ecrãs e a integração d43f640 juntos. O ramo `pista/fase3/periodos-ecras` acabou: não escrevas nele.
- Servidor: `source ../env.sh`, `export GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:54318/gestpro_f3_periodos`, `../suite.sh <worktree>/servidor --tests '…'`. Confirma que a pasta existe: com um caminho errado corre a suite completa, que nunca se corre aqui.
- O coordenador autorizou, **só para isto**, mudanças em `cliente/src/ligacao/`, `cliente/src-tauri/`, `docs/contratos/ligacao-nativa.md`, `api-v1.yaml` com o cliente regenerado (`pnpm gerar-api`), `periodos.md`, `paridade.md` e `servidor.md`. Mais nada nas zonas em série: nem `CodigoErro`, nem migrações, nem `api/` do servidor, nem dependências.

## 1. Comando nativo `guardar_mapa_do_iva`
Aplica `mapa-do-iva.patch` (nesta pasta). Junta o teste em `src-tauri/tests/ligacao/main.rs`: o caminho certo; um mês malformado recusado antes de haver pedido; uma ligação cortada que não deixa ficheiro inteiro. Por `../pesado.sh`, e depois de `pnpm build`: `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings` e `cargo test`.

## 2. Fecho repetido depois de reaberto
O mesmo `id` com o mês reaberto recusa-se com `OPERACAO_JA_REGISTADA`. Com esse fecho ainda em vigor continua a devolver o que existe. No ecrã, perante esta recusa: volta a pedir o mês, diz que entretanto foi reaberto, e uma nova tentativa usa outro `id`. A mensagem geral do código fala de «outros dados» e aqui enganava. Teste no servidor e no cliente; actualiza `periodos.md`, `api-v1.yaml` e o passo do e2e em `janela.mjs`.

## 3. Quem declarou
A resposta traz `por`, `porNome` e `em` na declaração. Separa os dois esquemas: o corpo do pedido continua só com `entregueEm` e `referencia`, e mandar quem declarou não tem efeito nem se aceita. O ecrã mostra-o.

## 4. Achados da revisão dos ecrãs
1. **Relê o mês antes de mostrar qualquer confirmação**, e mostra o que veio: saldo, versão do apuramento, e se já está declarado. Se mudou desde o que se via, di-lo. Se não se conseguir reler, não se confirma.
2. Num mês fechado ou saltado não se lê «O mês ainda pode mudar». Nos outros ecrãs esse texto fica como está.
3. Apurar avisa que depois não entram papéis com data deste mês **nem dos anteriores**, e que um mês anterior sem apuramento fica saltado.
4. Testes que matem as quatro mutações que sobreviveram: «Crédito do mês anterior» a mostrar o liquidado; «Regularizações» a mostrar o dedutível; fechar permitido com o relógio recuado; «Verificar agora» oferecido antes de o mês acabar. Dá valores diferentes a cada parcela nos dados de teste.
5. Menores: a 800 px «Divergência» fica fora de vista, e tem de se ver quando existir; a linha de 44331 sem taxa nem base diz «lançado sem documento», com a divergência, que **agora vem nessa linha** e não nas de taxa (`Apuramentos.linhas`); o título «Fecho do mês» vazio num mês saltado sai; uma recusa do fecho não apaga o motivo escrito; o dado de teste da 711 passa a positivo, como o servidor o grava.

## 5. Contratos
Escreve em `paridade.md`, `periodos.md` e `servidor.md` as linhas que a B1 pediu. Estão no fim deste ficheiro. Confere cada uma contra o código antes de a pôr: uma diferença de paridade nova ou por explicar não entra, devolve-se. O código com o relógio recuado é `RELOGIO_RECUADO` também ao apurar.

## Provas e fim
Vermelho antes de verde em cada ponto. `pnpm lint`, `pnpm test`, `pnpm build`, os três do Cargo, e as classes do servidor em que mexeste mais `OperacoesDoContratoTest`. Olha para os ecrãs desenhados a 1280 e a 800 (fechado, apurado com divergência, confirmação de declarar) e diz o que viste. Commits pequenos, push, sem PR. Devolve: commits, prova de cada ponto, a lista exacta das linhas que mudaste em cada contrato, o que não ficou provado e a execução do CI leve.

## Linhas dos contratos

**`paridade.md`**: apagar a linha «Período fechado»; a do custo das vendas passa a `| Custo das vendas | Acerto mensal | Não há: faltam as compras. O fecho grava sem_custo_das_vendas |`; tabela nova (em ‡ o nosso lado tem teste, mas os cenários não confirmam o do gespro: di-lo no texto):

| Diferença | gespro | Aqui |
| --- | --- | --- |
| Stock movimentado no mês | Impede o fecho: `SISTEMA_INVENTARIO_POR_ESCOLHER` ou `INVENTARIO_NAO_REGULARIZADO` | Não impede |
| Mês com operações isentas ou a 5% | `PRORATA_NAO_SUPORTADO` | Apura-se. Só se recusa se uma conta 4432x tiver saldo |
| Conta do IVA com o saldo do lado contrário (devoluções acima das vendas) | Fica por saldar e o crédito perde-se | Salda-se, passa a 4438 e entra no mês seguinte |
| Divergência nas linhas do apuramento do IVA | Base × taxa contra o lançado: dá os cêntimos do arredondamento (0,05 no cenário) | O lançado contra o IVA dos documentos, com sinal e só acima de 0,01: no cenário não há nenhuma |
| Histórico das partidas do apuramento | Nulo | «Apuramento do IVA» |
| Saldo na 4432 ou 4433 sem subconta ‡ | Ignora | Salda |
| Saldo do mês na 443, 4434, 44343, 4435 ou 4438 ‡ | Ignora | Recusa |
| Mês por acabar | Apura-se e fecha-se | `PERIODO_POR_TERMINAR` |
| Mês anterior por fechar | Só conta dentro do mesmo ano | Conta também de um ano para o outro |
| Apurar e estornar fora de ordem ‡ | Aceita | Recusa |
| Reabrir | Qualquer mês fechado | Só o último |
| Impedimentos do fecho | Uma lista, sem código | `PERIODO_COM_IMPEDIMENTOS`, com a lista |
| Estornar ou declarar fora de estado | `TRANSICAO_INVALIDA` | `IVA_JA_DECLARADO` ou `PERIODO_NAO_APURADO` |
| Exercício e período 13 | Criam-se | Não existem |
| Lançamentos à mão | Há | Não há |
| Devolução no POS | Número próprio (NDV), que entra no motivo da nota e nos históricos | Sem número: o motivo é o do pedido |
| Verificação dos documentos antes de fechar | Não se exige | Exige-se, depois do fim do mês: `INTEGRIDADE_POR_VERIFICAR` |
| Caixa aberto antes do mês ‡ | Só impedem os do próprio mês | Também impede |
| Balancete gravado no fecho | Só as contas com movimento, com o saldo do mês | Todas, com o saldo acumulado |
| Histórico da devolução em dinheiro | «Devolução em numerário da nota de crédito» | «Devolução da nota de crédito» |

**`periodos.md`**: na linha 3, de «Por fazer» até ao fim passa a «Feito também: apurar, estornar, declarar, fechar e reabrir.»; em `ImpedimentosDoFecho`, tirar «, e ninguém o fez ainda»; a divergência é a do `api-v1.yaml`, na linha sem base; juntar que com o relógio recuado apurar e fechar dão `RELOGIO_RECUADO`, e que um `id` de fecho já usado noutro mês, ou de um fecho reaberto, dá `OPERACAO_JA_REGISTADA`.

**`servidor.md`**: `ImpedimentosDoFecho` e `contratos.Pessoas` saem da linha das interfaces «só a assinatura»; linha nova: ``| `HoraDoServidor` | A hora pelo maior entre o relógio e o último instante visto, e se o relógio recuou. Implementa-a o licenciamento |``; tirar «Enquanto não houver operações que apurem e fechem, todos os meses estão abertos.»
