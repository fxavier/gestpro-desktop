# Instalação do Servidor e do Posto

Dois pacotes. O **Servidor** leva Java reduzido, PostgreSQL 18, o serviço e a janela; o **Posto** leva só a janela. Nenhum precisa de internet. Há para Windows, para Ubuntu 24.04 e 26.04 e para macOS, sem assinatura e só para testes.

## Windows

| Onde | O quê | Quem acede |
| --- | --- | --- |
| `Program Files\GestPro Servidor` | janela, `pacote\` (Java, PostgreSQL, scripts) e `servico\` (WinSW e servidor) | todos lêem, só administradores alteram. Não se instala noutra pasta |
| `ProgramData\GestPro` | dados, configuração e registos do servidor | administradores e a conta do serviço |
| `ProgramData\GestPro Base de Dados` | `dados\`, palavras-passe, `versao.txt` e `copias-de-actualizacao\` | administradores; a conta da base só entra em `dados\` |

- Serviços: `GestProServidor` e `GestProBaseDados`. O servidor tenta sozinho até a base responder. Cada um corre com a sua conta virtual (`NT SERVICE\…`).
- A base só escuta em `127.0.0.1`, no primeiro porto livre a partir de 28432. O porto vive em `servidor.properties`; se estiver ocupado, repetir a instalação escolhe outro. O servidor entra com um utilizador que só é dono da sua base.
- O servidor escuta em 8443, aberto na firewall para redes privadas e de domínio, não para as públicas.
- O atalho «Dados de acesso ao servidor GestPro» mostra o endereço, a impressão digital e o código de arranque.

### O segundo pacote do Posto, só para actualizar

Por fazer. **Decidido pelo dono do produto:** além do pacote do Posto que se instala, faz-se outro sem o WebView2, com 3,3 MB em vez de 302 MB (medidos no ensaio do actualizador).

- É o mesmo Posto, da mesma versão e do mesmo build; só muda a configuração do instalador: `webviewInstallMode` `skip` em vez de `offlineInstaller`, num ficheiro de configuração à parte que se junta ao normal.
- **Não se entrega a ninguém nem aparece na pasta do cliente.** Vai dentro do pacote do Servidor, que o serve aos Postos (`actualizacao-v1.md`, parte 2). Num computador que nunca teve o Posto pode faltar-lhe o WebView2, e a janela não abria.
- O nome do ficheiro diz que é só de actualização, para não se confundir com o outro.
- Os dois assinam-se da mesma maneira, e o de actualização leva também a assinatura do actualizador, feita depois.
- Prova: com um Posto instalado pelo pacote inteiro e a rede cortada, o segundo actualiza-o, a janela abre e a ligação e o segredo do Posto continuam.

## Ubuntu

O cliente recebe uma pasta por versão do Ubuntu, com o `.deb`, tudo de que ele depende e um `instalar.sh` (`sudo ./instalar.sh`). O apt só vê essa pasta: não usa a rede nem mexe nas fontes do sistema, e pára se tivesse de desinstalar alguma coisa. A pasta tem as versões do dia em que foi feita: num computador com programas mais recentes que não combinem, o `instalar.sh` diz como instalar com internet.

| Onde | O quê | Quem acede |
| --- | --- | --- |
| `/usr/lib/gestpro-servidor/pacote` | Java, PostgreSQL, servidor e scripts | todos lêem, só root altera |
| `/usr/lib/gestpro` | o servidor que o serviço executa | todos lêem, só root altera |
| `/var/lib/gestpro`, `/etc/gestpro` | dados e configuração do servidor | root e a conta `gestpro-servidor` |
| `/var/lib/gestpro-bd` | `dados/`, palavras-passe, `versao.txt` e `copias-de-actualizacao/` | root; a conta `gestpro-bd` só entra em `dados/` |

- Serviços: `gestpro-servidor` e `gestpro-base-dados`. O servidor tenta sozinho até a base responder. O PostgreSQL é compilado por nós, porque o 24.04 só tem o 16, e só precisa da glibc e da zlib. **As correcções de segurança dele passam a chegar só com uma versão nova do GestPro**, tal como em Windows.
- Os pacotes chamam-se `gest-pro-servidor` e `gest-pro` (Posto). O Servidor substitui o Posto, porque já traz a janela.
- Uma versão mais antiga recusa-se antes de se trocar qualquer ficheiro. Remover, mesmo com `purge`, deixa os dados.
- O instalador não mexe na firewall. Se o `ufw` estiver ligado, os dados de acesso dizem o que fazer.

## macOS

O **Servidor** é um `.pkg` só para Apple Silicon; o **Posto** é um `.dmg` para Apple Silicon e outro para Intel. macOS 13 ou mais recente. Sem assinatura, o macOS bloqueia-os até se autorizarem em Definições > Privacidade e segurança.

| Onde (em `/Library/Application Support`) | O quê | Quem acede |
| --- | --- | --- |
| `GestPro Servidor/pacote` | Java, PostgreSQL, scripts | todos lêem, só root altera |
| `GestPro` | servidor, dados e configuração | root e `_gestpro`; os outros só lêem o programa |
| `GestPro Base de Dados` | `dados/`, palavras-passe, `versao.txt` e `copias-de-actualizacao/` | root; `_gestprobd` só entra em `dados/` |

- Serviços do launchd: `mz.gestpro.servidor` e `mz.gestpro.base-dados`. O servidor tenta sozinho até a base responder.
- `Aplicações/GestPro Servidor` tem a janela, «Dados de acesso» e «Remover o servidor», que deixa os dados.
- As recusas acontecem antes de trocar ficheiros. A razão fica no Registo do instalador.
- O instalador não mexe na firewall; se estiver ligada, os dados de acesso dizem o que fazer.
- Os registos ficam em `/Library/Logs/GestPro` e rodam sozinhos.
- **Cópias de segurança:** o serviço e a ferramenta correm com `_gestpro` (`sudo -u _gestpro`). As pens montam-se em `/Volumes/<nome>`, sem donos por omissão, e o macOS pode negar a um serviço o acesso a volumes amovíveis até um administrador lhe dar «Acesso total ao disco»; nesse caso `destino` avisa. No CI o serviço chegou a um disco externo sem isso ([execução 53049110913](https://github.com/fxavier/gestpro-desktop/actions/runs/53049110913)), mas é uma imagem de disco numa máquina do GitHub, e não uma pen num Mac de cliente.

## Regras de quem instala

- Se há `versao.txt` mas faltam os dados (outro disco, por exemplo), recusa-se: nunca se cria uma base vazia por cima.
- `gestpro-instalacao` (`.ps1` ou `.sh`) `instalar` pode repetir-se: completa o que ficou a meio e não toca em dados existentes. A pasta `dados` só aparece quando está completa.
- Antes de mudar de versão faz-se um `pg_dump` da base, que fica sem cifra e só para administradores. A reposição automática fica para a fase 3.
- Uma versão mais antiga do que `versao.txt` recusa-se, porque as migrações só andam para a frente. Um `versao.txt` ilegível também.
- Remover tira os programas e os serviços, e em Windows a regra da firewall. Os dados ficam.
- Instalar, actualizar, remover, `destino` e `repor` correm um de cada vez. O segundo sai com 1, diz porquê e não mexe em nada, nem pára o serviço. A excepção é o passo do pacote que corre depois de trocados os ficheiros: espera até 5 minutos e, se desistir, diz que a instalação ficou a meio e como a repetir, e não «Nada foi alterado». O trinco solta-se sozinho se o primeiro morrer; em Linux, só depois de acabar também o que ele tinha chamado. Só root (em Windows, administradores e SYSTEM) o pode abrir, e a pasta onde está só eles a alteram: outra conta que o trancasse impedia as instalações. É `/run/gestpro-instalacao.lock` em Linux, `/private/var/db/gestpro-instalacao.lock` em macOS e `ProgramData\GestPro Base de Dados\em-curso` em Windows, onde é um ficheiro aberto sem partilha, que só existe durante a operação.
- As palavras-passe nunca vão na linha de comandos, e o PostgreSQL não escreve nos registos as instruções nem os pormenores dos erros.

## Cópias de segurança e reposição

O que o servidor faz e o que `gestpro-instalacao` faz para o usar. O formato das cópias está em `servidor.md`.

**Ao instalar e ao actualizar:**

1. Criar a base de prova, se não existir, com o administrador: `CREATE DATABASE gestpro_prova OWNER gestpro` e `REVOKE ALL ON DATABASE gestpro_prova FROM PUBLIC`. O nome é o da base do servidor com `_prova`. A conta `gestpro` continua sem `CREATEDB`.
2. Escrever no `servidor.properties` da pasta da base de dados (`/var/lib/gestpro-bd/`, `ProgramData\GestPro Base de Dados\` ou `/Library/Application Support/GestPro Base de Dados/`). Esse é o original: `instalar` copia-o por cima do que o servidor lê (`/etc/gestpro/`, `ProgramData\GestPro\` ou `/Library/Application Support/GestPro/`), e o que só estivesse neste perdia-se na actualização seguinte. Depois copia-se, como `instalar` faz.

| Chave | Valor |
| --- | --- |
| `GESTPRO_POSTGRES_BIN` | a pasta `pgsql/bin` do pacote. Vazia, usam-se os programas do `PATH`, que têm de ser da versão 18 |
| `GESTPRO_COPIAS` | a pasta do destino. Vazia, não se fazem cópias. Mantém-se ao actualizar |

O servidor e a ferramenta lêem este ficheiro da mesma maneira, em ISO-8859-1, e a `\` é especial: escreve-se `\\`, e cada letra com acento como `\uXXXX` (`D:\\C\u00f3pias` para `D:\Cópias`). Um acento em UTF-8 dava uma pasta com outro nome.

A conta do serviço tem de poder executar o que está em `pgsql/bin`.

**`gestpro-instalacao destino <pasta>`**, como administrador:

1. Criar a pasta, se faltar, e dar à conta do serviço o direito de lá escrever, só nessa pasta. Em Linux o serviço corre com `ProtectSystem=strict` e `ProtectHome=yes`: é preciso um `ReadWritePaths=-<pasta>` num ficheiro de `gestpro-servidor.service.d/` (o `-` deixa arrancar sem a pen), e uma pasta em `/home` não serve. Numa pen abre-se o ponto de montagem e não a pasta: com a pasta, o systemd monta-a sobre si própria, e uma pen que saia e volte fica invisível até se reiniciar o serviço. O original fica em `/var/lib/gestpro-bd/destino.conf`, porque remover apaga o do systemd. Uma pen em FAT32 ou exFAT não tem donos: monta-se com `uid=` da conta do serviço.
2. Correr a ferramenta com `destino <pasta>`, **com a conta do serviço**. Marca a pasta e avisa se está no disco dos dados.
3. Se saiu com 0, escrever `GESTPRO_COPIAS`, no original e na cópia, e reiniciar o serviço.
4. Um nome com `$` ou `#{` recusa-se: o servidor lia-os como código (`${…}`, `#{…}`) e ia para outra pasta. Só se muda o dono ou as permissões de uma pasta nova ou vazia (em Windows, também de uma já marcada; uma vazia fica fechada às outras contas, e se o destino for recusado voltam as permissões que havia). Se a conta do serviço não conseguir escrever, sai com 10, diz porquê e o destino fica o que era.
5. Confirmar que o serviço escreve no destino, e avisar se não: a ferramenta corre fora das limitações dele, e pode chegar onde ele não chega. A regra é a mesma nos três sistemas: **com o serviço parado, lê-se a data de modificação de `registo-series.json` (ou que não existe); depois de arrancar, espera-se até 20 segundos que o ficheiro exista com outra data.** Ao arrancar, o servidor escreve-o ou, se já está igual, só lhe muda a data; se nem isso consegue, regista `DESTINO_INACESSIVEL`. Compara-se com a data anterior e não com o relógio: o de um disco de rede é outro, e em FAT as datas andam de 2 em 2 segundos. Depois de repor, com as séries por decidir, o servidor não escreve num destino novo: o aviso diz que é normal até se decidirem. O script nunca apaga nem altera esse ficheiro, que é prova.

