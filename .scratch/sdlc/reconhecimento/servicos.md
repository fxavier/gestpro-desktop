# SERVICOS: regras do gespro (commit 4362766)

Referências (em `apps/erp/src`): `ss` = server/services/compras/servico.service.ts · `val` = lib/validations/servicos.ts · `act` = server/actions/servicos.actions.ts · `sch` = prisma/schema/compras.prisma · `rbac` = prisma/seed/rbac.ts · `ecr` = app/(dashboard)/servicos.
Testes (test/integration): `I116` compras-valores-ignorados-116 · `I617` desconto-arredondamento-617 · `I705` kpis-agregados-705 · `T207` lib/validations/__tests__/taxa-iva-vendas-servicos-207.
Destino: **P** portar · **D** diferença esperada · **N** não portar. Java: cópia c103b99. Não corri nada.

## 0. Âmbito e tamanho

- `ss` 579, interface 294, codigo-unico.ts 22 (partilhado com fornecedor, Núcleo), `val` 332, `act` 178, `ecr` 3377 linhas (31 ficheiros).
- Tabelas que existem: `CategoriaServico` (sch:848), `Servico` (sch:867), `TecnicoServico` (sch:915), `AgendamentoServico` (sch:941), `AvaliacaoServico` (sch:985), `ContratoServico` (sch:1009).
- **Não existem pacotes.** O catálogo promete «contratos, agendamentos, pacotes e técnicos» (lib/modulos.ts:215-222); `/pacotes`, `/dashboard` e `/relatorios` só redireccionam para `/servicos/lista`.
- Tudo é do módulo SERVICOS (`Servico`, `ContratoServico`: análise:200); `Cliente` é do Núcleo, `Colaborador` do RH.
- Recomendo deixar de fora: avaliações e as médias, estatísticas desnormalizadas, técnicos como cadastro próprio completo (ver Q3), disponibilidade (dias/horas, preço mínimo/máximo, imagem), pacotes.

**Resposta curta ao que mexe em dinheiro: o módulo não factura, não lança, não mexe em stock nem em caixa.** Nenhum agendamento ou contrato chega a factura, automática ou manualmente: `git grep` de `servicoService|agendamentoServico|contratoServico` em apps/erp só encontra o próprio módulo, os ecrãs dele, testes, seeds e scripts de gate; nenhum dos 7 crons trata contratos. Quem quer cobrar escreve à mão uma factura na Faturação, com linha livre (`produtoId` opcional, lib/validations/faturacao.ts:71-72), sem qualquer ligação de volta.

## 1. Regras

### 1.1 Catálogo e categorias

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| S-01 | Serviço é **tabela própria**, sem relação com `Produto`; não entra em linhas de documento nem no POS | sch:867-912 | sem teste | D (Q1) |
| S-02 | Código do serviço e do contrato escrito à mão (1–50), único; repetido = `CODIGO_DUPLICADO` | val:86,298; codigo-unico.ts:12-21; ss:246,469 | I116:210,230 | P |
| S-03 | Código do serviço não se edita | val:122-146 | sem teste | P |
| S-04 | `preco` > 0; coluna Decimal(18,2), mas o esquema aceita mais casas (a base arredonda em silêncio) | val:59,91; sch:875 | sem teste | D: recusar >2 casas |
| S-05 | `taxaIva` só 0 ou 0,16, obrigatória, sem valor por omissão na validação; sem motivo de isenção | val:96,225 | T207 | D: usar a tabela de taxas com vigência (inclui 5%) |
| S-06 | Preço com IVA = `arredondarLinha(preco, taxa)`: base e IVA a 2 casas, meio para cima | ss:151-152; lib/vendas-totais.ts:38,45-51 | I617:154 | P |
| S-07 | `precoMinimo ≤ precoMaximo` só na criação; nunca se compara com `preco` nem com o preço agendado | val:110-113 | sem teste | N |
| S-08 | Arquivar = `ativo=false, disponivel=false`; sem reactivação no ecrã, sem olhar a agendamentos ou contratos | ss:308-312; ecr/_components/servico-acoes.tsx | sem teste | P |
| S-09 | Categoria: nome (1–100) único, cor `#RRGGBB`, ordem; listadas por `ordem`, `nome`; não se apagam | val:65-75; ss:217-223 | sem teste | P (nome e ordem) |
| S-10 | Duração em minutos, inteiro > 0; dias e horas de disponibilidade são informação que nada valida | val:94,104-106 | sem teste | P duração; N resto |

