# TRANSPORTE: regras do gespro (commit 4362766)

Referências (em `apps/erp/src`): em `server/services/operacoes/`: `vs` = viatura.service · `ms` = motorista.service · `ab` = abastecimento.service · `at` = atividade.service · `rs` = rota.service · `es` = entrega.service · `al` = alocacao.service · `av` = alertas.service · `hp` = _helpers · `val` = lib/validations/transporte.ts · `cron` = app/api/cron/transporte-alertas/route.ts · `sch` = prisma/schema/operacoes.prisma · `rbac` = prisma/seed/rbac.ts · `ecr` = app/(dashboard)/transporte.
Testes: `T174` test/integration/transporte-estados-174 · `TAL` operacoes/__tests__/alocacao.test · `T822` kpis-divergentes-822 · `T755` cron-transporte-custo-755 · `T840` alertas-manutencao-840 e cron-…-nomes-840 · `T865` documento-anexo-outro-registo-865.
Destino: **P** portar · **D** diferença esperada · **N** não portar. Java: cópia c103b99. Não corri nada.

## 0. Âmbito e tamanho

- Serviços: `vs` 506, `rs` 343, `at` 358, `ms` 315, `es` 301, `av` 239, `al` 213, `ab` 185 = 2460, mais `hp` 106; boa parte é mapeamento e leituras de página. Ecrãs: 26 páginas, 7252 linhas de TSX em `ecr`.
- Tudo é de TRANSPORTE (Java: depende só de `NUCLEO`, `contratos/Modulo.java`). Os `ticket*` são de TICKETS. `Cliente` e `Produto` são do Núcleo. A manutenção de activos do Inventário é outra coisa, sem ligação.
- **Resposta curta: o módulo não lança nada, não cria contas a pagar, não mexe em caixa, stock ou IVA, não factura e não emite guia de transporte.** Combustível, manutenção, custos de rota e taxa de entrega são só registo e indicadores (`vs:364-376`, `vs:397,411`; `es` só importa `proximoNumeroSerie`).
- **Motorista não é o colaborador do RH** (sem `colaboradorId`, `sch:368`; a fonte `RH_API` não tem escritor). **Viatura não é o activo fixo** (sem `ativoId`, `sch:244`).
- **Não há GPS nem mapas**: `latitude`/`longitude` (`sch:542+`) sem escritor nem leitor; nenhum `geolocation`/mapa no código. Só precisam de Internet os e-mails das notificações.
- Fora, recomendado: pontos de rota (N, V-31), `custoReal`, `tempoRealMin`, `calcularEficiencia`, `custosPorRota` (sem chamador nem escritor), prova por foto/assinatura digital (hoje é texto).

## 1. Regras

