# Activos (ATIVOS): regras do gespro (commit 4362766)

Referências (em `services/inventario/`): `am` = amortizacao.service · `at` = ativos.service · `ma` = manutencao.service · `if` = inventario-fisico.service · `ac` = actions/inventario.actions · `val` = lib/validations/inventario-ativos · `sch` = prisma/schema/inventario.prisma · `cp` = compras/conta-pagar.service.
Testes: `T118` = test/integration/activos-movimentacao-amortizacao-118 · `T117` = test/integration/activos-inventario-fisico-117 · `TU` = services/inventario/inventario.test.
Destino: **P** portar · **D** diferença esperada (paridade.md, com teste) · **N** não portar. Java: cópia c103b99. Nada foi corrido no gespro; os valores de §9 vêm de uma simulação minha em Python da aritmética de `am:231-255`.

## 0. Âmbito e tamanho

- TypeScript: `at` 602 + 218 (interface), `am` 344 + 99, `ma` 251 + 120, `if` 421 + 178, `val` 368 (2601 no total). Ecrãs `.tsx`: activos 2202, manutenção 1301, físico 1255, categorias 794, amortização 249, abate 130 linhas.
- **`if` é de activos, não de stock**: só lê `Ativo` e `ContagemInventario` (`if:181-207`). O stock é `contagem-stock.service.ts` (663, INVENTARIO). Mas o catálogo deixa `/inventario/fisico` no INVENTARIO, com `inventario:write` (`lib/modulos.ts:165-171`, `ac:319-372`): um cliente sem ATIVOS teria o ecrã. No desktop: passa para ATIVOS (**D**).
- `Localizacao` é do INVENTARIO no gespro e é a razão escrita da dependência ATIVOS → INVENTARIO (ADR-0051:96).
- **Um activo não é um `Produto`**: `Ativo` não tem `produtoId` (`sch:363-414`). Só a peça de manutenção aponta opcionalmente para `Produto` (`PecaManutencao.produtoId`), que é do Núcleo, e não mexe em stock.
- Fora, recomendado: exportação CSV (sem chamador), equipa do inventário físico, `DIGITOS_ANOS`, `SALDOS_DECRESCENTES` e `UNIDADES_PRODUCAO` (ver D-1), `qrCode`/`rfidTag` como funções (ficam só os campos, se houver).

## 1. Regras

### 1.1 Registo e categorias

| # | Regra | Prova | Teste | Dest. |
|---|---|---|---|---|
| A-1 | Categoria: código (≤20), nome, método (default LINEAR), vida útil 1–100 anos, valor residual em fracção 0–1, campos de manutenção preventiva. Código não se edita | `val:83-100` | `val.test` (3 casos) | P |
| A-2 | Os valores da categoria **não são aplicados** ao activo: o formulário nasce com vida 5 e LINEAR, e `valorResidualPct` só é lido pelo próprio ecrã de categorias | novo-ativo-form.tsx:42-45; `git grep valorResidualPct` | sem teste | D: a categoria preenche o activo |
| A-3 | Activo: `codigoInterno` escrito pelo utilizador, único, imutável na actualização; valor de compra > 0; residual ≥ 0 opcional; vida 1–100; localização obrigatória; estado inicial default NOVO | `val:117-147`, `sch:408`, `at:261-283` | `TU` (estados) | P |
| A-4 | Não há verificação residual ≤ valor de compra (com residual maior a quota dá 0) | `val:127-128`, `am:249-252` | sem teste | D: recusar |
| A-5 | Referências (categoria, local, fornecedor, responsável, departamento, projecto) têm de existir | `at:249-258` | testes #659 | P (departamento e projecto: só se o módulo existir) |
| A-6 | `actualizarAtivo` aceita tudo menos o código, incluindo `estado`, valor de compra, vida e método, mesmo com amortizações feitas | `val:150`, `at:285-308` | sem teste | D: estado nunca; base de cálculo bloqueada depois da 1.ª quota |
| A-7 | Arquivar é soft delete; o servidor aceita qualquer estado, o ecrã só mostra o botão em BAIXADO | `at:339-342`, ativo-acoes.tsx:50 | sem teste | D: só BAIXADO ou sem quotas |
| A-8 | Documento anexo: a chave do objecto tem de ser da pasta deste activo; remover apaga o ficheiro (falha não bloqueia) | `at:346-414` | #833, #865 | P (contrato `Ficheiros`, SHA-256) |

