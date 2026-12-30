# RUN: instaladores
started: 2026-12-30
aprovação: o utilizador aprovou o plano e as cinco recomendações em 2026-12-30, para uma branch própria com PR e sem merge para `main`.

## Decisões aprovadas
1. Windows primeiro, depois Ubuntu e macOS.
2. Mac Intel só como Posto.
3. Sem certificados, pacotes não assinados e só para testes. Nenhum vai para clientes.
4. O instalador faz cópia antes de migrar e recusa versões mais antigas; a reposição automática fica para a fase 3.
5. O Licenciador faz-se em paralelo, num repositório privado criado pelo utilizador, que gera e guarda a chave de produção.

O utilizador deu também como confirmadas as menções do PDF e o IVA de 5% (2026-12-30). Falta registar quem confirmou.

## Passos
| passo | estado |
| --- | --- |
| 1. Base comum | feita para Windows e Ubuntu |
| 2. Windows | integrado em `main` (PR #28, 98b13e2) |
| 3. Ubuntu | provado localmente em contentores 24.04 e 26.04; falta o CI |
| 4. macOS | por começar |
| 5. Assinatura | depende dos certificados |
| 6. Prova em Windows 10/11 limpos e em português, incluindo reiniciar o computador e cancelar com a janela aberta | depende de máquinas do utilizador |

## Registo
- CI de 22b3fa7, https://github.com/fxavier/gestpro-desktop/actions/runs/52773782025: serviço verde no PowerShell 5.1; o instalador instalou sem rede em 90 s, e a prova parou num erro do próprio script.
- Revisão de contexto limpo de 4c747b0: REQUEST-CHANGES, onze achados, dois graves: instalar noutra pasta dava poderes de administrador a qualquer utilizador, e cancelar uma remoção deixava o servidor removido. Corrigidos; o identificador partilhado ficou documentado.
- Tamanhos: Servidor 394 MB, Posto 288 MB.
- CI de 2a5ce2e, https://github.com/fxavier/gestpro-desktop/actions/runs/52777910827: Windows, Ubuntu e macOS Intel verdes, com o novo «Instalador · Windows» (instalar sem rede, factura, reinício dos serviços, reinstalar, actualizar, recusar versão antiga, completar uma instalação interrompida, remover e voltar a instalar). Os dois trabalhos de macOS Apple Silicon foram cancelados e não contam como verdes.
- Segunda revisão, de 2a5ce2e: APPROVE, com quatro pontos baixos, corrigidos no commit seguinte.
- PR #28 integrado em `main` a pedido do utilizador, com os 20 trabalhos verdes em db47d27.
- Ubuntu, prova local: pastas de 230 e 256 MB (Servidor) e 130 e 156 MB (Posto). Apanhou o PostgreSQL à procura das bibliotecas na pasta de compilação, e o `instalar.sh` a copiar os pacotes para a memória no 26.04.
- A experimentar num Ubuntu Desktop verdadeiro, com programas já instalados: os contentores partem de um sistema mínimo.
- CI de 4d612aa, https://github.com/fxavier/gestpro-desktop/actions/runs/52804369764: «Instalador · Windows» e «Instalador · Ubuntu» verdes.
- Revisão de contexto limpo do Ubuntu: REQUEST-CHANGES, nove achados, quase todos reproduzidos. Corrigidos. Dois existiam também em Windows, já em `main`: a base vazia criada quando faltam os dados, e o servidor que não voltava se a base falhasse ao arrancar. O código de arranque escrevia-se depois de o porto abrir; corrigido no servidor.
- Prova local das correcções, 24.04 e 26.04: verde, com corte de energia a meio da primeira instalação e uma actualização verdadeira entre pacotes. Servidor: 348 testes, 0 falhas, 1 saltado (só do Windows).
- Segunda revisão, sobre 2e69474: REQUEST-CHANGES por dois pontos de Windows (a dependência ficava em quem já tinha o Servidor, e a prova passava mesmo com ela), mais dois menores de Ubuntu (Kubuntu e Lubuntu 24.04 sem actualizações; corte de energia que podia não chegar a meio). Corrigidos. O caso do Kubuntu reproduziu-se com a pasta antiga («2 to remove») e passa com a nova («0 to remove»). Prova local 24.04 e 26.04: verde.
- «Servidor · Windows» falhou uma vez em 2e69474 (https://github.com/fxavier/gestpro-desktop/actions/runs/52808680852) e passou na outra execução. Corrida no retransmissor de `SaudeSemBaseDeDadosTest`: uma ligação aceite no instante do corte sobrevivia-lhe. Reproduzida com um atraso de 1,5 s, vermelha antes e verde depois. As asserções não mudaram.
