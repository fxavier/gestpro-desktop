# TESOURARIA: regras do gespro (commit 4362766)

Pastas: `rec/` = services/reconciliacao · `P` = rec/extracto.parser.ts · `I` = rec/importacao.service.ts · `M` = rec/matching.ts · `MS` = rec/matching.service.ts · `RM` = rec/reconciliacao.model.ts · `F` = rec/fecho.ts · `RS` = rec/reconciliacao.service.ts · `PS` = services/financas/projecao.service.ts · `cont` = services/financas/contabilidade.service.ts.
Testes: `TP` extracto.parser · `TI` importacao.service · `TM` matching · `TMS` matching.service · `TF` fecho · `TRS` reconciliacao.service · `TRM` reconciliacao.model · `TPP` projecao.property · `TPI` projecao.integracao (`.test.ts`, número = linha).
Destino: **P** portar · **D** diferença esperada (vai para paridade.md com teste) · **N** não portar.
Java visto em c103b99. Não corri nada: tudo vem de leitura. Suposições marcadas «(suposição)».

## 0. Âmbito e tamanho

- Do módulo (`wc -l`): rec/ 2580 linhas em 9 ficheiros (594 `RS`, 319 `M`, 314 `MS`, 307 `I`, 277 `P`, 266 `RM`, 172 `F`, 167 consulta, 164 regras); projecção 1141 + 348 de interface; acções 187+90; validações 100+198; exportação 57; ecrãs `/tesouraria` e `/contabilidade/reconciliacao` 3972 linhas de TSX.
- Catálogo (`lib/modulos.ts`, `TESOURARIA`; igual em `Modulo.java`): permissões `financas:tesouraria`, `financas:conciliar`, `financas:banca:reconciliacao`; depende só de NUCLEO; leituras opcionais de FATURACAO, CAIXA, RH; pré-condição de desligar `RECONCILIACAO_EM_ANDAMENTO`.
- **Confirmado que são NÚCLEO**: contas bancárias (`financas:banca:contas:*` e `/contabilidade/contas-bancarias` caem no prefixo `financas`) e DFC (`financas:fluxo-caixa:*`, `/contabilidade/dfc`). DFC fica fora deste relatório (não li `dfc.*`).
- Recomendo deixar de fora: `rubricaId` (DFC; sem campo nos ecrãs de tesouraria), agregação N:M (dúvida 6), formatos MT940/CAMT/API/MANUAL (só existem no enum), estado `DIVERGENCIA`.

## 1. Regras

### 1.1 Contas bancárias (Núcleo, pré-requisito)
- T-1 Conta do plano folha, activa, classe 1 (`cont:1989-2001`); só MZN; (banco, número) único (`cont:2010-2024`). Em Java: conta `12%` activa (`ContasBancariasNaBase.preencher`). **P** (Java já é mais estrito).
- T-2 Configuração por conta (schema `financas.prisma`, `ContaBancaria`): tolerância 5 dias e 0,00 de valor; match por referência e por valor ligados, por descrição desligado; `autoReconciliacao` false, limiar 90; agregação false, máx. 5. **P** (colunas novas em Java).
- T-3 Duas contas bancárias activas na mesma conta PGC: recusa projectar, abrir e calcular (`I:215-228`, `RS:86-95`; `CONTA_PGC_PARTILHADA`). TI:176, TRS:134. **P**; ver dúvida 1 (em Java não há como criar subcontas).

