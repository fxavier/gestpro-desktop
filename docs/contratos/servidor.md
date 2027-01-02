# Contratos internos do servidor

O que `licenciamento`, `identidade`, `arranque` e o ponto único de aplicação assumem uns dos outros. As interfaces estão em `mz.gestpro.contratos`.

| Interface | Implementa | Usa |
| --- | --- | --- |
| `Autenticacao` | identidade | ponto único |
| `UtilizadoresActivos` | identidade | ponto único |
| `PostosActivos` | identidade | caixa, ao ligar um Terminal |
| `MoradaDoServidor` | arranque | ponto único, no convite de Emparelhamento: impressão digital e endereços |
| `DireitoAosModulos` | licenciamento | ponto único |
| `Ficheiros` | arranque | licenciamento, identidade, núcleo, cópias, faturação |
| `LicencasConhecidas` | licenciamento | cópias, na ferramenta de restauro: se a Licença de uma cópia é a que a base conhece |
| `DadosExportaveis` | todos os que têm tabelas | `api`, na exportação integral (`exportacao.md`) |
| `DocumentosGuardados` | faturação | cópias: os PDF que uma base refere, com o SHA-256 |
| `identidade.AoMudarCodigoDeRecuperacao` | cópias | identidade, na transacção que muda o código |
| `nucleo.CopiaDoRegisto` | cópias | núcleo, para ler o registo que está no destino e avisar que o local mudou |
| `nucleo.RegistoParaCopiar` | núcleo | cópias, para saber o que levar para o destino |
| `IdentidadeDaInstalacao` | arranque | licenciamento |
| `UsoDoModulo` | cada módulo vendido, quando gravar dados | licenciamento |
| `TitularDaInstalacao` | licenciamento | núcleo |
| `EstadoDeModulo` | licenciamento | quem é chamado por outro módulo e não pela API: o Caixa, na `Gaveta` |
| `nucleo.StockDeProdutos` | inventário | núcleo, antes de um produto deixar de controlar stock |
| `java.time.Clock` | arranque | todos; ninguém lê a hora de outra forma |

Os testes com contexto Spring usam `@TesteDoServidor`: o servidor inteiro, com uma base de dados e uma pasta de dados novas. Um teste que precise de outra peça declara o seu próprio bean `@Primary`.

## Transacções

- `licenciamento` e `identidade` entregam serviços, sem controladores. Os endpoints são do ponto único.
- O ponto único abre a transacção depois de sessão, módulo e permissão. Uma `Recusa` desfá-la por inteiro. Os serviços usam `@Transactional` simples e juntam-se a ela.
- **Excepção:** as operações com `x-transaccao: propria` no OpenAPI (`entrar`, `mudarPalavraPasse`, `recuperarAdministrador`, `criarPrimeiroAdministrador`, `entrarComPin`, `definirPin`, `gerarCodigoDeRecuperacao`, `copiarAgora`, `confirmarCodigo`, `consultarCopias`, `consultarRegistoDeSeries` e `decidirSeries`, que mexem num disco que pode não responder, `descarregarFatura`, e `verificarFaturas`, `exportarTudo` e `exportarDocumentosDoMes`, que lêem tudo de um só instantâneo, em `REPEATABLE READ`) e `consultarSaude`, que responde sem base de dados. O ponto único não abre transacção; nas de identidade o serviço é o dono dela e grava a tentativa falhada **mesmo quando recusa**. De outro modo o bloqueio nunca actuaria.

## Quem pode gerir quem

Igual ao gespro (`user-admin.service.ts`), recusado com `SEM_PERMISSAO`:

- ninguém atribui um papel com permissões que não tem;
- ninguém activa, desactiva ou altera um utilizador com permissões que não tem.

Um GESTOR tem `admin:gerir_utilizadores`, mas não pode criar nem desactivar um ADMIN. Os serviços de identidade recebem sempre o autor e verificam as permissões **do papel** lidas da base no momento, não as da sessão nem as filtradas pelo estado dos módulos.

## Limite de utilizadores

O ponto único compara `UtilizadoresActivos.contar()` com `Direito.utilizadores()` ao criar e ao activar, dentro da transacção e depois de um `pg_advisory_xact_lock`, para dois pedidos simultâneos não passarem o limite. É também ele que compõe `excedida`. Em Leitura, `excedida` é falso: o limite não se aplica porque nada se acrescenta.

## Primeiro administrador

É tudo de `identidade`, através de `Ficheiros`:

- antes de o servidor aceitar ligações, se não há utilizadores, cria `arranque/codigo-administrador.txt`, se ainda não existir;
- o código tem quatro grupos de quatro caracteres de `23456789ABCDEFGHJKLMNPQRSTUVWXYZ`, separados por `-`; ao comparar, ignora maiúsculas, espaços e hífenes, em tempo constante;
- apaga o ficheiro depois de criar o administrador. O código nunca vai para os registos.

O Código de recuperação tem o mesmo formato, com seis grupos.

## Chaves públicas da licença

`licenciamento` lê-as do recurso embebido `/licenciamento/chaves-publicas.json` (`{ "<kid>": "<SubjectPublicKeyInfo em base64>" }`) para um bean público `ChavesDeLicenca`. **Nenhuma propriedade, variável de ambiente ou ficheiro externo as altera**: isso deixaria o cliente confiar na sua própria chave. Os testes substituem o bean. Até haver chaves de produção, o recurso é `{}` e nenhuma licença é aceite. As dos pacotes de taxas são outras, em `/taxas/chaves-publicas.json`, com as mesmas regras.

Um **pacote de teste** confia noutras, as de `/licenciamento/chaves-de-teste.json`, que só existe no `.jar` desse pacote: põe-o lá o `instaladores/preparar.sh`, ao mesmo tempo que `build.teste=true` no `build-info.properties`. As duas coisas não se separam. Sem a marca, o servidor nem lê as chaves de teste; com a marca e sem elas, não arranca. Marcado, não confia nas de produção, avisa ao arrancar, diz a versão com `-teste` em `/saude` e no diagnóstico, e escreve «PACOTE DE TESTE, SEM VALOR FISCAL» em cada PDF que entrega e em cada talão de documento fiscal. O PDF guardado, o SHA-256 e os hashes ficam como num pacote normal: marca-se a cópia, como na «2.ª via». As cópias de segurança, a exportação e os comprovativos de caixa não levam a marca; a exportação integral di-lo em `dados/origem.csv`. `build.version` não muda, porque a reposição e os instaladores comparam números. Quem altera o `.jar` já podia trocar as chaves: a marca evita enganos, não fraudes. Lê-se directamente do `.jar` (`nucleo.Pacote`), e não do `BuildProperties`, que `spring.info.build.location` pode desviar.

**Os dados de teste e os verdadeiros não se misturam.** A tabela `origem` (V23), de uma só linha que nunca muda, diz que tipo de pacote criou a base. Escreve-se no primeiro arranque; as Instalações de antes da V23 são normais. Está na base para ir também nas cópias. `nucleo.Origem` confere-a antes de migrar, e é por aí que passam os dois que migram:

- **o servidor** não arranca com uma base do outro tipo. A razão sai no fim dos registos, por um `FailureAnalyzer`, sem a pilha;
- **a ferramenta `repor`** acaba com a saída 12 e nada alterado, se a cópia ou a base que lá está forem do outro tipo. A que lá está também conta, porque o registo de séries da pasta de dados é o dela.

Uma base de antes da V23 que já tenha contas é verdadeira: um pacote de teste recusa-a antes de aplicar qualquer migração. Sem contas, passa por nova. Na `repor`, um pacote de teste também recusa, com a saída 12, uma base que não consiga ler; o normal continua, para se poder repor uma base estragada.

## Chaves e certificado da Instalação

São de `arranque`, na pasta de dados:

- **Chave da Instalação:** Ed25519. Prova quem é a Instalação; é a ela que a Licença se liga.
- **Certificado HTTPS:** outra chave, ECDSA P-256, em certificado próprio. É desta que se tira a impressão digital.
- A impressão digital fica em `impressao-digital.txt` e é escrita nos registos em cada arranque. Não é secreta: é o que o utilizador indica no Posto.

O `id` da Instalação não se guarda em lado nenhum: calcula-se da chave pública (ver `licenca-v1.md`). A mesma chave dá sempre o mesmo `id`, mesmo depois de perder ou repor a base de dados.

