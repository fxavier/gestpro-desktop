# TICKETS: regras do gespro (commit 4362766)

Referências (em `apps/erp/src`): `ts` = server/services/operacoes/ticket.service.ts · `int` = …/ticket.interface.ts · `val` = lib/validations/tickets.ts · `act` = server/actions/tickets.actions.ts · `sch` = prisma/schema/operacoes.prisma · `rbac` = prisma/seed/rbac.ts · `ecr` = app/(dashboard)/tickets.
Testes: `SLA` services/operacoes/__tests__/ticket-sla · `I169` test/integration/tickets-agente-169 · `I173` tickets-cancelar-sla-kpi-173 · `U173` ecr/__tests__/acoes-sla-kpi-173 · `NUM` …/__tests__/numeracao-sequencial.
Destino: **P** portar · **D** diferença esperada · **N** não portar. Java: cópia c103b99. Não corri nada.

## 0. Âmbito e tamanho

- `ts` 737, `int` 340, `val` 238, `act` 194 (1509); `ecr` 2946 linhas em 24 `.tsx`.
- Tabelas: `Ticket` (sch:674), `AtividadeTicket` (sch:739), `CategoriaTicket` (sch:759), `EquipeSuporte` (sch:781), `MembroEquipeSuporte` (sch:802), `BaseConhecimento` (sch:829). Satisfação são 4 colunas do ticket. **Não há tabela de SLA, de anexos nem de notificações.**
- Tudo é do módulo TICKETS (análise:199). Depende só do Núcleo (`Modulo.java:23`; gespro lib/modulos.ts:308-316).
- Recomendo deixar de fora: equipas e membros (sem ecrã, sem efeito em regra nenhuma), votos e visualizações, `tags`, `subcategoria`, `origemTipo/Id`, `observacoes`, horário da equipa.

**Dinheiro: o módulo não mexe.** Nada de factura, diário, caixa, stock ou conta; a única escrita fora das suas tabelas é o número da série TICKET (ts:190).

## 1. Regras

### 1.1 Abertura, numeração e SLA

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| K-01 | Título 3–300, descrição 10–5000, tipo (INCIDENTE, REQUISICAO, PROBLEMA, MUDANCA, CONSULTA), prioridade BAIXA/NORMAL (omissão)/ALTA/URGENTE, categoria opcional | val:57-71 | I169 | P |
| K-02 | Número `TKT/AAAA/000001` pela série TICKET, ano de Maputo, dentro da mesma transacção do ticket e da 1.ª actividade («Ticket criado.») | ts:189-231; faturacao.service.ts:583-589 | NUM (mock) | P |
| K-03 | Prazos = abertura + N minutos **corridos** (24h/7d, sem horas úteis, feriados nem fuso). Resposta/resolução: BAIXA 480/4320, NORMAL 240/2880, ALTA 120/1440, URGENTE 60/480 | ts:32-50; int:68-73 | SLA | P |
| K-04 | Categoria com tempos **substitui** os da prioridade (a prioridade deixa de contar) | ts:37-39,178-187 | SLA:37 | P |
| K-05 | Categoria procurada antes e fora da transacção; id inexistente cai nos tempos por prioridade e a FK decide; categoria inactiva é aceite | ts:180-185,199 | sem teste | D: recusar inexistente ou inactiva |
| K-06 | Prazos e minutos ficam copiados no ticket: mudar a categoria ou a **prioridade** depois não recalcula | ts:205-212,282-290 | sem teste | P |
| K-07 | Solicitante = utilizador da sessão (id, nome, e-mail copiados). A acção aceita outro nome/e-mail/telefone, mas mantém o id da sessão; nenhum ecrã os envia. Sem ligação a `Cliente` | act:41-68 | sem teste | D: cliente e contacto opcionais (Q1); e-mail opcional |

### 1.2 Estado «em atraso»

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| K-08 | Em atraso = estado não em {RESOLVIDO, FECHADO, CANCELADO} e `agora > limite de resolução` (estrito). Calculado **na leitura**, na lista, no detalhe, no filtro e na contagem | ts:54-74,150,261 | SLA; I173 | P |
| K-09 | A coluna `slaEmAtraso` só se escreve na transição e já não é lida; ninguém a escreve com o tempo, e **não há job** (nenhum dos 7 crons; o comentário «chamada pelo job de cron» é falso) | ts:338-342; int:97-99; app/api/cron | I173 | N a coluna |
| K-10 | AGUARDANDO_CLIENTE e AGUARDANDO_TERCEIRO **não param o relógio** | ts:54-63 | sem teste | P (Q2) |
| K-11 | O prazo de **resposta** nunca é avaliado no módulo (só no Analytics, K-23) | git grep | sem teste | D: Q2 |
| K-12 | Resolvido fora de prazo deixa de aparecer em atraso: não fica registo nenhum do incumprimento | ts:61,338-342 | I173 (confirma a leitura) | D: «cumprido» = `resolvido_em <= limite`, calculado |