### 1.2 Importação do extracto
- T-4 Formatos: `.csv`/`.txt` e `.xlsx` (1.ª folha); outro → `FORMATO_EXTRACTO_NAO_SUPORTADO` (`P:~117-123`). Máx. 5 MB (`I:18,50`) e 50 000 movimentos (`P:140`); limite de ritmo por utilizador (acção). TP:206,211; TI:138. **P** (XLSX precisa de biblioteca no servidor).
- T-5 CSV: UTF-8, senão Windows-1252, sem BOM (`P:49-56`); separador `;`, TAB ou `,`, o mais frequente no cabeçalho (`P:83`); aspas sim, quebra de linha dentro de aspas não. TP:91. **P**
- T-6 Cabeçalho = primeira linha não vazia; nomes sem acentos/pontuação (`P:129-139`): data, datavalor, referencia|ref|numerooperacao, descricao|descritivo|movimento, valor|montante|importancia, tipo|natureza|dc, saldo. Obrigatórias: data, descrição, valor. TP:133,193. **P**; não há colunas separadas Débito/Crédito (ver D-7).
- T-7 Datas: `aaaa-mm-dd…` (aceita sufixo) ou `d/m/aaaa` com `/ . -`; ano de 2 dígitos recusado; data impossível recusada; guardada ao meio-dia local (`P:145-156`). Célula data do XLSX lida em UTC. TP:91,105. **P** como dia civil (`LocalDate`), **D**.
- T-8 Montantes (`P:163-176`): tira espaços e sufixo `MZN`/`MT`; com `.` e `,` o último é o decimal; só `,`: decimal (várias: milhares); vários `.`: milhares; no fim `^[+-]?\d+(\.\d{1,2})?$`. `1.234` e `1,234` recusados; `(500)` e `500-` recusados. Zero recusado (`P:~240`). **P** em BigDecimal.
- T-9 Natureza na perspectiva da empresa (DEBITO = entrada). Com coluna tipo: `d|debito|db|entrada` → DEBITO, `c|credito|cr|saida` → CREDITO, valor negativo recusado (`P:178-183,241-244`); sem coluna: sinal (`P:247`). TP:144. **D** (ver D-1).
- T-10 Tudo ou nada: uma linha má recusa o ficheiro, com todos os erros (`I:68-71`). TP:164, TI:116. **P**
- T-11 Idempotência 1: SHA-256 do ficheiro único por conta → `JA_IMPORTADO` (`I:55-60,141-150`). TI:98,146. **P** (chave `nucleo` já usada nas importações).
- T-12 Idempotência 2: chave por linha (`RM:153-169`): com referência, **só a referência normalizada**; sem ela, dia+valor+natureza+descrição+ordinal no ficheiro (`I:75-88`); repetidas não entram e só se vê a contagem («N já existiam», `importar-form.tsx:45`), sem dizer quais (`I:126-129`). Referência repetida no mesmo ficheiro recusa tudo (`P:229-233`). TI:105,125; TP:181. **D** (D-2).
- T-13 Lote e movimentos numa transacção; a verificação do hash é fora, o índice único protege. **P**

### 1.3 Lado contabilístico e correspondência
- T-14 Projecção do razão: todas as partidas da conta PGC, sem janela de datas, LANCADO ∪ ESTORNADO, fora período 13 e abertura gerada; uma partida = um movimento (`I:205-307`). «documento» e «referência» = número do documento de origem (Fatura, Recebimento→fatura, Pagamento, ContaPagar, NC, ND), senão o n.º do lançamento (`I:162-200,283`). TI:185-221. **P**: no Java, vista calculada sobre `partida` + tabela só com o estado (sem cópia).
- T-15 Comum a todas as regras: ambos livres, mesma natureza, |dias| ≤ tolerância (`M:~125-140`). «Dias» = floor de milissegundos/86 400 000 entre **instantes** (`RM:185-187`). TM:109,205. **D**: diferença de dias civis de Maputo.
- T-16 Seis passagens por prioridade, globais à conta, gulosas e determinísticas (`M:~228-300`, `MS:~85-135`): REFERENCIA_EXACTA (referência normalizada igual; **aceita qualquer valor**), REFERENCIA_NORMALIZADA (último grupo numérico ≥4 dígitos igual, `RM:114-127`), DOCUMENTO (documento ≥4 contido na referência ou descrição do banco), VALOR_NATUREZA_DATA (valor igual), VALOR_TOLERANCIA (0 < |dif| ≤ tol.), DESCRICAO (Jaccard de palavras ≥3 letras ≥ 0,5) (`M:146-172`). Desempate: menos dias, menor |dif|, id. TM:65,124,139,164-220. **P** (no desempate por id o Java tem de usar critério estável próprio, **D**).
- T-17 Confiança = 100/95/90/85/75/60 − 2×dias − 25 se ambígua, em [0,100] (`M:83-93,183`). TM:220. **P**
- T-18 |dif| > tolerância → grava correspondência, ambos `DIFERENCA_VALOR`, nunca confirma; senão confirma só com `autoReconciliacao` e confiança ≥ limiar; senão sugestão (reserva os dois, estado intacto) (`M:308-319`, `MS:196-255`). TM:236-246, TMS:194-220. **P**
- T-19 Cada correspondência numa transacção que reclama os dois lados só se livres e no estado lido (`MS:209-250`). TMS:233,243. Sugestão rejeitada (revertida sem ter sido confirmada) não volta (`MS:186-196`). TMS:249. **P**
- T-20 Sem par (`MS:259-314`, `RM:199-203`): banco → `BANCO_SEM_CONTABILIZACAO` logo; razão → `EM_TRANSITO` se a idade face ao último extracto ≤ tolerância (ou posterior a ele), senão `CONTABILIDADE_SEM_BANCO`. Sem extracto, nada. TMS:281-305. **P**