- **Sem ficheiro da chave** (instalação nova, ou base reposta noutra máquina): cria-se uma chave. O servidor arranca, a licença anterior passa a ser de outra Instalação e fica tudo em Leitura, com os documentos acessíveis. A licença nova pode começar na Revisão 1. Se a base veio de uma cópia, pode haver um Período provisório (em baixo).
- **Ficheiro presente mas ilegível ou corrompido:** nunca se substitui, porque isso invalidaria uma licença boa. O servidor não arranca e a mensagem diz que ficheiro é e o que fazer: repô-lo, ou mudar-lhe o nome para começar com outra identidade.

## Ficheiro da licença

O ficheiro grava-se dentro da transacção que regista a Revisão, e os dois podem divergir se o `COMMIT` falhar. Por isso, ao verificar o ficheiro guardado, uma Revisão válida que não esteja na base é acrescentada (`ON CONFLICT DO NOTHING`: a tabela recusa `UPDATE`).

## Período provisório

Num computador novo, com a cópia reposta, a Licença é da Instalação anterior e fica tudo em Leitura. Depois de decidir as séries, o administrador pode pedir 7 × 24 h de trabalho com os módulos e limites dela (ADR 0002, `iniciarPeriodoProvisorio`). As regras estão em `licenciamento.PeriodoProvisorio`.

- **De onde vem a Licença:** a ferramenta de restauro tira-a da cópia e grava-a em `licenca/anterior.lic`, sem lhe verificar a assinatura e sem tocar em `licenca.lic`. A que for desta Instalação não se guarda. Se falhar, a base fica reposta na mesma, a ferramenta di-lo e sai com 9; repete-se com `--so-documentos`. Este só guarda a maior Revisão da última Instalação anterior que a base conhece, com o mesmo resumo: outra cópia não tira a Licença a um período a decorrer. Se, com a mesma cópia e o problema resolvido, ele continuar a sair com 9 pela Licença (um relógio adiantado quando ela se aplicou troca a ordem das Instalações), repete-se o `repor` completo antes de trabalhar na base. Sem este ficheiro não há período, mas ele não garante que houve uma reposição: quem administra o computador pode pô-lo lá à mão.
- **O que se verifica:** tudo o que se verifica numa Licença, menos a Instalação. As regras 8 e 9 aplicam-se à Instalação anterior, e a base tem de conhecer alguma Revisão dela: uma maior do que a conhecida serve. Verifica-se em cada consulta, também a meio do período, e a causa de uma recusa fica nos registos.
- **Situação `PROVISORIA`:** calcula-se de `periodo_provisorio.iniciado_em`, e nunca se grava. Acaba ao fim de 7 × 24 h ou no fim da Tolerância dessa Licença, o que vier primeiro. O tempo é o maior entre o relógio e o último instante visto, também no início. Um relógio atrasado continua a impedir a emissão.
- **Uma vez por Instalação anterior e Revisão** (`PERIODO_PROVISORIO_JA_USADO`). `periodo_provisorio` só aceita acréscimos.
- **Termina** assim que se aplica uma Licença desta Instalação, e não volta, mesmo que ela expire ou o ficheiro se perca.
- **O titular** é o da Licença anterior enquanto não houver uma desta Instalação, também antes e depois do período.
- Iniciar e importar tomam a mesma tranca (`licenciamento:licenca`), antes da linha de `relogio`.

**Limites que ficam:**

- **Repor outra vez uma cópia de antes do período dá mais sete dias**, porque a marca de que se usou está na base que se troca. Exige administrar o servidor, perde tudo o que se gravou desde a cópia, obriga a encerrar as séries outra vez e, com o relógio certo, não passa do fim da Tolerância. **Com o relógio atrasado passa**: o último instante visto também está na base e recua com ela. Aceite para o piloto; fecha-se na fase 3. Também se consegue com a mesma cópia em vários computadores. O ADR aceita uma cópia indevida durante uma semana, não várias; `PeriodoProvisorioTest` prova o que acontece hoje.
- Se o servidor antigo continuar a trabalhar, há dois a emitir. Os números não se repetem: o novo abre séries com outro nome.
- Um desbloqueio que ponha o último instante visto antes do início suspende o período até se voltar a esse instante. Só o fazemos nós.
- Uma Revisão nova do computador antigo, posta à mão em `anterior.lic`, dá outro período: é outra Revisão, assinada por nós.
- Uma cópia feita durante o período não leva a Licença, porque a desta Instalação ainda não existe: reposta num terceiro computador, não dá período.

## Núcleo e módulos vendidos

O que o Núcleo publica está no pacote `mz.gestpro.nucleo`; as implementações ficam em `nucleo.cadastros`, `nucleo.series` e `nucleo.contabilidade`. Cada módulo tem os seus controladores, que recebem o utilizador do atributo `UtilizadorAutenticado.ATRIBUTO`.

| Interface | Para quê |
| --- | --- |
| `Empresas` | Quem emite: nome e NUIT do titular da Licença, resto da tabela `empresa` |
| `Clientes`, `Produtos`, `TaxasDeIva` | Verificar o que uma fatura refere. `Produtos.obter(ids, data)` dá a taxa desse dia, que é nula se a categoria não a tiver |
| `Series` | Numerar sem falhas |
| `NaturezaDaBase` | Se a base é de ensaio, fixá-lo sem abrir nenhuma série (o papel), e a marca para os talões e os PDF |
| `Lancamentos` | Gravar um lançamento equilibrado e conferir os de um tipo de documento |
| `Maputo` | O dia civil dos documentos |
| `Talao`, `Formatos` | Compor um papel em ESC/POS para a impressora do Posto, e escrever números e datas como no PDF |
| `DocumentosComIva` | A Faturação implementa-a: o Núcleo pergunta-lhe que documentos têm uma taxa que a tabela não tem em vigor na data deles, e a base e o IVA de um mês por taxa. Calcula-se sempre, nunca se grava |
| `HoraDoServidor` | A hora pelo maior entre o relógio e o último instante visto, e se o relógio recuou. Implementa-a o licenciamento |
| `Fornecedores`, `ContasAPagar` | Só a assinatura: ainda ninguém as implementa. Ver `compras.md` |

**Importar taxas fora das horas de venda.** As emissões esperam enquanto a importação conta os documentos afectados, porque a contagem percorre todas as linhas de facturas e notas de débito. Medido com 1,3 milhões de linhas: 0,5 a 0,7 s, e 2,9 s à primeira.

Uma nota de débito cancelada e uma factura já toda creditada continuam na lista dos afectados, porque foram emitidas assim.

O que os módulos vendidos publicam: `inventario.Stock` e `inventario.Armazens`; `caixa.Caixas`, e `caixa.AoTerminarCaixa`, que o POS implementa; `faturacao.Vendas`, para o POS, e `faturacao.PagamentosDaVenda`, que o POS implementa para o talão mostrar os meios e o troco. A Faturação vende-se sem o Caixa: mexe no dinheiro por `nucleo.Gaveta`, que o Caixa implementa, e implementa `nucleo.DividaDeClientes`. O armazém de cada Terminal POS é do POS, porque o Caixa não depende do Inventário. O Inventário implementa `contratos.ArmazensActivos`.

**Ordem das trancas em toda a aplicação.** Salta-se o que não se usa, nunca se volta atrás:

1. numa importação, `importacao:` com o tipo de ficheiro; depois `pg_advisory_xact_lock` pelo `id` do documento que o Posto escolheu (`venda:`, depois `fatura:`, depois `nota:`, depois `recebimento:`; `movimento:` nos movimentos de stock; no Caixa, `caixa:` ao abrir e `movimento-caixa:` numa sangria ou reforço; em Compras e nas contas a pagar, as de `compras.md`). Quem mexe numa nota de crédito tranca primeiro a fatura dela;
2. a venda, para anular ou devolver; depois o cliente, e `nucleo:taxas`, partilhada por quem emite e tomada antes de ler as taxas. Só a importação de um pacote a toma exclusiva, e não prende mais nenhuma. Quem devolve no POS não lê taxas, mas toma-a na mesma. **Por fim, o mês** em que se vai lançar, com `Lancamentos.exigirPeriodoAberto`: `periodos:passados`, só para um mês que já passou, e `periodo:AAAA-MM`, ambas partilhadas, do mês mais antigo para o mais recente (`periodos.md`). Sem isto `registar` e `estornar` falham;
3. a sessão POS e só depois a sessão de caixa;
4. a linha da contagem, se houver uma, depois os produtos (`FOR SHARE`, para nenhum deixar de controlar stock a meio), e por fim os saldos de stock, todos de uma vez, com `ORDER BY` do SQL: `UUID.compareTo` do Java ordena de outra forma, e `ON CONFLICT DO NOTHING` não tranca;
5. a natureza da base e as séries. Primeiro a tabela `serie_documento` (`ROW EXCLUSIVE`, que quem emite partilha), depois a linha de `natureza`, só na primeira vez, e por fim a linha de cada série: `VENDA`, `NOTA_CREDITO`, `NOTA_DEBITO`, `FATURA` ou `FATURA_RECIBO`; em Compras, uma só das cinco; uma factura de contingência tranca aqui `faturacao:contingencia` (consultiva), depois a tabela `serie_documento` (`ROW SHARE`) e fixa a natureza, em vez de uma série;
6. os diários: `VD`, `CP`, `CX`, `BN`. `OP` é do apuramento do IVA, e nunca se toma com outro.