### 1.1 Viaturas, documentos, manutenção, inspecção

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| V-01 | Viatura: matrícula única (3–20), marca, modelo, tipo (6), capacidade >0 + unidade, local e data de início; motorista responsável opcional; nasce DISPONIVEL | `val` CriarViatura; `sch:244` | sem teste | P; D: matrícula normalizada e `MATRICULA_DUPLICADA` |
| V-02 | Transições pela tabela da §2; ler e gravar sem tranca | `vs:124-155` | sem teste | P com tranca |
| V-03 | Passar à mão para EM_ACTIVIDADE recusa com documento de `estado` EXPIRADO (`VIATURA_COM_DOCUMENTOS_EXPIRADOS`); não olha à inspecção | `vs:137-147` | sem teste | D: EM_ACTIVIDADE só por actividade/rota |
| V-04 | Documento: tipo (LIVRETE, INSPECAO, SEGURO, LICENCA, MANIFESTO, TAXA_RADIO, OUTRO), número, entidade, validade > emissão, aviso 1–365 dias (30) | `val:~155-170` | T174 | P |
| V-05 | Estado do documento: validade < hoje → EXPIRADO; ≤ hoje+prazo → PROXIMO_EXPIRAR (o próprio dia ainda vale). «Hoje» é a meia-noite **local do processo**; validade gravada a 00:00 UTC | `al:18-37` | TAL, T174 | D: `date`, dia de Maputo, calculado na leitura |
| V-06 | Estado gravado na criação e recalculado por cron diário às 03:30 UTC, só com o módulo ACTIVO; **o bloqueio lê o estado gravado** | `vs:273`; `av:128-180`; `cron:236` | T174, T755 | D: sem coluna nem cron |
| V-07 | Documentos **nunca se editam, substituem nem apagam** (os únicos `update` são os do cron) | `git grep documentoViatura.` → só `av:161` | sem teste | D: renovar substitui o anterior (G-1) |
| V-08 | Anexo: referência de storage tem de ser da pasta do registo (`STORAGE_KEY_OUTRO_REGISTO`) | `vs:~245`; `ms` | T865 | P com `Ficheiros` e SHA-256 |
| V-09 | Manutenção: PREVENTIVA/CORRECTIVA, data, km ≥0, descrição, responsável, oficina em texto, custo ≥0 opcional, próxima (data, km, critério). Só acréscimos; não muda o estado da viatura nem cria dívida | `vs:~280-310`; `val` | sem teste | P (custo é informação) |
| V-10 | Indicadores: total, por tipo e Σ custo em Decimal, na base | `vs:364-376` | T822 | P |
| V-11 | Alerta de manutenção: **toda** a PREVENTIVA com `proximaManutencaoData` ≤ hoje, mesmo já feita outra depois; `proximaManutencaoKm` nunca alerta | `av:83-115` | T840 | D: só a última preventiva de cada viatura; km contra o último odómetro |
| V-12 | Inspecção (checklist): ≥1 item (COMPONENTE/SOBRESSALENTE/ACESSORIO; OK/AVARIA/FALTA). A **mais recente** com AVARIA ou FALTA bloqueia o início de actividade e rota | `vs:~305-330`; `al:128-136` | TAL | P |

### 1.2 Motoristas

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| V-13 | Nome, contacto (≥9), carta (número, ≥1 categoria em texto livre, emissão, validade > emissão na criação); BI e morada opcionais; nada é único | `val` CriarMotorista; `ms` | sem teste | P; D: número de carta único, validade > emissão também ao alterar |
| V-14 | Estado operacional ACTIVO/INACTIVO/SUSPENSO, qualquer→qualquer; **não bloqueia nada** | `ms` atualizarMotorista; `at`/`rs` não o lêem | e2e/58 (só o campo) | D: só ACTIVO inicia |
| V-15 | Disponibilidade: um registo (disponível, motivo, de/até); só o booleano conta, as datas são ignoradas | `ms` atualizarDisponibilidade; `al:174`; `at:158`; `rs:147` | TAL | D: indisponível só dentro do intervalo |
| V-16 | Carta: `validadeCarta` < hoje bloqueia o início de actividade/rota; os documentos do motorista não bloqueiam | `al:161-171` | TAL | P |
| V-17 | Documentos (CARTA_CONDUCAO, BI, OUTRO): aviso fixo de 30 dias | `al:40-49`; `ms` | T174 | P; D: a carta é uma só fonte (a ficha) |