### 1.3 Ciclo de vida

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| K-13 | Transições só pela tabela da §2; cada uma grava actividade `MUDANCA_STATUS` na mesma transacção. Ler e gravar **sem tranca** | ts:295-361; int:53-61 | I169:296; I173:221 | P, com `FOR UPDATE` |
| K-14 | ABERTO→EM_PROGRESSO exige agente atribuído. Os outros caminhos para EM_PROGRESSO ou RESOLVIDO não exigem | ts:312-319 | I169:287 | P |
| K-15 | RESOLVIDO grava `dataResolucao` e `tempoResolucaoMin`; FECHADO grava `dataFechamento` e `tempoTotalMin` (minutos corridos desde a abertura, `Math.round`) | ts:327-336 | I169:296 (datas) | P |
| K-16 | Reabrir (RESOLVIDO\|FECHADO→EM_PROGRESSO) não limpa datas nem tempos, mantém o prazo antigo (fica logo em atraso) e a avaliação. A opção `permitirReabertura` do comentário não existe | int:47; ts:324-342 | sem teste | D: limpar resolução e fecho; manter o prazo |
| K-17 | Atribuir: o agente tem de ser utilizador activo; o nome vem do servidor. Aceita qualquer estado no serviço (o ecrã esconde em FECHADO/CANCELADO). Sem `equipeId` **apaga** a equipa | ts:363-405; ecr/[id]/page.tsx | I169:222-274 | P; D: recusar nos terminais; N equipa |
| K-18 | Editar título, descrição, prioridade, observações; `tipo` e `categoria` são aceites pelo esquema e ignorados. Fechado/cancelado só é barrado no ecrã | ts:276-293; val:73-87; ecr/[id]/editar | sem teste | P título, descrição, prioridade, categoria, tipo; D: recusar nos terminais; registar quem mudou |
| K-19 | Comentário 1–5000, PUBLICA (omissão) ou INTERNA. **Qualquer** comentário marca `dataPrimeiraResposta` (também o do solicitante ou uma nota interna); `tempoRespostaMin` nunca se escreve | ts:407-443 | I169:334 | D: só comentário público de quem não é o solicitante (Q2) |
| K-20 | Comentar em CANCELADO é barrado só no ecrã | ecr/[id]/page.tsx:140 | sem teste | D: recusar no serviço |
| K-21 | Avaliar 1–5: só FECHADO, só o solicitante, uma única vez; sem tranca | ts:445-478; val:98-102 | I169:390-440 | P, com `FOR UPDATE` |
| K-22 | INTERNA é só um rótulo: quem tem `tickets:ver` lê tudo | ts:135-138 | sem teste | P como rótulo «Nota interna» |

### 1.4 Contagens, categorias, base de conhecimento

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| K-23 | Analytics/painel: «abertos» = ABERTO, EM_PROGRESSO, AGUARDANDO_CLIENTE (esquece AGUARDANDO_TERCEIRO); «dentro/fora de SLA» usa o prazo de **resposta**, mesmo já respondido | analytics.service.ts:358-374 | analytics.service.test (mock) | D: a mesma regra de K-08 |
| K-24 | KPIs do painel e da lista por `count`, com os filtros da lista | ts:269-274 | I173; U173 | P |
| K-25 | Categoria: nome único, tempos inteiros > 0 em minutos, activa; descrição, cor, ícone, subcategorias | val:141-158; sch:759-778 | sem teste | P nome, descrição, tempos, activa |
| K-26 | Artigo: título ≥3, conteúdo ≥10, categoria texto livre, nasce RASCUNHO, visibilidade sem efeito; pesquisa em título e resumo | ts:637-697; val:209-229 | sem teste | P simplificado (Q3) |

## 2. Estados