### 1.2 Agendamentos

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| S-11 | Código `AGD-%05d` = nº de agendamentos + 1, contado fora de transacção | ss:130-133,352 | sem teste | D: série ou sequência trancada |
| S-12 | Preço, desconto (valor, não %) e IVA são os do formulário; o ecrã só pré-preenche o **preço** do catálogo; o IVA nasce a 16% seja qual for o serviço | ss:355-360; ecr/agendamentos/novo (defaultValues, onChange do serviço) | I116:247 | P, mas pré-preencher também o IVA |
| S-13 | `total = (preco − desconto) × (1 + taxa)`, 2 casas meio para cima (omissão do Decimal). Subtotal e IVA não se guardam | ss:357-360 | I116:247 | D: calcular como a linha de factura |
| S-14 | Nada impede desconto > preço (total negativo) | val:224; ss:357 | sem teste | D: recusar (`DESCONTO_EXCEDE_A_LINHA`) |
| S-15 | Nada verifica: conflito de técnico ou hora, `horaFim > horaInicio`, data passada, serviço activo, cliente ou técnico existente. Do serviço só confirma que existe | ss:351-370; val:204-227 | sem teste | D: ver Q4 |
| S-16 | Dia e hora separados: `dataAgendamento` (DateTime) + `horaInicio`/`horaFim` texto `HH:MM`, sem fuso. O ecrã envia `new Date('AAAA-MM-DD')` (00:00 UTC) e propõe o dia **UTC** | val:211-217; ecr/agendamentos/novo `hojeISO` | sem teste | D: `date` + `time`, dia de Maputo |
| S-17 | Nome, e-mail e telefone do cliente são cópia no agendamento; e-mail, telefone, local, endereço, cidade e província **obrigatórios** | val:206-222 | I116:247 | P cópia; D: e-mail e morada opcionais |
| S-18 | Transições validadas pela tabela da §2; ler e gravar sem tranca | ss:120-127,415-425 | e2e/63-agendamento-estados | P, com `FOR UPDATE` |
| S-19 | Concluir só grava estado e notas: não factura, não actualiza `totalVendas`, `faturamentoTotal`, `ultimaVenda` | ss:419-423 | e2e/63 | P |
| S-20 | Editar agendamento (técnico, data, horas, local, notas) existe sem ecrã; aceita qualquer estado; não recalcula | ss:372-377; val:231-246 | sem teste | P: só em PENDENTE/CONFIRMADO |

### 1.3 Contratos

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| S-21 | `dataFim > dataInicio` na criação; ≥1 serviço em `servicosIds` (lista de ids sem FK nem verificação); nasce ATIVO | val:296-311; ss:467-475; sch:1016 | I116:230 | P com tabela de ligação |
| S-22 | Um só valor, `valorMensal` > 0, qualquer que seja a periodicidade; **sem IVA** no contrato e sem dizer se o inclui; não deriva dos preços dos serviços | val:306; sch:1009-1033 | sem teste | P como informação (Q2) |
| S-23 | `periodicidade` (1/3/6/12 meses) só serve para o passo da renovação; não gera cobrança | ss:522-525 | sem teste | P |
| S-24 | Renovar: só ATIVO; `dataFim = dataFim.setMonth(+n)` (31/01 + 1 mês = 03/03); sem limite, sem histórico, sem idempotência; sem botão em ecrã nenhum | ss:517-529; act:173-178 | sem teste | D: `plusMonths` (28/02), registar a renovação |
| S-25 | `renovacaoAutomatica` só se grava e mostra: ninguém renova | git grep em apps/erp | sem teste | D: N o campo, ou renovar na leitura (Q5) |
| S-26 | Actualizar muda estado (qualquer → qualquer), datas e valor, sem repetir `dataFim > dataInicio`; sem ecrã | ss:477-482; val:315-322 | sem teste | D: transições da §2 |
| S-27 | «A expirar (N)»: ATIVO com `dataFim` < início do dia de Maputo de hoje + (N+1) dias; inclui já expirados; N=30 | ss:110-117; ecr/contratos/page.tsx | I705:602 | P |
| S-28 | `diasParaExpirar = floor((dataFim − agora)/24h)` e o ecrã diz «Expirado» se ≤ 0 | ss:569-570; ecr/contratos/[id]/page.tsx | sem teste | D: diferença entre dias civis; expirado só no dia seguinte |

