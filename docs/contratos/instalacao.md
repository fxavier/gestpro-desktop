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

## Regras de quem instala

- Se há `versao.txt` mas faltam os dados (outro disco, por exemplo), recusa-se: nunca se cria uma base vazia por cima.
- `gestpro-instalacao` (`.ps1` ou `.sh`) `instalar` pode repetir-se: completa o que ficou a meio e não toca em dados existentes. A pasta `dados` só aparece quando está completa.
- Antes de mudar de versão faz-se um `pg_dump` da base, que fica sem cifra e só para administradores. A reposição automática fica para a fase 3.
- Uma versão mais antiga do que `versao.txt` recusa-se, porque as migrações só andam para a frente. Um `versao.txt` ilegível também.
- Remover tira os programas e os serviços, e em Windows a regra da firewall. Os dados ficam.
- As palavras-passe nunca vão na linha de comandos, e o PostgreSQL não escreve nos registos as instruções nem os pormenores dos erros.

**A saber:** em Windows, o Servidor e o Posto partilham o identificador da janela. Remover o Posto numa máquina que também tem o Servidor, escolhendo apagar os dados da aplicação, obriga a voltar a ligar a janela do Servidor.

**Nenhum pacote aceita licenças reais** enquanto `chaves-publicas.json` estiver vazio (ver `servidor.md`). No CI, a prova usa uma chave que só existe nessa execução.
