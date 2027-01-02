# Fase 3 (piloto): plano, modo «preparar»

Só leitura: nada foi compilado, testado nem corrido. Convenções:

- **[lido]**: visto no código, nos documentos ou na fonte externa citada. **[suposto]**: inferência ou proposta por provar.
- Caminhos relativos à raiz do repositório. O código da fase 2 foi lido nos ramos por integrar: `interface5` (1bfebc2), `copias` (13484cd, com alterações de outro agente por gravar), `remates`, `fase-2/integracao` (3272203). As linhas podem deslocar-se até à integração.
- gespro no commit `4362766`: **CS** = `apps/erp/src/server/services/financas/contabilidade.service.ts`; **AP** = `.../apuramento-iva.service.ts`; **FS** = `.../faturacao.service.ts`; **tp** = `.../__tests__/periodo-contabil.test.ts`; **ta** = `.../__tests__/apuramento-iva.test.ts`; **tpre** = `.../__tests__/apuramento-iva-preconditions.test.ts`; **ti/** = `apps/erp/test/integration/`.

## 0. O essencial

1. A actualização do Servidor já faz cópia, pára e migra, mas **não consegue voltar atrás**: o programa antigo é substituído antes de o nosso código correr, e não há marca de passo. É a peça de maior risco.
2. Portadas à letra, duas regras do gespro **impediriam qualquer fecho** nesta versão: `PRORATA_NAO_SUPORTADO` (uma linha isenta ou a 5% chega) e `INVENTARIO_NAO_REGULARIZADO` (um movimento de stock chega). Ambas passam a diferença esperada.
3. O critério 4 pede o ficheiro da AT, cujo formato oficial não conhecemos. Fecho e apuramento fazem-se sem ele; o critério fica **parcial** até haver formato.
4. Migrações: `remates` já tem `V21__recebimento_nao_cobrado.sql` e `copias` tem a V18. **A fase 3 começa na V22**, a confirmar no dia do arranque.

## 1. Critérios de aceitação

| # | Já existe [lido] | Falta | Como se prova | Dono |
|---|---|---|---|---|
| 1 Actualizar o Servidor | `instaladores/linux/gestpro-instalacao.sh:94-138`, `macos/…:135-172`, `windows/…ps1:126-175`: recusa versão mais antiga, pára, `pg_dump` para `copias-de-actualizacao/`, instala e arranca; o Flyway migra no arranque | Guardar o programa anterior, marca de passo, verificação antes de aceitar pedidos, reposição e retoma no arranque da máquina | Falha provocada em cada estado, nos 3 sistemas; versão antiga verdadeira | Não (assinatura: critério 10) |
| 2 Nenhum documento se perde | Cópia com o serviço parado; troca de bases por nome em `copias/Restauro.java:203-290` | Ponto de não retorno explícito. Hoje basta o porto escutar para um Posto poder vender antes de «verificado» | Contagens, últimos números e hashes iguais antes e depois; Posto a insistir durante a actualização | Não |
| 3 Actualizar os Postos | `cliente/src/Ligado.tsx:42,145-152` compara maior.menor e bloqueia; ligação com certificado fixado em `cliente/src-tauri/src/ligacao.rs` | Servir o pacote, assinatura, descarga e instalação | Posto N-1 contra Servidor N sem internet; byte alterado, outra chave, mais antigo | Chave de produção; palavra-passe de administrador em cada Posto |
| 4 Fechar o mês | `nucleo/contabilidade/LancamentosNaBase.java` (ponto único de escrita), balancete, `faturacao/DocumentosDoMes.java`, permissões na V4, contas e diário `OP` na V6 | Períodos, apuramento, fecho, reabertura, impedimentos, ecrã, paridade | Secção 3 e cenário novo na bancada | **Formato da AT**; contabilista a validar |
| 5 Renovação online | `licenciamento/LicencaDaInstalacao.importar`, chave da Instalação, `revisao` | Cliente HTTP, desafio assinado, interruptor, última tentativa | Servidor falso: sem rede, lento, resposta errada, licença de outra Instalação, repetida; captura do corpo enviado | Serviço do Licenciador (outra equipa), domínio |
| 6 Avisos | Licença a 30/15/7 dias, Tolerância, Leitura e relógio em `cliente/src/Avisos.tsx`; `consultarCopias` com `atrasada`; idade das taxas em `GET /taxas`; `consultarRegistoDeSeries` | Reunir tudo, disco, «o que fazer», base que não arranca | Um teste por aviso que o provoca e o faz desaparecer | Não |
| 7 Diagnóstico | `api/OperacoesDeDiagnostico.java:43`, `contratos/SeccaoDoDiagnostico`, `DiagnosticoTest`, comando Rust `guardar_diagnostico` | Pacote com o servidor parado; secções das partes novas | Alargar `DiagnosticoTest`: semear nome, NUIT e valores únicos e procurá-los em todo o ZIP | Não |
| 8 72 h, volume, cortes | Medição: registo de séries custa ~43 ms por emissão; 8 Postos ≈ 16 emissões/s | Gerador de volume, carga, corte de energia | Secção 4.4 | **Máquina Windows dedicada** e disco igual ao da loja |
| 9 #13 e #15 | Ver 1.1 | Ver 1.1 | Teste por ponto ou decisão escrita na issue | Fechar as issues |
| 10 Windows assinado | NSIS `perMachine` em português, WebView2 offline; provas em Windows Server | Assinatura, Win10 e Win11 limpos | `Get-AuthenticodeSignature` em todos os binários e instalação real | **Certificado, máquinas** |

### 1.1 Issues #13 e #15

**#13, serviço.** Pelo código, está feito: verificação de quem escreve (`servidor/servico/windows/comum.ps1:28`), registos no macOS (`mz.gestpro.servidor.newsyslog.conf`), `ExitTimeOut` 30 (`mz.gestpro.servidor.plist:29`, provado em `instaladores/macos/provar.sh:186`), processo por PID, cursor do journal, `/XJ`. Resta experimentar num **Windows em português**. Depende do dono.

**#15, identidade e API.**

| Ponto | Estado | Recomendação |
|---|---|---|
| `/recuperacao` sem limite | Deliberado: código de 120 bits, e bloquear deixaria qualquer um trancar a recuperação (`identidade/Acesso.java:197`) | Decisão escrita. O custo já está limitado pelo semáforo |
| Argon2id em 2 processadores | `PalavrasPasse.java:22`: `Semaphore(4)` fixo | `min(4, processadores)`, uma linha e um teste |
| Código e cópias | Resolvido no ramo `copias` | Fechar com a integração |
| HTTP malformado responde HTML | Não encontrei `ErrorReportValve` no código | Resposta curta sem versão do Tomcat, com teste por socket cru |
| Uma máquina ocupa as 1000 ligações | Não encontrei limite por endereço | Limite por endereço no conector; pôr folga acima das ligações de um Posto |
| Testemunho antigo ao mudar de servidor | Por fazer | Apagar o testemunho ao mudar de ligação (`Ligado.tsx`) |

## 2. Contratos a escrever em série

Ordem: 2.1 actualização → 2.2 Postos → 2.3 períodos → 2.4 renovação → 2.5 avisos → migrações → `api-v1.yaml` → jOOQ e cliente gerado → CI.

### 2.1 `docs/contratos/actualizacao-v1.md`: Servidor

**O problema [lido].** O NSIS, o dpkg e o pkg substituem os ficheiros antes de `instalar` correr (`instaladores/macos/preinstall:8` apaga `pacote`; no Linux o `prerm upgrade` só pára; em `windows/servidor.nsh:18-28` há `parar`, cópia, `instalar`). `versao.txt` escreve-se antes de migrar. O serviço arranca sozinho com a máquina, e um corte faz o programa novo migrar sem ninguém a verificar.

**Desenho proposto.**

- O programa corre de `programa/<versao>/`, nunca de `pacote/`. O instalador só entrega `pacote/`; `instalar` copia-o para a pasta da versão. Na primeira actualização, o `preinst`/`preinstall`/`PREINSTALL` do pacote novo copia primeiro o antigo para `programa/<anterior>/`. Guardam-se a actual e a anterior.
- Migra-se uma **cópia da base**, não a original: `CREATE DATABASE gestpro_nova TEMPLATE gestpro` no mesmo PostgreSQL, com o serviço parado. Um corte a meio da migração deixa a original intacta. A troca de nomes é uma transacção, como em `Restauro.java:269-270`. A antiga fica `gestpro_antes_<versao>` até à actualização seguinte.
- Mantém-se o `pg_dump` de hoje, para o caso de o próprio PostgreSQL ficar estragado.
- A mudança de versão **maior** do PostgreSQL fica fora: `instalar` recusa.

**Marca:** `<PastaBD>/actualizacao.json`, escrita com a função `escrever` que já existe (`.novo`, sync, mudar o nome), só administradores escrevem; a conta do serviço lê. Campos: `formato`, `id`, `de`, `para`, `estado`, `em`, `copia`, `baseAnterior`, `erro`.

| Estado | Já aconteceu | Se a energia faltar aqui |
|---|---|---|
| `PREPARADA` | Assinatura, versão e espaço conferidos; programa anterior guardado | Apaga a marca; arranca a antiga |
| `PARADO` | Serviço parado e **desactivado** | Repõe |
| `COPIADA` | `pg_dump` acabado; configuração e resumo (contagens, último número e hash por série) guardados | Repõe |
| `MIGRADA` | `gestpro_nova` migrada e conferida contra o resumo | Repõe: apaga `gestpro_nova` |
| `EM_PROVA` | Nomes trocados; serviço novo no ar só em `127.0.0.1`, a recusar escritas | Repõe: troca os nomes ao contrário |
| `ACEITE` | **Ponto de não retorno**: grava-se antes de abrir o porto à rede | Avança: arranca a nova |
| `A_REPOR` / `REPOSTA` | A voltar / versão antiga no ar, com o motivo | Continua a repor / nada |

Uma só regra para qualquer interrupção: **sem `ACEITE` volta-se atrás; com `ACEITE` avança-se.** Todos os passos se podem repetir.

- **Quem retoma:** um arranque único do sistema (`oneshot` no systemd, `RunAtLoad` no launchd, tarefa agendada como SYSTEM no Windows) que chama `gestpro-instalacao retomar`. O servidor lê a marca e recusa arrancar em qualquer estado que não seja `EM_PROVA`, `ACEITE`, `REPOSTA` ou sem marca.
- **Escritas durante a prova:** nenhuma, por três razões: escuta só em loopback, o ponto único recusa tudo menos CONSULTA com `ACTUALIZACAO_EM_CURSO` (503), e a Vigia das cópias não corre.
- **Verificação:** `/saude` com o certificado fixado (`servidor/servico/Saude.java`), integridade da cadeia, lançamentos equilibrados e o mesmo resumo de antes.
- **Registo externo de séries:** nada numera entre `PARADO` e `ACEITE`, logo o registo continua certo ao repor e não se decide nenhuma série. O teste tem de provar que o ficheiro não mudou um octeto.
- **`versao.txt`** só muda em `ACEITE`.
- **Falha depois de `ACEITE`:** já não há reposição automática. Pára, avisa e diz como usar a ferramenta `repor`, com decisão das séries.
- **Ferramenta:** acrescentar `migrar`, `conferir` e `verificar-pacote` a `Ferramenta.java:33` (ramo `copias`). Hoje há `repor` e `destino`, com códigos de saída 0 e 2–11.
- **Espaço exigido:** 2 × base + pacote + 200 MB; falta de espaço recusa antes de parar.
- **Autenticidade:** no Windows, Authenticode. Além disso, a versão **já instalada** confere um manifesto Ed25519 (`versao`, `sistema`, `arquitectura`, `sha256`, `tamanho`) com `gestpro-instalacao actualizar <ficheiro>`. Um pacote que se verifica a si próprio não prova nada; no Ubuntu, `apt install ./x.deb` directo não é verificado e o guia tem de o dizer.
- **dpkg depois de repor [suposto, a provar]:** o dpkg dirá a versão nova com o programa antigo a correr. `postinst` deve sair com erro, e `dpkg --configure -a` deve poder repetir a actualização.

Sem tabelas. Operação HTTP: nenhuma; o resultado aparece em `/avisos` e no diagnóstico.

### 2.2 Postos sem internet

- O pacote do Servidor leva o instalador do Posto de cada sistema, na mesma versão, e a respectiva assinatura.
- `GET /postos/actualizacao?sistema=&arquitectura=` devolve manifesto ou 204; `GET /postos/actualizacao/pacote?…` devolve o ficheiro em fluxo. CONSULTA e **sem sessão**: o Posto antigo é bloqueado antes do login e pode nem estar emparelhado. O instalador não é secreto. No máximo 2 descargas simultâneas (`DEMASIADAS_DESCARGAS`, 429).
- `pedir` corta aos 30 s e aos 10 MB [lido, `ligacao.rs`], por isso a descarga não pode usar esse caminho.
- Regra de versões: iguais em maior.menor funcionam; uma correcção pode esperar. O Servidor actualiza-se sempre primeiro. Nunca se instala uma versão menor ou igual.
- Ordem no Posto: descarregar → conferir → pedir confirmação → sair e instalar → voltar a abrir. Nunca com um talão por imprimir ou uma venda por confirmar.
- Erros no Posto: `PACOTE_RECUSADO`, `PACOTE_ANTIGO`, `SEM_ESPACO`, `INSTALACAO_RECUSADA`.
- **Meio recomendado: o plugin oficial do Tauri**, com versão exacta, chave pública própria e `configure_client` para fixar o certificado. Traz elevação no Windows e `.deb`; código próprio obrigaria a chamadas `unsafe`, hoje proibidas. Antes, um ensaio descartável confirma que aceita o nosso certificado e o provedor `ring`. Se falhar, comando Rust próprio.
- O instalador é `perMachine`: o Windows pede administrador em cada Posto. Um serviço auxiliar que o evitasse correria com privilégios altos; não se faz na fase 3.

### 2.3 `docs/contratos/periodos.md`

**Tabelas** (dono: `nucleo.contabilidade`; só acréscimos salvo indicação):

```sql
-- V22 (confirmar o número)
CREATE TABLE apuramento_iva (
  id uuid PRIMARY KEY, periodo text NOT NULL CHECK (periodo ~ '^\d{4}-(0[1-9]|1[0-2])$'),
  versao int NOT NULL, lancamento uuid UNIQUE REFERENCES lancamento,   -- nulo se tudo é zero
  liquidado numeric(18,2) NOT NULL, dedutivel numeric(18,2) NOT NULL, regularizacoes numeric(18,2) NOT NULL,
  credito_anterior numeric(18,2) NOT NULL, saldo numeric(18,2) NOT NULL,
  sem_iva_das_compras boolean NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL,
  UNIQUE (periodo, versao));
CREATE TABLE apuramento_iva_linha (apuramento uuid REFERENCES apuramento_iva, ordem int, conta text NOT NULL,
  taxa numeric(5,4), base numeric(18,2), imposto numeric(18,2) NOT NULL, divergencia numeric(18,2),
  PRIMARY KEY (apuramento, ordem));
CREATE TABLE apuramento_iva_estorno (apuramento uuid PRIMARY KEY REFERENCES apuramento_iva,
  lancamento uuid UNIQUE REFERENCES lancamento, motivo text NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL);
CREATE TABLE apuramento_iva_declaracao (apuramento uuid PRIMARY KEY REFERENCES apuramento_iva,
  entregue_em date NOT NULL, referencia text NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL);
CREATE TABLE fecho_periodo (id uuid PRIMARY KEY, periodo text NOT NULL, versao int NOT NULL,
  balancete jsonb NOT NULL, sem_custo_das_vendas boolean NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL,
  UNIQUE (periodo, versao));
CREATE TABLE reabertura_periodo (fecho uuid PRIMARY KEY REFERENCES fecho_periodo,
  motivo text NOT NULL, por uuid NOT NULL, em timestamptz NOT NULL);
```

O estado calcula-se: `FECHADO` = há fecho sem reabertura; `IVA_APURADO` = há apuramento sem estorno; senão `ABERTO`. Assim não há coluna de estado. Um trigger em `lancamento` recusa inserções num mês fechado, como última barreira.

**Trancas.** Consultiva `periodo:AAAA-MM`, **partilhada** para quem lança e **exclusiva** para apurar, estornar, declarar, fechar e reabrir. Não precisa de linha prévia. É o padrão de `nucleo:taxas`.

- Lugar: fim do nível 2 de `docs/contratos/servidor.md:92`, a seguir a `nucleo:taxas` e antes das sessões e das séries. Assim ninguém espera pelo fecho com uma série presa, que é a razão de gespro #754.
- Dois meses na mesma operação (cancelar uma nota): por ordem crescente.
- Quem fecha toma só `periodo:` e depois o diário `OP`: não pode cruzar-se com uma venda.
- O estado lê-se numa instrução **posterior** à tranca, senão vê-se o estado antigo.
- `Lancamentos.exigirPeriodoAberto(data, contas)` chama-se cedo; `LancamentosNaBase.gravar` volta a verificar. Chamadores [lido]: `Documentos.gravar:150`, `Liquidacoes:92`, `Recebimentos:137,167`, `NotasDeDebito:142`, `NotasDeCredito:190`.

**Operações** (prefixo `/contabilidade/periodos`):

| Operação | Permissão (já na V4) | Classe |
|---|---|---|
| `GET /` ; `GET /{mes}` com impedimentos | `financas:iva:mapas` | CONSULTA |
| `POST /{mes}/iva` | `financas:iva:apurar` | ESCRITA |
| `POST /{mes}/iva/estorno` (motivo ≥ 10) | `financas:iva:apurar` | ESCRITA |
| `POST /{mes}/iva/declaracao` | `financas:iva:declarar` | ESCRITA |
| `POST /{mes}/fecho` | `financas:fechar_periodo` | ESCRITA |
| `POST /{mes}/reabertura` (motivo) | `financas:periodo:reabrir` | ESCRITA |
| `GET /{mes}/iva/mapa` (CSV) | `financas:iva:mapas` | CONSULTA |

Em Leitura não se fecha nem se apura, como no gespro (ADR-0034), mas mapas e documentos do mês exportam-se. Um clique repetido devolve o fecho existente (`id` escolhido pelo Posto).

**Erros (409):** `PERIODO_FECHADO`, `PERIODO_IVA_APURADO`, `PERIODO_POR_TERMINAR`, `PERIODO_COM_IMPEDIMENTOS` (com a lista), `PERIODO_JA_FECHADO`, `PERIODO_NAO_FECHADO`, `PERIODO_JA_APURADO`, `IVA_JA_DECLARADO`, `NC_PERIODO_IVA_APURADO`, `ND_PERIODO_IVA_APURADO`.

**Impedimentos noutros módulos:** o Núcleo não lê tabelas do Caixa nem da Faturação. Define `ImpedimentosDoFecho { List<Impedimento> doMes(YearMonth) }`, e cada módulo implementa-a, como `AoTerminarCaixa`.

### 2.4 Renovação da licença: lado da Instalação

O contrato HTTP `renovacao-v1.yaml` é da outra equipa. O que precisamos dele:

- Dois passos: pedir um desafio; responder com `{id, revisao, versao, desafio, assinatura}`, assinado pela chave da Instalação. Nada mais: nem nome, nem NUIT, nem Postos.
- «Não existe» e «nada de novo» são a mesma resposta. A resposta traz, se houver, o ficheiro de licença tal como no ficheiro manual, o pacote de taxas e a última versão publicada.
- A Instalação **não confia no canal**: passa o ficheiro por `LicencaDaInstalacao.importar` e as taxas pela importação normal. Um servidor comprometido só consegue não responder.

Do nosso lado: tabela `renovacao` (uma linha: `ligada`, `mudada_por`, `mudada_em`, `tentada_em`, `resultado`). Operações `GET /licenca/renovacao` (CONSULTA), `PUT /licenca/renovacao` e `POST /licenca/renovacao/agora` (MANUTENCAO: têm de passar em Leitura). Resultados: `RENOVADA`, `NADA_DE_NOVO`, `SEM_LIGACAO`, `RECUSADA`.

- Uma vez por dia, a uma hora derivada do `id` para não irem todas juntas; de hora a hora nos últimos 7 dias. Em `SmartLifecycle`, como a Vigia.
- Pedido à rede **fora** de transacção; 10 s de limite e 1 MB de resposta; endereço fixo no programa.
- Ligada por omissão, com o ecrã a dizer exactamente o que envia. Difícil de desfazer: o endereço, que fica dentro de cada versão entregue.
- Tranca só `licenciamento:licenca`, a que `importar` já usa.

### 2.5 Avisos

Interface `contratos.FonteDeAvisos { List<Aviso> avisos() }`, um por módulo; `Aviso(codigo, gravidade, desde, dados)`. `GET /avisos`, CONSULTA. **Calculados, nunca gravados.** Uma fonte que falha dá `AVISO_INDISPONIVEL` e não derruba as outras. O texto e «o que fazer» ficam no cliente, por código.

| Código | Quando [suposto, ajustar no piloto] | O que fazer |
|---|---|---|
| `COPIA_ATRASADA` | A regra `atrasada` de `consultarCopias` | Ligar o disco; copiar agora |
| `RESTAURO_POR_TESTAR` | O teste falhou ou passou o prazo da Vigia | Repetir; se falhar, trocar o disco |
| `DISCO_CHEIO` | < 2 GB aviso; < 500 MB urgente. A emissão pára aos 200 MB [lido] | Libertar espaço no disco indicado |
| `LICENCA_A_ACABAR` | Já existe no cliente | Renovar |
| `TAXAS_ANTIGAS` | > 180 dias | Importar o pacote de taxas |
| `SERIE_RECUADA` | `SERIES_POR_CONFIRMAR` | Abrir a decisão das séries |
| `ACTUALIZACAO_REPOSTA` | Marca em `REPOSTA` | Continua a vender; enviar o diagnóstico |
| `MES_POR_FECHAR` | Depois do dia 10 | Abrir os impedimentos |

**Base que não arranca:** o servidor também não arranca (o Flyway precisa dela), logo nenhuma API o pode dizer. Com `SERVIDOR_INACESSIVEL`, a janela mostra os passos; na máquina do Servidor, `gestpro-instalacao diagnostico` junta estado dos serviços, versões, espaço, marca e os registos **filtrados**. Os registos do PostgreSQL podem trazer valores das linhas em `DETAIL`: incluir só código de erro e hora, nunca o texto.

## 3. Fecho do mês: regras do gespro

| # | Regra | Fonte | Teste | Destino |
|---|---|---|---|---|
| R1 | Não se lança num mês fechado; período trancado antes de série e diário | CS:586-610, 2717-2751 | ti/periodo-trancamento.test.ts:222,299,368,770,800 | Portar |
| R2 | IVA apurado recusa documentos do mês, mesmo a 0% | CS:613-658; FS:1153,1649,2358 | ti/iva-apurado-guarda-564.test.ts:230-309; ti/iva-apurado-documento-zero-622.test.ts | Portar |
| R3 | Não se cancela NC/ND de um mês com IVA apurado | FS:2218, 2596 | `nc-accoes.test.ts`:962-1027 | Portar |
| R4 | O mês é o do dia civil de Maputo | ADR-0033 §2; `lib/periodo-fiscal.ts` | `periodo-fiscal-fuso.test.ts`:30-49; tp:139 | Portar (já é assim em `gravar`) |
| R5 | Exercício com 13 períodos, criado a 1 de Dezembro | CS:2128-2145 | tp:148-186 | **Não portar**: o mês não precisa de ser criado |
| R6 | O fecho devolve todos os impedimentos de uma vez | CS:2328-2513 | tp:344 | Portar |
| R7 | Rascunhos impedem | CS:2361 | tp:265 | Não portar: aqui não há rascunhos |
| R8 | Caixa aberto no mês impede | CS:2373-2387 | tp:274 | Portar, pela interface de impedimentos |
| R9 | Reconciliação bancária em curso | CS:2389 | tp:283 | Não portar: Tesouraria, fase 4 |
| R10 | Vendas POS por integrar | CS:2405 | ver CS | Não portar: aqui lança-se sempre logo |
| R11 | Documento sem lançamento impede, com lista | CS:2412-2456 | tp:306-314 | **Diferença**: impossível por FK (`V7:26`, `V13:35,93`); em vez disso corre a verificação de integridade |
| R12 | Balancete desequilibrado | CS:2461 | tp:326 | Portar (barreira; não deve acontecer) |
| R13 | O mês anterior tem de estar fechado | CS:2465 | tp:335 | Portar, **mas também entre anos**: sem exercícios, a excepção do gespro perde sentido. O primeiro mês com movimento não exige anterior |
| R14 | IVA por apurar impede | CS:2478 | ti/periodo-13:239 | Portar |
| R15 | Inventário por regularizar impede | CS:2271-2303 | tp:471-678 | **Diferença**: não impede; ver 3.1 |
| R16 | Fotografia do balancete e auditoria na mesma transacção | CS:2173-2268 | ti/periodo-trancamento.test.ts:599-756; ti/evidencia-fecho-838.test.ts:286 | Portar |
| R17 | Reabrir exige motivo, permissão própria e IVA não declarado | CS:2521-2620 | tp:692-773 | Portar; **diferença**: só o último mês fechado (o gespro deixa um buraco na ordem) |
| R18 | Fecho automático por calendário | CS:2634-2697 | ver CS | Não portar |
| R19 | Apuramento: recusa fechado ou já apurado | AP:292, 297 | tpre:122 | Portar |
| R20 | Operações fora de 16% recusam o apuramento | AP:399-464 | tpre:244-283; ti/apuramento-iva-prorata-isentas.test.ts:313-385 | **Diferença**; ver 3.2 |
| R21 | Partidas: saldar 4432x, 4433x, 4434x contra 4435; líquido em 4437 ou 4438 | AP:139-241 | ta:98-232, 338-405 | Portar à letra, função pura |
| R22 | Crédito do mês anterior entra | AP:494-513 | ta | Portar: um mês só com devoluções dá crédito |
| R23 | Lançamento no diário OP, com data do fim do mês; zero não gera lançamento | AP:534, 575-594 | ta:174 | Portar |
| R24 | Base por documentos e divergência acima de 0,01 | AP:247-256, 686-753 | ta:248-275 | Portar, por taxa (o gespro só faz 16%) |
| R25 | Estorno com data do fim do mês, só apurado e aberto | AP:759-811 | ti/apuramento-iva-estorno-concorrente.test.ts:182-370; -estorno-periodo-fechado:166-227 | Portar |
| R26 | Declarar: data e referência; definitivo | AP:817-849 | ver AP | Portar |
| R27 | O gespro não verifica se o mês acabou | AP:262-680 | (ausência) | **Diferença**: `PERIODO_POR_TERMINAR` |
| R28 | Mapa sai do que foi gravado, não se recalcula | ADR-0034 §8; `api/financas/iva/mapas/[periodo]/route.ts` | ti/apuramento-iva-reproducibilidade:206,340 | Portar declaração e clientes; fornecedores com Compras |

Acrescentam-se dois impedimentos próprios: séries por confirmar e integridade falhada. Um mês sem movimento também se fecha.

O gespro deixa «Proposto» o ADR-0033 e diz que a parte legal do ADR-0034 é a menos sólida. **O contabilista do piloto tem de validar R20–R24.**

### 3.1 Sem custo das vendas

O fecho é um **fecho de IVA e de receitas, não um apuramento de resultado**. Consequências:

- O balancete fechado mostra vendas sem custo: a margem aparece igual à receita e as existências não mexem nas contas.
- O fecho grava `sem_custo_das_vendas = true`, e ecrã e mapa dizem-no por extenso. Quem confirma tem de o ler.
- Se Compras chegar na fase 4, os meses já fechados **não se corrigem para trás**: a regularização entra no primeiro mês aberto.

### 3.2 IVA sem compras

- O pro rata só reparte IVA dedutível. Sem Compras o dedutível é zero, logo o resultado é o mesmo com ou sem isentas. Recusar não protege nada e impedia fechar qualquer loja com um produto isento.
- Recusa-se, isso sim, se alguma conta 4432x tiver saldo: `PRORATA_NAO_SUPORTADO` volta aí a valer.
- O valor em 4437 **não é o imposto a entregar**: falta o IVA das compras, que o contabilista desconta fora do sistema. O mapa chama-lhe «IVA liquidado nas vendas», nunca «a pagar».

### 3.3 Sem ficheiro da AT

Não impede o fecho: seria impedir sempre. Exporta-se `GET /faturacao/documentos-do-mes`, com o aviso «não é o ficheiro oficial». O serializador oficial entra depois, com versão, sobre os mesmos dados. **O critério 4 não se dá por cumprido até lá.**

### 3.4 Paridade

Cenário novo com um mês que tenha fatura a 16%, isenta, NC, ND, POS e devolução; apurar, fechar, tentar lançar, reabrir. No gespro o caso com isenta é recusado: gravam-se **dois** cenários, só a 16% (tem de bater certo) e com isenta (diferença esperada). Em `docs/contratos/paridade.md` mudam as linhas 11 e 59. `SemFechoDePeriodosTest` prova que não há fecho e sai no mesmo commit que cria os períodos.

## 4. As quatro decisões

### 4.1 Documentos do piloto

**Recomendação: Licença `DEMONSTRACAO`, séries próprias e Instalação nova para passar a produção.**

- PDF, talão e ecrã levam «SEM VALOR FISCAL: DOCUMENTO DE ENSAIO». A natureza grava-se no documento na emissão; a «2.ª via» sai igual mesmo que a licença mude.
- Prefixo próprio (`ENS-FAT`, …), para nunca se confundirem com séries comunicadas à AT.
- A primeira emissão fixa a natureza da base. Se a licença mudar, a **emissão** recusa (`NATUREZA_DIFERENTE`); não se mexe nas regras de importação de `licenca-v1.md`.
- Passar a produção: base nova, com produtos, clientes e stock por CSV. Limpar a base de ensaio obrigaria a apagar documentos que os triggers protegem.
- Hoje `tipo` é «Informativo» em `licenca-v1.md` [lido]. Dar-lhe efeito é uma **proposta à equipa do Licenciador**.
- **Difícil de desfazer:** documentos já emitidos sem a marca e os prefixos. Tem de estar feito antes da primeira venda do piloto.

### 4.2 Postos em Ubuntu

**Recomendação: manter `.deb` e actualizar pelo plugin; não passar a AppImage.**

- [lido] A [página do updater](https://v2.tauri.app/plugin/updater/) só descreve AppImage em Linux. O [código](https://github.com/tauri-apps/plugins-workspace/blob/v2/plugins/updater/src/updater.rs) (versão 2.14.1) instala `.deb`: `install_deb` confirma o formato e corre `dpkg -i` por `pkexec`, depois diálogo gráfico com `sudo`, depois `sudo`.
- Há suporte no código que a documentação não promete: fixa-se a versão exacta e prova-se em 24.04 e 26.04.
- `dpkg -i` não resolve dependências. Se uma versão trouxer uma nova, usa-se a pasta offline com `instalar.sh`.
- Pede palavra-passe de administrador. A assinatura não se pode desligar.
- O piloto é Windows: se o ensaio falhar, o Ubuntu fica com a pasta offline sem atrasar o piloto.
- **Difícil de desfazer:** a chave pública embebida. Perdê-la obriga a reinstalar cada Posto à mão.
- macOS: actualização manual até haver assinatura e notarização.

### 4.3 Fecho e custo das vendas

**Recomendação: fechar sem custo, com aviso gravado (3.1), e apurar só o IVA liquidado (3.2).** Esperar pelo custo traria Compras para antes do piloto. Difícil de desfazer: os meses fechados assim ficam sem custo.

### 4.4 Metas da carga

[suposto: não há dados de um cliente; servem para arrancar e ajustam-se com a loja.]

| Medida | Meta |
|---|---|
| Postos | 5 em contínuo, 8 no pico |
| Ritmo | 300 vendas/h no total; pico de 1 200/h durante 15 min. É 0,33/s, muito abaixo das ~16/s medidas |
| Confirmar uma venda | p95 ≤ 1 s, p99 ≤ 2 s, com cópia a correr |
| Volume de partida | 300 000 vendas, 5 000 produtos, 2 000 clientes |
| Fechar o mês com esse volume | ≤ 60 s, e nenhuma venda espera mais de 2 s |
| 72 h | Zero falhas de numeração, integridade certa, memória e ligações sem subida contínua |
| Cortes | 20 cortes a frio em alturas ao acaso: tudo o que o Posto viu confirmado existe, uma vez só |

Matar o processo **não** é corte de energia: não prova que o disco gravou. É preciso cortar a corrente ou desligar à força uma máquina virtual cuja cache de escrita se conheça.

## 5. Riscos, pistas e ordem

### 5.1 Riscos, do maior para o menor

1. **Actualização que perde documentos ou numeração.** Resposta: cópia da base, `ACEITE` antes da rede, falha em cada estado.
2. **Números de IVA enganadores.** Resposta: nomes honestos, avisos gravados e validação do contabilista.
3. **Ficheiro e autorização da AT desconhecidos.** Bloqueia o critério 4 e o uso legal; não bloqueia o piloto de ensaio.
4. **Certificado e chaves de produção.** `chaves-publicas.json` está vazio: hoje nenhum pacote aceita licenças reais. Sem assinatura o SmartScreen assusta quem instala.
5. **Windows 10, 11 e em português sem prova.** O CI só tem Windows Server.
6. **Vendas presas ou bloqueio mútuo com o fecho.** Resposta: ordem única de trancas e teste de fecho com vendas a entrar.
7. **Administrador em cada Posto.** Uma loja sem essa palavra-passe fica parada depois de actualizar o Servidor. Verificar antes.
8. **Serviço de renovação atrasado.** Resposta: servidor falso; o ficheiro continua a valer.
9. **Fase 2 por integrar.** `copias` e `remates` mexem nos mesmos sítios; `destino`, `repor` e a base de prova ainda faltam nos instaladores.
10. **Runners de Apple Silicon** falham com frequência, e as 72 h não cabem no CI.

### 5.2 Pistas

| Pista | Escreve | Depende de |
|---|---|---|
| 0 Série (thread principal) | `docs/contratos/`, `db/migration/V22+`, `src/main/jooq`, `api-v1.yaml`, `cliente/src/ligacao/`, `CodigoErro`, `GLOSSARY.md`, CI | Fase 2 em `main` |
| A `fase-3/actualizacao` | `instaladores/**`, `servidor/servico/**`, `Ferramenta.java`, classe nova `arranque/Actualizacao*` | 0; `copias` integrado |
| B `fase-3/fecho` | `nucleo/contabilidade/**`; chamadas em `faturacao/{Documentos,Liquidacoes,Recebimentos,NotasDeDebito,NotasDeCredito}.java`; impedimentos em `caixa/`; `paridade/**` | 0 |
| C `fase-3/operacao` | `licenciamento/**`, pacotes novos de avisos, fontes em `copias/`, `nucleo/{cadastros,series}`, diagnóstico | 0 |
| D `fase-3/postos` | `cliente/src-tauri/**`; servir o pacote no servidor (pacote novo) | 0, A (o pacote do Posto entra em `preparar.sh`) |
| E `fase-3/interface` | `cliente/src/**`: mês, avisos, renovação, actualização, marca de ensaio | B, C, D |
| F `fase-3/ensaio` | Natureza do documento em `faturacao/`, PDF e talão, séries | 0, **depois de B** (mesmos ficheiros) |

A pista F não vinha na lista dada; sem ela a decisão 4.1 não tem dono.

**Pontos de choque:** o ponto único (`api/`) é tocado por A (`ACTUALIZACAO_EM_CURSO`): fá-lo a pista 0. O comando `gestpro-instalacao diagnostico` é de A, com o conteúdo definido por C. `preparar.sh` é só de A.

**Ordem de integração:** 0 → B → F → C → A → D → E → #15 → carga, 72 h e cortes. B primeiro porque muda a ordem das trancas. No máximo 3 executores e um build pesado de cada vez: em paralelo, A, B e C; depois D, E e F.

**Primeiro passo de A:** construir e guardar duas versões verdadeiras. A prova de hoje só reescreve `versao.txt` para `0.0.1` (`instaladores/linux/provar.sh:152`, `windows/provar.sh:112`) e não prova nenhuma migração. Guardar também uma base com dados por versão entregue.

### 5.3 Provas que não podem faltar

- Matar em cada estado, e a meio de cada migração, e reiniciar **a máquina**: fica na antiga ou na nova, com o mesmo resumo.
- Um Posto a tentar vender durante toda a actualização: nenhuma escrita aceite antes de `ACEITE`.
- Pacote com um octeto trocado, de outra chave e mais antigo, no Servidor e no Posto.
- Fechar com vendas e contingência a entrar: cada documento fica dentro ou é recusado, e o balancete gravado é igual ao recalculado.
- Dois a fechar, e um a apurar contra outro a estornar: um só resultado.
- O pedido de renovação capturado contém só os campos combinados.

### 5.4 O que se pode começar já, sem conflitos

1. Rascunhos em ficheiros **novos**: `actualizacao-v1.md`, `periodos.md`, `avisos.md` e o lado cliente da renovação.
2. Função pura das partidas do apuramento (R21–R23) e testes, em ficheiros novos e sem Spring.
3. Cenário de paridade do fecho em ficheiros novos de `paridade/`.
4. Ensaio do plugin em ramo descartável: certificado fixado, `ring`, Windows e `.deb`.
5. Gerador de volume e de carga por HTTP, fora do código do produto.
6. Guias do cliente e de suporte, em rascunho.
7. Pedidos ao dono (5.5): os prazos não dependem de nós.

**Não tocar ainda:** `LancamentosNaBase`, `servidor.md`, `api-v1.yaml`, migrações, `instaladores/**`, `faturacao/**`, `cliente/src/**`.

### 5.5 O que depende do dono

| O quê | Bloqueia | Quando |
|---|---|---|
| Certificado de assinatura Windows | 10 | Já: tem validação de identidade |
| Chaves de produção: licenças, taxas, actualizações, e quem as guarda | 3, 5, 10 | Antes do primeiro pacote ao cliente |
| Formato do ficheiro mensal e resposta da AT | 4 e uso legal | Já |
| Cliente piloto, contabilista e aceitação de «sem custo» e «sem IVA das compras» | 4, 8 | Antes de B terminar |
| Máquinas reais: Windows 10 e 11 em português, impressora, UPS ou tomada para cortes | 8, 9, 10 | Antes das provas finais |
| Domínio e serviço de renovação | 5 | Antes do primeiro pacote ao cliente |
| Contrato com a cláusula do ADR 0003 | Entrada do piloto | Antes de instalar |
| Autorização para juntar a `main` e fechar #13 e #15 | Fim da fase | No fim |

## 6. O que não verifiquei

- Nenhuma suite, build ou CI foi corrida para este plano; o estado das issues vem das issues e da leitura do código.
- Que o plugin aceita o nosso certificado; que `CREATE DATABASE … TEMPLATE` é rápido com um ano de dados; o comportamento do dpkg depois de repor.
- O contrato `renovacao-v1.yaml`: não o li, é da outra equipa.
- Regras com «ver CS» ou «ver AP» na coluna do teste: li a regra, não fixei um teste.