**Ninguém fixa a natureza sem ter tomado antes a tabela, nem com uma série presa.** Na primeira emissão de uma base, quem a fixa segura-a até ao `COMMIT`, e as outras emissões e papéis esperam aí, ainda sem nenhuma série nem diário: por isso a primeira pode pedir outra série, ou um diário, sem impasse. Depois de fixada só se lê, e ninguém espera. Quem decide as séries toma a tabela em `EXCLUSIVE` e só depois a natureza: espera na tabela por quem está a emitir, e quem chega a seguir espera na tabela por ele. O papel também a toma, em `ROW SHARE` (`NaturezaDaBase.fixar` fá-lo), embora não numere: ao gravar a factura, a chave estrangeira pede-a mesmo sem série, e pedi-la só depois da natureza dava um impasse com `ENCERRAR`. Depois de fixar não pede nenhuma série, e os recebimentos dele só vão aos diários. Provas: `PrimeiraEmissaoAoMesmoTempoTest` e `BaseDeEnsaioTest`.

Quem apura, estorna, declara, fecha ou reabre um mês toma só as duas do nível 2, exclusivas, e depois `OP`. Como elas se tomam antes do caixa, do stock e das séries, ninguém fica à espera de um fecho com um deles preso.

**Identidade:** papel ADMIN (`Contas.trancar`), conta, `api:limite-de-postos`, código de Emparelhamento, Posto, sessões. Salta-se o que não se usa. `gerarCodigo` tranca a conta do autor antes de apagar o código anterior. As sessões expiradas apagam-se com `SKIP LOCKED`.

`ligarTerminalAoPosto` tranca `terminal-e-posto` (consultiva) e depois os Terminais. Uma sangria e um reforço lêem o Posto do Terminal sem o trancar. O POS chama `caixa.Caixas.exigirNoPosto(terminal, posto)` antes de abrir sessão ou vender, depois de ver se o pedido é repetido. Todo o dinheiro da Faturação entra e sai pela `Gaveta`, que recebe o Posto do pedido e recusa o caixa de outro.

**Notas de crédito e stock:** uma nota de crédito da Faturação não mexe em stock; só devolver ou anular no POS o repõe. Anular é creditar tudo o que resta, por isso espera que não haja notas por liquidar: uma que se cancelasse depois deixava unidades facturadas numa venda já anulada. Anular um recebimento lê, com a fatura trancada, o que já se devolveu por notas de crédito.

**Recebimento que nunca foi cobrado** (`naoCobrado`, só cheque e transferência). O em aberto é sempre total − recebido − abatido, e o que se devolveu não entra nessa conta: por isso basta anular. Exemplo: 116,00 pagos por cheque, nota de 58,00 devolvida em dinheiro, e o cheque volta. Ficam 116,00 em aberto: 58,00 da mercadoria com que o cliente ficou e 58,00 que recebeu sem ter pago. Não é preciso outro documento, e uma nota pelo resto abate 58,00 e deixa por cobrar os 58,00 que saíram do caixa. A recusa mantém-se para o que entrou mesmo antes. Um recebimento lançado depois por engano anula-se, se só se voltar ao ponto em que o não cobrado deixou a factura (`ficou_recebido`, `ficou_devolvido`) e não se tiver devolvido mais nada desde então. Se houver um engano de antes, anula-se esse primeiro e só depois se regista o não cobrado: pela ordem contrária é recusado. O Consumidor Final continua a recusar-se (`CLIENTE_TECNICO`): um cheque dele sem cobertura cobra-se fora do GestPro.

A abertura do caixa tranca o Terminal POS e só depois a série `SESSAO_CAIXA`. O fecho do caixa chama `AoTerminarCaixa` antes de trancar a sua linha, e relê o estado depois. Quem vai tirar dinheiro usa `exigirAbertaComSaldo` desde o início.

**Ordem das trancas numa emissão:** `pg_advisory_xact_lock` pelo `id` da fatura, as taxas, o mês, a série, o diário. A primeira faz com que dois pedidos iguais ao mesmo tempo dêem uma só fatura: o segundo espera e encontra-a. Todas as verificações se fazem antes de pedir o número. Quem trancar por outra ordem arrisca um impasse entre duas emissões.

**Uma fatura não sofre `UPDATE`**, nem durante a emissão: o id nasce no Posto, o lançamento grava-se antes dela e o PDF tem tabela própria.

**PDF de uma fatura:** confere-se o hash da fatura e gera-se em memória, fora de qualquer transacção para não prender uma ligação; depois insere-se a linha em `fatura_pdf` com `ON CONFLICT DO NOTHING`, e só quem a inseriu grava o ficheiro, antes do `COMMIT`. Quem não inseriu lê o que ficou. De outro modo, dois pedidos simultâneos deixavam o SHA-256 de um com o ficheiro do outro, sem conserto possível.

**Impressões e «2.ª via»** (Faturação: `impressao` e `impressao_resultado`, só acréscimos). Um documento leva a marca se já houve alguma impressão dele, em talão ou em PDF, que não se saiba ter falhado: sem resultado, conta. A marca decide-se com `impressao:` e o id do documento trancado (`pg_advisory_xact_lock`), e nessa transacção não se pede outra tranca. O `id` é do Posto; repetir o pedido devolve os mesmos octetos, até se dizer o resultado. A partir daí é recusado: senão, dizia-se que falhou, imprimia-se outra sem marca e voltava-se a pedir a primeira.

- **O talão é o documento fiscal**, com tudo o que o PDF leva de obrigatório e o mesmo hash. Compõe-se em cada pedido a partir do documento já conferido, e não se guarda. O que mudar no texto do talão muda também as segundas vias dos documentos antigos.
- **O PDF regista a entrega**, porque quem o tem imprime-o sem nós sabermos. Por isso os três `GET …/pdf` são `MANUTENCAO`. Só se regista depois de o ficheiro estar conferido; a marca escreve-se numa cópia em memória, e o ficheiro e o SHA-256 não mudam. Um PDF entregue conta sempre: não aceita `FALHOU`, e um pedido repetido por falha de rede sai marcado. O ponto único recusa um HEAD a tudo o que não seja `CONSULTA`, porque o Spring o atende com o método do GET. Os PDF entregues antes da V19 não estão no registo, e a primeira entrega depois dela sai sem marca: não há instalações com dados a manter, por isso não se inventaram linhas para eles.
- **A gaveta** abre só na primeira via de uma venda com numerário, e só se o talão for pedido no Posto a que o Terminal dessa venda está hoje ligado: noutro, abria a gaveta errada (`Gaveta.recebeuNaVenda`, que é uma leitura e responde também com o Caixa em Leitura). O que mexe em numerário sem talão de venda traz o impulso em `abrirGaveta`, na própria resposta: sangria, reforço, devolução e anulação no POS, recebimento de uma factura ou nota de débito e a anulação dele, registo de uma factura de contingência com numerário, liquidação de uma nota de crédito que devolveu numerário. Vem também ao repetir, mas só com o caixa ainda aberto e no Posto do Terminal dele (`Gaveta.impulso`, a única regra); a anulação do recebimento e a liquidação recusam-se ao repetir, por isso só o trazem uma vez. Excepção: repetir com o mesmo `id` o pedido de um talão de primeira via devolve os mesmos octetos, com a gaveta, mesmo que o caixa tenha fechado entretanto (se entre os dois pedidos se ligar o Terminal a outro Posto, o impulso deixa de ir). É o Posto que o manda à impressora.
- **Os meios de pagamento** saem no talão como no gespro: o que o cliente entregou, o troco, e «A crédito» o que ficou por pagar ao emitir (não é a dívida de hoje, que uma 2.ª via não sabe). O PDF tem só «Recebido», que é o líquido. Numa venda paga em parte a crédito, esse valor não está escrito no talão: é a soma dos «Recebido» menos o troco. É a única diferença de valores entre os dois.
- **O resultado** só o diz o Posto que pediu a impressão.
- **«Não saiu» não chega para dizer `FALHOU`:** sem confirmação, o talão pode sair mais tarde (ficou na fila do sistema, ou a impressora de rede espera por papel ou pela tampa fechada), e a cópia seguinte seria um segundo original. O Posto pede a certeza (trabalho apagado da fila; na rede, que não vai sair): só então diz `FALHOU`; na dúvida diz `SEM_CONFIRMACAO`, e a cópia seguinte sai com «2.ª via». O `FALHOU` que o Posto diz sozinho quando nada foi enviado mantém-se.
- **O resumo de caixa** só existe depois de o caixa terminar: a contagem é cega.
- `Talao` só deixa passar o que a página de código tem, e nunca um carácter de controlo: um nome não dá ordens à impressora. Todos os comandos ESC/POS se escrevem ali.
- Os talões de referência estão em `servidor/src/test/resources/taloes`, em octetos e em texto. Para os mudar, `GRAVAR_TALOES=1 ./gradlew test --tests '*TaloesDeReferenciaTest'`, e revê-se a diferença dos `.txt`.

