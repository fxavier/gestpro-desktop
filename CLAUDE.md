# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Status

Phases 0 (foundation) and 1 (one credit invoice at full parity: product, customer, series, IVA, ledger entry, hash chain, PDF) are built. There is no stock, payment, credit note, cash or POS code yet, and no period closing. The sections below describe the decided design, which may be ahead of the code.

Server, in `servidor/` (Java 25; Gradle comes from the wrapper). Tests need a PostgreSQL 18 given by environment variables; each test context creates and drops its own database there:

```bash
docker run -d --name gestpro-pg -e POSTGRES_USER=gestpro -e POSTGRES_PASSWORD=gestpro -p 127.0.0.1:54318:5432 postgres:18
export GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:54318/gestpro GESTPRO_BD_UTILIZADOR=gestpro GESTPRO_BD_PALAVRA_PASSE=gestpro
./gradlew build                               # compile (warnings are errors) and run every test
./gradlew test --tests '*ArranqueTest'        # one class; add .methodName for one test
GESTPRO_DADOS=/tmp/gestpro-dados ./gradlew bootRun   # same variables; HTTPS on 8443, startup code and fingerprint in that folder
./gradlew gerarJooq                           # after changing a migration; commit src/main/jooq
```

Client, in `cliente/` (pnpm, Node 24):

```bash
pnpm install && pnpm lint && pnpm test && pnpm build
pnpm vitest run src/acesso.test.tsx           # one file; add -t 'name' for one test
pnpm gerar-api                                # after changing docs/contratos/api-v1.yaml; commit the result
pnpm tauri dev                                # opens the window
cd src-tauri && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test   # run pnpm build first
```

End to end, from the root, against the real server (same variables; licences signed by a key that exists only during the run):

```bash
servidor/gradlew -p servidor prepararServidorDeProva
SO_API=1 node cliente/e2e/janela.mjs          # API only, any system
(cd cliente && pnpm tauri build --debug --no-bundle) && xvfb-run -a node cliente/e2e/janela.mjs   # real window; Linux with webkit2gtk-driver
```

Parity with gespro, from the root (Docker, pnpm; works on a throwaway copy of commit `4362766`, never in the clone):

```bash
GESPRO=../gespro paridade/gerar.sh            # fails if the stored reference differs; --gravar replaces it
```

The scenario comes from `paridade/cenario.py`; `FaturaParidadeTest` replays it through the API. Every expected difference is listed in `docs/contratos/paridade.md` with its own test. Tests that go through HTTPS extend `CenarioDaApi`.

The OS service scripts are in `servidor/servico/<linux|macos|windows>/`; `servico/provar.sh` installs and removes a real service, so it runs only in CI.

Installers, in `instaladores/` (Windows, Ubuntu and macOS, unsigned, tests only; on Intel Macs only the client, never the server; layout and rules in `docs/contratos/instalacao.md`). The package is assembled by `preparar.sh` on the target system and bundled by Tauri (`macos/montar.sh` then builds the server `.pkg`); `windows/provar.sh` and `macos/provar.sh` install it with the network cut, so they run only in CI. `linux/provar.sh` does the same inside throwaway systemd containers, so it runs anywhere with Docker. The `.ps1` files must work in PowerShell 5.1 and keep their BOM.

CI runs all of this on Windows, Ubuntu, macOS Apple Silicon and macOS Intel (the window only on Ubuntu). A system counts as green only with that run.

Shared contracts live in `docs/contratos/` (licence format with test vectors, HTTP API, what the server modules assume of each other, React–Rust commands) and in the Java package `mz.gestpro.contratos`. Every table has one owning module, declared in `DonosDasTabelasTest`. Tests that need the Spring context use `@TesteDoServidor`. Every endpoint declares `@Operacao` and exists in `api-v1.yaml`; `OperacoesDoContratoTest` fails otherwise.

Source: `docs/analise/analise-e-arquitectura.md` (Portuguese, with two diagrams); the `.docx` in `docs/` has the same text. Where this file, `GLOSSARY.md` or `docs/adr/` differ from it, they are newer and win.

## What this is

An offline-first desktop/LAN edition of GestPro, a Mozambican ERP. It rewrites the TypeScript backend of `gespro-frontend` (despite the name, the full ERP: Next.js 16, Prisma 7, PostgreSQL) as a Java core that will eventually replace the SaaS backend too.

