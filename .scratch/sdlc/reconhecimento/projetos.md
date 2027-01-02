# PROJETOS: regras do gespro (commit 4362766)

Referências (em `apps/erp/src`): `ps` = server/services/pessoas-projetos/projetos.service.ts · `int` = projetos.interface.ts · `risco`, `qual`, `com`, `conf` = risco/qualidade/comunicacao/configuracao-projeto.service.ts · `val` = lib/validations/projetos.ts · `act` = server/actions/projetos.actions.ts · `sch` = prisma/schema/pessoas-projetos.prisma · `ecr` = app/(dashboard)/projetos · `rbac` = prisma/seed/rbac.ts.
Testes: `TU` services/…/__tests__/projetos.service.test · `TRQ` …/riscos-qualidade.test · `I167` test/integration/projectos-transicoes-167 · `I168` projectos-configuracoes-168 · `I172` projecto-codigo-duplicado-172.
Destino: **P** portar · **D** diferença esperada · **N** não portar. Java: cópia c103b99. Não compilei nem corri nada: tudo vem de leitura.

## 0. Âmbito e tamanho

- `ps` 1118, `int` 262, `risco` 220, `qual` 129, `com` 100 (actas), `conf` 95 = 1662 de serviço sem a interface; `ecr` 7421 linhas.
- 16 tabelas: Equipa, MembroEquipa, Projeto, ProjetoEquipa, TarefaProjeto, ComentarioTarefa, AnexoTarefa, Timesheet, Marco, OrcamentoProjeto, CategoriaOrcamento, ItemOrcamento, RiscoProjeto, RegistoQualidade, ComunicacaoProjeto, ConfiguracaoProjeto.
- Tudo é de PROJETOS (análise:198). `Cliente` é do Núcleo; `Colaborador` é do RH; o responsável e o gerente são utilizadores.
- **O módulo não factura, não lança, não mexe em stock nem em caixa, e não calcula custo.** `git grep` de projecto em services/compras e services/financas não encontra nenhuma ligação. `faturavel` só se grava e mostra (ps:538).
- **ADR-0043 a 0048 (orçamental, financiamentos, imputação analítica) são só papel**: «Proposto», sem `orcamental.prisma`, serviço, `Financiador` ou `ImputacaoPartida` (há ainda `.kiro/specs/24-contabilidade-orcamental`). ADR-0025 (separar o domínio) também está «Proposto» e não aplicado.
- Deixar de fora: ADR-0043–0048, equipas/membros, comentários e anexos (tabelas sem nenhum código), dependências entre tarefas, configuração de tipos de tarefa, progresso gravado. Riscos, qualidade e actas: simples, mas separáveis para uma 2.ª fatia.

**Resposta curta ao dinheiro:** há dois «orçamentos» digitados à mão (`Projeto.orcamentoPlanejado` e versões de `OrcamentoProjeto`) e **nenhum custo real**: `totalUtilizado`, `valorUtilizado` não têm escritor (sch:986,1007) e o relatório mostra sempre desvio **-100,0%** quando há orçamento.

## 1. Regras

### 1.1 Projectos

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| J-01 | Código escrito à mão (1–20), único; repetido = `PROJECTO_CODIGO_DUPLICADO`, também em corrida | val:65; ps:148-191; sch:834 | I172:147,160 | P |
| J-02 | Nasce PLANEAMENTO; prioridade MEDIA; `dataFimPrevista ≥ dataInicio` só na criação | ps:177; val:83-86 | sem teste | P; D: validar também ao editar |
| J-03 | Editar recusa só ARQUIVADO (CONCLUIDO e CANCELADO editam-se no servidor; o ecrã esconde o botão no CANCELADO). `clienteId`, `tipo`, `dataInicio` são aceites e ignorados | ps:194-219; ecr/lista/[id]/page.tsx `podeEditar` | sem teste | D: recusar nos três estados finais |
| J-04 | Concluir grava `dataFimReal = agora`; não olha a tarefas (a interface promete que olha) | ps:221-236; int:114 | I167:232 | P sem a promessa; avisar de tarefas abertas |
| J-05 | `clienteId` e `gerenteId` não são validados; o formulário nem os pede | ps:171,179 | sem teste | D: validar ou não ter gerente |
| J-06 | `orcamentoPlanejado` ≥ 0, sem limite de casas (a base arredonda a 2); `horasEstimadas` inteiro > 0 | val; sch:799-830 | sem teste | D: recusar >2 casas |
| J-07 | `progresso` do projecto nasce 0 e **nada o escreve** (só o seed); mostra-se na lista, detalhe, cronograma e gráfico | sch:813; seed/pessoas-projetos.ts:296 | sem teste | D: N a coluna; calcular na leitura (Q4) |

