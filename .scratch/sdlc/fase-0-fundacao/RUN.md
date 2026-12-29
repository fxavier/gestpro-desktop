# RUN: fase-0-fundacao
graph: feature   size: L   started: 2026-12-29   ub-tools: advisory (Gradle)
request: Implementar a fase 0 (Fundação) do GestPro Desktop com executores em paralelo, até ficar pronta para merge humano. Pedido completo e regras: mensagem do utilizador de 2026-12-29.
justification: contexto novo, vários módulos, contratos e schema.
estado: todos os nós fechados. À espera do G7: decisão e merge do utilizador no PR em rascunho #16.
commit-base das pistas: 01d06c8b878e71b235eb4f719bb37e07987e762a
próximo passo: o utilizador decide o PR #16. A fase 1 é outra execução.
regra nova do utilizador: cada worktree terminado leva commit, PR e merge para fase-0/integracao. main continua a ser dele.

## Preflight (G0)
- Execução numa máquina local macOS Intel (16 CPU lógicos, 16 GB RAM, 99 GB livres), não na nuvem. `~/preparacao.log` não existe nem se aplica.
- Skills: nenhuma em falta. crapper@c757ec7, dryer@66ff6d2, mutator@830ec7e (não são os commits fixados no script da nuvem).
- JDK 25.0.1, Node 24.17.0, pnpm 12.26.0, Rust 1.100.1, Docker 29.10.2. Gradle ausente: entra pelo wrapper.
- Referência `gespro-frontend` presente no commit 4362766, só leitura.
- Porto 5432 ocupado por outro projecto: usar outro porto e contentor próprio.
- GitHub Actions activo. Runners: windows-2025, ubuntu-24.04, macos-15, macos-15-intel.

## Versões confirmadas (Maven Central, npm, crates.io, 2026-12-29)
Spring Boot 4.1.4, Modulith 2.1.3, jOOQ 3.21.10, Flyway 12.4.0, driver PostgreSQL 42.7.15, Gradle 9.9.4, PostgreSQL 18.7, React 19.3.1, Vite 8.4.6, Vitest 5.1.2, TanStack Router 1.172.1, TanStack Query 5.109.0, Tauri 2.13.1, WinSW 2.15.0. A compatibilidade entre elas só fica provada no N0.

## Verification
| command | purpose | last result |
| --- | --- | --- |
| `cd servidor && ./gradlew build` (variáveis GESTPRO_BD_*) | compilar, 12 testes | verde local |
| `cd cliente && pnpm lint && pnpm test && pnpm build` | interface | verde local |
| `cd cliente/src-tauri && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test` | ligação nativa | verde no CI |

## Nodes
| id | node | issue | agent | branch | blocked-by | parallel | gate | status | iter |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| N0 | esqueleto | #2 | main | fase-0/integracao | G1+G2+G3 | não | G4 G5 G6 | fechado | 2 |
| N1 | CI nos quatro alvos | #2 | main | fase-0/integracao | N0 | não | G4 G5 G6 | fechado | 2 |
| N2 | contratos e migrações | #2 | main | fase-0/integracao | N1 | não | G4 G5 G6 | fechado | 2 |
| A | licenciamento | #3 #4 | executor opus | fase-0/licenciamento | N2 | onda 1 | G4 G5 | integrada | 1 |
| B | identidade | #6 | executor opus | fase-0/identidade | N2 | onda 1 | G4 G5 | integrada | 2 |
| C | interface | #8 (parte) | executor sonnet | fase-0/interface | N2 | onda 1 | G4 G5 | integrada | 3 |
| D | ligação nativa | #8 (parte) | executor opus | fase-0/ligacao | N2 | onda 1 | G4 G5 | integrada | 1 |
| E | serviço | #9 | executor sonnet | fase-0/servico | N2 e a primeira pista a sair | onda 1 | G4 G5 | integrado (PR #12) | 3 |
| N3 | ponto único de aplicação | #7 | main | fase-0/ponto-unico | A B | não | G4 G5 G6 | integrado (PR #11) | 2 |
| N4 | ponta a ponta | #10 | main | fase-0/ponta-a-ponta | C D E N3 | não | G4 G5 | integrado (PR #14) | 3 |
| N5 | fecho e PR em rascunho | #10 | main | fase-0/fecho | N4 | não | G6 G7 | integrado (PR #17) | 2 |