### 1.3 Actividades, rotas, ocupação

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| V-18 | Actividade: título ≥3, tipo (6), local, início previsto, fim > início, prioridade; número `ATI/AAAA/000001` na transacção; histórico só acrescenta | `at:~215-250`; `val` | sem teste | P |
| V-19 | Iniciar (actividade) / activar (rota) exige viatura **e** motorista (`ATIVIDADE_SEM_RECURSOS`, `ROTA_SEM_VIATURA`) e valida V-05, V-12, V-15, V-16 **à data de hoje**, não à da viagem | `at:~90-185`; `rs:~100-155` | T174 | P |
| V-20 | Ocupar: `UPDATE … WHERE estado='DISPONIVEL'` na transacção (`VIATURA_INDISPONIVEL`); libertar ao concluir/cancelar a partir de em curso; suspender/pausar mantém ocupada; trocar de viatura em curso liberta e ocupa | `hp:69-105`; `at:197-205`; `rs:183-190` | T174 | P |
| V-21 | **Não há verificação de sobreposição de datas** nem de motorista ocupado: `verificarConflitosAgenda` só corre se receber actividades, e ninguém as passa | `al:68-105`; chamadas em `at:118,163` com 3 argumentos | TAL (função solta) | D: um motorista, uma actividade/rota em curso (dúvida 3) |
| V-22 | Início e fim reais = relógio do servidor; rota concluída ou cancelada **reescreve** `dataFim` | `at:~187-193`; `rs:178` | sem teste | P; D: não reescrever o fim previsto |
| V-23 | Alterar actividade ou rota é aceite em qualquer estado, mesmo terminal | `at:~300-345`; `rs:~270-300` | sem teste | D: recusar nos terminais |
| V-24 | Rota: nome, origem, destino, início; distância, tempo e custo estimados são texto informativo. Código `RT/AAAA/00001` = contagem de todas + 1 | `rs:200-201` | sem teste | D: série ou sequência |
| V-25 | Concluir rota com pontos abertos recusa (`PONTOS_ABERTOS`) — nunca acontece (V-31) | `rs:162-172` | sem teste | N |
| V-26 | Atribuir recursos à rota só em PLANEADA/PAUSADA; não valida documentos (a interface diz que sim) | `rs:303-330` | sem teste | P; D: em PAUSADA revalidar ao retomar |

### 1.4 Entregas

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| V-27 | Número `ENT/AAAA/000001` na transacção. Cliente, produto e `vendaId` são texto sem verificação; o formulário pede «Código do Cliente» e «Código» do item escritos à mão e não envia `vendaId` | `es:77-130`; `ecr/entregas/nova` | e2e/06 | D: cliente e produto escolhidos e verificados pelo Núcleo; sem `vendaId` |
| V-28 | Itens: quantidade **inteira** >0, peso, volume, valor ≥0. Totais (Σ unitário × quantidade) calculados **no ecrã**, em vírgula flutuante, e aceites sem conferir; volume nunca se preenche; taxa de entrega só se guarda e mostra | `val:412-440`; `nova-entrega-form.tsx:72-74` | sem teste | D: o servidor calcula; quantidade decimal (18,4) |
| V-29 | ENTREGUE só pela prova (tipo ASSINATURA/FOTO/CODIGO, dados em texto, recebedor, data/hora do cliente, sem limites) a partir de EM_TRANSITO | `es:231-258` | e2e/06 | P; D: recusar data futura |
| V-30 | FALHADA exige motivo e soma 1 às tentativas (sem limite); CANCELADA **não exige nem guarda** motivo; PENDENTE→AGENDADA→EM_TRANSITO não exigem recursos, documentos nem rota activa; não ocupa viatura | `es:186-228` | e2e/06 | P; D: motivo de cancelamento obrigatório e gravado; EM_TRANSITO exige viatura e motorista válidos |
| V-31 | Pontos de rota: lidos e mostrados, **só o seed os cria** e nada muda o seu estado | `git grep pontoEntrega` → `prisma/seed/demo-operacoes.ts:598` | sem teste | N (dúvida 4) |
| V-32 | Atribuir recursos só em PENDENTE/AGENDADA; o ecrã mostra o bloco também em FALHADA | `es:274`; `entrega-comandos.tsx:71` | sem teste | D: aceitar em FALHADA |
| V-33 | «No prazo» = `dataEntrega <= dataAgendada`, sendo a agendada um dia sem hora (00:00 UTC = 02:00 de Maputo) | `vs:395`; `nova-entrega-form.tsx:99` | T822 (com horas) | D: comparar dias de Maputo |

