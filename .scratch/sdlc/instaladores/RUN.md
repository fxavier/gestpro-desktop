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
| 1. Base comum | feita para Windows |
| 2. Windows | em prova no CI |
| 3. Ubuntu | por começar |
| 4. macOS | por começar |
| 5. Assinatura | depende dos certificados |
| 6. Prova em Windows 10/11 limpos e em português | depende de máquinas do utilizador |

## Registo
- CI de 22b3fa7, https://github.com/fxavier/gestpro-desktop/actions/runs/52773782025: serviço verde no PowerShell 5.1; o instalador instalou sem rede em 90 s, e a prova parou num erro do próprio script.
- Revisão de contexto limpo de 4c747b0: REQUEST-CHANGES, onze achados, dois graves: instalar noutra pasta dava poderes de administrador a qualquer utilizador, e cancelar uma remoção deixava o servidor removido. Corrigidos; o identificador partilhado ficou documentado.
- Tamanhos: Servidor 394 MB, Posto 288 MB.