### 1.2 Tarefas e kanban

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| J-08 | Código à mão, único em toda a empresa (não por projecto); repetido dá erro interno | sch:892; ps:344-366 | sem teste | D: erro no campo |
| J-09 | Projecto tem de existir; o estado do projecto não é olhado | ps:69-75,320 | I167:293 | D: recusar em projecto final |
| J-10 | Prazo obrigatório; nasce A_FAZER; `criadoPorId` = utilizador | val:105-121; ps:344-368 | I167:283 | P; prazo opcional (Q6) |
| J-11 | Posição é **texto** decimal: fim = `midpoint(última, última+1)`, em vírgula flutuante; a «última» é a maior **como texto** e só da coluna A_FAZER; o kanban ordena como texto | ps:42-61,334-342,465; sch:866 | TU:17-130 (só a função) | D: inteiro ou `numeric`, reordenar com o projecto trancado |
| J-12 | Arrastar: a janela calcula a posição e o servidor grava o que vier; muda de estado pela tabela da §2, mas **sem** `dataFimReal` nem `progresso=100` | ps:441-460; ecr/…/kanban-board.tsx:14,93-101 | sem teste | D: um só caminho de transição; o cliente envia «antes de X» |
| J-13 | Transitar (sem chamador no ecrã) para CONCLUIDA grava `dataFimReal` e `progresso=100` | ps:418-434; `transitarStatusTarefaAction` 0 usos | TU:188-215 | P |
| J-14 | `tarefaPaiId` e `dependencias` (lista de ids) aceites na criação **sem validar**: id qualquer, outro projecto, a própria, ciclos. Sem ecrã que os preencha; o Gantt declara as dependências e não as desenha. **Não há caminho crítico nem detecção de ciclos** | val:118; ps:359-361; ecr/cronograma/_components/gantt-chart.tsx:24 | sem teste | N (Q5) |
| J-15 | Editar tarefa ignora em silêncio `tipo`, `tarefaPaiId`, `dependencias`; aceita qualquer estado | val:123; ps:396-416 | I167:306 | D: editar só fora dos finais |
| J-16 | `dataInicio` da tarefa não tem escritor (a interface promete gravá-la à saída de A_FAZER) | sch:867; ps:418-434 | sem teste | D: gravar ou não ter |
| J-17 | `responsavelId` sem validação; o formulário não o pede, nem `horasEstimadas` nem `tipo` | ps:357; ecr/tarefas/_components/tarefa-form.tsx:92-110 | sem teste | D: ecrã com responsável e horas |

