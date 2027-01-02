# Actualização do Servidor e dos Postos, v1

Nada disto existe ainda no código. As operações da parte 2 estão em `api-v1.yaml` com `x-por-construir`, e os comandos do Posto em `ligacao-nativa.md`. Do servidor só existem os códigos `ACTUALIZACAO_EM_CURSO` e `DEMASIADAS_DESCARGAS`. **[D]**: decidido pelo dono do produto. **[R]**: recomendação nossa. **[a provar]**: pressuposto que se prova antes de construir por cima.

## Parte 1: Servidor

### O que se garante

1. Um corte de energia em qualquer instante deixa a versão antiga ou a nova a trabalhar, com os mesmos documentos, números e hashes.
2. Nenhum documento se aceita antes de a versão nova estar conferida, e nenhum aceite se perde.
3. Falhando antes de `ACEITE`, a máquina volta sozinha à versão antiga, sem ninguém decidir séries.

**Regra única depois de uma interrupção: sem `ACEITE` volta-se atrás; com `ACEITE` avança-se.** Cada passo pode repetir-se.

### Onde ficam as coisas

- O serviço corre de `programa/<versao>/`, nunca de `pacote/`. O instalador só entrega `pacote/`; quem copia para `programa/` é `gestpro-instalacao`. Guardam-se duas versões: a actual e a anterior.
- Na primeira actualização a partir de uma versão sem `programa/`, o `preinst` (Ubuntu), o `preinstall` (macOS) ou o `PREINSTALL` (Windows) do pacote **novo** copia o programa antigo para `programa/<anterior>/` antes de qualquer ficheiro ser trocado. **E aponta para lá os dois serviços, o do servidor e o da base de dados**, que hoje usam o Java e o PostgreSQL de `pacote/`. Só depois, com tudo no disco (`sync`), se troca algum ficheiro: um corte a seguir deixa a loja a trabalhar com a antiga. No macOS isso tem de vir antes de `preinstall` apagar `pacote`; no Ubuntu, o `prerm upgrade` do pacote antigo corre antes e só pára o serviço.
- `programa/<versao>/` leva servidor, Java e programas do PostgreSQL. Avançar ou repor muda sempre os **dois** serviços. Uma mudança de versão **maior** do PostgreSQL fica fora desta versão do contrato: `instalar` recusa antes de parar.

### A base

Com o serviço parado, migra-se uma cópia, não a original:

1. `CREATE DATABASE gestpro_nova OWNER gestpro TEMPLATE gestpro`, e `REVOKE ALL … FROM PUBLIC`. Exige que ninguém esteja ligado a `gestpro`. Uma `gestpro_nova` que já exista é de uma tentativa a meio: apaga-se.
2. Migra-se `gestpro_nova` por `nucleo.Origem.migrar`, que recusa dados do outro tipo de pacote (teste ou normal). Nunca pelo Flyway directamente.
3. Trocam-se os nomes numa só transacção, como em `copias/Restauro.java`: `gestpro` → `gestpro_antes_<versao>` (a versão `de`), `gestpro_nova` → `gestpro`.
4. `gestpro_antes_<versao>` apaga-se na actualização seguinte que chegue a `ACEITE`. Enquanto existir, `gestpro-instalacao` diz que existe e quanto ocupa.

Mantém-se o `pg_dump` de hoje para `copias-de-actualizacao/`, para o caso de o próprio PostgreSQL ficar estragado.

### A marca

`<pasta da base de dados>/actualizacao.json`. Escreve-se para `.novo`, com `sync` do ficheiro e da pasta, e muda-se o nome. Só administradores escrevem; a conta do serviço lê. Uma marca ilegível: o servidor não arranca e `retomar` pára e diz o que fazer; nunca se adivinha. Até `ACEITE`, quem retoma é a versão `de`: a marca usa sempre um `formato` que ela conheça.

```json
{ "formato": 1, "id": "<uuid>", "de": "1.0.0", "para": "1.1.0", "estado": "COPIADA", "em": "2027-02-01T10:00:00Z",
  "copia": "1.0.0-20270201-100000.dump", "baseAnterior": null, "resumo": "<sha256 do resumo>", "erro": null }
```