## Gates
| gate | node | verdict | evidence | decided by |
| --- | --- | --- | --- | --- |
| G0 | — | PASS com ressalva | secção Preflight; sem comandos de verificação por não haver código | máquina |
| G1 G2 G3 | — | PASS | «aprovado, começa pelo esqueleto», com os critérios, contratos, grafo e as oito recomendações | utilizador |
| G5 | N0 N1 N2 | REQUEST-CHANGES | 11 lacunas de contrato em f5cb50f; corrigidas no commit seguinte, a confirmar pelo mesmo revisor | revisor de contexto limpo |
| G6 | N0 N1 N2 | PASS | nenhum ADR contrariado; `contratos` passa o teste da remoção | revisor de contexto limpo |
| G5 | N0 N1 N2 | REQUEST-CHANGES | as 11 fechadas em b253795; achado novo: histórico de Revisões prendia em Leitura após troca de chave. Corrigido no commit seguinte | o mesmo revisor |
| G5 | N0 N1 N2 | PASS | APPROVE em 01d06c8 | o mesmo revisor |
| G4 | N0 N1 N2 | PASS | quatro alvos verdes em 01d06c8: https://github.com/fxavier/gestpro-desktop/actions/runs/52561230470 (3.ª tentativa; as duas primeiras sem runner Apple Silicon) | máquina |
| G4 | A | PASS local | 131 testes verdes depois de integrar; quatro alvos por provar no CI de integração | máquina |
| G5 | A | PASS | APPROVE em 437918f, sem bloqueios; corrigidos os registos da recusa | revisor de contexto limpo |
| G4 | D | PASS local | 22 testes, clippy, fmt e build; quatro alvos por provar no CI de integração; janela por provar no N4 | máquina |
| G5 | D | PASS | APPROVE em b8699c1, sem bloqueios; reforçados os testes do proxy e do 503 | revisor de contexto limpo |
| G5 | B | REQUEST-CHANGES | bc3afaf: contas enumeráveis, porque as falhas dos nomes desconhecidos só viviam em memória | revisor de contexto limpo |
| G5 | C | REQUEST-CHANGES | 370decd: saída lenta ou tardia, alarme do certificado substituível, mudar de servidor sem regresso, limpeza da cache sem prova | revisor de contexto limpo |
| G5 | C | PASS | as cinco falhas fechadas em 2685f54; os dois acertos da 2.ª revisão conferidos no diff de 9f9247a pela thread principal | revisor de contexto limpo |
| G4 | C | PASS local | lint, 92 testes e build verdes depois de integrar | máquina |
| G5 | B | PASS | APPROVE em 691e3bd; tabela `falha_entrada` igual para todos os nomes | revisor de contexto limpo |
| G4 | B | PASS local | 165 testes no servidor depois de integrar (164 na suite; o último, um duplo de teste corrigido, à parte) | máquina |
| G5 | E | REQUEST-CHANGES | bf7ed90: donos e ACL no Windows, programa em pasta do utilizador no macOS, chave com dono errado dada como corrompida, código de arranque ilegível no Windows | revisor de contexto limpo |
| G5 G6 | N3 | REQUEST-CHANGES | 709abac: teste de arquitectura contornável, corpo de 100 MB lido sem sessão, `/logout` do Spring | revisor de contexto limpo |
| G5 G6 | N3 | PASS | APPROVE em 3cf3d97; as sondas repetidas falham todas | o mesmo revisor |
| G4 | N3 | PASS local | 184 testes no servidor; o passo «Interface» falhou no CI (tipos gerados por actualizar), corrigido em a1b3a8b | máquina |
| G4 | E | PASS | 857bdcc: `provar.sh` verde nos quatro alvos do servidor, https://github.com/fxavier/gestpro-desktop/actions/runs/52589538656 | máquina |
| G5 | E | REQUEST-CHANGES | 857bdcc: não instala num Windows em português; `arrancar` dá sucesso com o servidor em ciclo de recusa | o mesmo revisor |
| G4 G5 G6 | E | PASS | f3c74b5: `provar.sh` verde nos quatro sistemas, execução 52593861281; APPROVE | máquina e revisor |
| G5 | N4 | REQUEST-CHANGES | f489487: janela vermelha; os 15 dias e a Leitura no Núcleo sem prova | revisor de contexto limpo |
| G5 | N4 | PASS | APPROVE em 961e4a2; duas mutações passam a falhar | o mesmo revisor |
| G4 | N4 | PASS | d179602 verde nos quatro sistemas e na janela: https://github.com/fxavier/gestpro-desktop/actions/runs/52600317988 | máquina |
| G6 | N5 | REQUEST-CHANGES | d179602: 200 pedidos parados, sem sessão, param o servidor; em 0889cc5, milhares matavam-no de vez | revisor de contexto limpo |
| G6 | N5 | PASS | PASS em ab38ea9, com as sondas repetidas | o mesmo revisor |
| G4 | N5 | PASS | ab38ea9 verde nos quatro sistemas e na janela: https://github.com/fxavier/gestpro-desktop/actions/runs/52608783181 (3.ª tentativa; antes não houve máquina Apple Silicon) | máquina |
| G4 | N5 | FAIL | e5614ed: a execução 52615278974 falhou na prova do serviço em Ubuntu; `arrancar` lia a falha do arranque anterior no mesmo segundo | máquina |
| G4 | N5 | PASS | PR #18: com o mesmo segundo forçado, 4 falsas recusas em 4 antes e 0 em 4 depois; servidor e janela verdes em Ubuntu, execução 52618389136 | máquina |
| G7 | todos | APROVADO | o utilizador pediu o merge do PR #16 com o CI verde, e as decisões em aberto pelas recomendações (#19 e #15) | utilizador |