**O que fica às claras no destino**, para quem apanhar a pen: o `id` da Instalação; o último número, a data e os hashes de cada série; o nome da Empresa e o NUIT, na Licença; as datas das cópias, as versões, o tamanho da base, quantos PDF há e o nome de cada um, que é o identificador da factura. A base e o conteúdo dos PDF vão cifrados.

**`gestpro-instalacao repor <pasta da cópia>`**, como administrador:

1. Parar o serviço do servidor e deixar a base de dados a correr.
2. Correr a ferramenta com `repor <pasta>`, **com a conta do serviço**, que tem de conseguir ler a cópia.
3. Voltar a arrancar o serviço, corra como correr: até à troca, a base que havia fica intacta.
4. Mostrar tudo o que a ferramenta escreveu. Diz o nome da base anterior e que Postos e utilizadores rever. Saia com o que sair, diz também o que as reposições deixaram: cada salvaguarda, com o comando que a repõe, e como apagar tudo.

`gestpro-instalacao` sai com o código da ferramenta. Sai com 1 se recusou antes de a chamar (com 3 se à cópia falta `base.cms`), ou se o servidor não voltou a arrancar, e a mensagem diz qual. Em Windows as opções são `-SemSalvaguarda` e `-SoDocumentos`.

**A ferramenta:** `<java> -jar servidor.jar <comando>`, com o Java do pacote.