`erro` é um código desta lista, nunca texto livre: `SEM_ESPACO`, `PACOTE_RECUSADO`, `COPIA_FALHOU`, `MIGRACAO_FALHOU`, `RESUMO_DIFERENTE`, `NAO_ARRANCOU`, `INTEGRIDADE_FALHOU`, `INTERROMPIDA`.

| Estado | O que já aconteceu quando se grava | Se parar aqui |
| --- | --- | --- |
| `PREPARADA` | assinatura, versão, tipo de pacote e espaço conferidos; programa anterior guardado | repõe: o arranque automático pode já estar tirado |
| `PARADO` | serviço sem arranque automático e parado, por esta ordem | repõe |
| `COPIADA` | `pg_dump` acabado; configuração e resumo guardados | repõe |
| `MIGRADA` | `gestpro_nova` migrada e conferida com o resumo | repõe: apaga `gestpro_nova` |
| `EM_PROVA` | grava-se **antes** de trocar os nomes; depois troca-se, e o serviço novo arranca só em `127.0.0.1`, a recusar escritas | repõe: troca os nomes ao contrário, se já tinham sido trocados |
| `ACEITE` | **ponto de não retorno.** Grava-se antes de abrir o porto à rede | avança: arranca a nova |
| `A_REPOR` | a voltar atrás | continua a repor |
| `REPOSTA` | a antiga está no ar, com o motivo em `erro` | nada |

- **Repor é sempre:** parar; repor os nomes das bases; pôr os dois serviços a apontar para a antiga; devolver a configuração guardada em `COPIADA` (senão `GESTPRO_POSTGRES_BIN` ficava na nova, e as cópias paravam quando ela se apagasse); devolver o arranque automático; gravar `REPOSTA`; arrancar. A marca vem antes de arrancar porque uma versão que a conheça recusa arrancar em `A_REPOR`. Um corte antes dela repete tudo; depois dela, a antiga arranca sozinha.
- **Avançar é sempre**, já com `ACEITE` gravado: apontar os dois serviços para a nova; devolver o arranque automático; completar `versao.txt`; arrancar. Também se repete.
- Como `EM_PROVA` se grava antes da troca, quem repõe não supõe: vê que bases existem. `gestpro_antes_<versao>` existe ⇔ a troca fez-se.
- `versao.txt` só muda depois de `ACEITE`; `retomar` completa-o se faltar.
- Depois de `ACEITE` com tudo no ar, a marca fica. Só a apaga a actualização seguinte.

**O resumo**, com o serviço parado: contagem de facturas, notas, recebimentos, vendas, movimentos de stock, sessões de caixa, contas a pagar, pagamentos a fornecedores (quando existirem nos dois esquemas) e lançamentos; soma do valor total dos lançamentos; e, por série, o último número e o hash. Calcula-se igual antes e depois. Uma versão que mude estas tabelas tem de o calcular com as mesmas consultas nos dois esquemas.

### Quem arranca e quem retoma

- **Regista-se antes de gravar `PREPARADA`**, também na primeira actualização, e corre de uma cópia própria, fora de `pacote/` e de `programa/`: repetir a instalação a meio apagava-o. Cada versão nova substitui essa cópia só depois de `ACEITE`, excepto na primeira vez.
- Um arranque único do sistema chama `gestpro-instalacao retomar` **antes** do serviço: `oneshot` com `Before=gestpro-servidor` no systemd, `RunAtLoad` no launchd, tarefa como SYSTEM no Windows. Usa o mesmo trinco que `instalar`, `destino` e `repor`.
- **Segunda barreira:** o servidor lê a marca ao arrancar e recusa em `PREPARADA`, `PARADO`, `COPIADA`, `MIGRADA` e `A_REPOR`. Em `EM_PROVA` só arranca a versão `para`. Em `ACEITE` só a `para`. Em `REPOSTA` só a `de`. Sem marca, arranca.
- A versão antiga já entregue **não conhece a marca**: a barreira dela é não arrancar sozinha. Por isso `PARADO` só se grava depois de tirado o arranque automático.
- **«Sem arranque automático» não é «desactivado»**, porque o servidor tem de arrancar à mão em `EM_PROVA`. Windows: início `demand`, e não `disabled`, e sem as acções de recuperação do serviço. Ubuntu: `systemctl disable`. macOS: o `.plist` fora de `/Library/LaunchDaemons`, carregado à mão com `launchctl bootstrap`. Os comandos de hoje (`gestpro-servico.ps1`, `arrancar` no macOS) voltam a activar ao arrancar: precisam de uma variante que não o faça. **[a provar] nos três.**
- **Processo morto sem a máquina se desligar:** `instalar`, `actualizar`, `destino` e `repor` retomam primeiro uma marca a meio. O servidor em prova pára sozinho ao fim do limite.
- **Trinco:** `actualizar` confere o pacote, guarda-o numa pasta só de administradores, **larga o trinco** e só então chama o instalador do sistema. Quem o toma outra vez e grava `PREPARADA` é `instalar`, chamado pelo pacote; senão o `postinst` esperava 5 minutos por quem está à espera dele.

