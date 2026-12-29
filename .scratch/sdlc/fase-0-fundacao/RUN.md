# RUN: fase-0-fundacao
graph: feature   size: L   started: 2026-12-29   ub-tools: advisory (Gradle)
request: Implementar a fase 0 (Fundação) do GestPro Desktop com executores em paralelo, até ficar pronta para merge humano. Pedido completo e regras: mensagem do utilizador de 2026-12-29.
justification: contexto novo, vários módulos, contratos e schema.
estado: **À ESPERA DE APROVAÇÃO de G1+G2+G3.** Nenhum código escrito.
próximo passo: depois de «aprovado», N0 em `fase-0/integracao`.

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
| — | ainda não há código | a linha de base é estabelecida por N0 e N1 |

## Nodes
| id | node | issue | agent | branch | blocked-by | parallel | gate | status | iter |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| N0 | esqueleto | #2 | main | fase-0/integracao | G1+G2+G3 | não | G4 G5 G6 | pendente | 0 |
| N1 | CI nos quatro alvos | #2 | main | fase-0/integracao | N0 | não | G4 G5 G6 | pendente | 0 |
| N2 | contratos e migrações | #2 | main | fase-0/integracao | N1 | não | G4 G5 G6 | pendente | 0 |
| A | licenciamento | #3 #4 | executor opus | fase-0/licenciamento | N2 | onda 1 | G4 G5 | pendente | 0 |
| B | identidade | #6 | executor opus | fase-0/identidade | N2 | onda 1 | G4 G5 | pendente | 0 |
| C | interface | #8 (parte) | executor sonnet | fase-0/interface | N2 | onda 1 | G4 G5 | pendente | 0 |
| D | ligação nativa | #8 (parte) | executor opus | fase-0/ligacao | N2 | onda 1 | G4 G5 | pendente | 0 |
| E | serviço | a criar | executor sonnet | fase-0/servico | N2 e a primeira pista a sair | onda 1 | G4 G5 | pendente | 0 |
| N3 | ponto único de aplicação | #7 | main | fase-0/integracao | A B | não | G4 G5 G6 | pendente | 0 |
| N4 | ponta a ponta | a criar | main | fase-0/integracao | C D E N3 | não | G4 G5 | pendente | 0 |
| N5 | fecho e PR em rascunho | a criar | main | fase-0/integracao | N4 | não | G6 G7 | pendente | 0 |

## Gates
| gate | node | verdict | evidence | decided by |
| --- | --- | --- | --- | --- |
| G0 | — | PASS com ressalva | secção Preflight; sem comandos de verificação por não haver código | máquina |

## Changes
- 2026-12-29 O ambiente é local, não na nuvem: caminhos e contentor adaptados; `gh` funciona.
- 2026-12-29 Reutilizam-se as issues #2 a #8 em vez de criar um PRD e fatias novas. O Emparelhamento, previsto na #8, fica fora desta execução; a #8 continua aberta.

## Actions
| when | node | action | why | evidence |
| --- | --- | --- | --- | --- |
| 2026-12-29 | — | preflight e registo | retomar só com este ficheiro | este commit |