### 1.4 Acções do utilizador
- T-21 Confirmar em lote (1–500), cada uma na sua transacção; com diferença acima da tolerância exige justificação (≥10) e fica `RECONCILIADO_MANUALMENTE` (`RS:336-393`). TRS:268-300. **P**
- T-22 Manual: justificação obrigatória; mesma conta, mesma natureza, todos livres; N:M só com agregação e total ≤ máx.; **a diferença de valor não tem limite** (`RS:407-487`). TRS:319. **P**; tecto de diferença não inventar.
- T-23 Reverter: linha fica marcada (autor, data); correspondidos/`DIFERENCA_VALOR` voltam a PENDENTE; recusa se presa a período RECONCILIADO (`RS:496-524`). **P** com tranca (D-6).
- T-24 Ignorar/reactivar só movimento livre (`RS:527-547`). É só cosmético: o mapa de fecho conta-o como por explicar (`F:~86-95` não olha ao estado). **P** e dizê-lo no ecrã.

### 1.5 Fecho
- T-25 Abrir (tranca `FOR UPDATE` da conta): conta activa, não partilhada, um só período activo, sem sobreposição (dias civis inclusivos) com não cancelados; saldos do banco escritos à mão; saldos do razão calculados (`RS:114-156`). TRS:108-141, integração 722:67. **P**
- T-26 Mapa (`F:75-117`, `RM:250-262`): `saldoReconciliado = saldoFinalBanco − Σ±banco por explicar + Σ±razão por explicar − Σ±(banco−razão) das diferenças aceites − (saldoInicialBanco do 1.º período − razão na véspera)`; `residual = saldoReconciliado − saldo do razão no fim`. Explicado = correspondência **confirmada** com todas as linhas em [início da conta, fim]. TF:99-152. **P**
- T-27 Fechar: tranca o período; exige estar EM_RECONCILIACAO; residual ≠ 0 exige justificação (≥10); grava o mapa e prende as correspondências explicadas (`RS:256-287`). TRS:182-218. **P**
- T-28 Cancelar de ABERTO ou EM_RECONCILIACAO (`RS:290-299`); **não há reabertura**. TRS:225. **P** (dúvida 4).
- T-29 Imutável depois do fecho: o mapa gravado e as correspondências presas. Não ficam trancados: lançar no razão com data dentro do período, importar linhas antigas, ignorar. Período fechado/cancelado lê o gravado (`consulta.service.ts`, `obterFechoPeriodo`). **P**; triggers em Java.
- T-30 Pré-condição do **fecho contabilístico**: período de reconciliação activo e sobreposto impede (`cont:~2390-2398`). Java não tem períodos: **N** por agora.
- T-31 Exportação CSV/XLSX do mapa (`api/reconciliacao/periodos/[id]/export`), permissão de reconciliar, permitida em Leitura (suposição: rota GET). **P**

