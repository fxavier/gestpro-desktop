# Frente R — reconhecimento (só orq-reconhecimento escreve)

Início 2027-01-01. Só leitura; não compila, não usa a tranca. Um explorador (sonnet) de cada vez. Instruções comuns: `explorador.md`.
Fontes: gespro 4362766 (o HEAD do clone confere); Java em c103b99 (`git archive` para a pasta temporária da sessão; refazer se desaparecer e corrigir o caminho em `explorador.md`).
Aceitação: o orquestrador confirma no código uma amostra das afirmações que mexem em dinheiro; só depois há commit.

| # | Módulo | Estado | Amostra confirmada | Commit |
| --- | --- | --- | --- | --- |
| 1 | Tesouraria | pronto (0,8) | parser, chave, fecho, saldo de abertura, folha, manual; 2 correcções | e2fb6e1 |
| 2 | RH | pronto (essencial 1,0; tudo 1,85) | motor, horas extra, folha, lançamentos, permissões; recibos refeitos | 748af27 |
| 3 | Serviços | pronto (0,3) | totais, renovação, avaliações, ausência de facturação; 1 correcção | 41c34a0 |
| 4 | Tickets | pronto (0,25) | SLA, numeração, transições, primeira resposta | b290f82 |
| 5 | Projectos | pronto (0,45; 0,55 com riscos e qualidade) | horas, orçamento, utilizado, ADR sem código | 941c0b6 |
| 6 | Produção | pronto (0,5; 0,65 com quantidade boa e custo) | explosão, reserva, conclusão, cancelamento, CHECK da V10 | 5171c66 |
| 7 | Activos | pronto (0,6) | quotas, teto, abate, contas da V6 | 8b69fdf |
| 8 | Transporte | pronto (0,65) | abastecimento, bloqueio por documentos, ocupação, entregas | fa7ed79 |
| 9 | Analytics | pronto (0,2; 0,3 com todas as fontes) | vendas, caixa, stock, 43 pontos, cenário | d17a3c7 |
| 10 | fase-5-suposicoes.md | pronto (≈ 3,2, grosseiro) | F5-1, 2, 3, 11, 17, 18, 27 | este |
| 11 | comparacao.md | pronto: Tesouraria, depois RH | contas 12x e taxas confirmadas no Java | este |
| 12 | taxas-rh-proposta.md | pronto | revisor opus, 2 voltas: 13 achados e depois 4, todos corrigidos; tabela de 2026 comparada com o CSV | este |

**Fechada.** Nada a correr. Agentes: um explorador sonnet por linha, em série, sem worktree nem ramo próprios (só leitura); commits em `fase-2/planos`.
Limites: ninguém correu testes do gespro; as ligações regra→teste vêm muitas vezes dos títulos (cada relatório diz quais no §12); nenhuma lei foi lida no Boletim da República. A amostra conferida está no último ponto de cada relatório; o resto não foi revisto por uma segunda pessoa.
Retomar: pedidos ao coordenador em `comparacao.md` (fim) e `fase-5-suposicoes.md` (§3).