### 1.3 Registo de horas (timesheet)

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| J-18 | `duração = (horaFim − horaInicio)/3 600 000` em vírgula flutuante, > 0, gravada em Decimal(9,6) (máx. 999,999999 h) | ps:512-517; val:171; sch:940 | I167, I168 | D: guardar **minutos inteiros**; máx. 24 h (1440) |
| J-19 | Sem máximo diário, **sem verificação de sobreposição** (a interface promete `SOBREPOSICAO_HORARIO`), datas futuras aceites, `horaInicio` pode ser de outro dia que `data` | int:197; ps:510-549 | sem teste | D: recusar sobreposição e >24 h/dia (Q3) |
| J-20 | Não se verifica o estado do projecto, que a tarefa seja do projecto, nem o estado do colaborador (o ecrã só lista ACTIVO) | ps:526-541,1070-1084 | sem teste | D: verificar os três |
| J-21 | Quem regista escolhe **qualquer** colaborador; não se liga ao utilizador | val:160-170; ecr/timesheet/novo | sem teste | D (Q1) |
| J-22 | Política por projecto: MANUAL (omissão) ou AUTOMATICA (nasce aprovado, sem aprovador, e soma à tarefa na mesma transacção). Mudar não é retroactivo | ps:299-305,519-547; conf:46-70 | I168:217-294 | P |
| J-23 | Aprovar: recusa aprovado ou rejeitado; grava aprovador e data; depois, **fora de transacção**, soma à tarefa. Pode-se aprovar as próprias horas | ps:551-574 | I167:356 | P com tranca e numa transacção; Q7 |
| J-24 | Rejeitar: motivo obrigatório (1–500); terminal; não há editar nem apagar registo | val:202-205; ps:582-594 | I167:374-453 | P |
| J-25 | `horasTrabalhadas` da tarefa (Int) soma `Math.round(duração)` por registo: 20 min = 0, 30 min = 1 | ps:307-316; sch:871 | I167:356, I168:241 (valores inteiros) | D: somar minutos na leitura; sem contador |
| J-26 | O ecrã de novo registo **não tem campo de tarefa**: pelo ecrã, `horasTrabalhadas` nunca sai de 0 | ecr/timesheet/novo/_components/novo-timesheet-form.tsx:26-36,83-92 | sem teste | D: campo tarefa |
| J-27 | Totais (relatório, KPI, Analytics) somam **todos** os registos, incluindo pendentes e rejeitados | ps:281,865,914; services/plataforma/analytics.service.ts:324 | sem teste | D: só aprovados; pendentes à parte |
| J-28 | Data proposta é o dia **UTC**; as horas montam-se com o fuso do navegador | novo-timesheet-form.tsx:61,77-81 | sem teste | D: `date` + `time`, dia de Maputo |

### 1.4 Marcos, orçamento, riscos, qualidade, actas

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| J-29 | Marco nasce PENDENTE; concluir grava `dataReal` e 100. ATRASADO é manual e PENDENTE não passa directo a CONCLUIDO. Sem botão de transição | ps:624-659; int:64-69 | I167:472 | D: atrasado calculado; PENDENTE→CONCLUIDO |
| J-30 | «Atrasado»/«Com atraso» = data (00:00 UTC) < agora: conta desde as 02:00 do próprio dia. O KPI de marcos conta o **estado** ATRASADO e o relatório conta a data | ps:884-887,961-970; ecr/cronograma/page.tsx:28 | sem teste | D: atrasado se dia < hoje em Maputo |
| J-31 | Orçamento: versão = máx+1 sem unicidade nem tranca; total = Σ `valorPlanejado` das categorias em vírgula flutuante; `item.valorTotal = quantidade × valorUnitario` (float). Itens não têm de somar o valor da categoria; `quantidade` arredonda-se a 2 depois do produto | ps:665-722; val:213-233; sch:979-1030 | sem teste | D: `BigDecimal`, linha única, ≤2 casas, meio para cima |
| J-32 | `criar` orçamento não verifica o projecto (só a FK) nem o seu estado | ps:666-690 | sem teste | D |
| J-33 | Aprovar grava quem e quando; APROVADO é final; várias versões podem ficar aprovadas; sem botão | ps:725-741; int:74-79 | TU:257-275 | D: aprovar substitui a anterior |
| J-34 | Relatório: planeado = `projeto.orcamentoPlanejado ?? ` total da maior versão aprovada (o campo do projecto ganha); utilizado = `totalUtilizado` (sempre 0) | ps:870-896; ecr/relatorios/page.tsx | sem teste | D: uma só fonte; tirar «utilizado» e desvio (Q2) |
| J-35 | Severidade do risco = probabilidade (1–4) × impacto (1–4), recalculada ao editar; ≤2 BAIXO, ≤6 MEDIO, ≤12 ALTO, >12 CRITICO. O KPI «Críticos» usa **≥12** e conta fechados | risco:53-58,74,108,215 | TRQ:16-90 | P; D: crítico >12 e só abertos |
| J-36 | Risco FECHADO e registo de qualidade FECHADA não se editam | risco:101; qual:49 | sem teste | P |
| J-37 | Qualidade: `tarefaId`/`marcoId` não se verificam | qual:19-40 | sem teste | D |
| J-38 | Acta (reunião, decisão…): projecto, tipo, data, ≥1 participante em texto livre, resumo ≤10 000; só se cria e lê. `deletedAt` não tem escritor | com:21-40; val:311-318; sch ComunicacaoProjeto | sem teste | P; sem `deletedAt` |