### 1.6 Comissões, juros e outros
- T-32 Regras de sugestão: palavras separadas por `|` na descrição, por natureza, conta ou todas, menor prioridade ganha (`F:~125-150`); contrapartida folha activa e que não seja conta de banco (`regras-sugestao.service.ts`, `validarReferencias`); não se eliminam. TF:190. **P**
- T-33 Nada se lança sozinho. «Contabilizar» devolve partidas sugeridas (`RS:568-593`) e abre o lançamento manual pré-preenchido (`excecoes-painel.tsx:55-68`, `lancamentos/novo/page.tsx:13-34`); grava-se RASCUNHO e só conta depois de confirmado (`cont:989-1068`, T-14). Na corrida seguinte casa por valor e data. TF:198. **D**: Java não tem lançamento manual nem rascunho (operação nova no Núcleo, lançada de imediato).

### 1.7 Projecção
- T-34 Nada se grava; um só relógio; dia civil de Maputo (`PS:835-910`). Horizonte 0–365 (omissão 90), tecto 90 diária, 180 semanal, 365 mensal; granularidade omissão SEMANAL, cenário BASE (`validations/tesouraria.ts:43-75`). Extremos inclusivos; SEMANAL janelas de 7 dias desde hoje; MENSAL meses civis truncados (`PS:116-170`). TPP:195,257. **P**
- T-35 **Saldo de abertura** (`PS:516-575`): Σ razão até ao fim de hoje das contas PGC **distintas** das contas bancárias activas (sem período 13 nem abertura gerada) + saldo esperado das sessões de caixa ABERTAS. Nunca `saldoAtual`. Sem contas nem sessões: `semOrigensDeSaldo` (`PS:910`). TPI:216. **D** (D-3).
- T-36 Entradas: facturas EMITIDA/PARCIALMENTE_PAGA/VENCIDA, `total − totalPago` no vencimento, sem limite para trás (`PS:662-705`). **P**
- T-37 Saídas: contas a pagar ABERTA/PARCIALMENTE_PAGA/VENCIDA, `valorRestante` no vencimento (`PS:709-750`). **P** (com Compras).
- T-38 Saídas: folhas PROCESSADO, `custoTotalEntidade` (= bruto + INSS patronal, `payroll-calculo.ts:282`) em `dataPagamento` ou no último dia útil (sáb./dom. apenas) do mês (`PS:759-788`). Na prática é sempre o fallback: `dataPagamento` só se grava ao passar a PAGO (`payroll.service.ts:1144-1148`). **P** (com RH).
- T-39 Compromissos manuais activos: UNICA/MENSAL/TRIMESTRAL/ANUAL, dia-âncora `min(dia, fim do mês)`, fim de recorrência inclusivo (`PS:353-410,796`). TPP:575,734-774. **P**
- T-40 Vencida = data < hoje (estrito); entra no 1.º intervalo sem deslocamento (`PS:~429-440,~255-265`). TPI:348-404. **P**
- T-41 Cenários (`PS:190-270`): só as entradas não vencidas se deslocam: OTIMISTA 0; BASE +round(média), 0 se amostra < 20; PESSIMISTA +round(média+desvio) (**mesmo com amostra < 20**) e exclui entradas vencidas há > 90 dias. Fora do horizonte sai. TPP:345-442. **P**
- T-42 Perfil de atraso (`PS:445-478,598-625`): facturas PAGA com `dataPagamento` nos últimos 180 dias; atraso = max(0, dias civis) por factura; desvio amostral; vírgula flutuante só em dias. TPI:296,423-462. **D** (D-8).
- T-43 Saída: intervalos com entradas, saídas, saldo inicial/final, detalhe; 1.º dia negativo = início do 1.º intervalo negativo; menor saldo (`PS:880-915`). TPP:195. **P**
- T-44 Compromissos: descrição 1–255, valor > 0 a 2 casas, observações ≤500; UNICA sem fim; fim ≥ data prevista, revalidado contra o gravado; eliminação lógica (`PS:941-965,1139`). TPP:622. **P**; `contaContabilId` não é verificada (**N**, não gravar).

## 2. Estados