The TypeScript repo is the **executable specification**: its services, ADRs and tests define the business rules. The analysis refers to commit `4362766` of https://github.com/fxavier/gespro-frontend (cloned locally at `../gespro` on the original dev machine). Read the matching service and ADR there before porting a rule. Server code is under `apps/erp/src/server/`, with domain services in `services/<domain>/`. ADRs are in `docs/decisions/`.

Domain names stay in Portuguese, as in the existing system (`Fatura`, `SessaoCaixa`, `baixarStock`).

## Architecture

- **Server**: Java 25, Spring Boot 4.1, Spring Modulith 2.1, jOOQ (generated from the schema), Flyway, PostgreSQL 18. It runs as an OS service (Windows Service, systemd, launchd), **not** as a Tauri sidecar: other workstations and nightly backups depend on it after the window closes.
- **Client**: Tauri 2 with a React 19 SPA (Vite, TanStack Router and Query), over REST/HTTPS with a pinned certificate. Several workstations may share one server on the LAN.
- **Rust** does only peripherals, the pinned server connection and client updates. No business rules in Rust.
- Targets: Windows 10/11, Ubuntu 24.04/26.04, macOS (Apple Silicon and Intel). All three build and pass tests from phase 0.

- Layout: one repo with `servidor/` (Gradle) and `cliente/` (pnpm). The user interface is in Portuguese only.

Rejected, with reasons in the doc: JPA (hides lock order), SQLite, microservices, GraalVM native image, Electron, Next.js, Keycloak on desktop.

### Desktop and SaaS from one core

One installation serves one company and one NUIT. There is no `tenantId`; the SaaS will use one database per customer. Four things sit behind interfaces from day one because they differ between the two:

| Concern | Desktop | SaaS |
| --- | --- | --- |
| Identity | Local accounts (Argon2id) | Keycloak |
| Module entitlement | Licence file | Subscription |
| Files | Local folder, SHA-256 in the database | S3 |
| Database | One, local | One per customer, chosen at request start |

### Modules

Java packages follow the 15 **sold** modules, not the folders of the TypeScript code. Dependencies:

- `VENDAS_POS` → `CAIXA`, `FATURACAO`, `INVENTARIO`
- `ATIVOS`, `COMPRAS`, `PRODUCAO` → `INVENTARIO`
- All others → `NUCLEO` only

Several entities live in a misleading folder in the old code. In particular, `Produto`, `Cliente`, `Fornecedor`, `ContaPagar`, `Pagamento` and `proximoNumeroSerie` belong to `NUCLEO`; `SessaoCaixa` and `MovimentoCaixa` to `CAIXA`; `Fatura`, `NotaCredito` and `NotaDebito` to `FATURACAO`. The full table is in the doc under "Módulos e fronteiras".

Modules never read each other's tables: each publishes its own functions and queries, and Analytics uses only those. When an optional module reacts to another, the module being reacted to defines the interface and the optional one implements it (Caixa defines the closing hook, POS implements it), in the same transaction. Async events are for notifications only.

### Request pipeline

A single server-side enforcement point runs in this order: session → module state → permission → transaction. Hiding menus is presentation, not security.

### Licensing

- The licence is an Ed25519-signed JWS listing exact modules and limits. Code checks the module list, **never** the edition name.
- Module state (Activo, Desligado, Leitura, Indisponível) is always computed, never stored (ADR-0051). The doc contains tested Java reference code for state calculation and signature verification.
- **Invert the old default**: in TypeScript, no subscription means all modules (`server/modulos/estado.ts`). Here, no valid licence means consult and export only.
- `validaAte` is mandatory. After expiry come 15 days of grace, then the whole installation goes into Leitura: consult, export, back up, produce the monthly AT file, import a licence and close open cash sessions, but start or issue nothing new. Never block customers from their own documents.
- If the clock is behind the last time seen, block issuing and keep everything readable until it is corrected. Licence validity uses the later of the clock and the last time seen, so setting the clock back never revives an expired licence. If the last time seen is itself wrong, a signed unlock file from us resets it.
- Unlicensed modules stay loaded and their migrations always run. Do not use `@ConditionalOnProperty` to remove them: it breaks read-only mode and forces restarts.
- The Licenciador (issuing tool) lives in a separate private repo. Neither it nor its signing key ever ships in the product.