## 2. Estados

| Entidade | Mapa (int:33-79; lib/state-machines.ts:179-192) | Escrito por algum ecrã |
|---|---|---|
| Projecto | PLANEAMENTO→EM_ANDAMENTO\|CANCELADO; EM_ANDAMENTO→PAUSADO\|CONCLUIDO\|CANCELADO; PAUSADO→EM_ANDAMENTO\|CANCELADO; CONCLUIDO\|CANCELADO→ARQUIVADO | todos |
| Tarefa | A_FAZER→EM_PROGRESSO\|CANCELADA; EM_PROGRESSO→EM_REVISAO\|BLOQUEADA\|CONCLUIDA\|CANCELADA; EM_REVISAO→EM_PROGRESSO\|CONCLUIDA\|CANCELADA; BLOQUEADA→A_FAZER\|EM_PROGRESSO\|CANCELADA | só pelo kanban, sem coluna CANCELADA: **ninguém cancela** |
| Marco | PENDENTE→EM_ANDAMENTO\|ATRASADO; EM_ANDAMENTO→CONCLUIDO\|ATRASADO; ATRASADO→CONCLUIDO | só PENDENTE |
| Orçamento | RASCUNHO→REVISAO\|APROVADO; REVISAO→RASCUNHO\|APROVADO\|REJEITADO; REJEITADO→RASCUNHO | só RASCUNHO |
| Risco | IDENTIFICADO→EM_MITIGACAO\|FECHADO\|MATERIALIZADO; EM_MITIGACAO→FECHADO\|MATERIALIZADO\|IDENTIFICADO; MATERIALIZADO→EM_MITIGACAO\|FECHADO | só IDENTIFICADO |
| Qualidade | ABERTA→EM_ANALISE\|FECHADA; EM_ANALISE→RESOLVIDA\|FECHADA; RESOLVIDA→FECHADA | só ABERTA |
| Registo de horas | pendente (`aprovado=false`, sem motivo)→aprovado \| rejeitado; finais | todos |
| Membro de equipa | ATIVO, INATIVO, FERIAS, LICENCA, sem transições | ninguém (sem ecrã) |

Todas as transições lêem o estado e gravam sem tranca nem condição no `update`.

## 3. Lançamentos

**Não lança nada.** Nem diário, nem conta, nem estorno. Não há ligação a factura, compra, despesa, folha de salários ou caixa.

## 4. Numeração

Nenhuma série. Códigos de projecto (J-01) e tarefa (J-08) escritos à mão; versão do orçamento = máx+1 por projecto (J-31). Nenhuma operação é M.

## 5. Permissões e ecrãs

`rbac`:280-312; já semeadas no Java (V4__papeis_e_permissoes.sql; OPERADOR nas linhas 1129-1140).

| Permissão `projetos:` | ADMIN/GESTOR | OPERADOR | FINANCEIRO/LEITURA |
|---|---|---|---|
| ver, read, tarefas:read, timesheets:read, riscos/qualidade/comunicacoes/config/relatorios:read | sim | sim | sim |
| tarefas:create, tarefas:update, timesheets:create | sim | sim | não |
| create, update, timesheets:aprovar, marcos:*, orcamentos:*, equipas:*, riscos/qualidade:create\|update, comunicacoes:create, config:update | sim | não | não |
| criar, editar, fechar, alocar_recursos, config:read, relatorios:read (**nenhum código as usa**) | sim | só config:read e relatorios:read | só config:read e relatorios:read |

As páginas chamam os serviços directamente e só guardam `projetos:ver` (ecr/layout.tsx; lib/permissoes-rotas.ts:39): as permissões finas de leitura não se aplicam aos ecrãs.