| Movimento (de) | Para | Quem escreve |
|---|---|---|
| PENDENTE | BANCO_SEM_CONTABILIZACAO / EM_TRANSITO / CONTABILIDADE_SEM_BANCO | classificação (T-20) |
| EM_TRANSITO ↔ CONTABILIDADE_SEM_BANCO | | reclassificação |
| livres | RECONCILIADO | automático, ou confirmação |
| livres | DIFERENCA_VALOR | motor (T-18) |
| livres, DIFERENCA_VALOR | RECONCILIADO_MANUALMENTE | T-21, T-22 |
| livres | IGNORADO ⇄ PENDENTE | T-24 |
| RECONCILIADO*, DIFERENCA_VALOR | PENDENTE | reverter |

Mapa completo em `lib/state-machines.ts:360-384`. `DIVERGENCIA` não tem escritor.
Período: ABERTO → EM_RECONCILIACAO (ao correr o motor, `RS:306-318`) → RECONCILIADO (terminal); ABERTO|EM_RECONCILIACAO → CANCELADO (terminal) (`state-machines.ts:386-391`). Fechar um ABERTO nunca corrido dá `TRANSICAO_INVALIDA` (`RS:262`).
Correspondência: sugestão → confirmada → presa a período; sugestão|confirmada → revertida.

## 3. Lançamentos
O módulo **não lança nada**. Só o lançamento manual do utilizador (T-33): diário escolhido por ele (BN natural, suposição), origem MANUAL, banco com a natureza do movimento e contrapartida com a oposta (`F:162-172`), data do movimento bancário. Saída (comissão): D gasto / C 12x; entrada (juros): D 12x / C rendimento. Estorno pelo genérico. No plano Java há `691` Juros suportados, `698` Outros gastos financeiros, `781` Juros obtidos.

## 4. Numeração
Nenhuma série própria. O lançamento numera por diário e mês (Núcleo, já existe).

## 5. Permissões e ecrãs

`rbac.ts:~435-545`; já semeadas em Java (V4).

| Permissão | ADMIN | GESTOR | FINANCEIRO | OPERADOR | LEITURA |
|---|---|---|---|---|---|
| financas:tesouraria:leitura | ✓ | ✓ | ✓ | ✓ | ✓ |
| financas:tesouraria:escrita | ✓ | ✓ | ✓ | – | – |
| financas:banca:reconciliacao | ✓ | ✓ | ✓ | – | – |
| financas:banca:contas:leitura (Núcleo) | ✓ | ✓ | ✓ | ✓ | ✓ |
| financas:banca:contas:escrita (Núcleo) | ✓ | ✓ | ✓ | – | – |

- `financas:conciliar` existe e nada usa. `financas:banca:escrita` é usada por pagamentos/liquidações de outros módulos, não aqui.
- A rota `/contabilidade/reconciliacao` só exige `tesouraria:leitura` (`permissoes-rotas.ts:54-56`) e o layout não pede mais: OPERADOR e LEITURA vêem os movimentos do banco, embora as acções exijam `reconciliacao` (suposição quanto às páginas: não li cada `page.tsx`). Em Java, uma permissão por operação: **D** a decidir (recomendo consulta = `tesouraria:leitura`).
- Regras de sugestão lêem-se com `reconciliacao` ou `financas:leitura` (`regras/_components/acesso.tsx`).
- Em Leitura: consultas, mapa, sugestão e exportação passam; **fechar e cancelar período também** (`encerramento: true` nas acções).

| Ecrã | Mostra |
|---|---|
| Tesouraria | filtros (horizonte, granularidade, cenário), saldo, gráfico, tabela de intervalos com detalhe, alerta de saldo negativo |
| Compromissos (lista, novo, editar) | descrição, tipo, valor, data, recorrência |
| Reconciliação (contas) | por conta: contagens por estado, sugestões, período activo, aviso de conta partilhada |
| Conta: vistas excepções / trânsito / reconciliados / ignorados / sugestões | dois lados paginados (50) |
| Importar; Reconciliar manualmente | ficheiro; somas, diferença, justificação |
| Períodos (lista, abrir, mapa/fechar, exportar) | saldos, mapa, residual |
| Regras de sugestão (lista, nova, editar) | padrão, natureza, conta, prioridade |