## Limites conhecidos
- Uma máquina da rede pode ocupar as 1000 ligações enquanto as segurar (#15).
- «Exportar» do critério 5 não está provado: não há exportações na fase 0.
- A janela só foi aberta em Ubuntu. O reinício por falta de memória não foi visto num serviço verdadeiro.
- O limite do corpo conta com HTTP/1.1; com HTTP/2 é preciso contar os bytes lidos.
- Algumas mensagens do PostgreSQL ainda citam valores nos registos, mesmo sem os pormenores.
- Um nome bloqueado revela-se activo a quem espere e repita: acertar apaga a contagem (aceite). Os nomes em `falha_entrada` são SHA-256 sem segredo, reversíveis por dicionário, até à purga.
- Quem estiver na rede local pode manter bloqueada uma conta conhecida; o Código de recuperação repõe um administrador.
- Faltam no contrato: repor a palavra-passe de outro utilizador, mudar nome e papéis, e um código para «servidor ocupado» (hoje ERRO_INTERNO).
- Atrasar o relógio faz uma licença expirada voltar a VALIDA para escritas que não emitem. É o que diz o contrato; decisão do utilizador no G7.
- O relógio grava-se no máximo uma vez por minuto: um recuo até cerca de 6 minutos pode passar.
- Apagar a base de dados inteira apaga também a maior Revisão e o último instante visto: aceitar-se-ia uma licença antiga, assinada por nós para a mesma chave, à custa de todos os dados. Coerente com «Limites da protecção» na análise.

## Changes
- 2026-12-29 O ambiente é local, não na nuvem: caminhos e contentor adaptados; `gh` funciona.
- 2026-12-29 Reutilizam-se as issues #2 a #8 em vez de criar um PRD e fatias novas. O Emparelhamento, previsto na #8, fica fora desta execução; a #8 continua aberta.
- 2026-12-29 TypeScript 5.9.3 e não 7: typescript-eslint e openapi-typescript ainda não o suportam.
- 2026-12-29 A interface «base de dados» é `javax.sql.DataSource`, que já é a costura; não se criou outra por cima.
- 2026-12-29 Módulo técnico `contratos` e teste de donos das tabelas, para cumprir «nenhum módulo lê as tabelas de outro».
- 2026-12-29 CI: o runner Windows não tem `unzip` (execução 52557435764, falhou); usa-se o tar do sistema.
- 2026-12-29 Retirada a tabela `instalacao`: o `id` deriva da chave pública e as Revisões contam por Instalação.

- 2026-12-29 Contrato da ligação nativa: acrescentado LIGACAO_NAO_GUARDADA (compatível); escrito o que o caminho recusa.
- 2026-12-29 Um só build pesado de cada vez: a máquina está muito carregada por outro trabalho do utilizador.
- 2026-12-29 `consultarSaude` declara `x-transaccao: propria`: tem de responder sem base de dados.
- 2026-12-29 N3: a tranca do limite não tem teste que a prove; a da identidade já basta. Fica por ser do contrato.
- 2026-12-29 As execuções da integração apareciam canceladas porque o vigia do CI relançava uma execução antiga no mesmo grupo de concorrência. Corrigido: só relança a mais recente do ramo.
- 2026-12-29 N4 apanhou dois conflitos entre N3 e E que nenhum ramo via sozinho: a verificação da base local recusava `logServerErrorDetail`, e um bean de teste repetia o nome `instalacao`.
- 2026-12-29 Os servidores de teste ocupam 127.0.0.1: em todas as interfaces, o macOS deu um porto que outro programa já usava e a suite ficou presa.

## Para o N3 e o N4
- N3: chamar `DireitoAosModulos.actual()` antes de abrir a transacção (escreve o relógio e pode trancar a linha).
- N4: provar na janela os nomes e argumentos dos três comandos Tauri.

## Decisões de contrato tomadas no N2
- O que as pistas do servidor assumem umas das outras está em `docs/contratos/servidor.md`.
- Código de arranque: tudo de B, através de `Ficheiros`.
- `cliente/src/ligacao/` só muda na thread principal.
- A e B entregam serviços, sem controladores: os endpoints são do N3.
- Permissão dos módulos por prefixo mais comprido, já em `Modulo.prefixosPermissao()`.

## Actions
| when | node | action | why | evidence |
| --- | --- | --- | --- | --- |
| 2026-12-29 | — | preflight e registo | retomar só com este ficheiro | este commit |
| 2026-12-29 | N0 | esqueleto por TDD | base comum | vermelho: saúde 401 em vez de 200 (endpoint inexistente); verde: 5 testes |
| 2026-12-29 | N2 | contratos, migrações, jOOQ, vectores | fechar o que as pistas partilham | vermelho: 20 módulos em vez de 19 (código gerado contava como módulo); verde: 12 testes |