### 1.2 Amortização

| # | Regra | Prova | Teste | Dest. |
|---|---|---|---|---|
| A-10 | Base = valor de compra − residual (null = 0). Quota linear = base / (anos × 12), em `Decimal` | `am:28`, `am:228-240` | `T118:312` (48000/4 anos = 1000,00; com residual 8000 = 833,33) | P |
| A-11 | **Primeiro mês**: o mês civil de Maputo da aquisição leva quota inteira, sem pro rata por dias; mês anterior recusado (`AMORTIZACAO_ANTES_AQUISICAO`) | `am:219-226` | `T118` («adquirido depois do mês») | P |
| A-12 | Mês posterior ao corrente de Maputo recusado (`AMORTIZACAO_MES_FUTURO`). O mês corrente, ainda não terminado, é aceite | `am:134-143`, `am:206` | `T118` | P |
| A-13 | Acumulado anterior = soma das quotas **gravadas** de meses anteriores ao pedido (os posteriores não contam) | `am:232-236` | `T118:343` | D-2 |
| A-14 | Teto: se acumulado + quota > base, quota = base − acumulado; negativa vira 0. Assim não passa abaixo do residual | `am:248-255` | sem teste real (`TU:142-182` não chama o serviço) | P |
| A-15 | **Arredondamento**: a quota não é arredondada no código; a coluna `Decimal(18,2)` arredonda ao gravar (meio para cima) e a soma seguinte usa o arredondado | `am:257-264`, `sch:536-538` | `T118:330` | P: HALF_UP a 2 casas, explícito |
| A-16 | **Última quota**: só há acerto quando a quota arredondou para cima. Se arredondou para baixo, não há acerto no último mês: sai uma quota extra de cêntimos no mês N+1 | `am:249` (só reduz) | sem teste | D: o mês N leva base − acumulado |
| A-17 | **Paragem**: não há. Depois de totalmente amortizado, cada corrida continua a gravar linhas de quota 0 enquanto o activo estiver EM_USO | `am:278-286`, `am:250-252` | sem teste | D: não gravar quota 0 |
| A-18 | **Repetir o mês**: único (activo, ano, mês) + leitura prévia → `AMORTIZACAO_JA_CALCULADA`; o lote salta os já feitos e trata P2002 como «não se aplica» | `sch:549`, `am:209-212`, `am:283`, `am:297-303` | `T118:346` | P |
| A-19 | Lote: só `estado = EM_USO` e não apagados; um activo de cada vez, **cada um na sua escrita**, erros recolhidos; sem transacção global | `am:270-307` | `T118:312` | D: uma transacção por mês |
| A-20 | A acção individual não olha ao estado: amortiza NOVO, OBSOLETO ou BAIXADO | `am:213-217`, `ac:291-297` | sem teste | D: só EM_USO e EM_MANUTENCAO |
| A-21 | Não há job: é um botão «Processar amortização do mês», só para o mês corrente | processar-amortizacao-mes.tsx; `app/api/cron` sem rota | `T118` | D: deixar escolher meses em atraso, por ordem |
| A-22 | Ecrã e detalhe mostram o acumulado/líquido da **última linha criada** (`createdAt`), não a do último mês; % = acumulado / valor de compra | `at:68-72`, `at:92-99` | sem teste | D: por (ano, mês) |
| A-23 | `SALDOS_DECRESCENTES`: quota = líquido × 2/anos/12, sobre o valor líquido **mensal**; não muda para linear | `am:242-246` | sem teste | N (D-1) |
| A-24 | `DIGITOS_ANOS`: base × (anos − ano decorrido) / (n(n+1)/2) / 12, por anos a contar da aquisição; depois da vida útil dá 0 | `am:43-47` | sem teste | N (D-1) |
| A-25 | `UNIDADES_PRODUCAO` calcula linear em silêncio; não há dado de produção | `am:50-51` | sem teste | N (D-1) |
| A-26 | `calcularPlano` (pré-visualização) acumula **sem** arredondar, usa o mês em fuso do servidor (`getMonth`) e diverge do processado | `am:84-97`, `am:186-187` | sem teste; sem ecrã | D: mesma função do processamento |
| A-27 | **Taxas legais**: não existem no código. Não há tabela, código fiscal por categoria nem fonte citada (`git grep` por decreto/tabela de amortização: nada). Vida útil é livre | `val:89`, `val:129` | — | ver D-3 |

