# Ensaio do actualizador do Posto (F3)

Ramo descartável `pista/fase3/ensaio-actualizador` (base `a645dd4`, ponta `c8e5489`). Nunca se integra.

**Recomendação: usar o plugin oficial, `tauri-plugin-updater` `=2.14.1`, em Windows e em Ubuntu (`.deb`).** Aceita o nosso certificado fixado e o `ring`, e instalou de facto nos dois sistemas. Não é preciso código próprio para instalar. São precisas sete regras nossas à volta dele (secção 5).

Marcas: **[provado]** correu; **[lido]** só vi no código da 2.14.1 ou do `tauri-bundler` 2.11.1.

| Execução do CI | O que provou | Resultado |
|---|---|---|
| [53176818766](https://github.com/fxavier/gestpro-desktop/actions/runs/53176818766) | Ubuntu 24.04 e 26.04 completos; tamanhos | Ubuntu verdes; Windows vermelho por erro do meu guião |
| [53180622826](https://github.com/fxavier/gestpro-desktop/actions/runs/53180622826) | Windows: modos passivo e silencioso | Vermelha: dois casos mal montados (o Explorador do CI corre elevado) |
| [53182123505](https://github.com/fxavier/gestpro-desktop/actions/runs/53182123505) | Windows: recusa, pedido sem resposta, elevação, silencioso | Verde |

Três execuções das cinco permitidas.

## 1. Aceita o nosso certificado e o `ring`? Sim

- O nome real é `UpdaterBuilder::configure_client(Fn(ClientBuilder) -> ClientBuilder)`. Aplica-se ao manifesto **e** à descarga. Passa-se-lhe o nosso `configurar_tls(impressao)` sem o alterar. **[provado]**
- As versões casam: fica uma só `reqwest` 0.13.6, uma só `rustls` 0.23.49 e uma só `ring` 0.17.14, as que já tínhamos. **[provado]**
- `cargo tree --locked --target <alvo> --features actualizador -i <pacote>` não encontra `aws-lc-rs`, `aws-lc-sys`, `native-tls`, `openssl` nem `openssl-sys` nos alvos de Windows, Linux e macOS (Intel e Apple Silicon). **[provado]**
- Usa-se `default-features = false`: sem proxy do sistema, sem `zip`/`tar` em Windows e Linux. Nenhum provedor global se instala. Sem `configure_client`, o cliente entra em pânico («No rustls crypto provider is configured»), em vez de ligar sem o certificado fixado. **[provado]**
- `tauri-plugin` 2.8.1 pede Rust 1.92. A nossa ferramenta é 1.100.1, mas o `rust-version = "1.90"` do `Cargo.toml` tem de subir.

## 2. Ponta a ponta contra um servidor falso

`cargo test --locked --features actualizador --test actualizador`: 12 de 12 em Windows, Ubuntu 24.04 e 26.04 (CI). No macOS Intel local foram 11 de 12; o 12.º foi reescrito (o pânico acima) e não voltou a correr aqui.

| Caso | Resultado |
|---|---|
| Certificado certo | Passa |
| Outro certificado, no manifesto ou entre o manifesto e a descarga | Recusado; nada chega ao servidor |
| Um octeto trocado | Recusado ao descarregar e outra vez em `install` |
| Assinatura de outra chave | Recusada |
| Versão igual, menor ou `-beta` da mesma; ou 204 | `None`: não se oferece |
| `1.2.3+1` estando na `1.2.3` | **Oferece-se.** Não usar metadados `+` nas versões |
| Pacote antigo bem assinado, anunciado como 9.0.0 | Recusado (`SignedVersionMismatch`); sem versão assinada também, com `requireSignedVersion` |
| `url` para outro servidor, `http://` ou redireccionamento | Recusado; o outro servidor não recebe nada |
| `url` relativo ou sem `signature` | Manifesto recusado |
| Tamanho | **O plugin não limita**: aceitou 20 MB. A nossa função corta no máximo |
| Tempo | **Sem limite por omissão.** O `timeout` do builder não chega à descarga (ao contrário da documentação dele). `read_timeout` em `configure_client` corta uma descarga parada |

O pacote fica todo em memória antes de ir para o disco. [lido]

## 3. Instalar de facto

### Ubuntu 24.04 e 26.04 [provado]

O plugin corre `pkexec dpkg -i /tmp/tauri_deb_update…/package.deb`. Prova: o diário do sistema, nas duas versões.

| Caso | Resultado |
|---|---|
| Diálogo gráfico do polkit, palavra-passe certa | 0.1.0 → 0.2.0; `app.restart()` reabre na 0.2.0, que já não vê actualização |
| Cancelar o diálogo | **Abre logo um segundo pedido, do `zenity`, em inglês**; cancelado esse, tenta `sudo` e dá `PackageInstallFailed`. Fica a 0.1.0, aplicação aberta |
| Sem agente gráfico nem terminal | `PackageInstallFailed` sem ficar à espera. Fica a 0.1.0, aplicação aberta |

- O diálogo foi o do `mate-polkit`, sob `xvfb`, numa sessão do logind, com um utilizador do grupo `sudo`.
- O erro é o mesmo para «cancelou» e «o dpkg falhou»: o Posto não os distingue.
- Por instalar: o plugin não resolve dependências novas. [lido]

### Windows Server 2025, NSIS `perMachine` [provado]

| Caso | Resultado |
|---|---|
| Passivo (`/P /UPDATE /R`), administrador com o processo **sem** elevação | Instala em 3 s; reabre na conta dona do ambiente de trabalho, não na que elevou |
| Silencioso (`/S /UPDATE /R`), processo já elevado | Instala e reabre |
| Conta sem privilégios, elevação recusada pela política | `Io`, código 5; fica a 0.1.0; a janela responde |
| Conta sem privilégios, pedido do Windows sem resposta | O pedido aparece (`consent.exe`); aos 2 min dá o mesmo erro; fica a 0.1.0; a janela responde |

- Se corre bem, `install` **não volta**: o plugin termina a aplicação.
- `install` bloqueia até haver resposta ao pedido de elevação.
- Sobra um instalador em `%TEMP%\GestPro-<versão>-updater-*` por cada actualização.
- Nos modos passivo e silencioso, o instalador **fecha à força** outras janelas do GestPro abertas. [lido]

### Por provar

- Alguém a aprovar o pedido de elevação do Windows: no CI a política eleva sem perguntar. Falta também Windows 10/11, e o silencioso a partir de um processo sem elevação.
- O agente do GNOME (o do Ubuntu Desktop); um utilizador fora do grupo `sudo`; a palavra-passe escrita no `zenity`; o `dpkg` ocupado por outra actualização.
- Um corte de energia a meio. SmartScreen e Authenticode: os pacotes do ensaio não têm assinatura do Windows.
- macOS: fora do ensaio; continua manual.

## 4. Manifesto, tamanho, permissões e chaves

**Manifesto**: JSON, 200; ou 204 sem corpo. O nome e o caminho são nossos. Campos do formato dinâmico:

```json
{ "version": "0.2.0", "url": "https://<servidor>:8443/api/v1/postos/actualizacao/pacote?…", "signature": "<conteúdo do .sig>" }
```

- `notes` e `pub_date` (RFC 3339) são opcionais. `url` tem de ser absoluto. `signature` é o texto do `.sig`, tal e qual.
- O endereço aceita `{{target}}` (`windows`, `linux`, `darwin`), `{{arch}}` (`x86_64`), `{{bundle_type}}` (`nsis`, `deb`) e `{{current_version}}`. Serve para `?sistema=&arquitectura=`; convém juntar `formato`.
- O manifesto não é assinado. O que o protege é o certificado fixado e a versão dentro da assinatura, daí `requireSignedVersion: true`.

**Tamanho** [provado]:

| | Sem plugin | Com plugin e o código do ensaio | Pacote |
|---|---|---|---|
| Ubuntu 24.04 | 16 347 752 | 17 168 320 (+0,8 MB) | 5,2 MB |
| Windows | 12 248 064 | 12 839 424 (+0,6 MB) | **302 MB com o WebView2; 3,3 MB sem ele** |

**Permissões**: nenhuma. Chamado do Rust, `principal.json` continua com `permissions: []`, e a janela não consegue chamar `check`, `download`, `install` nem `download_and_install`. **[provado]**

**Chave pública**: fica embebida por `plugins.updater.pubkey`. **[provado]** O plugin só aceita uma de cada vez: para a trocar é preciso uma versão intermédia, assinada com a antiga e que já traga a nova. [lido]

**`createUpdaterArtifacts`**: se estiver ligado e houver chave pública, o empacotamento **falha sem a chave privada** (saída 1); com `--no-sign` passa sem assinar. **[provado]** Não o ligar: os builds normais não precisam de chave, e assina-se depois, à parte, com `tauri signer sign --app-version <versão> <ficheiro>`. O plugin aceitou pacotes assinados assim. **[provado]** Sem `--app-version`, o Posto recusa. O Authenticode vem **antes**, porque altera o ficheiro.

## 5. O que o nosso código tem de fazer

1. Chamar o plugin só do Rust, com `configure_client`: o nosso TLS, `https_only`, `no_proxy`, sem redireccionamentos, 5 s para ligar e `read_timeout` de 30 s.
2. Limitar o tamanho e o tempo total da descarga (cerca de 15 linhas; ver `descarregar` no ramo, que já limita o tamanho).
3. `requireSignedVersion: true`; nunca `allowDowngrades`; nunca `+` na versão.
4. Construir para Windows um segundo pacote, só para actualizar, com `webviewInstallMode: skip`. A primeira instalação mantém o de 302 MB. **Decisão a tomar.**
5. Modo passivo em Windows. Chamar `install` fora da linha da interface, depois de fechar talões e vendas. Em Ubuntu, `app.restart()` a seguir.
6. Traduzir os erros: assinatura ou versão → `PACOTE_RECUSADO`; código 5 em Windows e `PackageInstallFailed` em Ubuntu → `INSTALACAO_RECUSADA`. Depois do erro a aplicação continua a servir.
7. Avisar em Ubuntu, antes, que se pede a palavra-passe de administrador e que cancelar abre um segundo pedido.

Risco aceite pelo plugin: o pacote conferido fica numa pasta temporária do próprio utilizador até o sistema o abrir com privilégios. Um programa malicioso nessa mesma conta podia trocá-lo. [lido]

## 6. Versões a fixar

`tauri-plugin-updater` `=2.14.1` (sem funcionalidades por omissão), `tauri` 2.13.1, `@tauri-apps/cli` 2.13.1, `reqwest` 0.13.6, `rustls` 0.23.49, `ring` 0.17.14, `minisign-verify` 0.3.2. Só em testes: `minisign` 0.11.0, com `KeyAlgorithm::Ed25519` (o valor por omissão não serve: a CLI usa Ed25519). O plugin avisa que pode mudar de `reqwest` numa versão menor: actualizá-lo obriga a repetir os testes da secção 2.

Chaves: só efémeras, criadas em pastas temporárias e apagadas. Procurei-as nos registos descarregados e no ramo, e não há nenhuma. Os únicos artefactos do CI são capturas dos diálogos (7 dias).