## 6. Dependências
- Lê, obrigatório (Núcleo): contas bancárias, razão (`partida`/`lancamento`), plano de contas, números de documento. Escreve: só as suas tabelas.
- Lê, opcional: Faturação (em aberto e atraso), Caixa (sessões abertas), contas a pagar (Núcleo, chegam com Compras), RH (folhas).
- Interface: como `Gaveta`, o Núcleo publica e os outros implementam. `FontesDeTesouraria.compromissos(ate)` → (origem, id, descrição, sentido, valor, data); Faturação acrescenta `atrasosDeCobranca(desde, ate)`; Caixa `dinheiroEmSessoesAbertas()`. A reconciliação não precisa de nenhuma: o n.º de documento pode vir numa consulta `NumerosDeDocumento.de(tipo, ids)` publicada pelo Núcleo e implementada por quem emite.
- **Sem Compras e sem RH** entrega-se: reconciliação completa (não depende deles) e projecção com saldo, facturas, sessões de caixa e compromissos manuais (fornecedores e salários escritos como compromissos recorrentes). Condição: o ecrã tem de dizer que não inclui contas a pagar nem salários, senão a projecção é optimista. Sem Caixa: só bancos.

## 7. Defeitos do gespro

| # | Defeito (prova) | Consequência | Recomendação |
|---|---|---|---|
| D-1 | Coluna tipo `D`/`Débito` = entrada (`P:180`); num extracto bancário «débito» é normalmente saída (suposição) | Extracto com coluna D/C importa-se ao contrário | D: o utilizador diz a convenção no mapeamento, com pré-visualização |
| D-2 | Com referência, a chave é só a referência (`RM:154-158`); repetida no ficheiro recusa-o (`P:232`) | Comissão que repete a referência da transferência bloqueia o ficheiro; referência reutilizada noutro mês **não entra** e o aviso diz apenas que «já existia» | D: chave = referência+data+valor+natureza; listar as ignoradas |
| D-3 | Saldo só soma sessões ABERTAS (`PS:561`); numerário de sessões fechadas (111) não entra | Saldo de abertura a menos | D: saldo da 111 no razão (dúvida 3) |
| D-4 | Projecção sem notas de débito por receber, NC por reembolsar, IVA/IRPS/INSS por pagar; folha paga só o líquido (`payroll.service.ts:1123`) e sai da projecção | Optimista | Incluir ND; impostos como compromissos, dito no ecrã |
| D-5 | `saldoInicialBanco` dos períodos seguintes é ignorado (`RS:171-176`) e `saldoFinalBanco` nunca se compara com o saldo das linhas | Erro de digitação só aparece como residual, justificável com 10 letras | D: inicial = final do anterior; avisar se o final ≠ último saldo importado |
| D-6 | Reverter e ignorar sem tranca (`RS:496-547`); o fecho só tranca o período | Correspondência revertida depois de entrar num fecho; ignorado e correspondido ao mesmo tempo | D: trancar a conta bancária em todas as escritas |
| D-7 | Não aceita colunas separadas Débito/Crédito nem preâmbulo antes do cabeçalho (`P:~190-200`) | Muitos extractos têm de ser editados à mão (suposição) | Pedir amostras dos bancos do piloto antes de fixar o formato |
| D-8 | Perfil de atraso ignora facturas pagas na emissão (sem `dataPagamento`, `faturacao.service.ts:1205-1227`) mas conta compensações por NC como pagamento (`:1833-1839`) | Média distorcida | D: Java usa a data do último recebimento de faturas a crédito |
| D-9 | Dias por milissegundos (`RM:186`) | No limite da tolerância, o resultado depende da hora | Dias civis |
| D-10 | O fecho não volta a projectar o razão | Lançamentos depois da última corrida aparecem como residual | D: a vista calculada resolve (T-14) |
| D-11 | Diferença de valor aceite fica explicada para sempre sem lançamento (`F:97-102`) | Razão nunca acerta | Ecrã sugere o lançamento; manter o cálculo |
| D-12 | Manual sem limite de diferença (`RS:453-470`) | Reconcilia 1 com 1 000 000 | P, mostrar a diferença em grande |