| Comando | O que faz |
| --- | --- |
| `destino <pasta>` | marca a pasta. Pode repetir-se |
| `repor <pasta>` | repõe a cópia: a pasta com data, ou uma de `<dados>/salvaguardas/` |
| `repor <pasta> --sem-salvaguarda` | o mesmo, se a base actual estiver tão estragada que não se consiga copiar. Mesmo assim ela fica, com outro nome |
| `repor <pasta> --so-documentos` | só os PDF que faltem e a Licença do computador anterior, depois de uma saída 9 ou de uma 8 com a base já trocada. Com a mesma cópia que se repôs |

As variáveis lêem-se do ambiente e, se lá não estiverem, de `--configuracao=<ficheiro>`, no formato de `servidor.properties`. **Nenhuma palavra-passe nem o código vão na linha de comandos.**

| Variável | Para quê |
| --- | --- |
| `GESTPRO_DADOS` | a pasta de dados. É a única que `destino` precisa |
| `GESTPRO_BD_URL`, `GESTPRO_BD_UTILIZADOR`, `GESTPRO_BD_PALAVRA_PASSE` | as do servidor |
| `GESTPRO_BD_ADMIN_UTILIZADOR`, `GESTPRO_BD_ADMIN_PALAVRA_PASSE` | o administrador do PostgreSQL. Só cria, muda de nome e apaga bases. `--so-documentos` não precisa dele |
| `GESTPRO_POSTGRES_BIN` | como acima |
| `GESTPRO_CODIGO_DE_RECUPERACAO` | opcional. Sem ela pergunta-se no terminal, e só se a chave desta máquina não abrir a cópia |