### A prova (`EM_PROVA`)

Nenhuma escrita, por três razões independentes: escuta só em `127.0.0.1`; o ponto único recusa tudo o que não é CONSULTA com `ACTUALIZACAO_EM_CURSO` (503); a Vigia das cópias e a verificação nocturna não correm. Confere-se, por esta ordem: `/saude` com o certificado fixado; o resumo; a cadeia de hashes; lançamentos equilibrados. Limite **[R]**: 10 minutos, mais 1 por cada 100 000 documentos.

- **Registo de séries:** nada se numera entre `PARADO` e `ACEITE`, e por isso o registo continua certo ao repor. O servidor em prova não escreve em `<dados>/series/` nem no destino das cópias. Os ficheiros têm de ficar iguais octeto a octeto.
- **Pasta de dados:** é a mesma para as duas versões. Uma versão que mude o formato de um ficheiro de lá escreve-o só depois de `ACEITE`, senão a antiga não o lê ao repor.
- **Passar de `EM_PROVA` a `ACEITE`:** pára o serviço, grava `ACEITE`, devolve o arranque automático e arranca na rede.

### Depois de `ACEITE`

Já não há reposição automática: perdiam-se documentos. Se a versão nova falhar, pára e diz como usar `repor`, com decisão das séries.

### Comandos

Acrescentam-se a `Ferramenta` (hoje `repor` e `destino`), com as saídas de `instalacao.md` e mais duas: 13, pacote recusado; 14, o resumo não bate.

| Comando | O que faz |
| --- | --- |
| `migrar <base>` | `Origem.migrar` sobre essa base |
| `resumir <base> <ficheiro>` | escreve o resumo |
| `conferir <base> <ficheiro>` | compara-o, e verifica cadeia e lançamentos |
| `verificar-pacote <ficheiro> <manifesto>` | assinatura, versão, sistema, arquitectura, tamanho e SHA-256 |

E em `gestpro-instalacao`: `actualizar <ficheiro>`, `retomar`, `diagnostico` (ver `avisos.md`).

### Espaço e autenticidade

- Livres no disco dos dados: 2 × base + 200 MB, mais o tamanho do pacote no disco do programa. Falta de espaço recusa antes de parar.
- Manifesto assinado (Ed25519, com chave **diferente** da das licenças, da das taxas e da dos Postos): `formato`, `versao`, `sistema`, `arquitectura`, `tamanho`, `sha256`, `teste`. Confere-o a versão **já instalada**, por `actualizar`. Um pacote que se verifica a si próprio não prova nada.
- Em Windows há também o Authenticode. No Ubuntu, `apt install ./x.deb` directo não é verificado, e `instalar.sh` usa `trusted=yes`: o caminho verificado é `actualizar`, e o guia di-lo.

### Por provar antes de construir

1. `CREATE DATABASE … TEMPLATE` com um ano de dados: tempo e espaço.
2. O dpkg dirá a versão nova com o programa antigo no ar. O `postinst` sai com erro ao repor, e `dpkg --configure -a` tem de poder repetir a actualização.
3. O estado do instalador NSIS e do `.pkg` depois de repor.
4. Que um serviço sem arranque automático não arranca sozinho nos três sistemas depois de um corte, e que `retomar` corre antes dele.

Operação HTTP: nenhuma. O resultado aparece em `/avisos` e no diagnóstico. Primeiro passo: guardar dois pacotes verdadeiros de versões diferentes e uma base com dados por versão entregue.

## Parte 2: Postos

### Operações