**O que a verificação de integridade não apanha**, se alguém desligar os triggers: num recebimento, a data, o meio, a conta bancária, a sessão, as observações e o autor; numa anulação, num cancelamento ou numa liquidação, o motivo, a data, o meio, a conta, a sessão, o autor, o «não cobrado» e o ponto em que ele deixou a factura; a compensação de uma nota de crédito apagada quando era a única liquidação dela, porque não tem lançamento: a nota volta a aparecer por liquidar e a dívida da fatura reaparece; no lançamento, tudo menos a ligação ao documento, o número citado no histórico, o total e o equilíbrio; nos PDF, trocar o SHA-256 e o ficheiro ao mesmo tempo. Também não apanha quem refaça tudo de modo coerente, porque nenhum dos hashes tem chave: recalcular os dois hashes de um documento e dos seguintes, apagar o último com o seu lançamento e recuar a série, ou apagar um recebimento, uma anulação ou um cancelamento com o seu lançamento. Nem quem apague um documento com o seu lançamento e o dê por perdido, com uma lacuna **e** um restauro decidido pela mesma pessoa no mesmo instante; uma lacuna sem essa decisão, ou por cima de um documento que existe, dá `LACUNA_NAO_BATE`. As séries sem hash, e as lacunas delas, não se verificam.

**Períodos:** o mês de um lançamento está em `lancamento.periodo`. Se ainda os aceita calcula-se, e as regras estão em `periodos.md`.

## Facturas de contingência

**PROVISÓRIO** até à resposta à questão C7. Numa paragem a loja passa facturas em papel; depois registam-se com o número e a data do papel. As regras estão todas em `faturacao.Contingencia`.

- São linhas de `fatura` **sem série**: é isso que as distingue. O `tipo` é `FATURA`, e por isso contam sem mais código na dívida, no crédito utilizado, na conta-corrente, no histórico, nos documentos do mês e nas taxas, e recebem-se e corrigem-se como as outras. Quem ler `fatura.serie` tem de contar com ela vazia, e nunca a juntar a `serie_documento` com um `JOIN` interno.
- Não gastam números nossos, não passam pela regra das datas crescentes e não entram no Registo externo: registam-se mesmo com as séries por decidir. A operação é `ESCRITA`, e não `EMISSAO`: um relógio recuado não a impede.
- O número é único entre todas as facturas, em maiúsculas e sem espaços a mais, e nunca tem a forma dos nossos, nem dos de ensaio (`ENS-FAT/2027/000002`). A base repete a regra (`CHECK contingencia`).
- Têm a sua cadeia de hashes, com a ordem do registo em `sequencia`. A verificação de integridade percorre-a; uma que falte a meio aparece como `CONTINGENCIA/0/000003`.
- Vale o total do papel. Até 0,01 de diferença por linha acerta-se no IVA da linha com mais IVA; acima disso, `TOTAL_DIFERENTE_DO_PAPEL`.
- Não têm PDF nem talão nosso (`FATURA_SEM_PDF`): o documento é o papel, e outro seria um segundo original. As notas de crédito e de débito sobre elas são nossas e têm.
- Não mexem em stock. A saída regista-se à parte.
- O pedido pode trazer os recebimentos, com as regras dos outros, e fica tudo ou nada. Com cliente são opcionais e podem ser parciais. O **Consumidor Final** nunca fica a dever: a soma tem de ser o total do papel (`PAGAMENTOS_NAO_BATEM_TOTAL`), e um recebimento de uma factura dele não se anula (`CLIENTE_TECNICO`); o que ele pagou volta por uma nota de crédito. Uma nota de débito já o recusava com o mesmo código.
- Com recebimentos exige-se também `faturacao:fatura:pagar`, além da permissão de cada meio, e recusa-se com `SEM_PERMISSAO` antes de gravar seja o que for. Sem eles basta a da contingência.
- O lançamento da factura leva a data do papel; o do recebimento, a de hoje, e o numerário entra na sessão de caixa aberta agora, não na do dia do papel. `recebidoEm` tem por isso de ser de hoje.
- As trancas dos recebimentos (`recebimento:` e a sessão de caixa) tomam-se antes de gravar a factura, e antes delas o mês do papel e o de hoje, para a ordem ser a de cima, e o dinheiro regista-se antes dos outros meios: `CX` antes de `BN`.
- Os recebimentos do mesmo pedido ficam com `registado_em` igual a `emitida_em` da factura. É assim que uma repetição se distingue de um pedido diferente, e dos recebimentos feitos depois.

**O relógio.** A data do papel compara-se com o dia de Maputo do relógio do servidor. Adiantado, deixa passar uma data que ainda não chegou, se quem regista se enganar; adiantado ou não, um papel com a data certa entra com a data certa. Recuado, recusa como futuro um papel de um dia a que ele ainda não chegou: acerta-se o relógio e repete-se.

**Limites que ficam:**

- Um papel mal transcrito não se altera nem se anula: corrige-se com uma nota, e o número fica gasto.
- Dois números só parecidos (`A/12` e `A 12`) são dois papéis.
- As que se registarem depois da última cópia perdem-se num restauro, e o Registo externo não o detecta, porque não as conhece. A ferramenta lembra sempre, sem saber se as houve, que se registam outra vez a partir do papel.
- Se alguém com os triggers desligados apagar a última com o lançamento dela, a verificação não dá por isso: não há contador que diga quantas eram.
- Um pacote de taxas que chegue tarde muda a taxa de dias passados. Um papel desses dias, registado depois do pacote, já só aceita a taxa nova: com a antiga dá `TAXA_IVA_SEM_VIGENCIA`; com a nova, as linhas não somam o total do papel e dá `TOTAL_DIFERENTE_DO_PAPEL`. Por agora não há como o registar. Os que já estavam registados ficam como estão e aparecem nos documentos afectados.
- A tabela de taxas começa em 2023-01-01: um papel anterior a isso não se regista.

## Séries

Cada tipo diz em `Series.Tipo` o que se lhe aplica. Acrescentar um tipo obriga a uma migração que o junte ao CHECK de `serie_documento`, antes de se poder encerrar.

| | Cadeia de hashes | Datas crescentes | Pode nascer no ano anterior |
| --- | --- | --- | --- |
| `FATURA`, `FATURA_RECIBO`, `NOTA_CREDITO`, `NOTA_DEBITO` | sim | sim | não |
| `VENDA`, `SESSAO_CAIXA`, `CONTAGEM_STOCK` | não | sim | não |
| `REQUISICAO_COMPRA`, `COTACAO_RFQ`, `PEDIDO_COMPRA`, `CONTA_PAGAR`, `PAGAMENTO` | não | não | sim **[R]** |