### 1.3 Movimentos, abate, manutenção

| # | Regra | Prova | Teste | Dest. |
|---|---|---|---|---|
| A-30 | Movimento: tranca o activo (`FOR UPDATE`), origem (local e responsável) lida no servidor, destinos validados, BAIXADO recusado; tudo numa transacção | `at:499-567` | `T118:200-290` | P |
| A-31 | Só `TRANSFERENCIA` muda local/responsável, e tem de mudar algo (`MOVIMENTACAO_SEM_ALTERACAO`); o estado não muda. Os outros tipos só registam | `at:529-545` | `T118:200-302` | P (tipos: só TRANSFERENCIA, EMPRESTIMO, DEVOLUCAO) |
| A-32 | Confirmar movimento: uma vez; quem confirma vem do cliente | `at:569-580` | sem teste; sem ecrã | N |
| A-33 | Mudança de estado: valida a máquina, grava movimento (`BAIXA` ou `AJUSTE`) e actualiza, sem transacção nem tranca | `at:310-337` | `TU:107-123` | P + D (transacção) |
| A-34 | **Abate pelo ecrã = mudar o estado para BAIXADO**, com `ativos:write`: sem valor, sem lançamento, sem última quota | `ac:195-204`, ativo-acoes.tsx:54,101 | sem teste | D: operação própria, `ativos:admin`, com lançamento |
| A-35 | `registarAbate` (`ativos:admin`) existe sem ecrã; **ignora `valorRealizado`**, não lança e não abre transacção | `am:318-336`, `ac:306-316` | sem teste | N (substituído) |
| A-36 | Manutenção: tipos preventiva/correctiva/inspecção/calibração; peças com `custoTotal` enviado pelo cliente, sem conferir quantidade × custo | `val:232-255`, `ma:150-158` | sem teste | P; total calculado (**D**) |
| A-37 | Iniciar põe o activo EM_MANUTENCAO (transição inválida é engolida); concluir devolve a EM_USO; **cancelar não devolve** | `ma:196-215` | `TU:115-119` (só máquina) | D: cancelar devolve o estado anterior |
| A-38 | Os custos da manutenção (estimado, real, mão-de-obra, peças) não lançam nem criam conta a pagar; o real não tem campo no ecrã | `ma:165-182`, limitacoes-conhecidas.md:40 | sem teste | P (informativos) |
| A-39 | Próxima manutenção e intervalo são só campos: nada agenda a seguinte; `intervaloPreventivaDias` e `alertaManutencaoDias` da categoria nunca são usados | `ma:156-158`; `git grep` | sem teste | N os da categoria |

### 1.4 Inventário físico de activos