### Workstations and peripherals

- First version: ESC/POS receipt printers (network and USB), the cash drawer connected to the printer, and barcode scanners acting as keyboards. A4 uses the system print dialog. No scales.
- Cashiers may switch with a short PIN, only on a paired Posto and only for POS work, with lockout after failed attempts. Everything else needs the password. A supervisor's PIN can approve actions such as voiding a sale.
- Online licence renewal sends only the installation ID, licence revision and app version, and the customer can turn it off.

## Invariants

- A POS sale writes stock, fiscal document, ledger entry and cash movement in **one transaction**.
- Fiscal documents are immutable: database triggers reject changes and a hash chain detects them.
- Numbering has no gaps: the series stays locked until the transaction ends.
- After a backup restore, a series continues only if the external register proves its last number; otherwise it closes and a new one opens. The register is also copied to the backup destination.
- A series refuses dates earlier than its last document. Paper invoices from an outage go into a separate contingency series with their original number and date (provisional until question C7 of gespro's `docs/compliance/pedido-parecer-fiscal.md` is answered).
- Next year's series are created automatically.
- IVA, IRPS and INSS rates come from tables with effective dates, never from code. Administrators cannot edit them: they arrive in a signed package (a different key from licences) by internet or USB, which installs even in Leitura. The app shows how old its rates are.
- PDFs of fiscal documents are made on the server and stored once with their SHA-256.
- A sale stands even if printing fails. Every print after the first successful one is marked "2.ª via" and logged.

## Parity testing

A ported module is done only when the same test data gives the same ledger entries, balances, document numbers and hashes in both systems, with zero unexplained differences. The reference is frozen at commit `4362766`; later fiscal fixes come in through an explicit list, each with its own test.

These are known defects or deliberate departures from the TypeScript code. Record them as expected differences:

- Overtime ignores the lunch break (`rh.service.ts:649`).
- Invoices become overdue only via a button (`faturacao.service.ts:1512`); compute it on read.
- The QR code is always saved empty (`faturacao.service.ts:1205`); its content is to be settled with the tax authority (AT).
- The reduced 5% IVA rate is refused there (`lib/iva.ts`); accepted here. Operations at 5% give no right to deduct input IVA (to be confirmed), which matters once purchases exist.
- Issuing requires a confirmed e-mail; dropped here, since there may be no e-mail.
- Deferred POS accounting (gespro ADR-0057) is out of the first version: posting is always immediate.
- There is no monthly invoice file for the AT; it is required in the first version.
- The document hash is unkeyed (ADR-0054); sign with the installation key. **Open question:** whether the AT accepts per-installation keys. Confirm before building this.

## Scope and order

The first version is Núcleo, Faturação, Inventário, Caixa and POS only, plus CSV/Excel import of products, customers, suppliers and opening stock. There is no built-in remote access: support works from the diagnostic package.

0. Foundation: service, PostgreSQL, a Tauri window, local login, licence checking, CI on all three systems, and the Licenciador as a command-line tool with a small customer/installation database. No installers yet
1. Vertical slice: one credit invoice at full parity (product, customer, series, one 16% line and one exempt line, ledger entry, hash, PDF). No stock, payments, credit notes or POS
   - **Stop point:** if the slice shows the first version would take over 12 months, stop and reconsider packaging the existing Next.js app (option B in the doc)
   - Then signed installers for the three systems, before phase 2. A pilot customer must also be chosen by then (none yet)
2. First version, including peripherals and the monthly AT file
3. Pilot, Windows first, with the online licence renewal service (until then licences go out as files). Until AT authorisation is confirmed, the customer's legal invoices keep coming from their current system
4. Remaining modules, one at a time
5. SaaS profile of the Java core

Each phase ends only when it meets the exit criterion in the doc ("Plano de execução"), except that the installer criterion of phase 0 moves to the step after phase 1.

## Agent skills

### Issue tracker

GitHub Issues on `fxavier/gestpro-desktop`, via the `gh` CLI; external PRs are not a triage surface. See `docs/agents/issue-tracker.md`.

### Triage labels

The five default labels: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: `GLOSSARY.md` at the root and ADRs in `docs/adr/`. See `docs/agents/domain.md`.