- Sem datas crescentes, `ultima_data` guarda a maior das datas, e a data mínima de um `ENCERRAR` não conta: a factura de um fornecedor chega atrasada.
- Uma série nasce na primeira vez que se numera nesse ano. O ano anterior só para os cinco de Compras. **[R]** É recomendação nossa, ainda por confirmar (`compras.md`, 10, n.º 15).

**Séries de ensaio.** Uma base de ensaio, com uma Licença `DEMONSTRACAO`, abre **todos** os tipos com `ENS-` antes do prefixo: `ENS-FAT/2027/000001`. A marca é da base e vale também para os tipos que uma versão posterior traga.

- A tabela `natureza` (V26) guarda essa marca e só aceita acréscimos; `false` nas bases que já tinham alguma série (V26) ou só papéis, ou que as abriram entre a V26 e a V32 (V33). O Registo externo lê e grava `ENS-FAT/2027` e `ENS-FAT-7F3K/2027`. Uma factura em papel com um número dessa forma recusa-se, e a verificação de integridade reconhece-o no histórico. `ENS` não pode ser prefixo de nenhum tipo.
- Quem escreve em `natureza` é quem abre a primeira série da base, seja a primeira emissão ou `ENCERRAR`, pelo tipo da Licença (`contratos.TipoDaLicenca`): a desta Instalação, mesmo expirada; sem ela, a que veio na cópia reposta, mesmo que o Período provisório não tenha começado.
- Depois de fixada, emitir ou encerrar com uma Licença da outra natureza recusa-se com `NATUREZA_DIFERENTE`. Consultar, exportar e importar a Licença continuam. Uma série que não condiga com a base nunca dá número, venha de onde vier e seja qual for a Licença, com a mesma recusa.
- `ENCERRAR` sem nenhuma das duas Licenças, numa base sem linha em `natureza`, recusa-se com `LICENCA_EM_FALTA`: abria séries sem se saber de que natureza. Importa-se a Licença primeiro, o que nunca depende das séries. Se o Registo externo tiver séries **abertas que já deram números**, vale a natureza delas, pelo `ENS-` do nome, e não a da Licença: já saíram números assim. As encerradas não contam: um computador que foi de ensaio guarda-as no Registo, e uma base normal ficava de ensaio para sempre. As que nunca deram números também não: `ENCERRAR` abre-as de todos os tipos, e uma base que nunca emitiu ficava presa a elas. Sem nenhuma, ou se as houver das duas naturezas, decide a Licença. **Não prende nenhuma reposição com documentos**: uma base com séries ou facturas tem sempre linha, posta pela primeira série ou pela migração que corre ao repor, e com linha não se pergunta à Licença. Só apanha uma base que nunca numerou nem registou nada. Provas: repor uma base normal com séries num computador novo, sem Licença nenhuma, e encerrar; o mesmo numa de antes da V26; uma base vazia, recusada antes da Licença e aceite depois; e uma base vazia com um Registo que tem séries `ENS-` encerradas e normais abertas com números, que fica normal, e o contrário. `RegistoDeSeries` não pode pedir `TipoDaLicenca`: `PeriodoProvisorio` já depende dele, e fazia um ciclo.
- `CONTINUAR` recusa-se com `NATUREZA_DIFERENTE` se o Registo tiver alguma série aberta da natureza contrária à que a base tem ou vai ter, mesmo que nunca tenha dado números: trazia-a. `consultarRegistoDeSeries` di-lo antes, em `soEncerrar` (`OUTRA_NATUREZA`). A saída é `ENCERRAR`, que traz as contrárias já encerradas e abre novas da natureza da base. Se ainda não se souber de que natureza ela é e houver séries abertas por trazer, `CONTINUAR` recusa-se com `LICENCA_EM_FALTA`.
- **Do ensaio ao trabalho a sério** só se passa com outra Instalação: base e pasta de dados novas, neste computador ou noutro. A pasta nova cria outra chave e outro identificador, e por isso é precisa outra Licença. Uma base nova na mesma pasta volta a ficar de ensaio, seja qual for a Licença, pelas séries `ENS-` abertas e com números que o Registo guarda; só se ele não tiver nenhuma assim é que decide a Licença. Uma pasta nova com a base antiga também não serve: a marca está na base. Uma cópia do ensaio traz a marca com ela.
- Depois de `ENCERRAR`, os quatro caracteres ficam no fim: `ENS-FAT-7F3K/2027`. Herdam-se só eles; `ENS-` vem da base, nunca de outra série.
- Um programa anterior à V26 não lê um registo com `ENS-`. Não se repõe uma cópia de ensaio com ele.
- Registar uma factura em papel (contingência) numa base que ainda não abriu nenhuma série também fixa a natureza, pela mesma regra, e com a Licença da outra recusa-se também com `NATUREZA_DIFERENTE`. Esse caminho não passa por `Series.numerar`: chama `NaturezaDaBase.fixar`.
- O número mais comprido cabe: `ENS-FAT-7F3K/2027/000001`, e mesmo com os dez algarismos a que `proximo_numero` pode chegar, sai inteiro e numa só linha no PDF e nos talões de 32, 42 e 48 colunas, também quando uma nota o refere (`NumeroMaisCompridoTest`). No CSV não há limite.

### Marca de ensaio

Um documento que saia sem ela não se corrige: o PDF guarda-se para sempre com o seu SHA-256, e o papel já está na mão do cliente. Por isso **quem escreve em `natureza`, o `ENS-` e esta marca entram na mesma versão**, e com uma anterior não se emite nada numa Instalação de um cliente com uma Licença `DEMONSTRACAO`. Na mesma versão vai também a V33, que grava `false` nas bases sem linha em `natureza` que já tenham alguma série ou alguma factura, mesmo que só em papel: a V26 olhou só às séries.

Texto, sempre igual: **SEM VALOR FISCAL: DOCUMENTO DE ENSAIO**.

**Basta a marca da base; o documento não ganha coluna.** `natureza` tem uma só linha, não se muda nem se apaga, e fixa-se na transacção da primeira série: numa base nunca há documentos das duas naturezas. Além disso, cada documento que numeramos já a leva no próprio número, e o número entra no hash. Uma coluna por documento só criava a hipótese de as duas não concordarem. O que tem de ficar gravado com a marca é o **PDF guardado**.

| Onde | Como | Decide-se por |
| --- | --- | --- |
| PDF de factura e de notas, com série | Desenhada ao gerar, e por isso **dentro do ficheiro guardado**: em todas as folhas, na margem de cima, à esquerda, e no título do ficheiro | tem série, e o número começa por `ENS-` |
| Talão fiscal | Em destaque e centrada, antes de tudo o resto, e repetida no fim, antes do corte **[R]** | tem série, e o número começa por `ENS-` |
| Resumo de caixa | Como no talão, só no topo **[R]** | `natureza` |
| CSV dos documentos do mês | Última coluna, `marca`, em todas as linhas **[R]**: ver `exportacao.md` | `natureza` |
| CSV do mapa do IVA | Última coluna, `marca`, em todas as linhas, também nas dos totais e dos avisos | `natureza` |
| Exportação integral | Uma linha no `LEIA-ME.txt`; `dados/series-natureza.csv` já vai, e os PDF já levam a marca | `natureza` |
| Ecrã | Uma faixa fixa em todos os ecrãs, também antes da sessão | `GET /saude`, campo `ensaio` |

- **Não é como a marca do pacote de teste.** Essa põe-se só na cópia que se entrega, e o ficheiro guardado fica limpo. A de ensaio, se fosse assim, faltava na exportação e nas cópias de segurança, que levam o ficheiro guardado.
- **Podem aparecer as três** no mesmo PDF. `Papel.marcar` escreve «PACOTE DE TESTE, SEM VALOR FISCAL» e «2.ª via» na mesma margem: com um documento de ensaio, essas ficam à direita, só na largura que a de ensaio deixa, para nunca se sobreporem.
- **No talão vai em duas linhas**, «SEM VALOR FISCAL:» e «DOCUMENTO DE ENSAIO»: tem 37 caracteres, e há papel de 32 colunas.
- Nos documentos decide-se pelo número, para quem os compõe não precisar da base e para um PDF gerado anos depois sair igual. **Numa factura sem série nunca se decide pelo número:** é o do papel, e pode começar por `ENS-` (`ENS-123` aceita-se; só se recusa a forma inteira dos nossos). Não tem PDF nem talão nosso; no CSV e onde mais aparecer, vale a marca da base. Uma nota que a refira tem número próprio, e decide-se por esse.
- **Vale para tudo o que se acrescentar**: um papel ou ficheiro novo que mostre valores ou documentos (pedidos de compra, um balancete em ficheiro) leva a marca numa base de ensaio. Quem o cria trata disso e prova-o.