### 1.4 Técnicos e avaliações

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| S-29 | Técnico: `colaboradorId` (texto sem FK, único), nome/e-mail/telefone copiados à mão, ≥1 especialidade, nível, custo/hora > 0 | val:171-179; sch:915-938 | sem teste | D (Q3) |
| S-30 | «Técnicos disponíveis» devolve todos os `disponivel`, sem olhar à hora; sem chamador | ss:340-347 | sem teste | N |
| S-31 | Avaliação: só de agendamento CONCLUIDO, nota 1–5, sem limite de uma por agendamento; média a 1 casa gravada no serviço, fora de transacção | ss:429-455; val:277-288 | sem teste | N (v. D-01) |

## 2. Estados

| Entidade | Transições reais | Notas |
|---|---|---|
| Agendamento | PENDENTE→CONFIRMADO\|CANCELADO; CONFIRMADO→EM_ANDAMENTO\|CANCELADO\|NAO_COMPARECEU; EM_ANDAMENTO→CONCLUIDO\|CANCELADO | lib/state-machines.ts:129-136; os três finais não saem |
| Contrato | nasce ATIVO (ss:471); qualquer dos 4 por `actualizarContrato` | ATIVO, PAUSADO, ENCERRADO, CANCELADO. **Nenhum ecrã escreve outro que ATIVO** (só o seed pausa); «expirado» não é estado |
| Serviço | `ativo`, `disponivel` (booleanos independentes) | |

Proposta para o contrato: ATIVO⇄PAUSADO; ATIVO\|PAUSADO→ENCERRADO\|CANCELADO; finais sem saída (suposição: não há regra no gespro).

## 3. Lançamentos

**Não lança nada.** Nenhuma chamada a contabilidade, caixa, stock, contas a receber ou numeração de documentos em `ss`.

## 4. Numeração

Serviço e contrato: código manual (S-02). Agendamento: `AGD-00001` sem ano, por contagem (S-11). Nenhum é documento fiscal; não usa séries.

## 5. Permissões e ecrãs

`rbac`:347-361; composição rbac:495-496. Java já as semeia (V4__papeis_e_permissoes.sql).

| Permissão `servicos:` | ADMIN/GESTOR | OPERADOR | FINANCEIRO/LEITURA |
|---|---|---|---|
| ver | sim | sim | sim |
| criar, editar, arquivar, agendamento:criar\|editar\|transitar | sim | sim | não |
| fechar (**nada a usa**) | sim | sim | não |
| avaliar, configurar (categorias), contrato:criar\|editar\|renovar, tecnicos:criar\|editar | sim | não | não |

Menu (components/layout/AppSidebar.tsx:74-76): Serviços, Agendamentos, Contratos. Guarda de página: só `servicos:ver` (ecr/layout.tsx); as acções verificam a permissão própria (act).

| Ecrãs | Mostram |
|---|---|
| lista, novo, [id], editar | KPIs (total, activos, disponíveis, Σ totalVendas), pesquisa e tipo; detalhe com preço c/ IVA; arquivar |
| categorias, novo, editar | nome, cor, nº de serviços, estado |
| agendamentos, novo, [id], concluir | lista por data com estado e técnico; botões das transições; notas de conclusão |
| contratos, novo, [id] | KPIs (total, activos, pausados, a expirar); detalhe com serviços incluídos; **sem renovar, pausar, encerrar nem editar** |

**Não há ecrã de técnicos nem campo de técnico no agendamento.** Sem ecrã: `actualizarTecnico`, `criarTecnico`, `actualizarAgendamento`, `registarAvaliacao`, `actualizarContrato`, `renovarContrato`.

## 6. Dependências

- Lê: clientes (Núcleo; só nos ecrãs, o serviço não valida). Escreve: nada fora das suas tabelas.
- RH: só `colaboradorId` solto. Java `SERVICOS` depende só de `NUCLEO` (contratos/Modulo.java:17; servicos/package-info.java), logo não pode ler o colaborador.
- Faturação: nenhuma, nos dois sentidos. Se o produto quiser «facturar este agendamento», a forma mais barata sem dependência no servidor é a janela abrir «nova factura» já preenchida (cliente, descrição, preço, desconto, IVA), só com FATURACAO activa. Guardar a ligação exigiria uma interface nova e a fronteira invertida (quem define é o módulo a que se reage).
- Agenda, alertas: nenhum. O aviso «contrato a expirar» só existe no seed (demo-operacoes.ts).

## 7. Defeitos do gespro

