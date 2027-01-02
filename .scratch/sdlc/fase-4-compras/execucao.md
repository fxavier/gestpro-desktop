# Execução da fase 4: Compras e contas a pagar

Base: a916936, mais o cenário de paridade (2319b94). Integração: `fase-4/integracao`, só o orquestrador `orq-compras` junta lá.

## Para todas as pistas
Lê `../comum.md` e cumpre-o, com estas diferenças:
- «Base-commit» é 2319b94. Os contratos que valem são os do **teu** worktree: `docs/contratos/compras.md` inteiro, `periodos.md` («Trancas»), `servidor.md` («Núcleo e módulos vendidos», «Ordem das trancas», «Séries», «Auditoria»), `api-v1.yaml`. Estão por cima de `contratos/` e `regras/` daqui: `regras/compras.md` serve para achar o código do gespro, não para decidir.
- Uma coisa que o contrato não diga, ou diga de duas maneiras: pára nesse ponto, faz o resto e diz-mo com a proposta. Não escolhas em silêncio.
- Zonas em série (não se tocam): migrações, `src/main/jooq`, `api-v1.yaml` (**só** podes tirar `x-por-construir` das operações que fizeres), `CodigoErro`, pacote `contratos`, `docs/contratos/`, `api/`, `cliente/src/ligacao/`, `cliente/src/api/`, ficheiros de build, CI.
- Não corras a suite completa na máquina: só as classes da pista, mais `OperacoesDoContratoTest`, `AuditoriaDasOperacoesTest`, `DonosDasTabelasTest`, `ContratosTest` e o teste do Modulith antes de cada push. A suite completa corre no CI leve do ramo.
- Ambiente: `source …/planos/.scratch/sdlc/env.sh`; Gradle sempre `$PESADO ./gradlew …` a partir de `servidor/`, em primeiro plano e com `timeout` de 600000 ms. Se a fila demorar mais, lança em segundo plano e espera pelo fim; não termines o teu trabalho com uma corrida por acabar.
- Permissões: nunca uses SQL para fabricar estado em testes; chega-se lá pela API e pelo relógio de teste. Ler a base para conferir é permitido. As recusas não gravam nada e não gastam número: prova-o.
- Cada operação com dinheiro, stock ou número tem: repetir o mesmo `id` (igual devolve, diferente dá OPERACAO_JA_REGISTADA), duas ao mesmo tempo, sem permissão, e módulo em Leitura quando se aplica.
- Commits pequenos e verdes; `push` só do teu ramo. Sem PR.
- Devolve o que está em «Return» de `comum.md`, em português, mais: o que não provaste.

## Pista A: `pista/fase4/dividas`, worktree `fase4-dividas`
Âmbito: `nucleo/dividas/` (novo), `nucleo/cadastros/FornecedoresNaBase.java` e testes.
1. **Primeiro commit, e push logo:** `nucleo.Fornecedores` implementada no Núcleo (a outra pista precisa dela).
2. `ContasAPagar.reconhecer` e `daOrigem`. Ainda não há recepções: prova-se pela interface, dentro de uma transacção que já tomou o período. Linhas por taxa em `conta_pagar_iva`; partidas a zero não se lançam.
3. Conta à mão: criar, listar (filtros, indicadores), consultar, antiguidade, contas a debitar, cancelar. Atenção a: factura atrasada (`aceitaLancamento`, do mês mais antigo para o mais recente, e `lancadaEm`), IVA por taxa e folga de 1,00, só a taxa NORMAL em 44311, documento repetido com o fornecedor trancado.
4. Pagamentos pelos cinco meios, com a permissão do meio, caixa e gaveta. Sem Caixa: SESSAO_CAIXA_FECHADA.
5. Situação, pago e em falta calculam-se numa só consulta, usada pela lista, pelo documento e pelos indicadores.
Provas a não esquecer: dois pagamentos ao mesmo tempo não passam do que falta; pagar contra cancelar; sem o módulo COMPRAS na licença tudo isto funciona; um mês com contas com IVA apura-se quando a pista do apuramento chegar (agora basta provar que nada vai a 4432x); vencida por dia de Maputo, à meia-noite; cêntimos.