| De | Para |
|---|---|
| ABERTO | EM_PROGRESSO (com agente), AGUARDANDO_CLIENTE, AGUARDANDO_TERCEIRO, CANCELADO |
| EM_PROGRESSO | AGUARDANDO_CLIENTE, AGUARDANDO_TERCEIRO, RESOLVIDO, CANCELADO |
| AGUARDANDO_CLIENTE | EM_PROGRESSO, RESOLVIDO, CANCELADO |
| AGUARDANDO_TERCEIRO | EM_PROGRESSO, CANCELADO |
| RESOLVIDO | FECHADO, EM_PROGRESSO |
| FECHADO | EM_PROGRESSO |
| CANCELADO | — |

Nada fecha sozinho. Artigo: PUBLICADO e ARQUIVADO **só os escreveria** a edição, que não tem ecrã. Equipa ATIVA/INATIVA e estado do membro: sem efeito.

## 3. Lançamentos

**Não lança nada.**

## 4. Numeração

Série `TICKET`, prefixo `TKT` (tenant-bootstrap.ts:170), anual, `UPDATE … FOR UPDATE … RETURNING` na transacção da criação: sem corridas nem lacunas. Sem série do ano: erro (não se cria sozinha). Número único por tenant (sch:727). Java: falta `Series.Tipo.TICKET` (e alargar o CHECK do tipo, V9/V12); `numerar` cria a série do ano, passa pelo Registo externo (`servidor.md:197`: entram todas as séries) e recusa datas anteriores à última.

## 5. Permissões e ecrãs

Java já semeia as 16 (V4__papeis_e_permissoes.sql:252-267).

| `tickets:` | ADMIN/GESTOR/OPERADOR | FINANCEIRO/LEITURA |
|---|---|---|
| ver, listar, base-conhecimento:listar | sim | sim |
| criar, editar, atribuir, comentar, transitar, avaliar, fechar (**nada a usa**) | sim | não |
| categoria:criar/editar, equipe:criar/editar, base-conhecimento:criar/editar | sim (OPERADOR incluído, rbac:491) | não |

Quem só consulta não pode abrir um ticket. As páginas só exigem `tickets:ver` (ecr/layout.tsx) e chamam os serviços directamente; `listar` só protege acções que nenhum ecrã chama.

Menu: Dashboard, Tickets, Base de Conhecimento. Ecrãs: painel (4 KPIs e atalhos); lista (KPIs, filtros estado/prioridade/tipo, pesquisa número ou título); caixa de entrada, meus, urgentes, resolvidos; detalhe (descrição, actividades, avaliação, mudar estado, cancelar com motivo, atribuir, comentar); novo; editar; categorias (listar e criar, **sem editar**); base (listar, ler, criar, **sem editar nem publicar**); relatórios.

Sem ecrã: equipas, `atualizarCategoria`, `atualizarArtigo`, votos, visualizações.

## 6. Dependências

- Núcleo/identidade: lista de utilizadores activos (id, nome) para atribuir. No gespro lê a tabela `User` (ts:480-494). No Java `tickets` só vê `contratos` e `nucleo`, e `/utilizadores` exige `admin:ver_utilizadores`: **falta uma interface em `contratos`, publicada pela identidade** (só há `UtilizadoresActivos.contar()`).
- Núcleo: `Clientes.obter` (se Q1 = sim), `Series`, `Auditoria`, `Maputo.FUSO`.
- Transporte/Activos: `origemTipo/Id` só o seed o usa; nada a publicar.
- Analytics: precisará de uma consulta publicada (abertos, em atraso).
- **Canais:** só a interface interna. Não há portal, entrada por e-mail, API pública nem envio de avisos; o «cliente» nunca entra. No desktop sobra um registo interno de pedidos: quem atende abre o ticket em nome de quem telefona ou aparece, atribui, segue o prazo e guarda o historial. Serve também para avarias da casa.
- **Anexos:** não existem (o enum `ANEXO` e `BaseConhecimento.anexos` nunca são escritos). Se se quiserem, é funcionalidade nova: `Ficheiros` + SHA-256, e as cópias só levam à parte o que `DocumentosGuardados` devolve, hoje só os PDF da Faturação (Copiador recebe **um** implementador): teria de passar a vários, senão o restauro perde os anexos.

## 7. Defeitos do gespro