| Ecrãs | Mostram | Falta |
|---|---|---|
| lista, novo, [id], editar | estado, prioridade, prazo, orçamento, marcos; botões de transição | cliente, gerente |
| [id]/kanban, tarefas (lista, novo, [id], editar) | 5 colunas, arrastar | cancelar, responsável, horas estimadas |
| timesheet (lista, novo, [id]) | aprovar/rejeitar | tarefa |
| marcos, orçamento (lista, novo) | listas | transições; ver o detalhe do orçamento |
| cronograma | Gantt sem dependências | |
| equipa, equipa/nova | só cria a equipa | membros e associação a projecto |
| riscos (lista, matriz, novo, [id], editar), qualidade, comunicacoes | criar e ver | transições (risco, qualidade) |
| relatorios, configuracoes | KPIs, progresso (sempre 0), desvio; política de aprovação e tipos | |

Acções sem chamador (`git grep` fora de server/actions e testes): actualizarEquipa, adicionarMembroEquipa, transitarStatusTarefa/Marco/Orcamento/Risco/Qualidade, actualizarRegistoQualidade e as `listar*` de tarefas, horas, riscos, qualidade, comunicações.

## 6. Dependências

- **RH: obrigatória de facto, não declarada.** `Timesheet.colaboradorId` é obrigatório com FK para `Colaborador` (sch:931-960) e o módulo exige só NUCLEO (lib/modulos.ts:276-284; Modulo.java:20). Sem RH licenciado não há como criar colaboradores, logo não há horas. No Java `projetos` só pode depender de `contratos` e `nucleo` (projetos/package-info.java). → Q1.
- Núcleo, lê: cliente (`nucleo.Clientes.obter` existe); utilizadores para gerente, responsável e aprovador: **falta** uma consulta publicada de nomes (`Utilizadores` está em `identidade`, fora do que o módulo pode ver). Propor contrato em `contratos`, implementado por `identidade`.
- Quem lê Projectos: Analytics (projectos em curso e horas do mês, analytics.service.ts:323-335, mês no fuso do servidor) → publicar essas duas consultas. Ativos fixos tem `projetoId` opcional (inventario/ativos.service.ts:257): deixar de fora até haver pedido (Ativos não depende de Projectos).
- Compras, Faturação, Tesouraria, Caixa: nenhuma, nos dois sentidos.

## 7. Defeitos do gespro

| # | Defeito | Prova | Consequência | Recomendação |
|---|---|---|---|---|
| D-01 | «Utilizado» e desvio sem escritor | sch:986,1007; ps:895 | Relatório diz -100,0% e «0 gasto» a um projecto que gastou | J-34 |
| D-02 | Horas da tarefa arredondadas registo a registo | ps:315 | 3×20 min = 0 h; 2×30 min = 2 h | minutos na leitura |
| D-03 | Ecrã de horas sem tarefa | J-26 | horas da tarefa sempre 0 | campo tarefa |
| D-04 | Totais de horas incluem rejeitadas | J-27 | horas inflacionadas no relatório e no Analytics | só aprovadas |
| D-05 | Aprovar/rejeitar sem tranca: duas aprovações somam duas vezes; aprovar+rejeitar deixa aprovado com motivo; falha na soma perde as horas | ps:551-594 | contadores e estado errados | `FOR UPDATE`, uma transacção |
| D-06 | Posições do kanban como texto: com 0.5,1,…,9.5,10 em A_FAZER a «última» continua 9.5 e toda a tarefa seguinte recebe `10` | ps:334-342 | ordem errada a partir de ~10, posições repetidas a partir da 21.ª (suposição só na ordem exacta, que depende da collation) | inteiro |
| D-07 | Arrastar para Concluída não grava data nem 100% | ps:453-459 | tarefa concluída a 0% sem data | J-12 |
| D-08 | Progresso sem escritor | J-07 | gráfico e «progresso médio» sempre 0% | calcular |
| D-09 | Promessas da interface sem código: sobreposição, verba insuficiente, associar equipa, remover membro, comentar, concluir só com tarefas feitas | int:96-123,187-197,252-254 | quem lê a interface julga que há controlo | não portar; J-19 |
| D-10 | Funcionalidade sem ecrã: transições de marco, orçamento, risco e qualidade, membros de equipa, custo/hora | §2, §5; `MembroEquipa.custoHora` sem leitor | módulo parece completo e não é | ecrãs ou cortar |
| D-11 | Crítico: KPI ≥12, ecrã e teste >12 | risco:56,215 | 4×3 é «Alto» no detalhe e «Crítico» no KPI | J-35 |