**Onde o cliente lê.** `GET /saude` traz `ensaio`, e já se pedia antes da sessão e de tempos a tempos, como a faixa do pacote de teste. É `true` se `natureza` o disser; sem linha em `natureza`, sem séries e sem facturas, conforme as séries abertas do Registo externo que já deram números e, sem elas, o tipo da Licença, pela mesma regra (se o Registo não se conseguir ler, só a Licença); `false` em todos os outros casos. Sem base de dados não vem, e o cliente mantém o que mostrava. Não diz nada do cliente nem da Licença. Um Posto antigo ignora o campo e não mostra a faixa, e por isso esta versão tem de subir a menor (`x.y`), que já o obriga a actualizar-se.

Provas: as três marcas juntas no PDF, legíveis e em todas as folhas; o SHA-256 do ficheiro guardado é o do ficheiro marcado, e é esse que vai na exportação e na cópia; factura, factura-recibo, as duas notas, talão nas três larguras e resumo de caixa; numa base normal nenhum octeto muda (`TaloesDeReferenciaTest` e os PDF de referência ficam como estão); `ensaio` antes e depois da primeira série, com e sem Licença.

## Registo externo de séries

Um número que saiu para um cliente nunca volta a ser dado a outro documento, mesmo depois de repor uma cópia. `series/registo.json`, na pasta de dados e fora da base, guarda a história a que pertence e, por série (`FAT/2027`), o último número, a data, os dois hashes e se está encerrada. As facturas de contingência não têm série e ficam de fora. Entram **todas** as séries, também as que não têm hash: o número da venda sai no talão, o de um pedido de compra vai para o fornecedor, e uma regra sem excepções não deixa esquecer a série seguinte. Nas que não têm hash só se compara o número.

**Ordem: COMMIT, registo, resposta.** Antes do COMMIT não pode ser: um COMMIT que falhasse deixava o registo à frente, igual a uma base que recuou. Daqui saem duas garantias: tudo o que chegou a uma resposta está no registo, e numa Instalação sã o registo nunca está à frente da base.

**A história.** Um identificador ao acaso, na base (`registo_externo`, vale a última linha) e no ficheiro. Se forem diferentes, o registo é de outra história e não prova nada, por mais certos que os números pareçam: `REGISTO_DIVERGENTE`, só `ENCERRAR`. É o caso de um computador novo que já arrancou uma vez antes de se repor a cópia, e o de uma cópia anterior a um `ENCERRAR` sem prova. Nasce outra ao criar o registo do zero e ao encerrar sem prova; `CONTINUAR`, e encerrar com prova, mantêm-na. A ordem das duas gravações:

- Ao criar, primeiro o ficheiro e depois o COMMIT. Um corte entre os dois deixa um ficheiro igual à base, que ainda não tem história: ela fica com a dele, sem pedir decisão. Se não for igual, é de outra.
- Ao encerrar, primeiro o COMMIT e depois o ficheiro. Um corte deixa-os diferentes, e é preciso repetir a decisão.

**Um registo antigo.** Para dar um número, o anterior já tinha de estar no registo; por isso, numa base sã, falta-lhe no máximo o último de cada série. Uma série aberta da base à frente por mais de um (a que o registo não conhece conta como zero), ou por um quando outra recuou ou há um restauro por decidir, é `REGISTO_DIVERGENTE`. Daqui vem uma regra para quem numera: **uma transacção só numera uma vez em cada série** (`IllegalStateException`).

- `Series.numerar`, com a série trancada, compara **todas** as séries e recusa com `SERIES_POR_CONFIRMAR` se não baterem certo. Se o registo só estiver atrasado, avança-o; se não conseguir, ou houver menos de 200 MB livres, `REGISTO_DE_SERIES_INDISPONIVEL`, sem gastar número.
- Depois do COMMIT, se o registo não se gravar, a resposta é o mesmo 503 com `emitido` nos detalhes (que trazem sempre `falha`: `leitura` ou `gravacao`). Repetir o pedido acerta-o e devolve o documento: por isso o ponto único confirma o registo no fim de toda a operação `EMISSAO`, mesmo que não numere. Uma operação de outra classe que, repetida, devolva o que já numerou chama `RegistoExterno.confirmarNoFim` nesse ramo (`abrirCaixa`).
- Quem entregar ou imprimir um documento chama antes `Series.exigirNoRegisto`. Só o último número da série se confere: os outros já tinham de estar no registo quando se deu o seguinte. A série estar encerrada não chega: se a decisão não tiver chegado ao registo, uma cópia de antes dela ainda bate certo com ele e volta a dar esse número. Quem emitir documentos encadeados chama `Series.selar` com os hashes e implementa `nucleo.HashesDosDocumentos`.
- **Um erro de leitura não é um registo em falta.** Dá `REGISTO_DE_SERIES_INDISPONIVEL`, também ao decidir, não grava nada em `restauro`, e se foi no arranque tenta-se outra vez em cada pedido. Em falta é só o ficheiro que não existe, ou que se leu e não vale: JSON estragado, outra versão, outra Instalação, sem história, uma série com números e sem data, ou uma série encadeada, aberta e com números, sem os dois hashes.
- **Se o erro de leitura não passar:** primeiro, a permissão. A conta do serviço tem de ser a dona de `series/registo.json` e de `series/mostrado.json`, se houver, e de os poder ler; num disco com erros, tratar do disco. Não é preciso reiniciar: o pedido seguinte volta a tentar. Só em último caso se **move** o ficheiro para fora da pasta de dados, com o servidor parado. Sem `registo.json` passa a haver um registo em falta, que só se resolve encerrando as séries. **No lugar de `mostrado.json` põe-se sempre um ficheiro vazio**, da mesma conta: obriga a encerrar. Sem ele era como se o destino nada tivesse mostrado, e podia repetir-se um número. Nenhum dos dois se apaga, porque são a prova; se depois se conseguir ler, e ainda não se tiver decidido, volta para o lugar e pode-se continuar.
- Enquanto o primeiro registo não se conseguir criar, nada se numera, mas os PDF entregam-se: os documentos que há são de antes dele.
- O arranque acerta o registo, ou grava em `restauro` o que descobriu. Só o cria a partir da base na primeira execução (sem história, sem ficheiro e sem restauro por decidir).

**Concorrência:** comparar e gravar é um de cada vez, com um monitor do Java que se pede depois da tranca da série e se larga antes de continuar. Lê-se primeiro o ficheiro e só depois a base, com a ligação que o pedido já tem. Lá dentro não se espera por trancas da base nem por outra ligação. O que a própria transacção numerou não vai para o ficheiro antes do COMMIT. `decidirSeries` tranca a tabela `serie_documento` (`EXCLUSIVE`) antes de tudo o resto.

**Decidir** (`decidirSeries`): `CONTINUAR` traz do registo o que a base perdeu, com os números em `serie_lacuna`; `ENCERRAR` fecha as séries abertas e abre outras com quatro caracteres ao acaso no nome (`FAT-7F3K/2027`), do último ano conhecido (na base ou no registo, só das séries da natureza da base) ao seguinte ao de hoje, ou a partir do ano de hoje se for menor. A data mínima é o dia da decisão; nos anos anteriores ao de hoje, o último dia que se conhece dessa série; uma série que não deu números não conta para isto, e uma da natureza contrária também não: veio do registo, de outra base que houve neste computador, e as datas de um ensaio feito com o relógio adiantado deixavam a base meses sem emitir, sem que encerrar outra vez a soltasse. Se se encerrou com o relógio adiantado, as séries novas só aceitavam datas daí a meses: enquanto uma aberta, sem números, tiver a data mínima depois de hoje, `ENCERRAR` aceita-se outra vez, sem nada por decidir. Só conta se encerrar a soltar: **se se emitiu com o relógio adiantado, esse tipo de documento só volta a emitir nesse ano a partir da data do último**, porque uma série não aceita datas anteriores às dos documentos que já há, e encerrar não muda isso. Os outros tipos soltam-se à primeira. `consultarRegistoDeSeries` diz em `soEncerrar` quando é a única decisão que se aceita, e porquê: também neste caso, que não aparece em `situacao`. A lacuna guarda os hashes do último número perdido, porque o documento seguinte se encadeou nele. A verificação de integridade mostra as lacunas em `perdidos`, e não como falhas.