| Saída | O que aconteceu |
| --- | --- |
| 0 | feito |
| 2 | faltam argumentos ou configuração |
| 3 | a cópia está incompleta, estragada ou foi alterada |
| 4 | a cópia é de uma versão mais recente do GestPro |
| 5 | o Código de recuperação não a abre |
| 6 | o servidor ainda está a correr, ou há outra reposição |
| 7 | não se conseguiu guardar a base actual |
| 8 | falhou a meio. **A base pode já ser a da cópia**: ver abaixo |
| 9 | **a base ficou reposta**, mas faltam PDF, ou a Licença do computador anterior, ou ambos. Vem escrito o quê |
| 10 | a pasta não serve de destino: é de outra Instalação, ou não se consegue escrever nela |
| 11 | falta espaço no disco dos dados. Vem escrito quanto é preciso |
| 12 | a cópia, ou a base que lá está, é de um pacote do outro tipo: de teste num normal, ou ao contrário, ou um pacote de teste não conseguiu ver de que tipo é a base |

Em todas, menos 0, 8 e 9, a base que havia fica como estava. Logo que troca as bases, e antes dos documentos, a ferramenta escreve e despeja uma linha que acaba em «Faltam os documentos.». Num 8 com essa linha, a base já é a da cópia: o script di-lo, e completa-se com a mesma cópia e `--so-documentos`. Num 8 sem ela, a base é a que havia, salvo se pararam a ferramenta entre a troca e a linha, ou se a ligação se perdeu nesse momento, e então ela di-lo. Por isso o script não afirma que os dados são os antigos; em caso de dúvida, se o GestPro pedir para decidir as séries, são os da cópia. Com `--so-documentos` a base não muda. Outra saída qualquer (a JVM que não arranca, por exemplo) trata-se como 8.