| # | Regra | Prova | Teste | Dest. |
|---|---|---|---|---|
| A-40 | Iniciar fotografa local, responsável e estado de cada activo no âmbito (listas de locais e categorias; vazias = todos, incluindo BAIXADO) | `if:180-210` | `T117:190` | P, sem os BAIXADO |
| A-41 | Registar contagem só EM_ANDAMENTO, com o inventário trancado; discrepância = não encontrado, outro local ou outro estado (responsável não conta) | `if:280-331` | `T117:207-336` | P |
| A-42 | Concluir exige tudo contado | `if:213-221` | `T117:249-260` | P |
| A-43 | Reconciliar muda o local e grava movimento AJUSTE; «não encontrado» não faz nada; sem transacção; sem ecrã (a interface diz que concluir reconcilia: não reconcilia) | `if:350-411` | sem teste | P o ajuste de local, numa transacção (**D**) |

Datas: quotas por mês de Maputo (`am:124-130`). Limites: listagens 25/100; ecrãs de amortização e abate mostram 50 sem paginação efectiva.

## 2. Estados

| Entidade | Transições declaradas | Quem escreve de facto |
|---|---|---|
| Activo | NOVO→EM_USO\|BAIXADO; EM_USO→EM_MANUTENCAO\|EM_TRANSFERENCIA\|OBSOLETO\|BAIXADO; EM_MANUTENCAO→EM_USO\|OBSOLETO\|BAIXADO; EM_TRANSFERENCIA→EM_USO\|BAIXADO; OBSOLETO→BAIXADO; BAIXADO terminal (ativos.interface, `TRANSICOES_ATIVO`) | criação, botões de estado, manutenção. EM_TRANSFERENCIA só pelo botão (a transferência não o usa). `actualizarAtivo` salta a máquina (A-6) |
| Manutenção | AGENDADA→EM_ANDAMENTO\|CANCELADA; EM_ANDAMENTO→ORCAMENTO\|CONCLUIDA\|CANCELADA; ORCAMENTO→EM_ANDAMENTO\|CANCELADA | todas pelo ecrã |
| Inventário físico | PLANEJADO→AGENDADO\|CANCELADO; AGENDADO→EM_ANDAMENTO\|CANCELADO; EM_ANDAMENTO⇄PAUSADO; EM_ANDAMENTO→CONCLUIDO\|CANCELADO; PAUSADO→CANCELADO (interface:99-106) | pelo ecrã |

Proposta: tirar NOVO→BAIXADO do botão genérico e EM_TRANSFERENCIA (estado sem efeito). NOVO não amortiza, o que dá a «data de entrada em uso» implicitamente, mas o mês inicial continua a ser o da aquisição (D-5).

## 3. Lançamentos

**O módulo não lança nada.** Aquisição, amortização, manutenção, abate e venda não tocam na contabilidade: `am` não importa o serviço contabilístico, `lancamentoContabilId`, `contaDebitoId` e `contaCreditoId` nunca são escritos pelo processamento (`am:257-266`), `T118:327,337` prova «sem lançamento» e o manual manda lançar à mão (03-inventario.md:263). Não há venda de activo de todo.

Aquisição: **não há ligação a Compras** (nenhum serviço de compras cria `Ativo`). O único caminho é uma conta a pagar manual com a conta 32x escolhida e `tipoAquisicao = ATIVOS`: D conta escolhida (base) + D 44322 (IVA) / C 421 (total) (`cp:138-141`, `cp:188-194`, `cp:329`), com número de documento obrigatório (`cp:271`). Usa 421, não 4611; não cria o activo.

Proposta para o desktop (**D**, tratamento contabilístico **a confirmar por contabilista**, (suposição)); todas as contas existem na V6 e aceitam lançamentos:

| Facto | Diário | Débito | Crédito | Data | Estorno |
|---|---|---|---|---|---|
| Quota do mês (um lançamento por mês) | OP | 651 (intangível: 652) | 382 (383) | fim do mês de Maputo; mês corrente: hoje | anular o mês inteiro, só o último |
| Abate | OP | 382 (acumulado) + 6832 (líquido) | 32x/33x (custo) | data do abate | `Lancamentos.estornar` |
| Venda com ganho | OP | 459 (total) + 382 | 32x (custo) + 44331 (IVA) + 7631 (preço − líquido) | data da venda | idem |
| Venda com perda | OP | 459 + 382 + 6831 | 32x + 44331 | idem | idem |
| Aquisição | — | já coberta pela conta a pagar manual (Núcleo) | — | — | — |
| Manutenção | — | gasto entra pela conta a pagar (63221) | — | — | — |