| # | Defeito | Prova | Consequência | Recomendação |
|---|---|---|---|---|
| D-01 | Média de avaliações soma `Decimal` com `+` (concatena texto): 4 e 5 dão `"045"/2 = 22,5`, que não cabe em Decimal(3,2); 4,5 e 4 dão 2,3 | ss:448-451; o seed confessa-o (demo-operacoes.ts, laço dos agendamentos) | 2.ª avaliação falha depois de já gravada, ou média errada | N |
| D-02 | Contrato nunca é cobrado: sem factura, sem periodicidade efectiva, sem registo de pagamento | §0 | dinheiro por facturar sem aviso | dizer no ecrã; Q2 |
| D-03 | `tecnicoId` lido de `a.tecnicoServicoId` (campo inexistente): sempre nulo; `tecnicoNome` nunca é escrito (o esquema Zod não o tem) | ss:186; val:204-227 | coluna «Técnico» sempre «—» | derivar o nome na leitura |
| D-04 | Sem verificação de conflitos nem de horas | ss:340-347,351-370 | marcação dupla | Q4 |
| D-05 | Contrato que acaba amanhã aparece «Expirado» (dataFim a 00:00 UTC) | ss:569-570 | aviso errado | S-28 |
| D-06 | Renovação transborda o fim do mês e repete-se a cada clique | ss:524-527 | data de fim errada | S-24 |
| D-07 | Código AGD por `count+1` | ss:130-133 | dois em simultâneo: erro interno | sequência |
| D-08 | `totalVendas`, `faturamentoTotal`, `ultimaVenda`, `agendamentosAtivos` só recebem 0; o comentário fala em «triggers» que as migrações não têm | sch:893-896,926; ss:248,317 | KPI «Total de Vendas» sempre 0 | N |
| D-09 | Filtros aceites e ignorados: técnico/cliente/datas (agendamentos), nível/especialidade (técnicos), preço/técnico (serviços), cliente/ordenação (contratos); a pesquisa de contratos não chega ao serviço | ss:275-279,329,389,485; ecr/contratos/page.tsx (`searchKey="termo"`) | ecrã mente | implementar só os que houver |
| D-10 | Serviços arquivados aparecem em «novo agendamento» e «novo contrato»; só os primeiros 100 | ecr/agendamentos/novo/page.tsx; contratos/novo/page.tsx (`take: 100`, sem `ativo`) | marca-se serviço arquivado | filtrar activos, pesquisar |
| D-11 | Sem tranca nem transacção em transições, renovação e avaliação | ss:415-425,517-529,429-453 | escrita perdida | `FOR UPDATE` |

## 8. O que já existe no Java e o que falta

Existe: módulo vazio `mz.gestpro.servicos`; código de licença; permissões; `Produto.controlaStock=false` = «serviço que se vende sem stock» (V9; paridade.md:56), já facturável e vendável no POS; `Clientes.obter`; `LinhaDeFatura.calcular`; taxas com vigência; `Maputo.FUSO`; auditoria.

Falta: tudo do módulo. No Núcleo, nada obrigatório (talvez uma pesquisa de clientes já existente na API; suposição). Conta de vendas: a categoria de produto só aceita `71%` (V9; CategoriasNaBase.java:69), igual ao gespro (financas/conta-vendas.service.ts:22-25,117), e linha sem produto vai a 711: **os serviços facturados entram em «Vendas» e não em 72 «Prestação de serviços»** (V6__plano_de_contas.sql:70; a 72 não é de movimento, só 721 e 726 o são na semente). Não é deste módulo; é pergunta para a Faturação (Q6).

## 9. Proposta

Tabelas (5): `servico_categoria`, `servico`, `agendamento`, `contrato_servico`, `contrato_servico_item`. Mais `tecnico` (6.ª) se Q3 = sim.
`servico`: codigo único, nome, descrição, categoria, preco numeric(18,2), categoria_iva (como no produto), duração, activo. Sem `currency`.
`agendamento`: dia `date`, inicio/fim `time`, cliente + cópia do nome e contacto, preco, desconto, taxa_iva, subtotal, iva, total, estado.

Operações (~17): categorias C/listar/E; serviços C/listar/obter/E/arquivar; agendamentos C/listar/obter/E/transitar (E); contratos C/listar/obter/mudar estado/renovar (E). Nenhuma é M: nada usa séries. Técnicos +3.
Trancas: linha do agendamento ou do contrato; para conflito de técnico, trancar a linha do técnico antes de procurar sobreposições. Sem séries, sem diário.

Cenário (sem paridade de diário nem de hashes: só valores e datas):