## 8. O que já existe no Java e o que falta

Existe: módulo vazio `mz.gestpro.projetos`; licença (`PROJETOS`, análise:284); permissões; `nucleo.Clientes.obter`; `nucleo.Maputo.FUSO`; `Auditoria`; `@Operacao`.
Falta: tudo do módulo; no Núcleo, só a consulta de nomes de utilizadores (e, se o ecrã pedir cliente, uma pesquisa de clientes na API; suposição de que já existe). Nada de contabilidade.

## 9. Proposta

Tabelas, núcleo (7): `projecto` (código único, nome, cliente?, gerente?, datas `date`, orcamento numeric(18,2)?, horas_estimadas?, aprovacao_horas), `projecto_pessoa` (nome, utilizador?, activo; Q1), `tarefa` (projecto, código único no projecto (D), responsável?, prazo?, posicao int, minutos_estimados?), `registo_horas` (dia, inicio/fim `time`, minutos, pessoa, tarefa?, estado, decisor), `marco`, `orcamento_projecto` (unique projecto+versão), `orcamento_linha` (tipo, descrição, quantidade, preço, total). 2.ª fatia (3): `risco`, `registo_qualidade`, `acta`.

Operações (~27 + 11): projectos C listar/obter, E criar/editar/transitar; pessoas C listar, E criar/editar; tarefas C listar/obter, E criar/editar/mover; horas C listar/obter, E registar/aprovar/rejeitar; marcos C listar, E criar/editar/concluir; orçamento C listar/obter, E criar/transitar; C relatório. 2.ª fatia: riscos e qualidade (C listar/obter, E criar+editar/transitar), actas (C listar/obter, E criar). Nenhuma M.

Ordem das trancas: projecto → tarefa → registo_horas. Registar horas tranca também a pessoa antes de procurar sobreposições e somar o dia. Mover tarefa e criar versão de orçamento trancam o projecto. Sem séries nem diário.

Cenário (sem diário nem hashes; só valores e datas):

| Passo | Entrada | gespro | Java |
|---|---|---|---|
| um registo | 08:00–09:40 | 1,666667 h; tarefa +2 h | 100 min (1h40) |
| três registos de 20 min | | Σ 0,999999 h; tarefa 0 h | 60 min |
| dois de 30 min | | tarefa 2 h | 60 min |
| rejeitar um de 100 min | | totais continuam a contá-lo | sai do total |
| orçamento | categorias 1000,10 + 2000,20 + 0,30 | 3000,60 | 3000,60 |
| item | 3 × 1234,57 | 3703,71 | igual |
| item | 0,333 × 100 | qtd 0,33 e total 33,30 | recusado (>2 casas) |
| relatório | projecto 500 000, versão aprovada 3000,60 | planeado 500 000; usado 0; -100,0% | planeado; sem desvio |
| risco | ALTA × MUITO_ALTO | 12: «Alto» e conta como crítico | 12: Alto, não crítico |
| marco de 10/03/2027 visto a 10/03 às 08:00 | | atrasado | vence hoje |
| sobreposição | 08:00–10:00 e 09:00–11:00, mesma pessoa | aceites, 4 h | 2.º recusado |
| 21 tarefas seguidas | | 20.ª e 21.ª com posição `10` | posições distintas |
| custo (só se Q2=sim) | 3 × 20 min a 250,00/h | não existe | 250,00 (arredondar o total, não cada registo, que daria 249,99) |

## 10. Dúvidas