| Operação | Classe | Resposta |
| --- | --- | --- |
| `GET /postos/actualizacao?sistema=&arquitectura=&formato=&versao=` | CONSULTA, pública, sem Posto | manifesto (200) ou 204 |
| `GET /postos/actualizacao/pacote?sistema=&arquitectura=&formato=` | CONSULTA, pública, sem Posto | o ficheiro, em fluxo |

`sistema` `windows` ou `linux`; `arquitectura` `x86_64`; `formato` `nsis` ou `deb`. Outro valor: 204 e, no pacote, `NAO_ENCONTRADO`. Sem sessão porque um Posto antigo é bloqueado antes do login. Os valores escolhem numa lista fixa; nunca entram num caminho. No máximo 2 descargas ao mesmo tempo (`DEMASIADAS_DESCARGAS`, 429, com `Retry-After`). Cada uma tem no máximo 30 minutos **também no Servidor**, que passados eles a corta e liberta o lugar: sem isso, dois Postos parados a meio impediam os outros de se actualizar. Prova-se com um cliente que deixa de ler.

```json
{ "version": "1.1.0", "url": "https://<servidor>:8443/api/v1/postos/actualizacao/pacote?…", "signature": "<conteúdo do .sig>" }
```

- É o formato do plugin. `url` é absoluto e usa o anfitrião do próprio pedido; o Posto recusa outro servidor.
- O Servidor leva o pacote do Posto de cada sistema, **na mesma versão**. macOS fica de fora: actualização manual até haver assinatura e notarização.

### Regras de versão

Iguais em maior.menor funcionam juntas; uma correcção pode esperar. O Servidor actualiza-se sempre primeiro. Nunca se instala uma versão menor ou igual. **Nunca se usa `+` numa versão**: o plugin oferece `1.2.3+1` a quem tem a `1.2.3`.

### O Posto

Meio: `tauri-plugin-updater` `=2.14.1`, sem funcionalidades por omissão, chamado só do Rust. Comandos novos, sem argumentos: `ver_actualizacao`, que descarrega e confere, e `instalar_actualizacao`. O que devolvem está em `ligacao-nativa.md`.

- `configure_client` com a configuração TLS de `ligacao.rs`; só HTTPS, sem proxy nem redireccionamentos; 5 s para ligar, 30 s sem receber. O plugin não limita a descarga: o nosso código corta nos 400 MB e nos 30 minutos **[R]**.
- `requireSignedVersion: true` e nunca `allowDowngrades`. O manifesto não é assinado; sem isto, um pacote antigo passava por novo.
- Assina-se à parte, com `tauri signer sign --app-version`, e em Windows **depois** do Authenticode. `createUpdaterArtifacts` fica desligado: obrigava a ter a chave privada em todos os builds.
- A chave pública fica embebida, e só há uma de cada vez. Trocá-la exige uma versão intermédia; perder a privada obriga a reinstalar cada Posto à mão.
- Ordem: descarregar → conferir → confirmar com a pessoa → instalar → reabrir. Nunca com um talão por imprimir ou uma venda por confirmar.
- Windows: modo passivo; pede administrador em cada Posto. Ubuntu: `pkexec dpkg -i`. Antes de pedir, avisa-se que é preciso a palavra-passe de administrador e que cancelar pode abrir um segundo pedido, em inglês. `dpkg -i` não traz dependências: uma versão que precise de uma nova usa a pasta offline.

| Código | Quando |
| --- | --- |
| `PACOTE_RECUSADO` | assinatura, versão assinada ou tamanho. Um servidor com outro certificado é `CERTIFICADO_INESPERADO`, como sempre |
| `PACOTE_ANTIGO` | versão menor ou igual |
| `SEM_ESPACO` | não se conseguiu escrever |
| `INSTALACAO_RECUSADA` | cancelou-se, ou o sistema recusou. Em Ubuntu não se distinguem |

Depois de um erro a aplicação continua aberta na versão antiga. Se a do Servidor já for incompatível, o ecrã de bloqueio mantém-se e diz como instalar à mão.

**[D]** Há um segundo pacote de Windows, só para actualizar e sem o WebView2: 3,3 MB em vez de 302 MB. É esse que o Servidor serve a um Posto que peça `nsis`. Não serve para a primeira instalação, que continua a ser o pacote inteiro, offline. Como se faz está em `instalacao.md`.
