# ORQUESTRAÇÃO (só o coordenador escreve)

Pedido: `docs/prompts/09-orquestracao.md`. Briefing comum: `orquestrador.md`. Início: 2027-01-01, 15:25.

## Estado à partida
- `fase-2/integracao` = c103b99: #62 (ecrãs em falta, V23) e #63 (acertos) entraram depois da passagem, a pedido do utilizador à sessão anterior. Execução 53157317885 dos dois juntos: «Ponta a ponta · Ubuntu» **falhou**; o resto a correr.
- A sessão anterior terminou (confirmado pelo utilizador às 15:25).
- 48 worktrees limpos e integrados removidos, só com produtos de compilação. Nenhum ramo apagado.

## Frentes
| Frente | Agente | Base | Registo |
| --- | --- | --- | --- |
| F2 fechar a fase 2 | orq-fase2 | c103b99 | fase-2-primeira-versao/RUN.md |
| F3 piloto, ficheiros novos | orq-fase3 | c103b99 | fase-3-piloto/RUN.md |
| F4 Compras, preparação | orq-compras | c103b99 | fase-4-compras/RUN.md |
| R reconhecimento | orq-reconhecimento | — | reconhecimento/RUN.md |

Quotas: F2 2 executores e 2 revisores; F3 2 e 1; F4 1 e 1; R 1 explorador de cada vez.

## Zonas em série (coordenador)
| O quê | Ramo | Estado |
| --- | --- | --- |
| CI leve e fim das execuções repetidas | pista/fase2/ci | enviado, à espera do CI |

## Ferramentas
- Tranca: `pesado.sh`, com `lockf` (a antiga, na pasta temporária da outra sessão, já não se usa). Exclusão, prazo e libertação provados. Medidas em `.claude/worktrees/.ferramentas/medidas.log`; ferramentas do PostgreSQL 18 na mesma pasta.

## Decisões à espera do utilizador
As quatro da fase 3, as nove de Compras e o que só ele pode fazer: mostradas às 13:10. Ainda sem resposta. Nada do que está em «Agora» depende delas.