## Pista B: `pista/fase4/requisicoes`, worktree `fase4-requisicoes`
Âmbito: `compras/` (circuitos, aprovações, requisições, cotações), `identidade/` só para implementar `contratos.Pessoas`, e testes. A licença de prova precisa de `COMPRAS`: faz um `CenarioDeCompras` que a junte por `alterarLicenca`.
1. `contratos.Pessoas` na Identidade.
2. Circuitos e `GET /compras/aprovadores`.
3. Aprovações: uma só peça (`Aprovacoes`), para requisições e para pedidos. A outra pista vai usá-la no envio e na decisão do pedido; por isso recebe o documento (requisição ou pedido) e o valor, e não sabe nada das requisições.
4. Requisições: todas as operações da secção 5.
5. Cotações: todas, menos a conversão. Precisa de `nucleo.Fornecedores`: junta o primeiro commit da pista A (`git merge origin/pista/fase4/dividas` nesse commit, não na ponta) quando lá chegares.
6. `UsoDoModulo` de Compras.
Provas a não esquecer: dois a decidir ao mesmo tempo o último lugar do quórum; mudar ou desactivar o circuito com documentos a correr; submeter ao mesmo tempo que se muda o circuito; nível mais alto quando nenhum inclui o valor; limites da banda incluídos; aprovador desactivado depois de submeter; cotação vencida à meia-noite de Maputo; `COTACAO_INCOMPLETA` ao adjudicar.

## Pista C: `pista/fase4/pedidos`, worktree `fase4-pedidos`
Base: a junção das pistas A e B. Âmbito: `compras/` (pedidos, conversão, recepção) e testes.
1. Pedidos: criar, editar, enviar, decidir, confirmar, pôr em trânsito, cancelar, fechar em falta, listar, consultar. `Aprovacoes` já serve pedidos: `trancarCircuito` **antes** de trancar o pedido. Modelo: `Requisicoes.submeter` e `decidir`.
2. Recepção: a transacção do módulo. Ordem das trancas da secção 4 de compras.md, à letra: `recepcao:`, pedido, período, produtos e saldos, CP, diário. Quantidades, valor telescópico da dívida, IVA por taxa com o acerto do cêntimo, custo a 6 casas, armazém exigido depois de ver a repetição.
3. Conversão: só com requisição; a cotação é dela ou não tem nenhuma; linhas, quantidades e preços da cotação.
4. Preencher o campo `pedido` nas respostas da requisição e da cotação, que a pista B deixou por provar.
5. A fila de valores do cenário de paridade (`paridade/cenario_compras.py`) tem as contas feitas à mão: usa-as como casos, mas a paridade completa é outra pista.
Provas a não esquecer: duas recepções ao mesmo tempo que juntas passam do pedido; a mesma recepção repetida ao mesmo tempo entra uma vez; recepção e cancelamento cruzados; recepção contra a venda do mesmo produto no POS sem impasse; uma falha no lançamento desfaz stock, dívida, número e recepção; só rejeitados não geram dívida nem mexem em stock; linha a custo zero; produto que não controla stock; linhas com taxas diferentes; muitas recepções pequenas somam exactamente o pedido inteiro; recepção com data de um mês fechado; quem recebe sem permissão de contas a pagar.