### 1.5 Abastecimentos e consumo

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| V-34 | Viatura, motorista, data, odómetro (inteiro ≥0), combustível (GASOLINA/DIESEL/ETANOL/GNV), litros >0, preço >0, total >0; posto e factura em texto. Só acréscimos | `ab:44-85`; `val:478-497` | sem teste | P; D: corrigir por anulação |
| V-35 | `|total − litros × preço| < 0,1`, em `number`; o ecrã calcula o total com `toFixed(2)`. Colunas: litros (10,3), preço e total (18,2) | `ab:49`; `val:493`; `abastecimento-form.tsx:51` | sem teste | D: total = litros × preço a 2 casas meio-para-cima; recusar casas a mais |
| V-36 | Consumo = `kmPercorrido / litros` (**km/L**, vírgula flutuante, coluna (6,2)); `kmPercorrido` é **digitado**, não vem do odómetro; 0 ou ausente → nulo. Não há depósito cheio nem L/100 km; odómetro que recua é aceite; sem divisão por zero (litros >0) | `ab:57-61`; `sch:652-653` | sem teste | D: km = odómetro − anterior; L/100 km = 100 × Σlitros / Σkm (dúvida 2) |
| V-37 | Indicadores do ecrã sobre os **200 mais recentes**: contagem, Σ litros, Σ valor e «consumo médio» = média simples das razões | `ecr/combustivel/page.tsx:36,44-68` | sem teste | D: sobre tudo, razão de somas |
| V-38 | Painel: Σ de todo o combustível, sem período | `vs:397,411` | T822 | P |

### 1.6 Alertas

| # | Regra | Prova | Teste | D. |
|---|---|---|---|---|
| V-39 | Painel: documentos não VALIDO (EXPIRADO = crítico) + manutenção (V-11); mostra 10 | `av:23-80`; `ecr/page.tsx` | T840 | P na leitura |
| V-40 | Cron notifica só **documentos** (não manutenção nem a carta da ficha) a quem tem `transporte:viatura:listar`, uma vez por dia por entidade; e-mail depois | `cron:28,114-236` | T755, T840 | D: sem cron; o painel calcula |

Transacções: só estado+ocupação, criação+número e troca de viatura. Não há idempotência em escrita nenhuma (abastecimento e manutenção duplicam-se com duplo clique): **D**, `id` do Posto.

## 2. Estados (transições reais; `*.interface.ts`)

| Entidade | Transições | Notas |
|---|---|---|
| Viatura | DISPONIVEL→EM_ACTIVIDADE\|EM_MANUTENCAO\|INACTIVA\|ABATIDA; EM_ACTIVIDADE→DISPONIVEL; EM_MANUTENCAO→DISPONIVEL\|INACTIVA; INACTIVA→DISPONIVEL\|ABATIDA | ABATIDA final. O botão «DISPONIVEL» solta uma viatura com viagem em curso |
| Actividade | PLANEADA→EM_CURSO\|CANCELADA; EM_CURSO→SUSPENSA\|CONCLUIDA\|CANCELADA; SUSPENSA→EM_CURSO\|CANCELADA | descrição obrigatória |
| Rota | PLANEADA→ATIVA\|CANCELADA; ATIVA→PAUSADA\|CONCLUIDA\|CANCELADA; PAUSADA→ATIVA\|CANCELADA | o motivo aceite é ignorado |
| Entrega | PENDENTE→AGENDADA\|CANCELADA; AGENDADA→EM_TRANSITO\|CANCELADA; EM_TRANSITO→ENTREGUE\|FALHADA; FALHADA→AGENDADA\|CANCELADA | sem ligação ao estado da rota |
| Ponto de rota | PENDENTE, EM_TRANSITO, ENTREGUE, FALHADA | **nenhum é escrito** fora do seed |
| Documento | VALIDO, PROXIMO_EXPIRAR, EXPIRADO | calculado (V-05) |

## 3. Lançamentos