- **A conta do serviço é obrigatória**, porque o que outra conta escrevesse na pasta de dados o servidor não o conseguia ler. Em Linux, `runuser -u gestpro-servidor --`. Em Windows, onde ninguém entra com `NT SERVICE\GestProServidor` e o sistema recusa a conta a um segundo serviço (erro 1057), é uma tarefa agendada temporária, registada com essa conta e `LogonType` `ServiceAccount`. A documentação da Microsoft só dá esse tipo para as contas de sistema: com a conta virtual está provado no CI, em Windows Server 2025, e **falta provar em Windows 10 e 11**. Se não servir, sai com 8 e nada muda.
- **O que a tarefa usa** fica numa pasta `ProgramData\GestPro\ferramenta-<id>`, que só a conta do serviço e os administradores lêem: os argumentos, a saída da ferramenta, que o script mostra, e o `--configuracao` com as palavras-passe e o Código. Este último é o Windows que o apaga quando o script acaba, mesmo que o matem. Num corte de energia não: o ficheiro, com as palavras-passe e o Código, pode ficar no disco, na mesma pasta fechada, até à acção seguinte, que o apaga; num disco sem cifra, quem o tirar do computador lê-o. A pasta e a tarefa apagam-se no fim, também com Ctrl-C, e a acção seguinte limpa o que tenha ficado. A tarefa não tem entrada: o Código só se pede depois de uma saída 5, e então repete-se. O limite é de 10 minutos para `destino` e de 12 horas para `repor`, ou os segundos de `-Limite`; passado ele, sai com 8.
- **Em Windows, fechar a janela a meio de `repor` ou de `destino`** deixa o servidor parado. Se foi enquanto ele parava, deixa também o serviço desactivado, e reiniciar o computador não chega: é preciso repetir. `destino` ou `repor`, na vez seguinte, param a ferramenta que ainda corra, mostram o que ela chegou a dizer, limpam, e voltam a activar e a arrancar o serviço, mesmo que o comando novo seja recusado. O script avisa disto antes de parar o servidor. A marca é `ProgramData\GestPro Base de Dados\reposicao-a-meio`.
- **Em Windows, limites aceites:** as pastas que faltem acima do destino criam-se com as permissões que herdam, e só a do destino se fecha; o Código escreve-se à vista, e uma transcrição do PowerShell (`Start-Transcript`, ou a da política do domínio) guarda-o; as pastas de rede (`\\servidor\pasta` e letras de rede) recusam-se, para `destino` e para `repor`.
- **Espaço:** até à troca há três cópias da base no disco dos dados (a actual, a nova e a salvaguarda), e o PostgreSQL escreve a nova duas vezes. A ferramenta exige livres o dobro da base da cópia, mais a actual, se houver salvaguarda, e 300 MB; se não houver, sai com 11 antes de começar. A base `gestpro_antes_<data>` e as `salvaguardas/` nunca se apagam sozinhas; `gestpro-instalacao` diz como as apagar, e como voltar a cada salvaguarda.
- **A pasta `<dados>/series/` nunca se apaga nem se repõe de uma cópia**, nem para reparar uma instalação: `registo.json` prova os números que saíram e `mostrado.json` guarda o que o destino mostrou deles. São da conta do serviço, com as permissões dos outros ficheiros da pasta, e a ferramenta não lhes toca.
- **Num computador novo**, instala-se o Servidor, arranca-se uma vez e só depois se repõe. O `id` é outro: é preciso uma Licença nova, encerrar as séries (depois disso pode iniciar-se o Período provisório, até 7 dias com a Licença anterior, no ecrã da Licença) e, para copiar, um destino novo, que pode ser outra pasta do mesmo disco.
- **Abrir uma cópia sem o GestPro** pede o OpenSSL 3. O `/usr/bin/openssl` do macOS é o LibreSSL, que não lê este formato («content type not enveloped data»): usa-se o do Homebrew (`openssl@3`).
- O `pg_dump` sem cifra de antes de cada actualização continua como está, e não conta como cópia de segurança.