**Nenhum prefixo simples nasce depois de se encerrar.** Uma série nova herda os quatro caracteres da última série aberta do mesmo tipo (a do maior ano); se não houver nenhuma desse tipo, os de qualquer série aberta que os tenha; e só leva o prefixo simples se nenhuma os tiver. Como `ENCERRAR` fecha todas e abre de todos os tipos, qualquer ano que nasça depois leva os quatro caracteres, para sempre. A segunda regra é para os tipos que uma versão posterior traga: quem encerrou com a anterior não os conhecia, e sem ela repetia-se um número. A regra não depende do relógio, que pode estar errado ao decidir, nem de a cópia conhecer o ano em que se emitiu.

**Duas histórias.** `REGISTO_DIVERGENTE`, que só se resolve encerrando, é o mesmo número com outro hash, ou o registo à frente com data anterior à da base (uma base que só recuou não tem documentos mais recentes), ou os dois casos de cima. Limites que ficam:

- Na mesma história, com o registo à frente e datas iguais ou posteriores às da base, a divergência não se vê, e `CONTINUAR` é aceite. Nenhum número se repete a partir daí, mas os que as duas histórias já tinham em comum existem duas vezes em papel.
- Nas séries sem hash, números iguais passam por iguais.
- O registo não é assinado. Quem escreva na pasta de dados pode fazer um que passe por bom, ou pôr lá um a que só falte o último número; e quem recue ao mesmo tempo a base e o registo só é apanhado se o documento seguinte ainda existir (`SERIE_INCOMPLETA`).

`ENCERRAR` nunca é recusado por causa do estado das séries. Pode sê-lo por falta de Licença numa base que ainda não tem natureza, ou por uma Licença da outra. Se a decisão ficar tomada mas o registo não se gravar, o 503 leva `decidido` nos detalhes; leva também `repetir` se for preciso decidir outra vez, porque nasceu uma história que o ficheiro não tem.

**A ferramenta de restauro** nunca toca em `series/registo.json`. Depois de repor e migrar a base, e antes de arrancar o servidor, chama `nucleo.Reposicoes.registar`, que não precisa do Spring. Limite conhecido: quem repuser uma imagem do disco inteiro, base e registo ao mesmo tempo, só é detectado se o destino das cópias tiver um registo mais recente; nem quem reponha à mão, num computador novo já arrancado, uma cópia de antes da V17: sem história na base nem ficheiro, passa por uma primeira execução. Outro: depois de `ENCERRAR`, a base passa a valer no registo, e o PDF de um documento que tinha ficado retido sai, mesmo que outra história já tenha dado esse número.

## Auditoria

`contratos.Auditoria` regista, na transacção da mudança, o que se altera em cadastros, utilizadores, empresa, contas bancárias, terminais, Postos, armazéns, contagens, licença, módulos, séries, taxas e cópias de segurança (a escolha, cada pedido de cópia e cada experiência do Código de recuperação), as anulações e cancelamentos, e cada exportação integral. Os documentos fiscais e os movimentos não se repetem lá: já dizem quem os fez. A excepção é registar uma factura de contingência (`REGISTAR_CONTINGENCIA`): quem a regista não é quem a passou. Entradas, palavras-passe, PIN e códigos ficam no trilho de acessos, da Identidade. Nunca leva palavras-passe, PIN nem códigos. O autor só é nulo quando o próprio Servidor importa a Licença ou as taxas na renovação automática (`renovacao-cliente.md`), e a base recusa-o no resto. `AuditoriaDasOperacoesTest` falha com uma operação ESCRITA, MANUTENCAO ou ENCERRAMENTO nova até se provar o rasto dela ou a justificar como excepção.

## Histórico do cliente

É uma consulta: os documentos são da Faturação, que pede as mudanças de situação ao Núcleo (`nucleo.MudancasDeSituacao`) e o número da venda ao POS (`faturacao.VendasNosDocumentos`). A compensação de uma nota de crédito aparece só aqui, sem débito nem crédito: na conta-corrente seria um segundo crédito.

## Diagnóstico

Cada módulo publica a sua parte do pacote como um `contratos.SeccaoDoDiagnostico`, um ficheiro JSON do zip. **Nenhuma leva dados pessoais nem segredos**: contagens, versões, as taxas, os limites da licença, o último número de cada série e a situação das cópias de segurança (as datas e o código da última falha, sem o caminho do destino), nunca clientes, produtos nem documentos. Os registos recolhem-se em memória (os últimos 500, desde o arranque), sem argumentos nem mensagens de excepções, e a mensagem só vai se for de uma classe nossa. Por isso a mensagem de `LOG` é sempre uma constante, e os dados vão nos argumentos (`DiagnosticoTest` falha se não for).

## O segundo hash

`hash_completo` é o SHA-256 da serialização, no formato do primeiro, de: versão («1»), todos os campos do documento e das linhas que o hash do gespro deixa de fora, o próprio `hash` e o `hash_completo` do documento anterior da série (vazio se não houver). Não tem chave: detecta alterações, não impede quem refaça a cadeia inteira. Recebimentos, liquidações, cancelamentos e lançamentos ficam de fora.

## Verificação de integridade automática

O servidor corre sozinho a mesma verificação de `verificarIntegridade`, num fio seu e de prioridade mínima. Vê se é altura cinco minutos depois de arrancar e de 15 em 15 minutos:

- uma vez por noite, entre as 22h e as 6h de Maputo, depois de meia hora sem facturas;
- a qualquer hora, se nunca se fez, se a última já tem três dias (o computador desliga-se à noite) ou se ela está no futuro.

Só lê, aos lotes e sem trancar: quem vende não espera por ela, só partilha o disco e o processador. Duas automáticas nunca se cruzam.

`integridade/ultima.json`, na pasta de dados, guarda quando começou a última, se foi automática e o que deu, também quando alguém a pediu. Não está na base: não é um facto do negócio, e a base é o que se vigia. Se o disco não o aceitar, vale o que ficou em memória até o servidor parar, para não se ler o de antes nem repetir a verificação de 15 em 15 minutos. O ficheiro anterior apaga-se, para não voltar a ler-se depois de reiniciar: sem ele, verifica-se outra vez. Se também não se conseguir apagar, fica um aviso nos registos e o anterior volta a ler-se. Uma falha da base, ou parar o serviço a meio da gravação, não o apaga. Leva o `oid` da base, e por isso depois de uma reposição diz-se que ainda não há verificação. Uma que não chegou ao fim fica sem `resultado`, e a janela di-lo; a que o fim do serviço corta a meio não conta. A janela avisa no Início quem pode tratar disso, também se a última tiver mais de quatro dias: com essa idade já não diz que está tudo certo.

**Limites.** O ficheiro não tem assinatura: quem escreve na pasta de dados pode alterá-lo ou apagá-lo. O que a verificação não apanha está em «Núcleo e módulos vendidos». Pedida à mão numa base muito grande, pode passar dos 30 segundos que a janela espera; acaba na mesma, e o resultado fica guardado.

## Cópias de segurança

Módulo `copias`, sempre incluído, como o Núcleo. Faz-se uma cópia quando a última tem quatro horas, não leva a chave ou a escolha actuais do cliente, ou o destino não a tem; vê-se de 15 em 15 minutos. Comparam-se as chaves e não as datas, que vêm de um relógio que pode ter estado errado. Cada cópia ou teste corre num fio seu, um de cada vez. O que não acabar em quatro horas, contadas em tempo decorrido e não pelo relógio, abandona-se: conta como `DESTINO_INACESSIVEL`, perde a ligação à base e não volta a entrar nela, e faz-se a seguinte. A pasta do destino e a do PostgreSQL vêm da configuração do serviço (`instalacao.md`), nunca da janela.

**No destino:**

| Onde | O quê |
| --- | --- |
| `gestpro-destino.txt` | o `id` da Instalação. Sem ele, ou com outro, não se escreve nada: uma pen retirada deixa uma pasta vazia no disco do sistema |
| `registo-series.json` | a cópia do Registo externo de séries, dentro de `{copiadoEm, registo}` |
| `AAAA-MM-DDTHHMMSSZ/` | uma cópia: `base.cms` (`pg_dump -Fc`), `chave.p8`, `licenca.cms`, `registo-series.json` (as séries nessa altura) e `manifesto.json` |
| `documentos/<conjunto>/` | os PDF, um CMS cada um. Só se copiam uma vez |