| Passo | Entrada | gespro | Java |
|---|---|---|---|
| preço c/ IVA | 2000 / 1234,57 / 0,70 a 16% | 2320,00 / 1432,10 / 0,81 | igual |
| agendamento | 1500 − 100 a 16% | 1624,00 | 1400,00 + 224,00 = 1624,00 |
| agendamento isento | 1500 − 100 a 0% | 1400,00 | 1400,00 |
| desconto 1600 sobre 1500 a 16% | | −116,00 | recusado (D) |
| renovar mensal, fim 31/01/2027 | | 03/03/2027 | 28/02/2027 (D) |
| fim 31/01, visto a 30/01 às 12:00 | | «Expirado» | falta 1 dia (D) |
| transição CONCLUIDO→CANCELADO | | recusada | recusada |

## 10. Dúvidas

| # | Pergunta | Recomendação | O que muda | Custo de desfazer |
|---|---|---|---|---|
| Q1 | Serviço é tabela própria ou `Produto` sem stock? | Um só artigo: `servico` estende um produto com `controla_stock=false` (1:1, código = SKU), criado pela interface do Núcleo. Evita dois catálogos e dois preços; a factura e o POS já o sabem vender | Núcleo precisa de publicar criar/alterar produto; paridade: um só catálogo (D) | **Alto** (dados e FKs) |
| Q2 | Contrato e agendamento passam a facturar? | Não na primeira versão do módulo (paridade); no máximo o pré-preenchimento da §6. Facturação periódica é funcionalidade nova, com IVA, atrasos e idempotência por período | se sim: +interface, +tabela contrato×período×factura, relógio | Baixo acrescentar depois |
| Q3 | Técnico é colaborador do RH? | SERVICOS não exige RH: tabela própria mínima (nome, telefone, activo), ou o utilizador do Núcleo; sem `colaboradorId` nem custo/hora. O ecrã é novo (o gespro não o tem) | 1 tabela, 3 operações | Baixo |
| Q4 | Conflito de agenda recusa ou avisa? | Recusar sobreposição do mesmo técnico no mesmo dia (`[início, fim)`), ignorando CANCELADO e NAO_COMPARECEU; sem técnico não há conflito | diferença para o gespro | Baixo |
| Q5 | Renovação automática? | Não guardar a opção; renovação manual, com botão | tira um campo | Baixo |
| Q6 | Serviços creditam 71 ou 72? | Perguntar ao contabilista; manter 711 até lá | conta de vendas por categoria e semente do plano | **Alto**: lançamentos emitidos não se reescrevem |
| Q7 | `valorMensal` inclui IVA? | Rotular «sem IVA», como os preços do catálogo (suposição) | só o rótulo enquanto não facturar | Alto depois de facturar |

**Difícil de desfazer:** Q1, Q6. **Riscos:** o cliente comprar «Serviços» à espera de facturação de contratos; o módulo publicitar pacotes que não existem.

## 11. Estimativa (Compras = 1,0)

Linhas de serviço ~350 úteis de 579 contra 2280 (0,15); tabelas 5–6 contra 17 (0,33); operações ~17–20 contra 30 (0,6); ecrãs 4 grupos contra 7 (0,55); lançamentos 0; peças novas no Núcleo: nenhuma (ou publicar produto, Q1). Pesando serviço e lançamentos, onde Compras tem o grosso: **0,3**. Com pré-preenchimento de factura e conflitos: 0,35. Facturação periódica de contratos não está incluída (seria +0,3, suposição).

## 12. Lido e suposto

Inteiros: `ss`, interface, codigo-unico, `val`, `act`, modelos do esquema, páginas de contratos e detalhe, formulário de agendamento, acções de agendamento e de serviço, Vendas.java, Clientes.java, Contas.java, package-info.
Em parte: rbac, formulário de contrato, páginas de lista/detalhe, novo-servico-form, seed demo-operacoes, I116, I617, state-machines, vendas-totais, OperacoesDeFaturacao, Faturas.java, V9, V4, V6.
Só pesquisados: I705, T207, e2e/63, ADR-0051, análise, paridade.md.
Não abertos: tabelas (`*-table.tsx`, só grep), types/servico.ts, servicos-lista-filtros, agendamentos-lista-pesquisa, ADR restantes, migrações do RBAC no gespro.
Suposições: assinaladas no texto. D-01 e D-05 vêm de leitura, não de execução.

## 13. Conferido pelo orquestrador
Lido no código: S-06, S-12 a S-15, S-24, S-28, S-31, D-01, D-03, D-04, D-06 e a conta 71 (`conta-vendas.service.ts:25,117`). `git grep` confirma que nenhum serviço fora do módulo usa contratos ou agendamentos. Valores do cenário do §9 refeitos. Corrigido: as transições e a renovação são operações E e não M.