**Não lança nada.** Nem diário, nem conta a pagar, nem caixa, nem estorno. O plano do Java já tem as contas de combustíveis e manutenção de viaturas (`V6__plano_de_contas.sql`, 6321x); quem paga regista a despesa nos circuitos do Núcleo. Recomendo manter assim e dizê-lo no ecrã («registo de frota, não contabiliza»): integrar depois sem cuidado conta o gasto duas vezes.

## 4. Numeração

- `ATIVIDADE` (ATI) e `ENTREGA` (ENT): séries anuais `{prefixo}/{ano}/{numero:06}`, pedidas na transacção com a data de agora (`at:223`, `es:79`; `tenant-bootstrap.ts:169,171`). Não são documentos fiscais, não têm hash.
- Rota: `RT/AAAA/00001` por contagem fora de transacção (`rs:200-201`): dois em simultâneo colidem no índice único.
- **Guia de transporte: não existe** (nem modelo, nem série, nem PDF; só a descrição das permissões `transporte:criar` e `transporte:ver` fala em «guias»). «Guia de remessa» é um campo de texto da recepção em Compras. Não li nem acrescento lei sobre guias: perguntar (dúvida 5).

## 5. Permissões e ecrãs

31 permissões `transporte:*` (`rbac:314-344`; já no Java, `V4__papeis_e_permissoes.sql:268-298`). Contagens no V4: ADMIN 31, GESTOR 31, OPERADOR 31, FINANCEIRO 7, LEITURA 7.

| Permissão | ADMIN/GESTOR/OPERADOR | FINANCEIRO/LEITURA |
|---|---|---|
| ver; {viatura, motorista, rota, entrega, atividade, abastecimento}:listar | sim | sim |
| viatura:criar\|editar\|transitar\|documentos\|manutencao\|checklist | sim | não |
| motorista:criar\|editar\|documentos\|disponibilidade | sim | não |
| rota:criar\|editar\|transitar; atividade:criar\|editar\|transitar; abastecimento:criar | sim | não |
| entrega:criar\|editar\|transitar\|comprovante | sim | não |
| criar, expedir, receber (**nada as usa**) | sim | não |

As páginas só exigem `transporte:ver` (`ecr/layout.tsx`, `lib/permissoes-rotas.ts:41`) e lêem pelos serviços sem as `:listar`: **D**, cada leitura exige a sua.

| Ecrãs (7 grupos + painel) | Mostram |
|---|---|
| Painel | viaturas disponíveis, entregas em trânsito e % no prazo, custo de combustível, alertas, actividades recentes |
| Viaturas (lista, nova, detalhe, editar, documentos) | estado, documentos com anexo, últimas 10 manutenções, última inspecção; registar manutenção e inspecção |
| Motoristas (lista, novo, detalhe, editar, documentos) | carta, disponibilidade, estado operacional |
| Actividades (lista, nova, detalhe, editar) | transições, histórico |
| Rotas (lista, nova, detalhe, editar) | transições, recursos, custos, pontos |
| Entregas (lista, nova, detalhe) | recursos, transições, itens, prova; **sem editar** |
| Manutenção (lista, detalhe) | total, preventivas, correctivas, custo |
| Combustível (lista, novo) | indicadores V-37, filtro por combustível |

## 6. Dependências

- Lê/escreve noutros módulos hoje: nada além do número de série (finanças) e das notificações. `analytics.service.ts:340-393` lê viaturas por estado: **Transporte tem de publicar essa consulta** (Analytics não lê tabelas alheias).
- Núcleo, obrigatório: `Series` (2 tipos novos), `Clientes.obter` e `Produtos.obter` (existem), `Ficheiros`, auditoria, `Maputo`, permissões.
- RH, Activos, Inventário, Faturação, Vendas: nenhuma no gespro; o módulo não pode depender deles. Entrega a partir de factura/venda ou baixa de stock seria funcionalidade nova, com interface definida por quem é reagido.
- Faturação e Vendas: entregar não muda factura, venda nem stock.
- Contas a pagar (fase 4, ainda não em c103b99): sem ligação.