Contas V6 confirmadas: 321–329, 3211, 331–334, 342/343, 382/383, 421, 4611, 44322, 44331, 459, 651–653, 6831, 6832, 63221, 7421, 7631. As-mãe 32, 38, 65, 68 não aceitam lançamentos.

## 4. Numeração

Nenhuma. `codigoInterno` do activo e `codigo` do inventário físico são escritos à mão (`val:118`, `val:303`); sem série, sem ano, sem tranca. Recomendo manter (o cliente tem etiquetas próprias). Lançamentos: numerados pelo diário (contrato `Lancamentos`).

Períodos fechados: o módulo não os consulta (não lança). O Java ainda não tem fecho (paridade.md:11); quando houver, quota, abate e venda são recusados pelo `Lancamentos`.

## 5. Permissões e ecrãs

| Permissão | ADMIN | GESTOR | OPERADOR | FINANCEIRO | LEITURA | Usa-se em |
|---|---|---|---|---|---|---|
| `ativos:read` | sim | sim | sim | sim | sim | 4 rotas, plano, pesquisas |
| `ativos:write` | sim | sim | sim | não | não | categorias, activos, **estado (inclui BAIXADO)**, documentos, movimentos, manutenções |
| `ativos:admin` | sim | não | não | não | não | amortização (individual e lote), `registarAbate` |

Provas: rbac.ts:203-205, 423, 467, 514, 543; Java V4 já semeia igual. Quem faz contabilidade (FINANCEIRO) não pode processar amortizações: decidir (D-6). Inventário físico usa `inventario:write`/`:admin`.

Ecrãs: `/inventario/ativos` (lista, novo, detalhe com abas incl. amortização e movimentos, editar, movimentar); `/inventario/categorias`; `/inventario/manutencao` (lista, nova, detalhe, editar); `/inventario/amortizacao` (EM_USO, valor, líquido, %, botão do mês); `/inventario/abate` (só lista BAIXADO); `/inventario/fisico` (inventário, contagens); `/inventario` (KPIs) e `/inventario/relatorios` (ligações).
Acções sem ecrã: amortizar um activo, plano, `registarAbate`, confirmar movimento, equipa, justificar discrepância, reconciliar.

## 6. Dependências

| Precisa de | Dono | Interface | Obrigatório |
|---|---|---|---|
| Gravar e estornar lançamentos | Núcleo | `nucleo.Lancamentos` (existe) | sim |
| Taxa de IVA na venda | Núcleo | `nucleo.TaxasDeIva.exigirVigentes` (existe) | na venda |
| Fornecedor (nome, existe) | Núcleo | falta consulta pública | não |
| Utilizador (responsável, técnico) | identidade | falta consulta de utilizadores activos | sim |
| Ficheiros anexos | contratos | `Ficheiros` (existe) | sim |
| Produto das peças | Núcleo | `nucleo.Produtos` (existe) | não |
| Conta a pagar de aquisição | Núcleo | nasce com Compras (ainda não existe no Java) | não |
| Departamento / projecto | RH / Projectos | não ligar; deixar de fora | não |
| INVENTARIO | — | nada a chamar se os locais forem de ATIVOS | só no catálogo |

Ninguém lê Activos no gespro além dos KPIs de `/inventario`. Publicar uma consulta `ResumoDeActivos` só quando o Analytics a pedir. O mapa da DFC e a DRE lêem 65 no razão (contabilidade.service.ts:1920): sem lançamentos, a DRE do gespro omite a amortização.

## 7. Defeitos do gespro