## Pista E: `pista/fase4/ecras`, worktree `fase4-ecras`
Base: a mesma da pista C. Âmbito: `cliente/src/` menos `ligacao/` e `api/`.
Ecrãs, por esta ordem: contas a pagar (lista com indicadores, nova, documento, pagar, cancelar, antiguidade), circuitos, requisições, cotações (com respostas e adjudicação), pedidos (com recepção e conversão). As operações dos pedidos ainda não existem no servidor: trabalha pelo contrato e pelos tipos gerados, com os mesmos moldes dos testes que já há.
- Imita os ecrãs de hoje (`Fornecedores.tsx`, `NotasDeDebito.tsx`, `Recebimentos.tsx`, `Contagens.tsx`) e as peças comuns; não cries outro sistema de estilos nem acrescentes dependências.
- Contas a pagar aparecem a quem tem `fornecedores:ver`, com ou sem o módulo Compras. O resto só com Compras; em Leitura consulta-se e não se cria.
- O ecrã nunca calcula o que fica gravado; pode mostrar uma estimativa, dita como tal. Os valores vão em texto.
- O `id` do documento escolhe-se uma vez e mantém-se ao repetir um pedido que falhou por rede: é o que impede pagar ou receber duas vezes. Vê como os ecrãs de hoje o fazem.
- Dizer no ecrã: uma factura lançada noutro mês (`lancadaEm`); que os serviços se registam como conta à mão (compras.md, 10, n.º 10); cotação vencida; quem falta decidir.
- Acessível por teclado, com rótulos; textos em português europeu com os termos do GLOSSARY e de compras.md.
Provas: `pnpm lint && pnpm test && pnpm build`, através de `$PESADO`. Testes por ecrã: caminho feliz, recusa do servidor mostrada, repetição com o mesmo `id`, sem permissão, módulo em Leitura.

## Pista F: `pista/fase4/paridade-java`, worktree `fase4-paridade-java`
Base: a ponta de `pista/fase4/pedidos` (junta A, B e C). Âmbito: só testes, em `servidor/src/test/java`.
`ComprasParidadeTest` repete `compras-cenario.json` pela API e compara com `compras-4362766.json`: documentos, números, estados, lançamentos e partidas, stock e movimentos, dívidas, pagamentos, séries, saldos e balancetes. Molde: o teste de paridade dos cenários `stock` e `pos`, e `FaturaParidadeTest`.
- Um passo sem `diferenca` tem de dar o mesmo, campo a campo. Um passo com `diferenca` diz no teste o que o Java dá em vez disso, e prova-o; nunca se salta em silêncio. No fim, `diferencasFim` e mais nada.
- Há diferenças novas, posteriores ao cenário: o IVA vai a 44311 e não a 4432x; o IVA por taxa; `COTACAO_INCOMPLETA` ao adjudicar. Cada uma entra numa lista à vista no teste, com a razão. Não mudes o cenário nem a referência.
- Uma diferença que nenhum contrato declare é um defeito, até prova em contrário: não a escondas na lista; diz-ma com os números dos dois lados.
- Mapas dados pela revisão do cenário: `Pagamento` → `PagamentoFornecedor`; códigos de recusa na secção 7 de compras.md; `CONTA_PAGAR_PEDIDO_E_DA_RECEPCAO` não existe, porque o pedido não entra no corpo; C4 regista-se pelo valor inteiro; as séries de 2027 a 1 são a diferença já aceite «Série do ano seguinte».
- Devolve também o texto exacto das linhas para `docs/contratos/paridade.md`, no formato da tabela de lá, com o teste de cada uma. Inclui as diferenças provadas fora do cenário pelas pistas A, B e C (factura de mês fechado, folga de 1,00, documento repetido, contas a debitar, permissão do meio, só o nível corrente decide, motivo em campo próprio, um armazém por recepção, pedido por aprovar).

## Depois
Percurso de ponta a ponta contra o servidor verdadeiro, requisição → recepção → pagamento, sobre a integração.

## Pastas temporárias (todos, também os revisores)
Só com um prefixo do próprio agente (o começo do id). Nunca `rm -rf` sem ver primeiro o que lá está: a 2 de Janeiro apagou-se assim a cópia de outro revisor.
