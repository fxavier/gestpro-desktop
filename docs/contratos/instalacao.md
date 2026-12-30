# Instalação do Servidor e do Posto

Dois pacotes. O **Servidor** leva Java reduzido, PostgreSQL 18, o serviço e a janela; o **Posto** leva só a janela. Nenhum precisa de internet. Por agora só há os de Windows, sem assinatura e só para testes.

## Windows

| Onde | O quê | Quem acede |
| --- | --- | --- |
| `Program Files\GestPro Servidor` | janela, `pacote\` (Java, PostgreSQL, scripts) e `servico\` (WinSW e servidor) | todos lêem, só administradores alteram. Não se instala noutra pasta |
| `ProgramData\GestPro` | dados, configuração e registos do servidor | administradores e a conta do serviço |
| `ProgramData\GestPro Base de Dados` | `dados\`, palavras-passe, `versao.txt` e `copias-de-actualizacao\` | administradores; a conta da base só entra em `dados\` |

- Serviços: `GestProServidor` depende de `GestProBaseDados`. Cada um corre com a sua conta virtual (`NT SERVICE\…`).
- A base só escuta em `127.0.0.1`, no primeiro porto livre a partir de 28432. O porto vive em `servidor.properties`; se estiver ocupado, repetir a instalação escolhe outro. O servidor entra com um utilizador que só é dono da sua base.
- O servidor escuta em 8443, aberto na firewall para redes privadas e de domínio, não para as públicas.
- O atalho «Dados de acesso ao servidor GestPro» mostra o endereço, a impressão digital e o código de arranque.

## Regras de quem instala

- `gestpro-instalacao.ps1 instalar` pode repetir-se: completa o que ficou a meio e não toca em dados existentes. A pasta `dados` só aparece quando está completa.
- Antes de mudar de versão faz-se um `pg_dump` da base, que fica sem cifra e só para administradores. A reposição automática fica para a fase 3.
- Uma versão mais antiga do que `versao.txt` recusa-se, porque as migrações só andam para a frente. Um `versao.txt` ilegível também.
- Remover tira os programas, os serviços e a regra da firewall. Os dados ficam.
- As palavras-passe nunca vão na linha de comandos, e o PostgreSQL não escreve nos registos as instruções nem os pormenores dos erros.

**A saber:** o Servidor e o Posto partilham o identificador da janela. Remover o Posto numa máquina que também tem o Servidor, escolhendo apagar os dados da aplicação, obriga a voltar a ligar a janela do Servidor.

**Nenhum pacote aceita licenças reais** enquanto `chaves-publicas.json` estiver vazio (ver `servidor.md`). No CI, a prova usa uma chave que só existe nessa execução.
