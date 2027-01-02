# ORQUESTRAÇÃO (só o coordenador escreve)

Pedido: `docs/prompts/09-orquestracao.md`. Briefing comum: `orquestrador.md`. Início: 2027-01-01, 15:25.

## Estado à partida
- `fase-2/integracao` = c103b99: #62 (ecrãs em falta, V23) e #63 (acertos) entraram depois da passagem, a pedido do utilizador à sessão anterior. Execução 53157317885 dos dois juntos: «Ponta a ponta · Ubuntu» **falhou**; o resto a correr.
- A sessão anterior terminou (confirmado pelo utilizador às 15:25).
- 48 worktrees limpos e integrados removidos, só com produtos de compilação. Nenhum ramo apagado.

## Integrações
| Commit | O que entrou | Prova |
| --- | --- | --- |
| 0a05f08 | PR #61: exportação integral e CI leve | 13 em 13 em 65e8447 (mesma árvore), 53167946826 |
| 256c451 | PR #65: robustez, recuperação e janela. **Commit-base das fases 3 e 4** | 13 em 13 no próprio commit, 53210418466; auditoria independente aprovada |
| cb4db7a (`main`) | PR #45, a fase 2, por ordem do utilizador; `main` local actualizada | só difere de 256c451 no `CLAUDE.md` (#46); matriz de `main` verde, 53217704335 |
| 1de098e (`fase-3/integracao`) | PR #66 a #69: apuramento, guias, paridade do fecho, carga. Só ficheiros novos | CI leve verde em cada pista; matriz completa do PR #70 verde, 13 em 13, 53225272824 |
| 7b6085f (`fase-3/integracao`) | PR #71: base comum das fases 3 e 4, V24 a V30, e interfaces | 13 em 13 em a916936 (mesma árvore), 53237069076, à 2.ª tentativa por falta de máquina no macOS |
| d43f640 (`fase-3/integracao`) | PR #72: contratos do piloto, V31 e V32 | 13 em 13 em d808f96 (mesma árvore), 53250043415, à 1.ª tentativa; revisão aprovada à 2.ª volta |
| 179348b (`fase-3/integracao`) | PR #73: pista B, fecho de períodos (servidor, ecrãs, mapa do IVA, guias) | 13 em 13 em 25bffee (mesma árvore), 53285534836, à 2.ª tentativa por falta de máquina no macOS; revisão final aprovada |