| # | Defeito | Prova | Consequência | Recomendação |
|---|---|---|---|---|
| F-1 | Abate com `ativos:write`, sem valor nem lançamento; a operação protegida não tem ecrã | `ac:195-204` vs `ac:306-316`; `at:310-337` | um OPERADOR retira um bem do activo sem rasto contabilístico | operação de baixa só `ativos:admin`, com lançamento |
| F-2 | Nada é contabilizado | `am:257-266`, `T118:337` | balanço e DRE sem amortizações nem baixas | lançar no desktop (D) |
| F-3 | Preencher um mês antigo depois de meses posteriores ultrapassa a base | `am:232-236`, `am:248-251` | ex.: 48000/8000, mês 3 saltado, base completada no mês 61, depois mês 3 → acumulado 40666,67 > 40000 e líquido abaixo do residual; linhas posteriores ficam erradas | exigir ordem cronológica |
| F-4 | Mês perdido: o ecrã só processa o corrente e salta quem estiver EM_MANUTENCAO nesse dia | `am:281`; limitacoes:39 | gasto por reconhecer; no linear estica a vida útil, nos outros perde-se | processar atrasados; incluir EM_MANUTENCAO |
| F-5 | Sem tranca: duas corridas de meses diferentes lêem o mesmo acumulado | `am:232-264` | teto furado no fim da vida | trancar o activo |
| F-6 | Valor, vida e método editáveis depois de amortizar; estado editável por fora da máquina | `at:285-308` | histórico incoerente; BAIXADO ressuscita | bloquear |
| F-7 | Última quota sem acerto quando arredonda para baixo; linhas 0 eternas | `am:249-252` | mês N+1 de cêntimos; lixo | acerto no mês N, parar |
| F-8 | `DIGITOS_ANOS` deixa resto (0,04 no exemplo §9); saldos decrescentes não chega ao residual na vida útil (6539,93 em vez de 5000 aos 60 meses; com residual 0, nunca) | `am:43-47`, `am:242-246` | plano não fecha | só linear |
| F-9 | UNIDADES_PRODUCAO finge ser linear | `am:50-51` | método declarado falso | tirar |
| F-10 | Última linha por `createdAt` | `at:68-72` | valor líquido errado no ecrã após F-3/F-4 | ordenar por período |
| F-11 | Abate sem última quota nem data de fim; BAIXADO continua amortizável pela acção | `am:213-217` | gasto depois da baixa | A-20; quota até ao mês anterior à baixa |
| F-12 | Manutenção e estado fora de transacção; `catch` vazio; cancelar deixa o activo preso em EM_MANUTENCAO | `ma:196-217` | activo fora da amortização sem aviso | uma transacção |
| F-13 | Testes de «invariantes» fazem a própria conta e um é `x == x` | `TU:142-191` | o arredondamento não está provado | testes sobre o serviço |
| F-14 | Categoria não aplica método, vida, residual | A-2 | configuração sem efeito | aplicar |
| F-15 | Iniciar inventário físico: N upserts soltos e estado mudado no fim; o formulário não limita por local | `if:193-228`; limitacoes:41 | inventário a meio; conta tudo | transacção; usar o local |
| F-16 | Código sem chamador: exportação CSV (sem escape), `obterProximasManutencoes`, `obterAtivoPorCodigo`, `registarAbateAtivoAction`, `processarAmortizacaoMensalAction`, `calcularPlanoAmortizacaoAction`, `reconciliarInventarioAction` | `git grep` em `src`, `prisma/seed`, `scripts` | superfície morta | N |

Dinheiro: cálculo em `Decimal`; a vírgula flutuante entra só na validação (`z.coerce.number()` em `val:127-128,239-240`) e na formatação do ecrã.

## 8. O que já existe no Java

- `mz.gestpro.ativos` só com `package-info` (dependências: contratos, nucleo, inventario); `Modulo.ATIVOS` com prefixo `ativos`; permissões na V4; contas na V6; diários VD, CP, CX, BN, OP, SL, AB, EN, OT.
- Núcleo pronto: `Lancamentos` (com `estornar`), `TaxasDeIva`, `Maputo`, `Auditoria`, `Ficheiros`, `Produtos`. Inventário: `Armazens` (só `exigirActivo`).
- Falta: contas a pagar e pagamentos (Compras); consulta de fornecedor e de utilizadores; locais; fecho de períodos; documento fiscal para venda de activo (`Series.Tipo` não precisa de novo tipo se a venda for Fatura).