**A saber:** em Windows, o Servidor e o Posto partilham o identificador da janela. Remover o Posto numa máquina que também tem o Servidor, escolhendo apagar os dados da aplicação, obriga a voltar a ligar a janela do Servidor.

## Do ensaio ao trabalho a sério

Com uma Licença `DEMONSTRACAO`, a base fica de ensaio para sempre (`servidor.md`, «Séries de ensaio»). Para trabalhar a sério é preciso outra Instalação, com base e pasta de dados novas, e uma Licença `PRODUCAO` pedida por ela:

- **Noutro computador:** instala-se o Servidor de raiz. Não se repõe lá nenhuma cópia do ensaio, que traz a marca.
- **No mesmo:** exporta-se o que se quiser guardar, remove-se o GestPro e apagam-se os dados do servidor **e** os da base (as pastas estão nas tabelas de cima); depois instala-se outra vez. Apagar só a base não chega: o Registo externo, na pasta de dados do servidor, volta a pô-la de ensaio. É uma excepção à regra de nunca apagar `series/`, e só se faz se nada do que está no computador for a sério.

Os Postos emparelham-se de novo e as cópias precisam de um destino novo. Produtos, clientes, fornecedores e stock inicial entram por ficheiro; os documentos de ensaio não passam.

## Pacotes de teste

Para experimentar num computador o que os pacotes normais ainda não deixam, porque não aceitam nenhuma Licença. `GESTPRO_CHAVES_PUBLICAS=<ficheiro> instaladores/preparar.sh` faz um pacote que aceita as Licenças assinadas pelas chaves desse ficheiro. Sem a variável, nada muda. O ficheiro é `{"<kid>": "<chave pública em base64>"}`; recusa-se se não for isso, se tiver uma chave privada ou uma de produção. As chaves só entram na cópia do servidor que vai no pacote, nunca na árvore de fontes.

**A Licença das provas.** `instaladores/provar.mjs` e `carga/carga.mjs` assinam uma Licença `PRODUCAO`, com a chave de prova: com uma `DEMONSTRACAO`, tudo o que emitem saía com `ENS-`, e deixava de se provar o pacote como um cliente o usa. O ensaio prova-se em `cliente/e2e/janela.mjs` (`SO_API=1`), numa base à parte.