| # | Pergunta | Recomendação | O que muda | Custo de desfazer |
|---|---|---|---|---|
| Q1 | De quem são as horas, sem RH obrigatório? | `projecto_pessoa` própria (nome + utilizador opcional). Quem não aprova só regista as suas; RH poderá ligar-se depois por interface definida em Projectos. Alternativas: só utilizadores (exclui quem não tem conta) ou tornar RH dependência (muda o catálogo vendido) | tabela, 3 operações | **Alto** (FK em todas as horas) |
| Q2 | Há custo real? | Não na primeira versão: mostrar horas e orçamento, sem «utilizado». Custo de mão de obra depois = minutos aprovados × custo/hora congelado na aprovação; despesas e compras por projecto são funcionalidade nova | +colunas; Compras teria de guardar o projecto | Médio: sem congelar a taxa não se reconstrói o passado |
| Q3 | Sobreposição e limite diário de horas: recusar? | Sim: recusar sobreposição da mesma pessoa, >24 h/dia e dia futuro | diferença do gespro | Baixo |
| Q4 | Progresso? | Calculado: tarefas concluídas / não canceladas, inteiro meio para cima; sem tarefas, «—» | nenhuma coluna | Baixo |
| Q5 | Dependências, subtarefas, caminho crítico? | Fora. Se vierem: tabela de ligação e recusa de ciclos | tabela, Gantt | Baixo |
| Q6 | Prazo da tarefa obrigatório? | Opcional (suposição sobre o uso; o gespro exige) | formulário | Baixo |
| Q7 | Aprovar as próprias horas? | Permitir (empresas pequenas), com registo na auditoria | nenhuma | Baixo |
| Q8 | Riscos, qualidade e actas na primeira entrega? | 2.ª fatia | -3 tabelas, -11 operações | Baixo |
| Q9 | Equipas? | Não portar: nunca chegam a ter membros pelo ecrã | -3 tabelas | Baixo |

**Difícil de desfazer:** Q1; guardar minutos e dia civil desde o início; Q2 se se quiser custo histórico. **Riscos:** o cliente comprar «Projectos» à espera de custos ou facturação de horas (o catálogo promete «orçamentos de projecto», não execução); se o ADR-0043 avançar no gespro, substitui o orçamento actual (ADR-0043 §5) e pede fronteira com a Contabilidade.

## 11. Estimativa (Compras = 1,0)

- Serviço a portar: ~900 linhas do núcleo de 2280 (0,4); ~1300 com a 2.ª fatia (0,55). É quase todo CRUD.
- Tabelas 7 (0,4) ou 10 (0,6) contra 17. Operações ~27 (0,9) ou ~38 (1,25) contra 30, simples. Ecrãs 6 grupos (0,85) ou 9 (1,3) contra 7, com kanban e Gantt mais caros.
- Lançamentos 0. Peças novas no Núcleo: 1 pequena (nomes de utilizadores).
- Pesando serviço e lançamentos, onde está o grosso de Compras: **0,45 o núcleo; 0,55 com riscos, qualidade e actas.** Sem custos nem facturação de horas (custo de mão de obra: +0,1, suposição).

## 12. Lido e suposto

Inteiros: `ps`, `int`, `val`, `act`, `risco`, `qual`, `com`, `conf`, modelos do esquema de Projectos, detalhe do projecto, relatórios, kanban (página), permissões e composição de papéis do `rbac`.
Em parte: formulários de horas, orçamento, tarefa, equipa e projecto; kanban-board; gantt-chart; cronograma; timesheet/[id]; configurações; ADR-0025, 0043, 0044, 0047; I167, I168; projectos-documentos-servidor-175; analytics.service; Java (package-info, Modulo.java, Utilizadores.java, V4, GLOSSARY); rh.md.
Só pesquisados: TU, TRQ, I172, e2e/51, seeds, sidebar, ativos.service, análise.
Não abertos: tabelas `*-table.tsx`, matriz-risco, formulários de risco/qualidade/acta/marco, ADR-0045, 0046, 0048, `.kiro/specs/24`.
Suposições marcadas no texto. Os defeitos D-05 e D-06 vêm de leitura, não de execução.

## 13. Conferido pelo orquestrador
Lido no código: J-11, J-18, J-22, J-23, J-25, J-27, J-31, J-34, D-01, D-02, D-05 e o cálculo do desvio no ecrã de relatórios. `git grep` confirma que `totalUtilizado` e `valorUtilizado` só existem no esquema e na leitura, e que os ADR-0043 a 0048 não têm código em `apps/erp`. Valores do cenário do §9 refeitos.