## 7. Defeitos do gespro

| # | Defeito | Prova | Consequência | Recomendação |
|---|---|---|---|---|
| G-1 | Documento expirado bloqueia **para sempre**: registar o renovado não retira o antigo e não há editar nem apagar | V-07; `al:116-122` | viatura que renovou o seguro nunca mais sai | D: renovação substitui (o antigo fica no histórico); só o vigente por tipo conta |
| G-2 | Bloqueio pelo estado gravado, que depende do cron | V-06 | com o servidor desligado às 03:30, documento vencido passa | calcular na leitura |
| G-3 | «No prazo» compara com 00:00 UTC | V-33 | entrega no próprio dia conta como atrasada | dias de Maputo |
| G-4 | Sem sobreposição de motorista/viatura; entregas não validam nada | V-21, V-30 | motorista em duas viagens; entrega com viatura abatida | V-21, V-30 |
| G-5 | Viatura libertada à mão com viagem em curso; concluir a primeira solta a que a segunda usa | `vs:137-153`; `hp:84-89` | duas viagens na mesma viatura | recusar transição manual de/para EM_ACTIVIDADE |
| G-6 | Estado SUSPENSO/INACTIVO do motorista não bloqueia; datas da indisponibilidade ignoradas (férias acabadas continuam a bloquear) | V-14, V-15 | controlo falso | D |
| G-7 | Consumo em km percorridos digitados, média de médias sobre 200 linhas; `calcularEficiencia` soma litros sem km no divisor (sem chamador) | V-36, V-37; `ab:139-147` | número sem valor | V-36 |
| G-8 | Alerta de manutenção nunca se apaga; por km nunca dispara; a carta da ficha bloqueia mas nunca avisa | V-11, V-40 | ruído e surpresas | D |
| G-9 | Motivo do cancelamento pedido no ecrã e deitado fora | `es:220-226` | sem rasto | gravar |
| G-10 | Totais e referências da entrega vindos do cliente sem verificação | V-27, V-28 | dados falsos | calcular e verificar |
| G-11 | Colunas sem escritor: `custoReal`, `tempoRealMin`, pontos, lat/long | `git grep` | ecrã mostra vazio | N |
| G-12 | Transições e edições sem tranca (excepto a ocupação) | `vs:124-153`; `at:~75-205`; `es:186-228` | escrita perdida, tentativas mal contadas | `FOR UPDATE` |
| G-13 | Rota por `count+1`; matrícula repetida dá erro interno (suposição) | `rs:200-201`; `vs:~165` | falha | sequência, código próprio |
| G-14 | Listas de selecção limitadas a 100; em entregas só viaturas DISPONIVEL e, na nova, só rotas ATIVA | `ecr/entregas/nova/page.tsx` | não se planeia uma rota futura | pesquisa; rotas PLANEADA |

## 8. Java: o que existe e o que falta

Existe: pacote vazio `mz.gestpro.transporte` (`contratos`, `nucleo`); código de licença `TRANSPORTE`; 31 permissões semeadas; `Clientes`, `Produtos`, `Ficheiros`, `Series`, auditoria, `UsoDoModulo`.
Falta: tudo do módulo e o `UsoDoModulo`. No Núcleo: `Series.Tipo` ACTIVIDADE e ENTREGA (`nucleo/Series.java` só tem FATURA, FATURA_RECIBO, NOTA_CREDITO, NOTA_DEBITO, VENDA, SESSAO_CAIXA, CONTAGEM_STOCK), CHECK da série e `SEM_CADEIA` (`RegistoDeSeries.java:63`). Anexos: não encontrei carregamento de ficheiros por HTTP (`git grep Multipart` vazio) e só a Faturação implementa `DocumentosGuardados`, que leva ficheiros para as cópias: anexos de documentos pedem as duas coisas (suposição: a interface aceita várias implementações depois de ajuste).