**Como se distingue:** faixa amarela sempre à vista na janela, versão com `-teste`, aviso ao arrancar e no diagnóstico, «SEM VALOR FISCAL» em cada PDF e talão de documento fiscal, `PACOTE-DE-TESTE.txt` na pasta do pacote e «TESTE» no nome dos ficheiros que se entregam. O nome do programa, as pastas e o número da versão são os normais, e por isso **ocupa o lugar do GestPro verdadeiro**: não o instale num computador que já o tenha. O Posto é igual nos dois: a faixa vem do servidor a que se liga.

**Um por cima do outro não funciona, e não estraga nada.** Cada base fica para sempre com o tipo do pacote que a criou, e o servidor do outro tipo não arranca com ela (ver `servidor.md`). A instalação acaba com «O servidor não arrancou.», e antes disso vêm as últimas linhas dos registos, que dizem porquê e o que fazer: em Windows, nos pormenores do instalador; em Ubuntu, no terminal; em macOS, em Janela > Registo do instalador, e em `/Library/Logs/GestPro`. Para sair daí:

- **Os dados são verdadeiros e instalou-se o pacote de teste:** volta a instalar-se o pacote normal, da mesma versão ou mais recente. Continua tudo como estava.
- **Os dados são de teste e quer começar-se a usar a sério:** remove-se o GestPro, apagam-se também os dados de teste, os do servidor e os da base (as pastas estão nas tabelas de cima), e instala-se o normal. Os dados de teste não se aproveitam.
- **Os dados são de teste e quer continuar-se a experimentar:** volta a instalar-se o pacote de teste.

**Quem tem o Licenciador**, no computador dele:

1. Gera uma chave só para testes: `licenciador gerar-chave <pasta>/teste-1.pem`. Fica fora de qualquer repositório e nunca é a de produção.
2. `licenciador chave-publica teste-1.pem` escreve o JSON. É só isso que entrega.

**Quem faz os pacotes:** em GitHub > Actions > «Pacotes de teste» > «Run workflow», cola o JSON. O botão só aparece com o workflow no `main`; aí pode escolher-se outro ramo. Os artefactos ficam sete dias. **O repositório é público: qualquer pessoa vê o que se cola e descarrega os pacotes.** Uma chave privada lá colada é recusada, mas já ficou à vista: deita-se fora e gera-se outra.

**Quem testa:**

1. Num computador sem o GestPro, descarrega o artefacto do seu sistema, abre o `.zip` e instala o Servidor:
   - Windows: `TESTE - GestPro Servidor.exe`. Sem assinatura, o Windows avisa: «Mais informações» > «Executar assim mesmo».
   - Ubuntu: `tar -xf TESTE-GestPro-Servidor-24.04.tar` (ou `26.04`) e, na pasta, `sudo ./instalar.sh`.
   - macOS Apple Silicon: `TESTE - GestPro Servidor.pkg`, autorizado em Definições > Privacidade e segurança. Num Mac Intel só há Posto.
2. Abre a janela, liga-a com os «Dados de acesso» e cria o administrador. A faixa amarela tem de lá estar; se não estiver, o pacote não é de teste.
3. Em Licença > «Pedido de licença», copia os dados e envia-os a quem tem o Licenciador. Não são secretos. Diz os módulos e os Postos de que precisa.
4. Quem tem o Licenciador regista o pedido (`registar`), emite com a chave de teste (`emitir … --chave teste-1.pem`) e devolve o ficheiro `.lic`. Uma Licença só serve na Instalação que a pediu.
5. Importa o `.lic` em Licença > «Importar».
6. Mais computadores levam só o Posto, e ligam-se com os mesmos «Dados de acesso».

Ao acabar, remove-se o GestPro; os dados ficam nas pastas das tabelas de cima e apagam-se à mão. **O workflow está por provar**: ainda não correu. Os instaladores são os que o CI prova, mas não a marca dentro deles.

**Nenhum outro pacote aceita licenças** enquanto `chaves-publicas.json` estiver vazio (ver `servidor.md`). No CI, a prova usa uma chave que só existe nessa execução.