## Frentes
| Frente | Agente | Base | Registo |
| --- | --- | --- | --- |
| F2 fechar a fase 2 | **fechada e em `main`** (cb4db7a) | c103b99 | fase-2-primeira-versao/RUN.md |
| F3 piloto | orq-fase3: primeira parte integrada (1de098e). **Pista B (fecho de períodos)**: **APROVADA** em 50c219f (20 mutações, 2 sobreviventes nos ecrãs); **integrada** em 179348b (PR #73), integração pelo coordenador. **Marca de ensaio (F1)**: **devolvida** na 1.ª volta (f383688): `CONTINUAR` podia trazer séries da outra natureza e sair um número sem marca; impasse raro entre o primeiro papel e `ENCERRAR`. Corrigida em 46c751d; 2.ª volta **devolvida** por um ponto (a série nova herdava a data mínima das contrárias), em correcção. Passar do ensaio ao trabalho a sério pede outra Instalação, com pasta de dados e licença novas. A 3.ª e última volta faz-se já com a B dentro. Decidido: `CONTINUAR` recusa-se nesse caso, `numerar` nunca continua uma série contrária, e só as abertas com números decidem a natureza; ordem confirmada: tabela `serie_documento`, natureza, série. Entra depois da B, com a marca no mapa do IVA e a versão 0.2.0 (coordenador). **A seguir a pista C** (avisos, renovação, diagnóstico com o servidor parado), aceite, sobre o commit que a F1 entregar; depois A, D e E | a916936 | fase-3-piloto/RUN.md |
| Série comum F3 e F4 (coordenador) | base comum **integrada** em 7b6085f (PR #71). `pista/fase3/contratos-piloto` (V31 e V32) **aprovada** à 2.ª volta em 22a59b0, mais um acerto de texto meu em d808f96; **integrada** em d43f640 (PR #72). Libertadas A, C, D e E, com a marca de ensaio à frente. V33 entregue à pista da marca de ensaio (F1); próxima livre: V34. Delegado na pista B da F3, só isto: `guardar_mapa_do_iva`, fecho repetido depois de reaberto (`OPERACAO_JA_REGISTADA`), autor da declaração na resposta, e as linhas do fecho em `paridade.md`, `periodos.md` e `servidor.md`. À espera do utilizador: o texto novo de `tipo` em `licenca-v1.md` (deixa de ser informativo), que também afecta o Licenciador | cb4db7a | esta tabela |
| F4 Compras | orq-compras: servidor e ecrãs escritos. Dívidas **aprovadas** (6cf004f) e requisições e cotações **aprovadas** (70e844a), já em `fase-4/integracao` (b057ee1). Pedidos **aprovados** (fac2561), integrados em 6093def. `JsonEstrito` **aprovado** e integrado com os testes das mutações (a9d142b; juntos ainda sem CI). Ecrãs (e56db7d) e percurso com a janela (6095c3b) **aprovados** à 2.ª volta e integrados em 30301cd, CI 53292763457 verde com ponta a ponta; três acertos pequenos por fazer. Paridade devolvida uma vez (o teste não exigia o lado do gespro, três linhas aprovadas por mim estavam erradas), corrigida em 7ce7594: 194 passos, 56 linhas aprovadas pelo coordenador contra o código do gespro, na 2.ª volta; `gerar.sh` no CI. Junção com a pista B em `pista/fase4/fecho-verdadeiro`, com a troca dos substitutos em curso. falta o percurso contra o servidor verdadeiro. Oito pontos decididos pelo coordenador: entre eles, enviar a fornecedor desactivado recusa-se, e a MAIORIA fica como no gespro (2 em 4 chega, decidido pelo utilizador). Integração em `fase-4/integracao`; só entra em `fase-3/integracao` depois da pista B | a916936 | fase-4-compras/RUN.md |
| R reconhecimento | **fechada** (b1c514c) | — | reconhecimento/RUN.md |

Quotas: F2 2 executores e 2 revisores; F3 2 e 1; F4 1 e 1; R 1 explorador de cada vez.

### Actualização, 2027-01-02, depois dos ecrãs de Compras
- **F4:** ecrãs APPROVED em bfda98b, CI 53297835611 verde com a janela; `fase-4/integracao` = d35b34c. Paridade: 2.ª volta pede acertos de texto, três diferenças por declarar e uma guarda no teste; sem erros no código. Autorizada uma frase em `compras.md:235` (vencidas nos indicadores). A folga de 0,001 no pagamento não se observa no gespro (`dinheiro()` só aceita duas casas): nota, não linha. Junção com a pista B em `pista/fase4/fecho-verdadeiro`, por juntar d35b34c e rever.
- **F1:** entregue em 5961dd8, CI leve 53298733731 verde. 3.ª e última volta pedida. Aprovada: versão 0.2.0 (coordenador) e matriz.
- **C1:** mandada arrancar de 5961dd8.
- **Regra nova:** nunca `rm -rf` sem ver primeiro o que lá está; pastas temporárias com o prefixo do agente. Dois enganos hoje, sem perda em commits nem worktrees registados.

### Actualização, 2027-01-02, 14:30
- **F4 pronta:** paridade APPROVED (93e34e4), junção com a pista B APPROVED (62b89b6), c12c4e0 com CI leve, janela (53306112622) e Paridade (53306112629) verdes. Juntei duas frases de contratos e dois comentários de testes: 71229fb. PR #74, rascunho, para `fase-3/integracao`. Matriz 53309822910 a correr; Paridade 53309822921 verde.
- **Ordem:** Compras primeiro, porque ficou pronta primeiro. Depois a F1 junta Compras, trata das saídas dela que precisam da marca (revisão curta própria), 0.2.0 (coordenador) e matriz.
- **Por notar ao utilizador:** `JsonEstrito` vale para a API toda.

## Zonas em série (coordenador)
| O quê | Ramo | Estado |
| --- | --- | --- |
| CI leve e fim das execuções repetidas | na integração | fechado: leve em 53158895717, matriz completa em 53167946826 |
| docs/contratos da `robustez` (quatro textos) | pista/fase2/robustez | autorizados à F2, conferidos com o código em a94a36b |

| `paridade/gerar.sh`: cenário `compras` | pista/fase4/paridade-compras | feito em b1d7b5e: as quatro referências confirmadas contra o gespro. A pista espera pelo commit-base da fase 2. O fecho (F3) tem script próprio, `gerar-fecho.sh` |
| Contratos conjuntos de períodos, séries de ensaio e Compras | pista/fase3/contratos, ac4ee98 | Feitos: V24 a V30, 45 operações, interfaces, textos; CI leve 53227814148 verde (b011d51 e cad7458, no meio, não são verdes). **APROVADOS pelos dois revisores** (servidor: 146 testes corridos por ele; API e textos: só leitura). Acertos em curso; só depois se integra. Segue-se `pista/fase3/contratos-piloto`: avisos, renovação, actualização dos Postos e marca de ensaio. Engano do coordenador e do 1.º revisor: `Produtos.trancar` não toma `nucleo:taxas`, por isso o impasse da devolução (G5) **não existia**. De fora: uma conta do razão por banco, ainda sem desenho |
| IVA de compras: fica todo em 44311 até o contabilista responder sobre o pro rata; valores por taxa em `conta_pagar_iva` (substitui `base - fora_da_taxa`). `ApuramentoDoIva` tem de deixar passar 4431x | pista/fase3/apuramento | pedido à F3 |
| Contratos conjuntos F3 e F4: `periodo:` depois de `nucleo:taxas` e antes de caixa, stock e séries; o apuramento lê 4432x ou recusa o mês que o tenha | — | ao fechar a fase 2 |
| Séries: cinco tipos novos sem cadeia nem datas crescentes; `criarSeFaltar` não pode repetir números depois de uma reposição. **Nenhum tipo da fase 2 cai no caso**: nasce com o primeiro tipo novo, e a correcção entra antes dele | — | ao fechar a fase 2, com teste vermelho primeiro |
| Uma conta do razão por banco ou carteira (subcontas de 121): hoje `conta_bancaria.conta` só pode apontar para 121 a 123, e ninguém cria outras (V6, V12: confirmado) | — | com os contratos da fase 3, antes do piloto (aceite) |
| Retirar `rh:payroll:read` a OPERADOR e LEITURA (V4:1147 e 1258: confirmado) | — | na primeira migração da fase 3 (aceite) |
| Custo no movimento de stock: o CHECK da V10 só o aceita no stock inicial | — | com os contratos de Compras |
| Pedidos da F3 (texto pronto no RUN.md dela): contratos e linhas do fecho em `docs/contratos/`; `gerar-fecho.sh` e `node --test carga/*.test.mjs` no CI (hoje nenhum CI corre os testes da carga); `tauri-plugin-updater` `=2.14.1` e `rust-version` 1.92 na pista D; em Compras, `periodos:passados` antes de `periodo:`, `exigirPeriodoAberto(data, fiscal)` e o pro rata | — | ao fechar a fase 2 |
| Notas para a fase 5 em `package-info.java`, `Ficheiros.java` e `servidor.md` | — | com os contratos da fase 3; sem urgência |
| `irps` e `inss` no pacote de taxas (`reconhecimento/taxas-rh-proposta.md`, 7d6582e, revista em duas voltas) | — | D1 a D5 pela recomendação: versão 1 alargada, forma verificada já, correcção com o mesmo `desde`, lista vazia mantém. Mudanças do servidor com os contratos da fase 3, **antes do primeiro pacote de produção**. O texto de `taxas-v1.md` só fecha depois das respostas 5 a 7 do contabilista; até lá, os pacotes saem só com o IVA |

## Ferramentas
- Tranca: `pesado.sh`, com `lockf` (a antiga, na pasta temporária da outra sessão, já não se usa). Exclusão, prazo e libertação provados. 2027-01-02, 09:45: esperas de 34 a 45 minutos, por lotes de mutações de até 32 minutos. Regras novas: nenhum lote prende a vez mais de 10 minutos, e a revisão da pista B passa à frente; F4 com um só executor na tranca. Medidas em `.claude/worktrees/.ferramentas/medidas.log`; ferramentas do PostgreSQL 18 na mesma pasta.

## Decisões do utilizador
- 2027-01-02, «acito suas recomendações», em resposta ao ponto de situação: 1. `licenca-v1.md` passa a dizer que o `tipo` decide se a base é de ensaio ou normal (feito no ramo da marca de ensaio; o aviso ao emitir é pedido ao Licenciador, n.º 7 de `renovacao-cliente.md`); 2. a MAIORIA nas aprovações de Compras fica como no gespro, metade arredondada para cima. Não abrange as respostas do contabilista nem o que falta antes do piloto, que não tinham recomendação.
- 2027-01-01, «aceito as recomendações», em resposta às tabelas de decisões:
  - **Fase 3** (`fase-3-piloto/plano.md`, secção 4): 1. piloto com Licença `DEMONSTRACAO`, séries `ENS-`, marca «sem valor fiscal» e base nova para produção; 2. Postos Ubuntu em `.deb`, pelo plugin, com a pasta offline como recurso; 3. fecho sem custo das vendas, com aviso gravado, e só o IVA das vendas; 4. metas da carga da secção 4.4.
  - **Compras** (`fase-4-compras/regras/compras.md`, secção 7): as nove recomendações. A 9 é confirmar com o contabilista: continua por confirmar.
- 2027-01-01, «sim, fecha a fase 2 sem o ficheiro da AT»: o critério 9 fica **pendente, bloqueado pela AT**, e não impede o fecho. Não dispensa os outros critérios, a matriz verde nem o G6, e não autoriza o merge do PR #45.
- 2027-01-01, «Depois de terminar commit, abre PR e faz merge e pull para local main branch»: autoriza o merge do PR #45 em `main` e o `pull` da `main` local, **só quando a fase 2 terminar** (pistas integradas e revistas, 13 em 13 no commit final, auditoria aprovada, descrição nova). Quem o faz é só o coordenador. Merge normal, sem force push, sem apagar ramos. Não abrange outros merges para `main`.
- 2027-01-01, «aceito a Tesouraria e as três recomendações»: o módulo a seguir a Compras é a **Tesouraria** (só arranca depois de Compras); uma conta do razão por banco ou carteira; retirar `rh:payroll:read` a OPERADOR e LEITURA; fixar já as linhas de `irps` e `inss` no pacote de taxas.
- 2027-01-01, «aceito o segundo pacote de Windows só para actualizações»: a pista D da fase 3 gera e prova, em cada versão, o instalador completo e o pacote só de actualização (3,3 MB em vez de 302 MB no ensaio).

## Por recomendação nossa (F4, a mostrar ao utilizador)
- Contratos conjuntos (coordenador, 2027-01-01, **a mostrar ao utilizador**): o IVA das contas à mão vai a 44311 e não a 4432x; guarda-se o IVA por taxa; uma factura de fornecedor que chegue depois do fecho guarda a sua data e lança-se na do registo. As dúvidas 13 e 16 ficam como está em `contratos/compras.md`.
- Compras 6 e 10: linhas sem produto ficam na conta 211, como no gespro; perguntar ao contabilista antes da primeira recepção de um serviço. 11: uma cotação, um pedido. 12: só decide o nível corrente. 13: IVA a 5% não se deduz. 14: recusar 11, 12, 42 e 443 como conta a debitar. 15: as séries de Compras podem nascer no ano anterior. 16: o IVA de uma conta lançada à mão confere-se com a taxa, com folga de 1,00 MT, e as linhas isentas ou a outra taxa declaram-se à parte. G-11: o motivo do cancelamento tem campo próprio, em vez de se juntar às observações. Contabilista: 9, 10, 13 e 16.

## À espera do utilizador
- Ao contabilista, para fechar o formato das taxas (perguntas 5 a 7): mínimo ou máximo de base no INSS, taxas de INSS por tipo de trabalhador ou sector, outras tabelas de IRPS. As 13 estão na secção 5 da proposta.
- Ao contabilista, pela F3: R20 a R24 e o crédito de um mês só com devoluções; crédito de IVA vindo do sistema anterior; papel encontrado depois de declarar; pagamento da 4437.
- Ao Licenciador: também os cinco pedidos no fim de `fase-3-piloto/contratos/renovacao-cliente.md`.
- Guias do piloto: contacto do apoio, por que via chegam as Licenças, quem configura o destino das cópias.
- Ao Licenciador: secção 4 da proposta, a entregar pelo utilizador.
- Ao contabilista: serviços em 711 ou 72 (afecta a primeira versão); base de IRPS e INSS; lançamentos dos activos.
- Formato e autorização da AT; certificado do Windows; chaves de produção; cliente piloto e contabilista; Windows 10 e 11, impressora, gaveta, leitor e dois Postos reais.
