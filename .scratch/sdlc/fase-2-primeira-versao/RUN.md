# RUN: fase-2-primeira-versao
graph: feature   size: L   started: 2026-12-30
request: Fase 2, primeira versão: Núcleo, Faturação, Inventário, Caixa, POS, periféricos e ficheiro mensal da AT. Critério de saída: venda completa com vários postos de sistemas diferentes; restauro sem números repetidos.
aprovação: «faz o merge do PR 29 quando o CI ficar verde. E continua a fazer as outras fases usando subagentes em paralelo», 2026-12-30. Valem as regras de `docs/prompts/01-fase-0-fundacao.md`. `main` só com pedido.

## Estado actual (orq-fase2, 2027-01-01, 18:50)

**Começar por aqui.** A passagem, mais abaixo, é o ponto de partida desta sessão.

`fase-2/integracao` = **0a05f08** (PR #61, exportação e CI leve). Mesma árvore de 65e8447, 13 em 13 na execução 53167946826.

**Falha ponta a ponta em c103b99 (53157317885): causa provada, é do programa.** Em «Postos», o botão «Gerar código de emparelhamento» está a y=254 enquanto a lista carrega e desce para 451 quando ela chega. Na janela verdadeira (contentor `f2-janela`), com a lista atrasada 0 a 118 ms, 2 de 120 cliques perderam-se: com 8 ms o clique caiu na tabela («TH Balcão da prova», y=274), com 16 ms entre o premir e o largar. O resultado é o do CI: nenhum erro, botão parado, convite por aparecer. Uma pessoa apanha o mesmo, por isso corrige-se o ecrã. O mesmo defeito está em «Licença» (diagnóstico: y=1108 para 1245) e em «Cópias de segurança» (ligação do código: 710 para 687), medido pelo executor da janela.

| Pista | Worktree | Ramo e commit | Agente | Revisão | CI | Por gravar |
| --- | --- | --- | --- | --- | --- | --- |
| Robustez: L1, L2, mensagens e saída 12 de `repor`, espera pelos registos do Windows, contratos | fase2-robustez | pista/fase2/robustez, ac71c4e (já com 0a05f08) | a36bc87d83e342689 | código APPROVED à 2.ª volta em a94a36b (a26662a723979aae3); textos APPROVED em ac71c4e | leve 53179616062 a correr | nada |
| Recuperação: o código novo não se perde em nenhum ecrã, frase do mês | fase2-recuperacao | pista/fase2/recuperacao, ad2033d (já com 0a05f08) | adfed6f8420d8e29e | APPROVED à 3.ª volta (a9c3ab68cee7e5196) | leve 53184017562 a correr | nada |
| Janela: passos da exportação e dos ecrãs novos; ecrãs que fugiam ao clique | fase2-janela | pista/fase2/janela-estavel, 03cfb31 (com robustez e ad2033d) | a90b680245c9f832b | APPROVED à 2.ª volta (a6d16f65e318aabf3) | 5 corridas seguidas verdes no contentor | nada |

**PR #65** (`fase-2/fecho`, worktree `fase2-fecho`): **9b8dea8**, as três pistas e um commit só de testes. Revisões todas APPROVED. 03cfb31 deu 13 em 13 (53190884929); a matriz de 9b8dea8 é a **53198876330**, a correr.

**Próximo passo:** com a 53198876330 a 13 verdes, juntar o #65 à integração; esperar pela matriz que o PR #45 corre nesse commit; preencher `@COMMIT@`, `@INT@` e `@CI@` em `entrega.md` e na descrição do #45; pedir ao auditor (ab7e0402af9c050d3) o parecer final sobre esse commit; mandar tudo ao coordenador numa só mensagem. O merge do #45 é só dele.

- **G6:** APROVADO COM CORRECÇÕES À ENTREGA sobre 03cfb31 (ab7e0402af9c050d3); correcções aplicadas. Mutações: 20, com programa em `mutacoes/` (8fa6ec7); a que sobreviveu (IVA do POS) tem teste em 9b8dea8. `paridade/gerar.sh`: «Referência confirmada» em 03cfb31.
- **Revisões fechadas:** #63, fef9734 e 5a85af8 APPROVED (a978140a5d2ec8bec); exportação APPROVED em 65e8447 (a87098bb11efb3f70).
- **Contratos:** os quatro textos de `servidor.md` e `instalacao.md` foram autorizados pelo coordenador só para a robustez.
- **`recuperacao.test.tsx`, falha única de «Sair»: causa não demonstrada.** O foco tardio do título ficou excluído (750 sementes com atrasos). Não excluído: o processo parado mais de 10 s. Pelo caminho acharam-se e corrigiram-se dois casos frágeis do teste e dois defeitos do programa: o menu preso por um instante depois da dúvida, e o código novo que se perdia em `Acesso.tsx`.
- **Por decidir:** sem base nenhuma e com uma pasta de dados verdadeira, um pacote de teste ainda repõe uma cópia de teste, que fica com o `series/` verdadeiro; o CSV do mês de um pacote de teste não diz «sem valor fiscal».
- **Testes nesta máquina:** só as classes da pista, com `--tests`. A suite inteira corre no CI leve.
- **CI:** um ramo `fase-2/*` sem PR, ou com o PR em conflito, não corre nada. «Sem execução» não é verde.
- **Critério 9 (ficheiro mensal da AT):** pendente, bloqueado pela AT, aceite pelo utilizador em 2027-01-01. Não impede o fecho. Os critérios 2 e 7 continuam por provar com equipamento real. O merge do PR #45 espera por pedido do utilizador.
- **Bases usadas:** f2_exportacao, f2_robustez, f2_janela, f2_recuperacao. Contentor meu: `f2-janela`, a remover no fecho.

## Passagem a outra sessão (2027-01-01)

O Registo, mais abaixo, é a história; Nada foi integrado nesta passagem e nenhum agente ficou a correr.

`main` está em a7b40e7. `fase-2/integracao` está em **d526bf5** (último PR: #60), com a mesma árvore de d10534a, provada 13 em 13 na execução 53130066657. Faltam três pistas, e o PR #45 (rascunho, para `main`) precisa de descrição nova antes do merge.

### Exportação: `fase-2/exportacao`
- **Último commit:** 0a69187 (`wip:`), enviado. Já inclui a integração d526bf5.
- **Feito:** exportação integral (ZIP com CSV e PDF, também em Leitura); CSV do mês composto em ficheiro temporário antes de enviar; coluna `efeito`. Em 69beecb: servidor 1079/0/1, cliente 667, Rust verde.
- **CI:** 53136897342, em 13828e5: 12 de 13. Falhou «Servidor · Windows», `DocumentosDoMesParadosTest:51`: 409 no pedido feito logo depois de acabar o anterior. 0a69187 tira o `Content-Length` para o corrigir. Testes da exportação 48/0/1 em macOS; **em Windows está por provar**. Execução nova: 53142981237, em fila à hora da passagem.
- **Vermelho esperado:** `DescargaTest:58` ainda espera `getContentLengthLong() == 4`.
- **Revisão:** segunda ronda POR CONCLUIR, sem bloqueios novos. O achado alto (o CSV do mês parava todos os Postos) está resolvido: com 15 leitores parados, os outros pedidos respondem em 16 a 67 ms. Falta rever só 0a69187 e o acerto do teste. Não correram: mutações de Java do isolamento e de `efeito`, disco cheio no servidor, Windows.
- **Próximo passo:** acertar `DescargaTest` ao comportamento novo (o corpo chega inteiro e um corte continua a ver-se como corte), suite completa, CI 13 em 13 no commit final, fechar a revisão, PR para a integração.
- **Achado baixo por decidir:** `DocumentosDoMes.tsx` («Para o contabilista») não diz que um cancelamento posterior muda um mês já entregue. Basta uma frase.

### Ecrãs em falta: `fase-2/ecras-em-falta`
- **Último commit:** 5a85af8, enviado. Já inclui a integração d526bf5.
- **Feito:** ecrãs de integridade, categorias, balancete com os lançamentos da conta e registo de impressões; verificação nocturna; pacotes de teste (`pacotes-de-teste.yml`, `instaladores/pacote-de-teste.mjs`); V23 `origem`; saída 12 de `repor` nos três instaladores.
- **Testes:** cliente 704, lint e build em 5a85af8. Servidor 1084/0/1 em e7c79ae, **antes** de juntar a integração: a suite completa não correu em 5a85af8.
- **CI:** primeira execução de sempre, 53142892586, em fila à hora da passagem.
- **Revisão:** segunda ronda **APPROVED** para b55b080..e7c79ae (G1 e G2 resolvidos). **Não cobre** a junção (fef9734) nem a saída 12 (5a85af8).
- **Limites baixos, por decidir** (recomendo corrigir os dois primeiros, são poucas linhas):
  - L1, `nucleo/Origem.java`, `conferir`: a `repor` de um pacote de teste, corrida sobre uma base de antes da V23 que nenhum servidor migrou, troca uma base verdadeira por uma de teste. Ficam a base antiga e a salvaguarda. Correcção: sem `origem` mas com linhas em `utilizador`, tratar como verdadeira antes de migrar.
  - L2, `faturacao/Verificacoes.java`, `guardar`: se o disco recusar a gravação e o servidor reiniciar, volta a ler-se o resultado bom da véspera. Correcção: tentar apagar o ficheiro antigo.
  - L3: quem desligar os gatilhos como administrador do PostgreSQL contorna a barreira. Aceite: evita enganos, não fraudes.
- **Por provar:** sonda D (apagar só a base de teste, manter a pasta de dados e instalar o normal); nenhum `provar.sh` passa pela saída 12; os `.ps1` correram em PowerShell 7 e não em 5.1; o workflow dos pacotes de teste só se pode lançar à mão depois de estar em `main`.
- **Próximo passo:** suite completa do servidor, rever fef9734 e 5a85af8, decidir L1 e L2, CI, PR. Entra depois da exportação.
- **Ao juntar com a exportação**, `ExportacaoDasTabelasTest` falha até se decidir `origem`. Decidido: exporta-se. Em `DadosDoNucleo.ficheiros()`: `new Ficheiro("origem", ORIGEM, "Se estes dados são de teste, sem valor fiscal, ou verdadeiros").sem(Map.of(ORIGEM.UNICA, "não diz nada"))`.

### Acertos: `fase-2/acertos`
- **Último commit:** f3a299f, enviado. Parte de d10534a, a mesma árvore da integração.
- **Feito:** intermitência do leitor no POS, que era do teste (87b5ac8); datas da Licença em Maputo (f3a299f). Cliente 663 em 663 e lint.
- **CI:** primeira execução, 53142894878, em fila à hora da passagem. **Revisão:** ainda não houve.
- **Por explicar:** `recuperacao.test.tsx`, «com o pedido a caminho, «Sair» não deixa o código novo para trás», falhou **uma vez**, sob carga, e perdeu-se a mensagem. Não se reproduziu em 162 repetições. Não se sabe se é do teste ou do programa.
  - Suspeita, só por leitura: o foco do `Titulo` chega a meio do `preencher` e deixa «Código actual» vazio.
  - Por ver no programa: «Indicar outro servidor», no ecrã de bloqueio, com o pedido a caminho (`Aplicacao.tsx`): se desmontar `Ligado`, o código perde-se.
- **Falta:** forçar esses atrasos; passos da janela para a exportação e para os ecrãs novos, depois de as duas pistas entrarem; revisão; CI.
- **Próximo passo:** os dois commits feitos podem ser revistos e integrados já; o resto espera pelas outras duas.

### Registo e planos: `fase-2/planos`
Só documentos: este RUN, `entrega.md`, o plano da fase 3 e as regras de Compras. `entrega.md` audita 721697a e está atrasado: faltam-lhe os PR #58 a #60 e as três pistas. As lacunas 3, 4 e 7 já fecharam, a 2 e as 9 a 12 fecham com as pistas; a 8 fica a depender só da Licença de teste e do workflow em `main`. Próximo passo: actualizá-lo depois da última integração.

### Ordens do utilizador que continuam a valer
- «integra a exportação quando a revisão aprovar e o CI ficar verde»: **por cumprir**. A passagem proibiu merges nesta sessão.
- Continuar todas as fases em paralelo, e «Qualquer pergunta considere a sua recomendação como resposta». Cada pista: commit, PR e merge para a integração, com revisão aprovada e CI 13 em 13 no commit final.
- `main` só com pedido explícito. As fases 3 e 4 só têm código depois de fechada a fase 2; `docs/prompts/09-orquestracao.md` (por gravar, na pasta principal) diz quando e prevalece.
- O Licenciador é de outros agentes. Não se toca nele nem em `docs/contratos/licenca-v1.md`.

### Decisões que faltava escrever
Tomadas por recomendação nossa, ao abrigo da regra acima:
- Um só CSV do mês de cada vez por utilizador (`EXPORTACAO_EM_CURSO`, 409), e a resposta vai sem `Content-Length`.
- A exportação é da classe manutenção e exige `core_tenancy:configurar`: só o administrador.
- A tabela `origem` exporta-se.
- A verificação de integridade corre de noite, das 22h às 6h de Maputo. Passados 4 dias sem resultado, o ecrã avisa em vez de dizer «Está tudo certo».
- `repor` sai com 12 quando a cópia é do outro tipo (teste ou verdadeiro).
- A V23 é da pista dos ecrãs; a fase 3 começa na V24.

### Perguntas em aberto
| De quem | O quê | O que trava |
| --- | --- | --- |
| AT | Formato do ficheiro mensal | Critério 9 e o fecho da fase |
| AT | Chave de assinatura por Instalação; conteúdo do QR | Assinatura dos documentos |
| Parecer fiscal | Contingência (C7) e as outras questões de `entrega.md`, parte 5 | Uso legal no piloto |
| Contabilista | Um documento cancelado noutro mês leva `efeito` 0 no mês em que foi emitido? | CSV do mês |
| Contabilista | 5% sem direito a dedução; quem emite com o relógio adiantado fica à espera dessa data | Contas no piloto |
| Dono | Fechar a fase sem o ficheiro da AT? Merge do #45 | Fecho da fase 2 |
| Dono | Licença de teste, pessoas e equipamento para o guião manual | Critérios 2 e 7 |
| Dono | Chaves de produção, certificados de Windows e macOS, cliente piloto e contabilista | Fase 3 |
| Dono | Windows 10 e 11 reais, pens FAT32 e exFAT | Antes do piloto |
| Dono | libiconv e libintl (LGPL) no PostgreSQL de macOS: compilar sem elas? | Vender em macOS |
| Dono | `CLAUDE.md`: estado desactualizado; `xdotool`, `GESTPRO_POSTGRES_BIN` e `GRAVAR_TALOES=1` por documentar | Nada |
| Licenciador | Texto sobre `PROVISORIA` em `licenca-v1.md` (proposta no Registo) | Nada no nosso código |

### Ferramentas e máquina
- **`pesado.sh`** está em `/private/tmp/claude-502/s/512890145197/scratchpad/pistas/pesado.sh`. Cópia igual em `.scratch/sdlc/pesado.sh`, deste worktree. Dá a vez a um build pesado de cada vez, por ordem de chegada, com prazo de 60 minutos. O caminho da fila está fixo na linha 3 (`d=`): **mudá-lo para uma pasta que dure**, com uma subpasta `fila`, e usar todos a mesma cópia. Duas cópias com pastas diferentes são duas trancas.
- Ao lado, também copiados: `suite.sh` (testes do servidor, com resumo), `ci.sh <execução>` (espera pelo CI e repete só o que não teve máquina), `env.sh` (variáveis) e `comum.md` (regras dadas aos executores; fala da fase 0 e de duas vagas, mas hoje há uma). Os dois primeiros também têm caminhos da pasta temporária.
- **Essa pasta é temporária.** `GESTPRO_POSTGRES_BIN` aponta para lá (`pg18/pgsql/bin`): se desaparecer, os testes de cópias precisam de outras ferramentas do PostgreSQL 18.
- `sondas/`: o que as revisões acrescentaram para experimentar, para se poder repetir. `rev3.patch` aplica-se a e7c79ae (sondas A a E) e `rev-exportacao2.patch` a 69beecb (**nunca gravar**: tira o `-Werror`). `rep.py`, `par.sh` e `ciclo.sh` são da `recuperacao.test.tsx`.
- PostgreSQL dos testes: contentor `gestpro-fase0-pg`, **parado** nesta passagem, com os dados guardados. `docker start gestpro-fase0-pg` volta a pô-lo em 127.0.0.1:54318. Tem bases `teste_…` antigas que se podem apagar.
- Quatro cópias de revisão, sem ramo, na pasta temporária: `rev3`, `rev3v`, `rev-exportacao2` e `rev-interface7`. A última é de uma revisão já fechada e não foi guardada.

## Nodes
| id | node | ramo | estado |
| --- | --- | --- | --- |
| M | instalador de macOS (fim da fase 1) | fase-1/instalador-macos | fechado |
| E1 a E4 | regras: inventário, caixa e POS, facturação e núcleo, desktop | — | fechado |
| P | referência de paridade | fase-2/paridade | fechado (#30) |
| N1a, N1b, N1c | contratos (V9 a V22) | fase-2/integracao | fechado |
| I, C, F, NU, V | inventário, caixa, facturação, núcleo, POS | fase-2/… | fechado (#31 a #57) |
| D1 a D8 | Postos, PIN, registo externo, cópias, talões, periféricos, taxas, período provisório, interface | fase-2/… | fechado (até #59) |
| J | um dia de loja na janela, devolução com uma só aprovação | fase-2/janela-fase2 | fechado (#60) |
| EF | ecrãs em falta, pacotes de teste, V23 | fase-2/ecras-em-falta | fechado (#62) |
| A | acertos: leitor no POS, datas em Maputo | fase-2/acertos | fechado (#63) |
| X | exportação integral, CSV do mês, CI leve | fase-2/exportacao | fechado (#61) |
| R | robustez | pista/fase2/robustez | APPROVED, no #65 |
| RC | recuperação | pista/fase2/recuperacao | APPROVED à 3.ª volta em ad2033d |
| JE | janela estável e passos novos | pista/fase2/janela-estavel | APPROVED, no #65 |
| AT | ficheiro mensal da AT (critério 9) | — | pendente, bloqueado pela AT, aceite pelo utilizador |
| G6 | auditoria independente | — | aprovada com correcções; falta o parecer sobre o commit final |

## Registo
- 2026-12-30: o utilizador aceitou as recomendações para caixa e POS («aceito as tuas recomendações para o caixa e POS. E depois implementa a fase 2»): Q-1 a Q-11 de `regras/caixa-e-pos.md`. Q-1: o caixa é do terminal, com um responsável que o abre e fecha, e cada operador vende nele com a sua sessão POS.
- 2026-12-30: «aceito as tuas recomendações, incluindo o acerto do ADR 0002». Ficam decididos:
  - Desktop Q-1: o talão de 80 mm é a própria Factura-Recibo; substitui a P-29 de `regras/caixa-e-pos.md` («não serve de factura»). Q-2: o PIN chega para abrir, movimentar e fechar o caixa, num Posto emparelhado. Q-3: sem prova, as séries encerram-se e nascem outras com nome novo. Q-4: o produto guarda a categoria de IVA, antes da importação. Q-5: cópias só para discos ou pens locais.
  - Primeira versão sem custo das vendas. O cliente-piloto e o contabilista têm de o saber.
- Decididos também, pelas recomendações: inventário 1 a 10 (sem custo das vendas; custo do stock inicial guardado; 4 casas; `controla_stock`; só armazéns; contagem corrigida; justificar exige contagem e aprovação; sem encomendas; armazém por Terminal POS; OPERADOR cria produtos) e faturação Q-1 a Q-11.
- N1a, prova local: servidor 349 testes (348 na corrida completa, com uma expectativa errada corrigida e reconfirmada à parte), cliente 186, sem falhas. O `x-por-construir` do OpenAPI marca o que cada pista ainda deve; não pode restar nenhum no fecho.
- N1b, prova local: servidor 349 testes, 0 falhas, 1 saltado; cliente 186, com a contagem de mensagens de erro (48 para 96) corrigida e o ficheiro repetido (26 passam). O gatilho `exigir_linhas_da_nota` ainda não tem teste: é da pista F.
- Séries: o `ultimo_hash` proposto em `regras/desktop.md` fica para a pista do registo externo. A emissão tem de recusar quando falta o último documento (`IntegridadeTest`), por isso a pista F mantém a leitura do documento anterior num só sítio.
- P (a053a52): 72 passos de stock e 72 de POS, corridos no gespro. Todos os defeitos suspeitos se confirmaram.
- 2026-12-30: o utilizador disse que `docs/prompts/05-licenciador.md` está a ser feito por outros agentes. Fora do âmbito desta fase. O contrato partilhado é `docs/contratos/licenca-v1.md` e os seus vectores: aqui não se alteram. O pacote de taxas, que o Licenciador também assinará, precisa de contrato comum antes da pista D6.
- Encontrei `docs/prompts/04-fase-2-primeira-versao.md` (escrito pelo utilizador, ainda por commitar no `main` local). Valem os limites dele: 3 executores e 1 build pesado de cada vez (`pesado.sh` já só tem um lugar). Acrescenta ao plano: Série de contingência isolada, pacote de diagnóstico sem dados pessoais, histórico do cliente, ADR do Código de recuperação e das cópias, e um PR em rascunho para `main` por bloco.
- N1c: contratos dos Postos, PIN e aprovação (`api-v1.yaml`, pista `postos`), das taxas (`taxas-v1.md` e 37 vectores) e da ligação nativa (segredo do Posto e impressora). A V15 dos Postos escreve-a a própria pista, porque parte as sessões actuais.
- M: 3cd046c e db5ba3c, com o job `instalador-macos`: https://github.com/fxavier/gestpro-desktop/actions/runs/52821661571. Em revisão.
- P: revisão APPROVE; os pontos opcionais 1, 5 e 7 corrigidos, o 2 e o 6 escritos em `paridade.md`. O 3 (justificar sem contar) não se faz: aqui é recusado, e prova-o o teste do Inventário.
- M: revisão CHANGES NEEDED. A corrigir quando houver lugar: (1) `_gestpro` chega a root pelo newsyslog, que segue ligações simbólicas em `/Library/Logs/GestPro`; (2) limite de 600 s dos scripts do `.pkg`; (3) licenças das bibliotecas do PostgreSQL da EDB, também em Windows; opcionais: `#!/bin/bash` e PATH antes de tudo, IDs de conta acima de 441, uma actualização interrompida no `provar.sh`, rotação de `arranque.log`, mensagens exactas nas recusas.
- 2026-12-30: PR #29 junto em `main` por ordem do utilizador («faz o merge do PR 29 já»), commit bae8fd5, `main` local actualizado. CI completo e verde de 3f20099: https://github.com/fxavier/gestpro-desktop/actions/runs/52811597026. Na execução do push (52811589137) ficou por correr a repetição de «Servidor · macOS Apple Silicon», por falta de máquina; cancelei-a.
- C: 388 testes, 0 falhas. Revisão CHANGES NEEDED: a `Gaveta` aceitava dinheiro com o módulo CAIXA fora de Activo. Sangria e reforço no caixa de outra pessoa passam a exigir `caixa:fechar_de_outro` (D-5 do relatório de regras). Um caixa aberto com o módulo desligado e a Licença expirada fecha-se: testado pelo revisor.
- I: 401 testes, 0 falhas; 68 dos 72 passos de stock comparados com o gespro. Dívidas para a pista V (POS): fechar as sessões POS órfãs de um caixa fechado, `exigirAbertaComSaldo` antes de cada devolução, e um teste de que existe um gancho `AoTerminarCaixa`.
- D1 (Postos e PIN): worktree `postos` criado em ba0079d; arranca quando houver lugar (limite de 3 executores).
- C: revisão corrigida (9fbb42a) e junta à integração. Depois de juntar a integração: servidor 394 testes, 0 falhas, 1 saltado; cliente 186.
- I: revisão CHANGES NEEDED: `controlaStock` desligado com saldo, `contarItem` repetido depois de uma venda, ecrã de produtos que apaga os campos novos. Contratos em 09a71c3.
- M: na execução 52826838883 o servidor instalou-se sem rede em Apple Silicon e a prova parou na verificação seguinte (leitura de `IsHidden`). Corrigido em 213ed30; à espera do CI. Windows e Ubuntu verdes nessa execução. Antes de vender: libiconv e libintl (LGPL) no PostgreSQL de macOS; compilar sem elas.
- D1: em curso desde 2c463b2.
- F: 398 testes, 0 falhas, 1 saltado. Em revisão. Dívidas para a integração: `gerarJooq` (restrição nova da V13), tranca `recebimento:` e ordem das colunas do segundo hash em `servidor.md`, linhas novas em `paridade.md`, voltar a provar o dinheiro com a `Gaveta` verdadeira, conta de vendas da categoria. Para a pista NU: endpoint das contas bancárias (sem ele não se recebe por banco nem por M-Pesa) e escritor de `limite_credito`.
- D5 (periféricos): `fase-2/perifericos`, em curso desde 7b6f990.
- I: junto pelo PR #32. Servidor 457 testes, 0 falhas, 1 saltado; cliente 190. Sem CI do ramo: conta o do bloco.
- F: revisão CHANGES NEEDED: datas futuras em notas e recibos, segundo hash todo a nulo e recibo apagado sem aviso, cliente com dívida desactivado, cinco linhas em falta em `paridade.md`. A corrigir.
- D1: 384 testes, 0 falhas, 1 saltado; Rust 31; cliente 187. Em revisão de segurança (24757fe). Integração junta no ramo, com `porPin` e `aprovavel` nas operações do caixa. O Terminal passa a dizer `posto` e `destePosto`; retirei `Posto.terminal`, que ninguém preenchia. Falta: `ligarTerminalAoPosto`, exigir o Posto do Terminal ao abrir e movimentar o caixa (o POS também), e aprovar o fecho do caixa de outro. Vai com as correcções da revisão.
- NU, primeira volta: fornecedores, auditoria, importação de clientes, fornecedores e stock. Segunda volta: contas bancárias e limite de crédito (depois de F), importação de produtos (depois de D6).
- F: junto. Depois de juntar a integração: servidor 511 testes, 0 falhas, 1 saltado; cliente 190. Os testes de dinheiro da Faturação usam agora o Caixa verdadeiro. Por provar: hash das notas de débito contra o gespro (falta uma ND no cenário de `paridade/`).
- D1: revisão CHANGES NEEDED: uma resposta perdida no arranque ou na recuperação trancava o cliente fora. Decisão: o Posto cria e grava o segredo antes de pedir, e há `gerarCodigoDeRecuperacao`. Substitui o cabeçalho `X-GestPro-Posto-Novo` de `regras/desktop.md`. A corrigir desde 5d052ec, com a ligação do Terminal ao Posto.
- D1: correcções da revisão em 3040294, com a integração junta; segunda revisão e suite completa a correr.
- D5: revisão CHANGES NEEDED (estado ASB confundido com resposta, prazos do spooler, código próprio para a escolha que não se gravou). Correcções escritas, à espera de Cargo. A execução 52843785431 foi cancelada por mim: já não era o código a provar.
- D6 (taxas): `fase-2/taxas`, em curso desde 4a3c039, com a V16.
- M: PR #34 em rascunho. Execução 52836184912 toda verde menos «Cliente · macOS Apple Silicon», que não chegou a correr. A segunda revisão achou root a carregar código pela pasta pessoal de quem instala; corrigido em 737c031 com prova própria, à espera do CI (52849089310).
- NU: 9c620c8, 563 testes, 0 falhas, 1 saltado. Em revisão independente. Por fazer no contrato (fio principal): `avisoDeCredito` na emissão de factura e venda (F-11), `motivo` ao desactivar cliente ou fornecedor (F-15), linha do limite e da auditoria em `paridade.md`. A ver em cada pista: que mudanças de utilizadores, licença, empresa, armazéns, séries e taxas chamam a Auditoria.
- D5: PR #35, correcções aprovadas por revisor independente; fila CUPS verdadeira provada em Ubuntu na execução 52849568550.
- M: 737c031 aprovado por revisor independente. O instalador de Ubuntu falhou nas execuções 52849089310 e 52849568550 por defeito da prova (`pg_restore | grep -q` com pipefail; 36 falhas em 200 reproduzidas). Corrigido em 3338724 e 488b0ee; nova execução 52850626280 sobre ef7e953.
- D1: fechado, PR #36 (5516672). Suite 565/0/1 em 3040294; segunda revisão APPROVED. Depois dela, duas correcções opcionais em `ligacao.rs` (vermelho visto; 33 testes Rust). Por fazer depois do POS: `Gaveta` confirmar o Posto nos recebimentos e devoluções em numerário.
- D2 (Registo externo de séries): `fase-2/registo-de-series`, em curso desde 5516672, com autorização para a V17 e duas operações no contrato.
- CI: cada push com PR aberto corre duas vezes. Fica só a execução do PR, ou a da integração depois do merge; as repetidas são canceladas por mim e não contam como prova.
- D5: fechado, PR #35. Junção com a integração: cliente 199, Rust 64, clippy limpo. CI: Cliente e Servidor verdes em Windows e Ubuntu (52849568550); em macOS, o Cliente ficou verde em e9781c9 (52843785431) e o código que veio depois ainda não correu lá. Por provar com hardware: papel, corte, gaveta.
- NU: revisão CHANGES NEEDED. Correcções no fio principal: o limite de crédito só muda se vier no pedido; memória com textos partilhados; datas do Excel recusadas; campos a mais no CSV; stock inicial uma só vez por produto e armazém (regra nova, para «repetir não duplica»).
- NU: fechado, revisão APPROVED à terceira. Suite 624/1/1 em 09bd67e: falhou `ContratosTest` pela ordem de um código no contrato; acertada, e os dois testes que o lêem passaram. Cliente 199. Ficam por fazer `importarProdutos` e F-11.
- D6: 4c96124, 631 testes, 0 falhas, 1 saltado (c8509f3). Em revisão independente. Tranca nova `nucleo:taxas`, antes das sessões: o POS foi avisado.
- M: ef7e953 verde nos 13 trabalhos: https://github.com/fxavier/gestpro-desktop/actions/runs/52850626280 (tentativa 2; o primeiro «Instalador · macOS Apple Silicon» não teve máquina). À espera de ordem do utilizador para `main`.
- Integração 68de2ab, execução 52852921010: Cliente e Servidor verdes nos quatro sistemas (D1 e D5 em macOS incluídos). Falharam os instaladores de Windows e Ubuntu porque `provar.mjs` não enviava o segredo do Posto; corrigido em 391e16d e experimentado contra um servidor real. Ao mudar o acesso à API, rever também `instaladores/provar.mjs`.
- D8: `fase-2/interface-1` (inventário, cadastros, facturação, importação, auditoria), em curso desde e01d598. Postos, PIN, caixa, POS e impressora ficam para `fase-2/interface-2`, depois do POS.
- D6: revisão independente APPROVED (68de2ab..4c96124). Quatro pontos opcionais tratados na junção com a integração: rascunho que relê as taxas depois de `TAXA_IVA_SEM_VIGENCIA` (vermelho visto), pacote 0 provado num contexto onde ninguém importa, categoria de IVA na auditoria, no glossário e em `paridade.md`. Cliente 217. Suite do servidor a correr antes do PR.
- **Pergunta em aberto (D6, regra 9 de `taxas-v1.md`)**: quem importa o pacote depois da data da lei e já facturou com a taxa antiga fica sem poder importar nenhum pacote geral, para sempre (provado pelo revisor). Recomendação: aceitar o pacote e assinalar os documentos afectados, sem os alterar. Tem parte fiscal; decide-se antes de haver chaves ou pacotes de produção.
- POS: 3812fc8, com a integração (Núcleo incluído) junta e sem as Taxas. 667 testes, 0 falhas, 1 saltado. Paridade em 71 de 72 passos (salta-se a venda a 5%). Em revisão independente. Para a junção: três linhas novas em `paridade.md` (e tirá-las de `PROPOSTAS` no teste), provar a ordem com `nucleo:taxas` e `ProdutoPos.taxaIva` nulo, publicar `codigoBarras` em `Produtos.Produto`, `avisoDeCredito` em `Venda` (F-11).
- Integração e01d598 (blocos I, C, F, D1, D5 e NU): execução verde, com os instaladores de Windows e Ubuntu: https://github.com/fxavier/gestpro-desktop/actions/runs/52861372837
- D6: a suite depois da junção deu 2 falhas em 691, ambas dos testes (campo `taxa_iva` na lista da auditoria; pacote 0 num contexto que importa). Corrigidas; suite a repetir. PR #38 em rascunho até ficar verde.
- D8, interface 1: pronta no ramo, 234 testes do cliente, 15 passos de `SO_API=1` contra o servidor verdadeiro. Em revisão independente. Falha conhecida: o `id` perde-se ao mudar de ecrã, e um recebimento ou movimento em dúvida pode duplicar-se. Faltas do contrato: quantidade já creditada por linha, exportar documentos do mês, nome do Terminal na sessão de caixa.
- D6: fechado, PR #38. Suite 691/0/1 com a integração junta. Ficam: `importarProdutos` e a pergunta da regra 9.
- POS: revisão CHANGES NEEDED. Decisões: anular recusa-se com uma NC por liquidar (`VENDA_COM_NOTA_CREDITO`); anular um recebimento já devolvido recusa-se (`RECEBIMENTO_JA_DEVOLVIDO`); a `Gaveta` passa a confirmar o Posto; entra `avisoDeCredito` (F-11) e `codigoBarras`. A corrigir desde 3812fc8, com as Taxas a juntar.
- D8, interface 1: revisão CHANGES NEEDED. Duplicação provada no servidor quando se muda de ecrã em dúvida; mais cinco correcções. A corrigir.
- D2 (Registo externo de séries): bb32213, 584 testes, 0 falhas, 1 saltado. Em revisão independente. Falta juntar a integração (conflitos só no cliente).
- `importarProdutos`: `fase-2/importar-produtos`, no fio principal. Vermelho visto (5 testes). Uma célula de Excel com 16% vale 0,16: aceitam-se as duas escritas.
- `importarProdutos`: PR #39 em rascunho, 695 testes, 0 falhas, 1 saltado. Em revisão.
- D8, interface 1: seis achados corrigidos em 225fc99, 291 testes do cliente, 19 passos de `SO_API=1`. Em segunda revisão.
- D2: revisão CHANGES NEEDED. Provados: FAT/2028/000001 repetido se o relógio estiver adiantado anos ao encerrar; impasse em que as duas decisões dão 500; erro de leitura passageiro gravado como registo em falta; PDF antigos bloqueados na primeira subida; lacuna inventada esconde um documento apagado. A corrigir. Custo medido: cerca de 43 ms por emissão para gravar o registo; 8 Postos dão cerca de 16 emissões por segundo.
- D3 (cópias e restauro) arranca de `fase-2/registo-de-series` depois de junto.
- Integração 5f7db67 (com as Taxas), execução 52866244216: 10 de 11 trabalhos verdes; «Servidor · macOS Apple Silicon» não teve máquina. Repetido só esse; até acabar, esse sistema não conta como verde.
- Integração 5f7db67: verde nos 11 trabalhos à tentativa 2: https://github.com/fxavier/gestpro-desktop/actions/runs/52866244216
- D2: correcções em 253c813, com a integração (Taxas) junta. 721 testes, 0 falhas, 1 saltado; cliente 217. Muda o desenho C.3: depois de `ENCERRAR`, o prefixo simples não volta em ano nenhum. Em segunda revisão.
- D8, interface 1: segunda revisão com um achado obrigatório (`PEDIDO_INVALIDO` em dúvida fazia esquecer o `id`), corrigido em cf29a67 com 7 vermelhos vistos; 298 testes. PR #40, a juntar depois do #39.
- `importarProdutos`: revisão CHANGES NEEDED. Corrigido: nome exacto da categoria ganha; código em notação científica recusa-se; escolha enorme deixa de ocupar o servidor mais de um minuto; `0,16%` recusa-se. Testes na fila.
- D2: segunda revisão CHANGES NEEDED. Provado: num computador novo que já arrancou uma vez, o registo vazio passava por prova e repetia números. Decisão: identificador ao acaso na base e no ficheiro. A corrigir.
- `importarProdutos`: fechado, PR #39. Suite 698/0/1.
- D8, interface 1: fechada, PR #40. Cliente 298 com a importação de produtos junta. Por ver na janela real.
- D8: `fase-2/interface-2` (Postos, Terminais e caixa, PIN e aprovação, POS, impressora), em curso desde 047b670. CI da integração a correr: 52878440276.
- D2: f95006d, 738 testes, 0 falhas, 1 saltado; cliente 218. Identificador de história na base e no ficheiro. Em terceira revisão, com uma suspeita minha por confirmar: o teste de 50 numerações em simultâneo foi baixado para 10, e pode ser falta de ligações (cada pedido segura uma e pede outra), e não o disco.
- Integração 047b670, execução 52878440276: 10 de 11 verdes; «Cliente · macOS Apple Silicon» sem máquina, repetido.
- Integração 047b670: verde nos 11 trabalhos à tentativa 3 (as duas anteriores sem máquina Apple Silicon): https://github.com/fxavier/gestpro-desktop/actions/runs/52878440276
- D2: terceira revisão APPROVED. A suspeita das duas ligações não se confirma (máximo 1 por fio, 24 rondas). Tratados os quatro pontos opcionais: o PDF exige o mesmo documento no registo e não só o número (vermelho visto: 200 em vez de 409), 50 fios repostos, duas sementes, dois limites escritos. Integração junta, suite a correr.
- POS: segunda revisão APPROVED (8162b05). Limite aceite e escrito: `RECEBIMENTO_JA_DEVOLVIDO` também recusa um cheque ou transferência que nunca entrou, se já se devolveu dinheiro; falta um motivo «não foi cobrado» (por fazer). Integração junta; o ecrã só oferece os caixas do próprio Posto; passo do POS na prova ponta a ponta, a correr.
- D8, interface 2: 949cb30, 356 testes do cliente, `SO_API=1` verde nas áreas 1 a 3; POS só contra o simulador. Em revisão independente.
- D2: fechado, PR #41 (merge 3a122bf). Suite 744 com 1 falha de teste (ordem de um mapa), corrigida e a classe repetida verde. CI: execução 52886306208, a correr.
- POS: prova ponta a ponta verde nos 20 passos, com venda e anulação no servidor verdadeiro. Integração com o registo de séries junta ao ramo; suite a correr.
- D8, interface 2: revisão CHANGES NEEDED (949cb30). Anular e devolver sem valores falhava contra o servidor; uma leitura partida podia concluir uma venda; faltava a contagem cega (Q-6). Em correcção.
- D3 (cópias e restauro, servidor): `fase-2/copias`, em curso desde 3a122bf, com autorização para a V18. Scripts dos instaladores e período provisório (D7) ficam para depois.
- POS: fechado, PR #42 (merge b01ef9b). Suite com a integração e o registo de séries: 800/0/1. CI: execução 52888308594 (as anteriores, substituídas, foram canceladas e não contam).
- D8, interface 2: correcções em 786e2e0, 378 testes, 10 mutações mortas. A juntar o POS e a prová-lo contra o servidor verdadeiro.
- D4 (talões e «2.ª via») pode arrancar.
- D8, interface 2: segunda revisão com dois achados (`SERIES_POR_CONFIRMAR` numa repetição largava o id; repetição recusada não dizia nada), corrigidos no fio principal com 4 vermelhos vistos. 389 testes do cliente. PR #43 (merge d27ac17). Bloco «Vender» completo na integração, menos o talão.
- D4 (talões e «2.ª via»): `fase-2/taloes`, em curso desde b01ef9b, com autorização para a V19.
- CI: 52888308594 (b01ef9b) foi cancelada pelo push seguinte, com 9 trabalhos verdes; não conta. «Servidor · Windows» já levava 20 dos 25 minutos: limite subido para 45.
- Integração b4708ff (POS, interface 2), execução 52891051118: 10 de 11 verdes, com os servidores e os instaladores; «Cliente · macOS Apple Silicon» sem máquina. Esse sistema fica por provar neste commit.
- D8, interface 3 («Numeração»): PR #44. Revisão com dois achados (aconselhava encerrar quando bastava repor o ficheiro; agia sobre uma situação velha), corrigidos em 02e5360. 432 testes. Falta no contrato um campo para encerrar outra vez com o relógio adiantado: fazer depois das cópias.
- Integração cbaa581 (bloco «Vender» e interface 3): verde nos 11 trabalhos: https://github.com/fxavier/gestpro-desktop/actions/runs/52895812061. PR em rascunho para `main`: https://github.com/fxavier/gestpro-desktop/pull/45
- D4 (talões): 4bafd66, 843 testes, 0 falhas, 1 saltado; 10 mutações mortas. Em revisão independente. Decisões: o talão mostra meio de pagamento, recebido e troco, como o gespro; a devolução em numerário abre a gaveta, como a sangria. Entram com as correcções.
- D9 (dados: histórico do cliente, auditoria em falta, motivo, diagnóstico): `fase-2/dados`, em curso desde cbaa581.
- D4 (talões): revisão CHANGES NEEDED (4bafd66). Provados: `HEAD` gastava o original; `FALHOU` num PDF já entregue dava outro original sem limite; o resumo com o caixa aberto furava a contagem cega; o PDF arredondava a quantidade (0,34 por 0,335), defeito anterior à pista. Em correcção. A gaveta abre também ao receber em numerário.
- D3 (cópias, servidor): e1eec8f, 801 testes com 2 falhas de teste corrigidas depois; 11 mutações mortas; experimentado com o jar verdadeiro em macOS. Em revisão independente. Integração junta no ramo e `pg_dump` 18 no CI (`GESTPRO_POSTGRES_BIN`). Para os instaladores: `gestpro_prova`, `destino`, `repor` (`docs/contratos/instalacao.md`).
- D3: com a integração junta (f653f69), 858/0/1 nesta máquina; no CI (52902521854) Ubuntu verde e Windows com 1 falha de um teste (`\r\n`), corrigida em 24a0716. Revisão CHANGES NEEDED: com a pen pendurada o servidor não arrancava e as consultas prendiam as ligações das vendas; repor uma cópia antiga fazia voltar o código antigo em silêncio; manifesto acima de 1 MB dava uma cópia que não se repunha; um relógio adiantado apagava o histórico. Nenhuma forma nova de repetir números. Em correcção.
- 2026-12-31: PR #34 (instaladores de macOS) e #46 (`CLAUDE.md`) em `main` a pedido do utilizador; `main` a7b40e7 verde nos 13 trabalhos, execução 52940954319, tentativa 3. `main` junto na integração (b6a330d).
- A fila «presa» era o Mac a dormir (06:35 às 08:18). `pesado.sh` passou a usar `caffeinate`.
- **Decidido pelo utilizador (31/12)**: um pacote de taxas tardio entra, com os documentos afectados assinalados e sem os alterar (regra 9). A contingência aceita o Consumidor Final, com o pagamento no mesmo passo.
- D9 (dados): revisão com três bloqueantes, corrigidos; o CI apanhou 30 falhas que só apareciam com a suite inteira (um teste adiantava o relógio partilhado). PR #47 (6b4b715), CI 13 de 13 em 02f3ae1, execução 52947734074 (a prova ponta a ponta falhou uma vez e passou ao repetir; causa não provada).
- D4 (talões): segunda revisão APPROVED. PR #48 (9785496). Na junção, as sete operações de impressão entraram nas excepções de `AuditoriaDasOperacoesTest`. Suite 872/0/1. CI da integração: 52956907088, a correr.
- D8, interface 4 (impressão e gaveta): duas rondas de revisão (dois originais sem «2.ª via» com a fila parada; talão falhado que desaparecia), segunda APPROVED; retoques em e14e17a, 493 testes. Por integrar.
- Contingência: `fase-2/contingencia`, com a V20. Desenho aprovado: tabela `fatura` com `serie` vazia, uma só classe com as regras, cadeia própria. Limite: um papel passado com a taxa antiga depois da mudança da lei recusa-se, porque o total não bate.
- Taxas tardias: `fase-2/taxas-tardias`, em curso.
- Por fazer depois: ecrãs das cópias, da contingência, do histórico e do diagnóstico; campo para encerrar séries com o relógio adiantado; instaladores (`destino`, `repor`); D7; motivo «não foi cobrado»; nota de débito na paridade; prova ponta a ponta com talões.
- **Decidido pelo utilizador (31/12, tarde)**: continuar por todas as fases com pistas em paralelo; perante uma dúvida vale a nossa recomendação, que se regista aqui. `main` continua a precisar de pedido.
- D8, botões de venda estáveis: PR #50 (3272203), CI 13 de 13 em 69bd4cf, execução 52982337458.
- `FaturasTest.cinquentaAoMesmoTempo…`: o 503 em Windows era falta de ligações na base em 3 s; o teste repete o pedido, como o Posto. Impressão e gaveta nos ecrãs: PR #49.
- Taxas tardias: revisão APPROVED; b261340 no CI (52992780288). «Servidor · Ubuntu» falhou por 429 do Maven Central depois de os testes passarem; repetido.
- Contingência: revisão APPROVED em 27c0286; dois acertos (permissão de receber, nome na integridade) e junção em 43b4a99, CI 52993165739. Decidido: a tolerância de 0,01 por linha conta também as isentas.
- D8, interface 5 (histórico, motivo, diagnóstico): duas revisões APPROVED. Decidido: o diagnóstico grava-se em Transferências, sem substituir nada. A prova na janela falha sempre no clique em «Produtos» depois de criar um cliente: em diagnóstico num contentor; a primeira explicação (instante do clique) estava errada.
- D8, interface 6 (ecrã da contingência): revisão com dois bloqueantes (um total mal escrito deitava a aplicação abaixo; a conferência não dizia que ficava por receber), corrigidos em d8565c2, APPROVED, 563 testes. Limites aceites: sair perde o que não se registou; total 0 só o servidor avalia.
- D3 (cópias): 13484cd, CI 13 de 13 (52985630225). Terceira revisão: disco lento APPROVED; o desmentido do destino ainda se perdia ao trocar de base ou com o registo local em falta. Decidido: o que o destino mostrou guarda-se também na pasta de dados. Em correcção, com a junção da contingência.
- Remates da Faturação: `fase-2/remates` («não foi cobrado», hash da nota de débito na paridade, impasses com tudo misturado, contingência na prova ponta a ponta). V21 se precisar.
- Explorações, só de leitura: Compras em `.scratch/sdlc/fase-4-compras/regras/`; plano da fase 3 em curso. O código das duas espera pela fase 2 em `main`.
- Taxas tardias: fechada, PR #51 (0610a4f), CI 13 de 13 em b261340 à tentativa 4 (429 do Maven Central e falta de máquinas macOS; nenhum teste falhou).
- Contingência (servidor): fechada, PR #52 (065f606), CI 13 de 13 em 43b4a99. A árvore da integração é igual à desse commit; as quatro execuções duplicadas foram canceladas.
- D8, interface 5: a falha da prova na janela era um defeito nosso. O menu lateral saía de vista em ecrãs compridos (rolagem medida: 626 px). Corrigido em 2793c57 (menu preso por baixo do cabeçalho), vermelho e verde num contentor Ubuntu 24.04. Em revisão; CI 53015816512. Já junto na interface 6 (0e55573, 563 testes).
- D8, interface 5: fechada, PR #53 (81db264), CI 13 de 13 em 2793c57, execução 53015816512. Revisão da correcção do menu APPROVED.
- D8, interface 6: 0e55573 no CI, execução 53016257561.
- D3 (cópias): correcção de A em 09ed04d, suite 1022/0/1; ponta bb527b5 com o menu. Quarta revisão, só do ponto A, a correr.
- Remates: quatro commits até b93c2d5. Suite 912 com 1 falha do teste novo de paridade, corrigida, sem repetir a suite inteira; o revisor repete-a. Limites: o cheque do Consumidor Final não se anula; um documento com data de um ano passado é recusado se esse ano não teve série desse tipo.
- Pistas novas, a partir de bb527b5: `fase-2/interface-7` (ecrãs das cópias, «não foi cobrado», campo para encerrar) e `fase-2/instaladores-copias` (`destino`, `repor`, base de prova).
- D8, interface 6: fechada, PR #54 (5fa29f6), CI 13 de 13 em 0e55573, execução 53016257561, tentativa 3 (as anteriores sem máquina macOS).
- D3 (cópias): quarta revisão APPROVED. Dois acertos em c883fff: `mostrado.json` ilegível troca-se por um ficheiro vazio (tirá-lo deixava repetir um número), e o aviso já não se repete em cada venda. Integração junta em 4a4ff7f, 563 testes do cliente, no CI. Limite aceite: cerca de 4 ms por factura por cada história desmentida.
- D3 (cópias): fechada, PR #55 (14b5f4b), CI 13 de 13 em 4a4ff7f à primeira, execução 53025931315.
- D7 (período provisório): a arrancar a partir de 14b5f4b, em `fase-2/provisorio`.
- Fila de testes parada 80 minutos (19:55 às 21:15): a prova de Linux dos instaladores ficou à espera do Código de recuperação numa entrada que ninguém fechava. Terminada pela própria pista; `pesado.sh` passou a acabar com o que passe de 60 minutos.
- D8, interface 7: cinco commits até d258a97, 592 testes do cliente, em revisão independente. O campo ficou `soEncerrar`, com a razão. Testes do servidor a correr. Falta juntar a integração 14b5f4b.
- D8, interface 7: servidor 88/0/0 nas classes das séries; integração junta em 98eacf1, 621 testes do cliente. Revisão BLOQUEIA: o código de recuperação novo perdia-se em silêncio (mudar de ecrã com o pedido a caminho, «Sair», sessão que expira); `RELOGIO_ADIANTADO` mandava encerrar outra vez quando isso não resolvia, e cada vez abria mais 14 séries. Em correcção. Decidido: `presa` só conta se encerrar resolver; a data mínima (regra fiscal) não muda.
- **Limite, para o contabilista**: quem emitir com o relógio adiantado só volta a emitir esse tipo de documento quando chegar essa data, porque uma série não aceita datas anteriores às do último documento.
- D8, interface 7: correcções até 04c78ab (644 testes do cliente; servidor 98/0/0 nas classes das séries). O código de recuperação fica preso ao ecrã até se guardar; fechar pelo X não se trava, e por isso fica em disco uma marca, sem o código, que se diz na vez seguinte. Em segunda revisão. Entra depois dos instaladores.
- Instaladores com cópias: quatro commits até 79beb96. `linux/provar.sh` completo com saída 0 em 24.04 e 26.04 (cópia, reposição, destino, Código). Windows e macOS por provar: CI 53047253093 em ff425fe. Em revisão independente. Limites: saídas 4, 6 a 9 e 11 sem prova; Código escrito num terminal verdadeiro; FAT32 e exFAT em Linux.
- D8, interface 7: segunda revisão BLOQUEIA (a marca do código valia para qualquer servidor e mandava anular um bom; a releitura de 15 em 15 minutos anulava as 8 horas sem uso), corrigido em f398d7f; terceira APPROVED, com um acerto da chave (c1e6fc9, d1544e8). 650 testes. Espera pelos instaladores para entrar.
- Instaladores com cópias, CI 53047253093: em macOS a prova parou no porto ocupado e mostrou que as mensagens com nomes de pastas davam «unbound variable» no bash 3.2 (dois casos já estão em `main`), corrigido em 0458be3; CI 53049110913. Em Windows a tarefa agendada com a conta do serviço não arranca (0xC0000142): outro mecanismo a experimentar em `prova/windows-ferramenta`.
- Instaladores com cópias: revisão BLOQUEIA só por Windows (a tarefa agendada). Em macOS e Ubuntu a prova inteira passou no CI em 0458be3 (execução 53049110913; Windows falhou nela). Achados médios em correcção: aviso do destino numa pasta já usada, duas execuções ao mesmo tempo, salvaguardas por dizer em Windows. Decidido: o servidor renova a data do registo no destino quando o conteúdo já é igual, e os scripts exigem uma data nova.
- Remates: revisão independente BLOQUEIA (suite 912/0/1, paridade e V21 confirmadas). Depois de um cheque não cobrado com devolução já feita, um recebimento lançado por engano nunca mais se anulava. **Decidido**: anula-se se só repuser o ponto em que o não cobrado deixou a factura, sem devoluções desde então; a V21 guarda esse ponto. `RecebimentosTest` passa; o teste de concorrência ganha notas de débito, cancelamentos e anulações. Falta a suite completa e nova revisão.
- Instaladores com cópias, execução 53049110913 (0458be3) terminada: 11 de 13. Além de Windows, falhou «Servidor · macOS Intel» em `DestinoQueDesmentiuTest.umaSerieEncerradaJaNaoConta`. Corrida do teste, reproduzida: escrevia `mostrado.json` por cima, e a cópia em segundo plano lia-o vazio. O produto grava com substituição atómica; o teste passa a fazer o mesmo.
- D7 (período provisório): feito até 8dbd472, em `fase-2/provisorio`. Suite 1038 com 1 falha de um teste que desfaz migrações, corrigida e repetida só nas classes afectadas (39/0/0). Cliente 570. Em revisão independente. Limite, por nós aceite no piloto: repor outra vez uma cópia de antes do período dá mais 7 dias, nunca para além da Tolerância. A V22 só entra depois da V21.
- Remates: 4a50739 e b0e7be1, com a integração junta. Suite 1028/0/1. Três mutações da regra do não cobrado apanhadas. Segunda revisão e mutação da ordem das trancas a correr.
- Instaladores com cópias: correcções de Linux e macOS até 322b6bd, prova completa em 24.04. Segunda revisão BLOQUEIA: qualquer conta podia prender o trinco novo e deixar o servidor parado a meio de uma actualização (provado em contentor). Em correcção. Windows ganha as mesmas regras em `prova/windows-ferramenta`.
- D7 (período provisório): revisão BLOQUEIA. `repor --so-documentos` com uma cópia mais antiga acabava com um período a decorrer, sem aviso. Em correcção. **Corrige o que está escrito acima**: o período pode passar da Tolerância se, além de repor, se atrasar o relógio, porque o último instante visto também recua. Aceite no piloto por nossa recomendação; a fechar na fase 3, com uma marca na pasta de dados. `licenca-v1.md` precisa de texto sobre `PROVISORIA`: é de quem faz o Licenciador.
- Remates: segunda revisão APPROVED; a mutação da ordem das trancas é apanhada 3 em 3. Contratos acertados em 5822096, 563 testes do cliente. CI 53073385489. Limite: um engano de antes do não cobrado anula-se primeiro.
- Instaladores com cópias, Linux e macOS: trinco só de root e espera de 5 minutos, até f3571c0. Revisão APPROVED.
- Instaladores com cópias, Windows: a tarefa regista-se com `LogonType ServiceAccount`, e corre com a conta do serviço. Execução 53073518010 (9402182): instaladores verdes em Windows, Ubuntu e macOS. Junto em 2987579; workflow temporário retirado. Revisão de Windows a correr. Limites: este uso da conta virtual não está documentado pela Microsoft; **Windows 10 e 11 por provar antes do piloto** (o CI só usa Server 2025).
- Instaladores com cópias, Windows: revisão BLOQUEIA. Repor uma salvaguarda (voltar atrás de uma reposição errada) deixou de funcionar, e nenhum dos três `provar.sh` o provava. Também: o código 8 pode dizer que os dados são os antigos depois de a base já ter trocado (três sistemas), e fechar a janela pode deixar o serviço desactivado. Em correcção em `prova/windows-ferramenta`, com prova de salvaguarda nos três sistemas.
- Remates: fechados, PR #56 (749ad8e), CI 13 de 13 em 5822096, execução 53073385489. Árvore da integração igual ao commit provado; três execuções duplicadas canceladas. Integração junta em `fase-2/interface-7`.
- D7 (período provisório): sete correcções em 0633c1d. Servidor 1050/0/1, cliente 572. Integração junta em 8141566, CI 53081800436 a correr; segunda revisão a correr. Entra antes dos instaladores se ficar pronto primeiro.
- **Para o Licenciador** (`licenca-v1.md`, que não alterámos). Na tabela «Situação da licença»: «| `PROVISORIA` | num computador novo, com uma cópia reposta e sem Licença desta Instalação: durante 7 × 24 h desde o pedido, sem passar de `validaAte` + 15 × 24 h da Licença da Instalação anterior. O direito é a lista `modulos` e os `limites` dessa Licença |». Junto da regra 7: «Para o Período provisório (ADR 0002), a Licença que veio na cópia verifica-se por todas as regras menos a 7, e as regras 8 e 9 aplicam-se às Revisões que a base conhece da Instalação dela. Nunca se importa nem substitui a desta Instalação.»
- Ecrãs das cópias (interface 7): integração junta em 40730aa, 650 testes do cliente.
- D7 (período provisório): segunda revisão APPROVED, com cinco acertos de mensagens por fazer no ramo da interface 7. Fechado, PR #57, CI 13 de 13 em 8141566, execução 53081800436.
- Interface 7: integração com o Período provisório junta; cinco acertos da segunda revisão dele em 721697a (vermelho visto no da Licença renovada). Cliente 659 testes; `PeriodoProvisorioTest` passa. Falta a suite completa do servidor antes do CI.
- Auditoria independente dos 11 critérios a correr, para `entrega.md` (G7).
- Instaladores com cópias: Windows corrigido até 44cef08, verde nos três sistemas (53087614364). A prova de Windows escondia o defeito da salvaguarda porque o bash do CI tem `SeBackupPrivilege`; agora corre sem ele. Integração junta em `fase-2/instaladores-copias`; revisão e testes a correr.
- **Auditoria independente dos 11 critérios** (`entrega.md`): sete provados; 2 e 7 em parte (Postos e periféricos reais); 8 à espera dos instaladores; 9 bloqueado pelo formato da AT. Encontrou que **não há exportação de dados, embora o programa a prometa**, que nenhum ecrã da fase 2 correu contra o servidor verdadeiro, funções do servidor sem ecrã, e que o guião manual não se pode executar sem pacotes que aceitem uma Licença de teste.
- **Decidido**: três pistas a partir de 721697a. `fase-2/exportacao` (ZIP com CSV e PDF, também em Leitura), `fase-2/janela-fase2` (percurso de loja na janela real), `fase-2/ecras-em-falta` (integridade, categorias, balancete, impressões; pacotes de teste com chave pública de teste). A V23 fica reservada à última, se precisar; a fase 3 começa depois dela.
- **Decidido**: um módulo desligado à mão esconde também a consulta, como diz a análise; a exportação leva os dados dele na mesma.
- Instaladores com cópias: revisão APPROVED nos três sistemas. Acerto do comando sugerido em Windows 10 e 11 em 91b0bcd; CI completo 53093131233.
- Interface 7: suite do servidor 1052/0/1 em 721697a. Instaladores juntos em 7cfb2c6, comandos do ecrã conferidos com os scripts finais. CI a correr; entra logo depois dos instaladores.
- Instaladores, macOS Apple Silicon: 53093131233 ficou **presa 46 min** e o CI cancelou-a (12 de 13 verdes). Causa por apurar. Afastados: o `sudo pkill` a matar-se a si próprio (53099654198, 0 em 120) e o bloco da reposição morta a meio (53099937342, 0 em 510 voltas). O registo mostra que parou no bloco a seguir, o do trinco ocupado: a repetir em 53104902618. A prova ganhou uma guarda de 30 min que mostra os processos (92ca7b6, por enviar).
- Interface 7: CI 13 de 13 em 7cfb2c6, execução 53094180076, que já inclui os instaladores. Não se integra antes de se saber se a paragem é da prova ou do produto.
- Exportação: um teste ficou preso 34 min em `HttpClient.close()` e ocupou a fila; corrida terminada, em correcção na pista.
- **Paragem da prova de macOS: causa encontrada, é da prova e não do produto.** Repetida em 53104902618 (2 presas em 150 voltas), a guarda mostrou o `sudo` à espera de um `perl` já morto (`<defunct>`): o `pkill -f` mandava o sinal aos dois. O sinal passa a ir só ao `perl` (b8d307c). As outras duas máquinas falharam por artefacto da repetição: mais de 50 entregas da mesma factura, e a lista vem em páginas de 50. Padrão antigo contra o novo em 53110133957.
- CI final: instaladores 53110186622 (b8d307c); interface 7 com eles 53110191266 (55e887d).
- Janela fase 2: feita em 8d7fd15 (28 passos na janela verdadeira, Linux); revisão a correr.
- Ecrãs em falta: seis commits até 70129d3, revisão a correr. **Decidido**: juntar a operação que lista os lançamentos de uma conta, e os testes do pacote de teste no CI normal.
- Janela fase 2: revisão APPROVED. Defeito anterior confirmado: na devolução parcial o PIN escreve-se duas vezes, e a primeira aprovação não mostra o valor. **Decidido** corrigir já no mesmo ramo: calcula-se antes de pedir aprovação; quantidade acima da vendida recusa-se sem aprovação.
- Ecrãs em falta: nove commits até b55b080; revisão **BLOQUEIA**. Nenhum servidor normal aceita chave de teste, mas (G1) um documento emitido em teste saía limpo depois de se instalar o pacote normal por cima. **Decidido**: a origem dos dados (teste ou normal) grava-se na base (V23) e cada pacote recusa os dados do outro, também na reposição. G2: resultado velho da integridade lia-se como «tudo certo».
- Paragem da prova de macOS: confirmada a correcção em 53110133957. Sinal aos dois: 15 presas em 584. Só ao `perl`: 0 em 12 960. Ramo temporário apagado.
- Exportação integral: feita em 9f88bcb e 56bee1c (servidor 1069/0/1, cliente 667, Rust verde). Revisão independente a correr. O teste preso era a asserção do vermelho com o corpo da resposta por ler; não era do produto.
- **Instaladores com cópias: fechados**, PR #58 (52a6025), CI 13 de 13 em b8d307c, execução 53110186622. Árvore da integração igual ao commit provado. Interface 7 (53110191266): `hdiutil: Resource busy` no Posto de macOS Intel, antes da prova; só esse trabalho se repete.
- **Interface 7: fechada**, PR #59 (23e4643), CI 13 de 13 em 55e887d, execução 53110191266 (Posto de macOS Intel à segunda tentativa). Árvore igual ao commit provado.
- Devolução com uma só aprovação: feita em 64b856a. **Decidido**: o valor aprovado vai no pedido e compara-se na transacção, em vez de ficar em memória.
- Janela fase 2: 2741f1d (valor aprovado no pedido; servidor 1054/0/1, cliente 662, janela 28 passos). Integração junta em f93f6e3, CI 53126759407 a correr; segunda revisão, só do que mudou, a correr.
- Exportação integral: revisão **BLOQUEIA** só pelo CSV do mês (escrevia com a transacção aberta; 10 leitores parados davam 503 a todos os Postos). Segredos, ZIP e falhas a meio: bem. **Decidido**: compor para ficheiro temporário e fechar a transacção antes de enviar; coluna `efeito` para o contabilista somar.
- Janela fase 2: segunda revisão APPROVED. CI 53126759407: a ponta a ponta falhou por a prova usar `navigator.language`, que com `LANG=C.UTF-8` é «C»; o produto pede sempre `pt-PT`. Corrigido em d10534a (28 passos com C.UTF-8, en_US.UTF-8 e sem LANG), CI 53130066657 a correr.
- **Para a última pista (acertos)**: `Avisos.tsx:7` e `Licenca.tsx:110` mostram datas da Licença no fuso do computador e não no de Maputo; passos da janela para a exportação e os ecrãs novos.
- Pedido do utilizador: integrar o histórico e a contingência. Já estavam na integração (#47, #53, #52, #54); nada a juntar.
- Exportação: correcções em 69beecb (servidor 1079/0/1, cliente 667, Rust verde), integração junta; segunda revisão e CI a correr. **Para o contabilista confirmar**: no CSV do mês, um documento cancelado noutro mês leva efeito 0.
- Exportação, CI 53134388183: `pos.test.tsx:1329` falhou em macOS Intel («Código desconhecido: 6009876543210cimento 50»). O ramo não toca no POS: intermitência que já está na integração. Diagnóstico em `fase-2/acertos`, porque pode ser do programa. Repete-se só esse trabalho.
- Pedido do utilizador: integrar a exportação quando a revisão aprovar e o CI ficar verde.
- **Janela fase 2: fechada**, PR #60 (d526bf5), CI 13 de 13 em d10534a, execução 53130066657. Árvore igual ao commit provado.
- Exportação: integração com a janela junta em 13828e5, CI 53136897342 (substitui 53134388183, que só tinha falhado na intermitência do POS).
- Ecrãs em falta: correcções em e7c79ae (V23 `origem`; servidor 1084/0/1, cliente 701). Segunda revisão a correr. Em paralelo o autor junta a integração e ensina a saída 12 de `repor` aos três instaladores. Ao juntar com a exportação, `ExportacaoDasTabelasTest` vai pedir decisão sobre a tabela `origem`.
- Acertos: a intermitência do leitor no POS é **do teste** (o user-event guarda uma cópia do campo que não vê a limpeza do programa), corrigida em 87b5ac8; datas da Licença em Maputo em f3a299f. `recuperacao.test.tsx` falhou uma vez sob carga, por diagnosticar.