## 9. Proposta

**Tabelas (13):** `viatura`, `viatura_documento` (com `substituido_por`), `viatura_manutencao`, `inspeccao`, `inspeccao_item`, `motorista` (indisponibilidade em colunas), `motorista_documento`, `actividade`, `actividade_evento`, `rota`, `entrega`, `entrega_item`, `abastecimento`. Datas civis em `date`; dinheiro (18,2); litros (10,3). Sem estado de documento gravado. Índices únicos parciais: uma actividade ou rota em curso por motorista e por viatura (cada tabela; o cruzamento entre as duas garante-se com a tranca da viatura/motorista).

**Operações (~40):** viaturas listar/obter (C), criar/alterar/estado (E), documentos listar (C)/registar-renovar (E), manutenções listar/obter (C)/registar (E), inspecção (E); motoristas listar/obter (C), criar/alterar/disponibilidade (E), documentos (C, E); actividades listar/obter (C), criar (**M**, numera), alterar/estado (E); rotas listar/obter (C), criar/alterar/estado/recursos (E); entregas listar/obter (C), criar (**M**), alterar/estado/prova/recursos (E); abastecimentos listar (C), registar/anular (E); painel (C).

**Trancas:** id do Posto → actividade/rota/entrega → viatura → motorista → série (última). Sem diários.

**Cenário de paridade** (sem lançamentos nem hashes; hoje = H):

| Passo | Entrada | gespro | Java |
|---|---|---|---|
| documento, prazo 30 | validade H−1 / H / H+30 / H+31 | EXPIRADO / PROXIMO / PROXIMO / VALIDO | igual (dia de Maputo) |
| renovar seguro vencido e iniciar | novo válido até H+365 | recusado | aceite (D, G-1) |
| abastecimento 1 | 45,500 L × 87,50; km 520 | 3981,25; 11,43 km/L | leitura anterior 10000, actual 10520; 3981,25 |
| abastecimento 2 | 40,000 L × 87,50; km 430 | 3500,00; 10,75 km/L | 10520→10950; 3500,00 |
| agregado dos dois | | ecrã 11,1 km/L (média 11,09); custo 7481,25 | 950/85,5 = 11,11 km/L = 9,00 L/100 km (D); 7481,25 |
| total arredondado | 12,345 L × 87,50 = 1080,1875 | aceita 1080,19 (e 1080,25) | só 1080,19 (D) |
| manutenções | 12500,00 + 3499,99 | custo 15999,99 | igual |
| entrega | 3 × (2,5 kg; 1200,00) + 10 × (0,4 kg; 35,50) | 11,5 kg; 3955,00 (do ecrã) | 11,500; 3955,00 (do servidor) |
| entrega no dia agendado às 10:00 | | atrasada | no prazo (D) |
| duas actividades, mesmo motorista, viaturas diferentes | iniciar ambas | aceites | 2.ª recusada (D) |
| números | 1.ª actividade e entrega de 2027 | `ATI/2027/000001`, `ENT/2027/000001` | igual |

## 10. Dúvidas