## 8. O que há no Java e o que falta
- Há: `conta_bancaria` (nome, tipo BANCO/CARTEIRA_MOVEL, conta 12%, activa; V12) com operações; `lancamento`/`partida` só acréscimos, `estorna`; diário BN; contas 111, 121-123, 691, 698, 781; permissões (V4); `Gaveta`; `data_vencimento` na fatura e `Saldos.EM_ABERTO` (interno); `UsoDoModulo`.
- Falta ao Núcleo: **lançamento manual** (não há POST em `/contabilidade`); **subcontas de 121** ou forma de ter várias contas bancárias distintas; configuração de reconciliação na conta; as interfaces do §6; dependências novas para ler XLSX.
- Falta à Faturação e ao Caixa: implementar essas interfaces. Não há contas a pagar, RH, períodos contabilísticos.

## 9. Proposta
**Tabelas** (pacote `tesouraria`): `extracto_importacao`, `movimento_bancario`, `estado_partida` (partida, conta bancária, estado, correspondência), `correspondencia`, `periodo_reconciliacao`, `regra_sugestao`, `compromisso`, `config_reconciliacao` (por conta, para não alargar a tabela do Núcleo). As ligações N:M saem das colunas `correspondencia` + histórico `correspondencia_linha`. ~9. Dinheiro numeric(18,2).

**Operações** (C/E/M; nenhuma M, nada numera): `/tesouraria/projeccao` C; `/tesouraria/compromissos` GET C, POST/PUT/DELETE E; `/tesouraria/reconciliacao/contas` C; `…/{conta}/configuracao` E; `…/extractos` E; `…/correr` E; `…/movimentos`, `…/sugestoes` C; `…/confirmar`, `…/manual`, `…/reverter`, `…/ignorar` E; `…/movimentos/{id}/sugestao` C; `…/periodos` GET C, POST E; `…/{id}` C, `/fechar` E, `/cancelar` E (as duas permitidas em Leitura), `/exportar` C; `/tesouraria/regras` GET C, POST/PUT E, activar/desactivar E. ~27, mais `/contabilidade/lancamentos` POST no Núcleo.

**Trancas**: conta bancária (`FOR NO KEY UPDATE`) → período → movimentos; não toca em sessão, produtos, séries nem diários. O lançamento manual só tranca o diário.

**Cenário de paridade (reconciliação)**, tolerância 5 dias / 0,00, sem auto; saldo no banco e no razão a 31-05: 10 000,00.
- Razão: 02-06 D 121 1 160,00 (recebimento, documento N); 05-06 C 121 500,00; 29-06 D 121 300,00.
- CSV: 03-06 ref N «TRF cliente» 1160,00; 05-06 «PAG fornecedor» −500,00; 30-06 «COMISSAO» −150,00.
- Esperado: REFERENCIA_EXACTA confiança 98; VALOR_NATUREZA_DATA 85; comissão BANCO_SEM_CONTABILIZACAO; 300 EM_TRANSITO.
- Fecho 01-06 a 30-06, final banco 10 510,00: razão 10 960,00; por explicar banco −150, razão +300; reconciliado 10 510+150+300 = 10 960,00; residual 0,00.
- Comissão antes do fecho (D 698 / C 121, 30-06): razão 10 810,00, reconciliado 10 810,00, residual 0.
- Extras: diferença (1 150,00 com ref N → DIFERENCA_VALOR; confirmada com justificação, diferenças −10,00); reimportação; sobreposto; D-2 como diferença; fechar com residual sem justificação.

**Cenário (projecção)**, hoje 01-06: banco 10 000,00; sessão aberta 500 + 200 = 700 → abertura 10 700,00. Factura 1 160 vence 10-06; compromisso UNICA saída 200 em 20-05 (vencida); MENSAL saída 3 000 desde 30-06. Horizonte 90, MENSAL, OTIMISTA: Junho 10 700+1 160−3 200 = **8 660,00**; Julho **5 660,00**; Agosto (até 30-08) **2 660,00**. BASE com amostra < 20 dá igual.

## 10. Dúvidas