**Um disco pode não responder**, sem dar erro. O destino só se olha por `DestinoDasCopias`: uma leitura de cada vez, num fio seu. Ao arrancar e nos pedidos espera-se três segundos, sem uma ligação à base nem uma tranca, e passado o prazo vale como ausente; quando a resposta chegar, compara-se o registo que lá está com o local. Nos fios das cópias espera-se dois minutos, porque um disco externo que adormeceu leva vários segundos a acordar.

- **Cifra:** CMS AuthEnvelopedData, AES-256-GCM, com a chave de cada ficheiro cifrada para RSA-3072 (OAEP, SHA-256). Abre-se com o OpenSSL 3, `openssl cms -decrypt -inform DER -inkey chave.p8`, sem o GestPro. A palavra-passe é o Código de recuperação em maiúsculas, sem espaços nem hífenes.
- **Quem abre:** o par do cliente, cuja chave privada vai na cópia protegida pelo código; a chave local (`copias/chave-local.pem`), que só serve para o teste e para repor nesta máquina, e nunca sai dela; e a do fornecedor, se o cliente a aceitou. Esta vem do recurso embebido `/copias/chaves-de-recuperacao.json`, com as regras das outras chaves públicas; está `{}`.
- **`<conjunto>`** é tirado das chaves que abrem. Se mudarem, os PDF voltam a copiar-se noutra pasta: de outro modo, uma cópia nova trazia documentos que a sua chave não abre. A pasta apaga-se com a última cópia que a usa.
- **Uma cópia só tem o nome final** depois de o `pg_dump` sair com 0, de se reler tudo pela mesma leitura que a reposição faz e de se confirmar que o par do cliente abre cada ficheiro. Até lá é `….parte`, e a tentativa seguinte apaga-a. As contagens, as séries e o `pg_dump` são do mesmo retrato da base.
- **Ficam** as 30 mais recentes e a primeira de cada um dos 12 meses mais recentes que as tenham; nunca se apaga a que se acabou de fazer nem a última que passou o teste. Conta-se pelas que há, para um relógio adiantado não as apagar. As que têm data futura contam à parte, com os mesmos limites: não tomam o lugar das verdadeiras.
- **`manifesto.json`** leva a contagem dos PDF que faltavam, e não a lista, e o tamanho da base.
- **Código de recuperação:** quem o muda chama `AoMudarCodigoDeRecuperacao` na mesma transacção, com o anterior, se o souber. Com ele, só muda a protecção da chave; sem ele nasce outro par.
- **`copia`** só aceita acréscimos e guarda um código de erro, nunca o que os programas escreveram.

**Teste do restauro:** de sete em sete dias, ou um dia depois de falhar. Repõe a última cópia, lida do destino, na base `<base>_prova`, e compara o esquema, as contagens, as séries, o equilíbrio de cada lançamento e o SHA-256 dos PDF. No fim esvazia-a. Exige livres duas vezes o tamanho da base (as linhas e o diário do PostgreSQL) e mais 300 MB, para nunca comer os 200 MB sem os quais não se emite. O servidor não cria essa base: se faltar, `TESTE_SEM_BASE_DE_PROVA`.

**O registo de séries no destino** actualiza-se depois de cada gravação do local, noutro fio: a venda nunca espera pelo destino. Não prova, por poder estar parado no tempo, mas desmente. Se está à frente do local, ou é de uma história que a base não conhece, o motivo é `REGISTO_DIVERGENTE` e só se pode encerrar. Vê-se ao arrancar, ao consultar e ao decidir, e quando o fio o vai actualizar. Enquanto houver o que decidir, não se escreve por cima dele.

**O que o destino mostrou não se desdiz.** Quando ele está à frente do registo local, isso fica na pasta de dados, em `series/mostrado.json`, e depois em `restauro.desmentido_em`, numa transacção só para isso. A partir daí `CONTINUAR` dá `SEM_PROVA` até se decidir: com a pen fora, com outra no lugar dela, com o destino tirado da configuração ou com o registo que lá está estragado. Uma pen que concorde com o registo local também não chega, porque pode ser mais antiga do que a que o desmentiu. Repor outra cópia pela ferramenta leva essa marca para a base nova; se a base que havia não se ler, ou já não existir, vale o ficheiro. `ENCERRAR` passa sempre, e com história nova. Se o destino não responder, `CONTINUAR` dá `DESTINO_DAS_COPIAS_INDISPONIVEL`. Um registo do destino que está lá e não se percebe, ou com mais de 1 MiB, vem como `destinoIlegivel`; sem nada por decidir, a gravação seguinte escreve por cima dele. Limite: com a pen fora desde antes de repor, e sem nada detectado, `CONTINUAR` vale o que valer o registo local; se ela voltar à frente, bloqueia-se nessa altura.

**`series/mostrado.json`** guarda, por história, o último número de cada série que o destino mostrou à frente do registo local, ou quando este faltava. Conta enquanto a base e o registo juntos não chegarem a esses números com os mesmos documentos, na mesma história, e enquanto as séries estiverem abertas; de uma história que a base não conhece, conta sempre. Vê-se ao arrancar, ao consultar, ao decidir e antes de cada número. **Nunca se apaga**, nem depois de decidir: `ENCERRAR` deixa conhecidas as histórias que lá estão, e ele deixa de contar por si. Se se repuser uma cópia de antes dessa decisão, volta a contar. O registo local em falta não desmente, só por si, nem uma base que não se leia. Um ficheiro que não se perceba (estragado, de outra versão ou de outra Instalação) desmente até se encerrar; um erro de leitura dá `REGISTO_DE_SERIES_INDISPONIVEL`, como no registo, e trata-se da mesma maneira. Se o processo morrer:

- antes de gravar o ficheiro: nada ficou escrito, e o destino não foi ouvido. Se a pen sair antes de se voltar a olhar para ela, não há como saber;
- entre o ficheiro e o COMMIT da marca: o arranque lê o ficheiro e grava a marca;
- entre o COMMIT da marca e a decisão: a marca e o ficheiro estão lá;
- entre o COMMIT de `ENCERRAR` e o registo local: a decisão repete-se por causa do registo, como já era, e não do ficheiro;
- durante `repor`, em qualquer altura: a ferramenta não toca em `series/`.

**A ferramenta** (`java -jar servidor.jar repor|destino`) corre sem o Spring e com o servidor parado; o uso está em `instalacao.md`. Monta a cópia numa base nova, com a conta do servidor e nunca com a de administrador, porque uma cópia adulterada pode trazer instruções. Migra-a, regista a reposição, termina as sessões e só então troca os nomes das duas bases, numa transacção. Se a cópia se abriu com um Código de recuperação, é esse que fica a valer; se foi com a chave desta máquina, volta a valer o da data da cópia, e a ferramenta manda gerar outro. A anterior fica como `<base>_antes_<data>`, e também numa cópia cifrada em `salvaguardas/`.

**Limites conhecidos:**

- O manifesto não é assinado, e quem tenha a chave pública pode fazer uma cópia que abra. O GCM detecta alterações, não diz quem a fez.
- O teste vê a cópia que está no destino nesse dia, não as anteriores.
- `gerarCodigoDeRecuperacao` sem o código actual deixa as cópias antigas a depender do antigo.
- A Licença que vai na cópia nunca toma o lugar da desta Instalação: a ferramenta guarda-a em `licenca/anterior.lic`, e só serve para o Período provisório.
- Ainda não se abre uma cópia com a chave do fornecedor: a ferramenta só usa a desta máquina ou o código. Falta fazê-lo quando essa chave existir.
- Um fio preso num disco que nunca responde fica preso até o disco dar erro ou o servidor reiniciar. Por isso cada abandono espera mais do que o anterior, e com três cópias presas não se começa outra: `COPIA_EM_CURSO`, e `atrasada` em `consultarCopias`.
- `repor` e `destino` correm sem sessão, na mão de quem administra o computador, e por isso sem autor na auditoria. A reposição fica em `restauro`, com a data e a da cópia; quem decidir as séries a seguir fica com o nome.
- As impressões voltam ao que eram na cópia: o que se imprimiu depois dela pode voltar a sair sem «2.ª via».
- Só discos e pens ligados ao servidor. Uma pasta de rede não está provada.
- Uma reposição não traz de volta os pacotes de taxas importados depois da cópia.