| # | Pergunta | Recomendação | O que muda | Custo de desfazer |
|---|---|---|---|---|
| 1 | Combustível e manutenção passam a gerar conta a pagar/caixa? | Não na primeira versão do módulo (paridade) | se sim: interface do Núcleo, conta de gasto por tipo de viatura, IVA | Baixo acrescentar; **alto** se duplicar lançamentos |
| 2 | Como calcular o consumo? | km pelo odómetro, recusar recuo (correcção com motivo), mostrar L/100 km e km/L só agregados; «depósito cheio» fica para depois | odómetro passa a obrigatório e monótono; 1.º registo sem consumo | Médio: a marca «cheio» não se reconstitui (se o piloto a quiser, gravar já o booleano, custa um campo) |
| 3 | Sobreposição: recusar no início ou também no planeamento? | Recusar só ao iniciar (um em curso por motorista e viatura); avisar no planeamento | regra simples, sem intervalos | Baixo |
| 4 | Pontos de rota: portar? | Não; a rota lista as suas entregas por ordem | menos 1 tabela e 1 estado; diferença do gespro | Baixo |
| 5 | Guia de transporte é exigida? | Perguntar ao contabilista/AT antes de vender a transportadoras; não inventar documento fiscal | se for: documento novo numerado, PDF, talvez hash, ligado a factura/stock | **Alto** |
| 6 | Motorista ligado ao colaborador (RH) ou ao utilizador? | Não; ficha própria (o módulo não depende do RH) | acrescentar referência opcional depois | Baixo |
| 7 | Documento vencido: bloquear ou avisar? | Manter: bloqueia o início (viatura: qualquer vigente vencido; motorista: carta); o resto avisa | tornar configurável depois | Baixo |
| 8 | ATI e ENT pelas séries do Núcleo (e no Registo externo)? | Sim, sem cadeia; rota também (`RT`, **D** no formato de 5 casas) ou sequência simples | tipos de série permanentes | Médio |
| 9 | Anexos já na primeira entrega? | Só se o carregamento existir; senão campos de texto | cópias e diagnóstico | Baixo |

**Difícil de desfazer:** a dúvida 5; tipos e prefixos de série; tabelas de abastecimento sem odómetro fiável.
**Riscos:** o cliente esperar custos na contabilidade ou guias de transporte; «Transporte» vendido a transportadoras (análise:216) sem GPS, guia nem facturação do frete; G-1 portado por engano.

## 11. Estimativa (Compras = 1,0)

| Medida | Transporte | Compras | Razão |
|---|---|---|---|
| linhas de serviço úteis | ~1300 de 2566 (suposição) | 2280 | 0,57 |
| tabelas | 13 | 17 | 0,76 |
| operações | ~40 | 30 | 1,33 |
| grupos de ecrãs | 8 (26 páginas) | 7 | 1,15 |
| lançamentos e stock | 0 | o grosso | 0 |
| peças novas no Núcleo | 2 tipos de série; anexos | contas a pagar, etc. | ~0,15 |

Muito CRUD e ecrãs, regras simples, sem dinheiro: **0,65**. Sem anexos nem actividades: 0,55. Não inclui guia de transporte nem ligação contabilística.

## 12. Lido e suposto

Inteiros: `vs`, `ms`, `ab`, `at`, `rs`, `es`, `al`, `av`, `hp`, `val`; `sch` (parte de transporte); `ecr/page.tsx`, `combustivel` (página e formulário), `viatura-comandos`, `entrega-comandos`, nova entrega; `paginate.ts`.
Em parte: `transporte.actions.ts` (saída truncada; permissões conferidas por pesquisa), `cron`, `rbac`, interfaces (só transições e comentários), detalhes de viatura, motorista, rota, actividade e entrega, `V4`, `Series.java`.
Só pesquisados: testes (títulos de T174 e TAL; cabeçalho de T822), `analytics.service.ts`, `docs/transporte.md` (documento de requisitos, promete mais do que o código: cartões de combustível, custos no financeiro, app de motorista), `docs/handoff`, ADR-0051, análise.
Não abertos: `alocacao/alertas/viatura/rota/atividade/abastecimento.interface` por inteiro, tabelas `*-table.tsx`, formulários de viatura, motorista, rota e actividade, `notificacao.service`, `src/services/transporte-*` (antigos, sem importadores em `src` nem `test`).
Suposições: assinaladas no texto. G-1 e G-3 vêm de leitura, não de execução.

## 13. Conferido pelo orquestrador
Lido no código: V-03, V-06, V-10, V-20, V-21 (a função de conflitos), V-27, V-28, V-33 a V-36, V-38, G-1, G-2 e G-5. `git grep` em `services/operacoes` não encontra contabilidade, stock, contas a pagar nem caixa. Valores do cenário do §9 refeitos e certos.