## 9. Proposta

Tabelas (10): `categoria_activo`, `local_activo`, `activo`, `movimento_activo` (só acréscimos), `documento_activo`, `amortizacao` (só acréscimos, único activo+mês), `corrida_amortizacao` (mês, lançamento), `baixa_activo` (abate ou venda), `manutencao_activo` (com peças em tabela filha só se houver ecrã), `inventario_activos` + `contagem_activo`.
`local_activo` próprio, não `armazem`: os armazéns contam para o limite da licença e uma sala não é um armazém.

Operações (~30): categorias 3 (C, E, E) · locais 3 · activos: listar C, ver C, criar E, actualizar E, arquivar E, estado E · movimentos C, E · documentos E, C, E · amortização: plano C, listar C, **processar mês M**, **anular último mês M** · **baixa (abate/venda) M** · **anular baixa M** · manutenção C, C, E, E, E · inventário físico C, C, E, E, E.

Ordem das trancas: corrida do mês (linha única ano-mês) → activos por id → (venda com Fatura: `Series.numerar`) → diário (`Lancamentos.registar`). Baixa: activo → diário.

Cenário de paridade (só o cálculo é comparável; lançamentos são D):

1. Activo 48 000,00, residual 8 000,00, 5 anos, linear, comprado em 2026-03-15. Base 40 000,00; quota 666,67. Meses 03/2026 a 01/2031: 59 × 666,67 = 39 333,53. **Mês 60 (02/2031): 666,47**; acumulado 40 000,00; líquido 8 000,00. Exercício de 2026 (10 meses): 6 666,70. Igual nos dois sistemas.
2. Activo 50 000,00, residual 0, 5 anos. gespro: 60 × 833,33 = 49 999,80 e **0,20 no mês 61**. Desktop: 59 × 833,33 = 49 166,47 e mês 60 = **833,53** (D).
3. Activo 1 vendido após 36 quotas: acumulado 24 000,12; líquido 23 999,88. Preço 30 000,00 + IVA 16% (suposição: venda de activo tributada à taxa normal) 4 800,00. D 459 34 800,00; D 382 24 000,12 / C 32x 48 000,00; C 44331 4 800,00; C 7631 6 000,12. Soma 58 800,12 dos dois lados.
4. Abate no mesmo momento: D 382 24 000,12; D 6832 23 999,88 / C 32x 48 000,00.
5. Referência se os outros métodos forem portados (48000/8000/5): dígitos: 1111,11 no ano 1, 888,89, 666,67, 444,44, 222,22; total 39 999,96. Saldos (50000/5000/5): 1666,67; 1611,11; 1557,41; só chega ao residual no mês 68.

## 10. Dúvidas