| # | Defeito | Prova | Consequência | Recomendação |
|---|---|---|---|---|
| D-01 | Incumprimento de SLA desaparece ao resolver | ts:61,338-342 | não há como medir cumprimento | K-12 |
| D-02 | Transições, comentário e avaliação lêem fora da transacção, sem tranca | ts:299-347,412-437,450-475 | cancelar e resolver em simultâneo: ganha o último, CANCELADO ressuscita | `FOR UPDATE` |
| D-03 | `dataPrimeiraResposta` marcada por nota interna ou pelo próprio solicitante | ts:431-437 | tempo de resposta sem significado | K-19 |
| D-04 | Reabertura mantém resolução, fecho e avaliação; não se pode voltar a avaliar | ts:324-342,463 | datas falsas | K-16 |
| D-05 | Reatribuir pelo ecrã apaga a equipa | ts:388; ecr/_components/ticket-gestao.tsx | perda de dados | N equipas |
| D-06 | Relatórios calculados sobre as últimas 200 linhas de cada consulta; taxa de resolução ignora FECHADO | ecr/relatorios/page.tsx:30-56 | números errados acima de 200 | `count` |
| D-07 | «Caixa de entrada» diz «por atribuir» e mostra todos os ABERTO; «Urgentes» inclui fechados e cancelados; ambos e «resolvidos» cortam em 50/25 | ecr/caixa-entrada, urgentes, resolvidos | listas enganadoras | filtros certos, paginação |
| D-08 | Datas do detalhe sem `timeZone` num servidor em UTC | ecr/[id]/page.tsx:66,353,372; lib/format-date.ts | 2 horas a menos | dia de Maputo |
| D-09 | Artigos ficam RASCUNHO para sempre; votos, vistas e `ativa` da categoria sem chamador | ts:659-728 | campos mortos | Q3 |
| D-10 | Equipa: o serviço ignora `membros`; horário e dias não entram no SLA; contadores do membro só o seed os calcula | ts:579-592; val:191; demo-operacoes.ts | promessa vazia | N |
| D-11 | Categorias iniciais só no seed de demonstração (Hardware 120/1440, Software 240/2880, Rede 60/480, Acesso 120/1440, Transporte 60/480) | prisma/seed/operacoes.ts:15-62; seed/index.ts:110 | instalação nova sem categorias | começar vazio |
| D-12 | Actividade mostra o JSON `{"de":…,"para":…}` cru; `observacoes` grava-se e não se mostra no detalhe | ts:354; ecr/[id]/page.tsx:76-77 | ruído | N `detalhes` visível; N observações |

## 8. O que já existe no Java e o que falta

Existe: módulo vazio `mz.gestpro.tickets`, código de licença, permissões, `Series`, `Clientes`, `Ficheiros`, `Auditoria`, `Maputo`. Falta: todo o módulo, o tipo de série e a interface de nomes de utilizadores (§6).

## 9. Proposta

Tabelas (4): `ticket_categoria`, `ticket`, `ticket_actividade` (só se acrescenta), `ticket_artigo`.
`ticket`: numero único, série, título, descrição, tipo, prioridade, categoria, estado, solicitante (utilizador + nome), cliente opcional, contacto (nome, telefone, e-mail opcionais), agente (id + nome), min_resposta, min_resolucao, limite_resposta, limite_resolucao, aberto_em, respondido_em, resolvido_em, fechado_em, nota, comentário, avaliado_em/por. Instantes `timestamptz`; sem coluna de atraso.

Operações (~15): tickets C listar (com contagens)/obter, **M** criar (numera), E editar/atribuir/mudar estado/comentar/avaliar, C agentes; categorias C/E criar/E alterar; artigos C listar/C obter/E criar/E alterar. Consequência de M: com o relógio atrasado não se abrem tickets. Em Leitura não se comenta nem se fecha.
Trancas: linha do ticket em toda a escrita; na criação, todas as verificações, depois `Series.numerar`, depois os `insert`.

Cenário de paridade (sem diário nem hashes: números, prazos, estados). Horas de Maputo:

| Passo | Entrada | Esperado |
|---|---|---|
| 1 | NORMAL sem categoria, 01/01/2027 16:00 | TKT/2027/000001; resposta 01/01 20:00; resolução 03/01 16:00 |
| 2 | URGENTE, mesma hora | 000002; 17:00; 02/01 00:00 |
| 3 | BAIXA na categoria Rede (60/480) | 000003; 17:00; 02/01 00:00 |
| 4 | 1: ABERTO→EM_PROGRESSO sem agente | recusa `TICKET_SEM_AGENTE` |
| 5 | 1: atribuído, progresso, AGUARDANDO_CLIENTE, visto a 03/01 16:01 | em atraso (sem pausa) |
| 6 | 1: visto a 03/01 16:00 em ponto | não está em atraso (`>` estrito) |
| 7 | 2: resolvido a 02/01 01:00 | `tempoResolucaoMin` 540; gespro: sem atraso; Java: prazo não cumprido (D) |
| 8 | 2: fechar, avaliar 5, avaliar 4 | 2.ª recusada `TICKET_JA_AVALIADO` |
| 9 | 2: reabrir | gespro mantém `dataResolucao`; Java limpa (D) |
| 10 | 3: CANCELADO→EM_PROGRESSO | recusada |

## 10. Dúvidas

| # | Pergunta | Recomendação | O que muda | Custo de desfazer |
|---|---|---|---|---|
| Q1 | O ticket liga-se a um cliente? | Sim, opcional, com contacto em texto; o solicitante continua a ser o utilizador que regista (é quem avalia; a avaliação passa a ser dele, não do cliente) | 4 colunas (D) | Baixo a acrescentar; perde-se o histórico por cliente enquanto não houver |
| Q2 | SLA em horas úteis, com pausa à espera do cliente? | Não: horas corridas e sem pausa, como o gespro, e dizê-lo no ecrã. Mostrar o atraso de resposta (`limite_resposta` sem resposta pública) | horas úteis pedem calendário e feriados | Médio: prazos já gravados ficam pela regra antiga |
| Q3 | Base de conhecimento entra? | Sim, mínima: criar, editar, arquivar, pesquisar; sem publicação, votos, vistas nem visibilidade (não há quem esteja de fora) | 1 tabela, 4 operações, diferença | Baixo |
| Q4 | Anexos? | Não na primeira versão do módulo | senão: tabela, envio, limites e cópias (§6) | Baixo acrescentar depois |
| Q5 | Número pela série do Núcleo ou sequência própria? | Série (mesmo número que o gespro, regra única). Aceitar que um registo de séries indisponível também trava tickets | tipo de série novo | Médio: números já dados |
| Q6 | Avaliação fica, se o cliente nunca entra? | Manter (barata e testada) ou cortar se ninguém a quiser; não a apresentar como satisfação do cliente | 1 operação | Baixo |

**Difícil de desfazer:** nada de grave; Q2 e Q5. **Riscos:** vender «suporte ao cliente» sem canal de entrada, aviso ou e-mail; «SLA» em horas corridas conta noites e fins-de-semana (um URGENTE aberto sexta às 16:00 vence à meia-noite).

## 11. Estimativa (Compras = 1,0)

Linhas de serviço ~450 úteis de 737 contra 2280 (0,2); tabelas 4 contra 17 (0,24); operações ~15 contra 30 (0,5); grupos de ecrãs 3 (tickets, categorias, base) contra 7 (0,43); lançamentos 0; peças novas: tipo de série e interface de nomes de utilizadores (pequenas). **0,25** (sem base de conhecimento 0,2). Anexos somariam ~0,1 (suposição).

## 12. Lido e suposto

Inteiros: `ts`, `int`, `val`, `act`, `_helpers.ts`, páginas de `ecr` (painel, lista, meus, urgentes, resolvidos, caixa de entrada, detalhe, editar, novo, relatórios, base, categorias) e componentes de acções e gestão; modelos do esquema.
Em parte: rbac, seeds (operacoes, demo-operacoes), faturacao.service (numeração), analytics.service, paginate, formulário de categoria; Java (`Modulo`, `Series`, `Clientes`, `Ficheiros`, `DocumentosGuardados`, `Operacao`, V4).
Só pesquisados ou pelos títulos: I169, I173, U173, SLA, NUM, e2e/52, ADR (nenhum trata o domínio; ADR-0003 só a numeração), servidor.md, Copiador.
Não abertos: `tickets-table.tsx`, `types/ticket.ts`.
Suposições: servidor do gespro em UTC (dito em lib/format-date.ts); papéis LEITURA no Java iguais aos do gespro (não listei as linhas); estimativa de anexos. Os defeitos vêm de leitura, não de execução.

## 13. Conferido pelo orquestrador
Lido no código: K-02 a K-05, K-08, K-12 a K-16, K-19, D-01 a D-04 e a tabela de prazos. Prazos do cenário do §9 refeitos e certos.