| # | Dúvida | Recomendação | Muda | Desfazer |
|---|---|---|---|---|
| 1 | Duas contas/carteiras precisam de contas do razão distintas e o plano Java só tem 121-123 | Núcleo passa a criar subcontas (121x) ao criar a conta bancária | plano, ecrã de contas | **Alto**: lançamentos já feitos em 121 não mudam |
| 2 | Convenção D/C e formato dos extractos moçambicanos | Pedir ficheiros reais (BIM, BCI, Standard Bank, M-Pesa, e-Mola: nomes a confirmar) | parser | Médio: movimentos importados ao contrário têm de se apagar |
| 3 | Numerário fora de sessão aberta conta no saldo? | Sim: saldo da 111 no razão em vez das sessões (confirmar que a 111 bate com o Caixa, suposição) | T-35, D | Baixo |
| 4 | Reabrir uma reconciliação | Não na 1.ª entrega; só cancelar antes do fecho | estados | Baixo (acrescenta-se) ; um fecho errado fica para sempre |
| 5 | Chave de duplicados | Como D-2 | T-12 | Alto depois de haver dados |
| 6 | Agregação N:M (um depósito de várias vendas) | Portar só a manual (já é pouco código); automática não existe | T-22 | Baixo |
| 7 | Vendas POS em M-Pesa/cartão caem na 121 sem distinguir conta (V13: devolução sem conta vale 121) | Verificar no Java quando houver subcontas (suposição) | POS | Alto |

**Difícil de desfazer**: plano de subcontas; chave de duplicados; modelo do estado por partida; mapas de fecho gravados (imutáveis).
**Riscos**: valor da reconciliação depende dos ficheiros reais; lançamento manual abre uma porta nova no razão (permissões e datas: sem períodos fechados, nada impede lançar no passado); pesos de confiança são inventados (o próprio código o diz, `M:~82`).

## 11. Estimativa relativa a Compras (1,0)

| Medida | Compras | Tesouraria |
|---|---|---|
| Linhas de serviço | 1620+660 = 2280 | 2580+1141 = 3721 (projecção muito comentada) |
| Tabelas | ~17 | ~9 |
| Operações | ~30 | ~27 |
| Grupos de ecrãs | 7 | 7 |
| Lançamentos automáticos | 2 | 0 |
| Peças novas no Núcleo | contas a pagar, etc. | lançamento manual, subcontas, 2-3 interfaces, leitura CSV/XLSX |

**0,8** (intervalo 0,7–1,0; juízo, não fórmula): menos tabelas e nenhuma numeração, hash ou stock; mais algoritmo (parser, motor, mapa). Só reconciliação ≈ 0,6; projecção sem Compras/RH ≈ 0,25; ligar contas a pagar e folhas depois ≈ 0,05.

## 12. Lido e suposto
- Inteiros: `P`, `I`, `M`, `MS`, `RM`, `F`, `RS`, regras-sugestao, consulta, validações de reconciliação e tesouraria, acções das duas, `projecao.interface`, `PS` da linha 50 ao fim, `fora-de-fecho-e-abertura`, `reconciliacao.prisma`.
- Parcial ou pesquisado: `cont`, `rbac.ts`, `modulos.ts` (catálogo visto), Faturação, RH e Caixa (só linhas citadas); testes só pelos nomes (e não abertos um a um: as ligações regra→teste vêm dos títulos).
- Não abri: ADR-0036 e ADR-0038 (só o início do 0036; as regras vêm do código), `dfc.*`, quase todos os TSX, golden da projecção, testes de integração de tenant. Não comparei ADR com código.
- Java: interfaces `ContasBancarias`, `Lancamentos`, `Gaveta`, `Modulo`, `UsoDoModulo`, V5, V12, excertos de V4/V6/V7/V13 e de `api-v1.yaml`.

## 13. Conferido pelo orquestrador
Lido no código: T-8, T-9, T-12, T-18, T-22, T-26, T-35, T-38, D-5. Contas do cenário do §9 refeitas à mão e certas. Corrigido: as repetidas não desaparecem sem aviso, aparece a contagem.
ADR-0038 lido e comparado (está «Proposto»): concorda com o código na chave de duplicados (a referência domina, de propósito), nas passagens, na tolerância e no saldo reconciliado. Duas diferenças: o ADR diz que a correspondência é N:M com agregação limitada, mas o motor nunca propõe agregados (T-22); e o ADR regista que o exemplo numérico da RF §16 tem um sinal trocado, por isso não serve de teste.