| # | Dúvida | Recomendação | O que muda | Custo de desfazer |
|---|---|---|---|---|
| D-1 | Portar os 4 métodos? | Só LINEAR na 1.ª entrega | 3 métodos, plano, testes | baixo (acrescentar depois) |
| D-2 | Meses em atraso | ordem cronológica obrigatória, sem saltos por activo | A-13, F-3 | médio: quotas gravadas são só acréscimos |
| D-3 | Taxas fiscais de amortização | não inventar: gespro não tem e não cita fonte. Perguntar ao contabilista; se entrarem, tabela com datas no pacote de taxas assinado (`taxas-v1`), como «vida mínima/taxa máxima» por classe, e guardar em cada quota a versão usada | formato do pacote, categoria com classe fiscal, parte não aceite fiscalmente | alto se o contrato do pacote sair sem isto; não é preciso na v1 do módulo |
| D-4 | Lançar automaticamente? | sim (F-2). Perguntar se algum cliente já lança à mão (duplicaria) | §3, idempotência | alto: lançamentos imutáveis |
| D-5 | Primeiro mês: aquisição ou entrada em uso; quota inteira | manter gespro (aquisição, inteira) até parecer | campo `data_entrada_em_uso` | alto depois de haver quotas |
| D-6 | FINANCEIRO processa amortizações? | sim, permissão nova só para processar | V-migração de permissões | baixo |
| D-7 | Venda de activo emite Fatura? | o documento fiscal é da FATURACAO, que ATIVOS não exige. v1: baixa por venda regista preço, IVA e número do documento emitido à parte; **perigo de IVA liquidado em dobro** se a Fatura também lançar. Decidir com o contabilista | dependência opcional, conta de rendimento da fatura | alto (fiscal) |
| D-8 | Aquisição a crédito: 421 ou 4611 | deixar o Núcleo como está (421) e perguntar | contas a pagar | médio |
| D-9 | Saldos de abertura: activos já parcialmente amortizados | campo «amortização acumulada inicial» e data de início, sem lançamento | cálculo e importação | médio; sem isto o 1.º cliente não migra |
| D-10 | Locais próprios ou armazéns | próprios | tabela | médio |
| D-11 | Inventário físico entra em ATIVOS | sim | catálogo de rotas | baixo |

Difícil de desfazer: D-3 (formato do pacote), D-4, D-5, D-7. Riscos: lei fiscal sem nenhuma fonte no repositório; paridade cobre só a aritmética; sem fecho de períodos pode amortizar-se um exercício já entregue; sem D-9 o módulo não serve quem já tem activos.

## 11. Estimativa relativa a Compras

| Medida | Activos | Compras |
|---|---|---|
| Linhas de serviço a portar | 602 + 344 + 251 + 421 = 1618, menos ~250 sem uso → ~1370 | 1620 + 660 = 2280 |
| Tabelas | ~10 | ~17 |
| Operações | ~30 | ~30 |
| Grupos de ecrãs | 6 (activos, categorias/locais, manutenção, amortização, baixa, inventário físico) | 7 |
| Lançamentos | 3 tipos, todos novos (sem referência) | vários, portados |
| Peças novas no Núcleo | consultas de utilizadores e fornecedor | contas a pagar e pagamentos |

**Factor 0,6** (linhas 0,60; tabelas 0,6; os lançamentos novos e os saldos de abertura compensam a lógica simples). Sem inventário físico: 0,5.

## 12. Lido e suposto

- Inteiros: `am`, `ma`, `at`, interfaces de amortização, activos e manutenção, `val`, state-machine, referencias-tenant, ecrãs de abate, amortização (página, tabela, botão).
- Parciais: `if` (a partir da linha 134), interface do físico (máquina), `ac` (150–433), `sch` (1–560), `cp` (120–215 e pesquisas), rbac.ts (405–560), `T118` (303–460 e nomes), `T117` (nomes), `TU` (135–191), V6, V10, V16, V23, ADR-0051 (linhas citadas), manual e limitações (secção de activos).
- Só pesquisados: restantes ecrãs, ADR-0037/0047, seeds, análise de arquitectura.
- Não abertos: `e2e/52-activos-movimentacao-amortizacao-118.spec.ts`, seed de demonstração, testes #833/#865, o `.docx`.
- (suposição): todo o tratamento contabilístico proposto em §3; IVA de 16% na venda; estimativa.

## 13. Conferido pelo orquestrador
Lido no código: A-10 a A-20, A-23 a A-26, A-34, A-35, F-1 a F-3, F-5, F-7 e as contas da V6 (651/652, 382/383, 6831/6832, 7631, 44322/44331). `git grep` confirma que `services/inventario` não chama a contabilidade. Cenários 1 a 4 do §9 e o exemplo de F-3 refeitos e certos.
O tratamento contabilístico do §3 é uma proposta sem referência no gespro: não se implementa sem contabilista.
