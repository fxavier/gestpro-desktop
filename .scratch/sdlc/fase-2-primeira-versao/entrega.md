# Entrega da fase 2: o que está provado e o que falta

Auditoria independente, só de leitura, feita em 2027-01-01. Não corri nenhuma suite: «provado» quer dizer que li o teste, vi que verifica o critério e confirmei a execução de CI.

**Conclusão: a fase 2 ainda não se pode dar por terminada.** As regras no servidor estão bem provadas. Faltam o ficheiro mensal da AT, a exportação de dados, os comandos de cópia e reposição nos instaladores, uma execução de CI do código final e toda a prova com equipamento e computadores reais.

## O que foi auditado

| O quê | Commit | Prova de CI |
| --- | --- | --- |
| Código lido | `721697a` (`fase-2/interface-7`) | **Nenhuma.** Não tem execução de CI e, segundo o RUN.md, falta-lhe a suite completa do servidor |
| Último código com CI completo | `8141566` (`fase-2/provisorio`) | **53081800436**: 13 trabalhos em 13 verdes, à primeira |
| Integração publicada | `b5bc762` (`fase-2/integracao`) | A mesma árvore de `8141566`; as suas próprias execuções foram canceladas |
| Instaladores com `destino` e `repor` | `44cef08` (`prova/windows-ferramenta`), **por juntar** | **53087614364**: os 4 trabalhos de instaladores verdes (Windows, Ubuntu, macOS Apple Silicon e macOS Intel), à primeira. Não correu a suite do servidor. A anterior, 53084825581 (`513b386`), tinha falhado em Windows |

«CI base» é sempre a 53081800436. Corre o servidor e o cliente em Windows Server 2025, Ubuntu 24.04, macOS 15 Apple Silicon e macOS 15 Intel, a ponta a ponta em Ubuntu e os quatro instaladores.

De `8141566` para `721697a` mudaram no servidor a ferramenta de reposição, a leitura de Licenças e a decisão das séries, e cerca de 1700 linhas no cliente. O ramo dos instaladores também altera código do servidor e só correu os trabalhos de instaladores.

Os testes do servidor estão em `servidor/src/test/java/mz/gestpro/`. Os caminhos das tabelas partem daí, salvo indicação.

## 1. Os 11 critérios de aceitação

| # | Critério | Estado | Prova (CI base) | O que falta |
| --- | --- | --- | --- | --- |
| 1 | Venda numa só transacção | **Provado** | `vendaspos/AtomicidadeTest.umaAvariaEmQualquerPassoDaVendaNaoDeixaNada` e `.umaAvariaEmQualquerPassoDaAnulacaoOuDaDevolucaoNaoDeixaNada` | Nada |
| 2 | Vários Postos ao mesmo tempo | **Provado em parte** | `vendaspos/PosConcorrenciaTest.variosPostosAoMesmoTempoSemImpassesESemPerderNada` (19 fios, 4 balcões); `StockDaVendaTest`, `SeriesTest`, `FaturasTest` | Os Postos do teste são simulados numa só máquina. Nunca houve uma venda com Postos reais de sistemas diferentes, que é o critério de saída da análise |
| 3 | Repetir o pedido não duplica | **Provado** | `vendaspos/VenderTest.oMesmoPedidoAoMesmoTempoDaUmaSoVenda`; `FaturasTest`; `cliente/e2e/janela.mjs`, passo «Venda ao balcão e a sua anulação, repetidas sem duplicar» (API, 4 sistemas) | Nada |
| 4 | Paridade com o gespro | **Provado** | `PosParidadeTest` (71 de 72 passos), `StockParidadeTest` (68 de 72), `CaixaParidadeTest`, `FaturaParidadeTest`, `HashDaFaturaParidadeTest`, `LancamentosParidadeTest` | Os passos saltados são diferenças previstas ou estão noutro teste. A referência guardada não se regenera no CI: confirma-se à mão com `paridade/gerar.sh` |
| 5 | Postos: emparelhar, limitar, desactivar | **Provado** | `api/PostosTest` (incl. `desactivarUmPostoTerminaASuaSessaoELibertaONome`), `api/LimiteDePostosTest`, `PostosSemLicencaTest`; Rust `cliente/src-tauri/tests/ligacao/main.rs`; ponta a ponta pela API | Os ecrãs só correram contra um simulador |
| 6 | PIN e aprovação do supervisor | **Provado** | `api/PinTest` (bloqueio à 5.ª falha, mesmo com 20 tentativas ao mesmo tempo); `vendaspos/DevolverTest.porPinVendeSeEUmSupervisorAprovaAAnulacaoFicandoOsDois`; ponta a ponta pela API | Os ecrãs só correram contra um simulador |
| 7 | Talão, gaveta e leitor | **Provado em parte** | `vendaspos/ImpressoesTest` (incl. `aImpressoraFalharNaoTocaNaVenda` e `aPrimeiraSaiSemMarcaEAsSeguintesComEla`), `TaloesDeReferenciaTest`, `nucleo/TalaoTest`; Rust `tests/impressora/rede.rs` e `fila_windows.rs` | Todo o equipamento: papel, corte, acentos, gaveta e leitor. A rede usa uma impressora falsa. Em macOS não se provou uma fila verdadeira |
| 8 | Restauro sem números repetidos | **Provado no servidor; em parte na instalação** | `nucleo/series/RestauroDasSeriesTest` (incl. `umRegistoAntigoPostoAMaoNaoProva`), `HistoriasDasSeriesTest`, `copias/RestauroTest` (ferramenta e `pg_dump` verdadeiros) | O comando `repor` não está nos instaladores da integração. No ramo por juntar, os quatro instaladores estão verdes (53087614364) |
| 9 | Ficheiro mensal da AT | **Bloqueado por terceiros** | Só existe a consulta: `faturacao/DocumentosDoMesTest` | O ficheiro não existe. O formato oficial não é conhecido (`docs/contratos/api-v1.yaml:1338`) |
| 10 | Importação | **Provado** | `nucleo/cadastros/ImportacaoTest` (todos os erros por linha e nada gravado), `inventario/ImportacaoDeStockTest` (CSV e Excel), `nucleo/importacao/LeituraDeFicheirosTest` | A ponta a ponta só cobre clientes em CSV; o ecrã só correu contra um simulador |
| 11 | Limites e módulos da Licença | **Provado** | `api/PontoUnicoTest`, `api/LimiteDePostosTest`, `inventario/InventarioELicencaTest`, `vendaspos/PosELicencaTest`, `api/OperacoesDoContratoTest` | Nada |

Nota ao critério 1: se o ficheiro externo das séries não se conseguir gravar **depois** de a venda estar na base, o servidor responde com erro mas a venda fica feita. Repetir o pedido devolve a mesma venda (`FalhasDoRegistoTest`). É um comportamento decidido.

## 2. Provas obrigatórias do prompt

| Prova | Estado | Onde | O que falta |
| --- | --- | --- | --- |
| Impasses, com operações em ordem cruzada | **Provado** | `vendaspos/PosConcorrenciaTest` | Nada |
| Avaria depois de cada passo da venda | **Provado** | `vendaspos/AtomicidadeTest`, com retrato de todas as tabelas antes e depois | Nada |
| Reposição com o registo em dia | **Provado** | `RestauroDasSeriesTest` (o n.º 9 segue o 8); `copias/RestauroTest` | Nada |
| Reposição com o registo atrasado | **Provado em parte** | `RestauroDasSeriesTest.umRegistoAntigoPostoAMaoNaoProva`: continuar é recusado | Este teste não emite depois de encerrar; a emissão a seguir está provada no caso sem registo |
| Reposição sem registo | **Provado** | `RestauroDasSeriesTest` (sem repetidos, mesmo repondo duas vezes); `RestauroTest.numComputadorNovoAbreComOCodigoESoEncerrarPassa` | Nada |
| Cópias e códigos de recuperação | **Provado** | `copias/CopiasTest.abreComOCodigoEComOOpensslEContinuaAAbrirDepoisDeOTrocar`, `CifraTest`, `RestauroTest` | Nada |
| Leitura: fecha caixa, copia, não vende | **Provado** | `caixa/CaixaEmLeituraTest`, `vendaspos/PosELicencaTest`, `CopiasTest.emLeituraCopiaSeDecideSeEGeraSeCodigo` | Nada |
| Leitura: exporta e produz o ficheiro da AT | **Por provar** | Nenhuma | Nenhuma das duas funções existe |
| Dependências entre módulos | **Provado em parte** | `vendaspos/PosELicencaTest`, `NotasEmLeituraTest.comOModuloDesligadoNadaResponde` | Fora da Licença, o POS passa a Leitura e consulta-se. **Desligado à mão, a consulta também é recusada** até se voltar a ligar: segue a análise, mas contraria a letra do prompt. Desligar um módulo de que o POS depende é recusado |
| Mutações apanhadas pelos testes | **Não verificável** | Só contagens no RUN.md | Não há script, relatório nem ferramenta no repositório que permita repeti-las |
| Estado que só os testes sabem criar | **Sem problemas** | Revi os testes que escrevem por SQL: são adulterações propositadas, gatilhos ou migrações | Nada |
| Ecrãs contra o servidor verdadeiro | **Por provar** | `cliente/e2e/janela.mjs:474`: tudo o que é da fase 2 corre só pela API | Nenhum ecrã de POS, Caixa, PIN, Postos, Impressora, Cópias, Numeração ou contingência foi guiado numa janela verdadeira. Cópias e reposição nem pela API estão na ponta a ponta |

## 3. Guião de testes manuais

### Antes de começar: hoje este guião não se consegue executar

Quem preparar o teste tem de entregar primeiro:

1. **Instaladores de teste com uma chave de Licença de teste.** Os actuais trazem `servidor/src/main/resources/licenciamento/chaves-publicas.json` vazio e recusam todas as Licenças. O CI também não guarda os pacotes que constrói.
2. **Uma Licença de teste** com Facturação, Inventário, Caixa e POS, para pelo menos 3 Postos, feita depois de receber o Pedido de licença do passo B3. Para a parte H são precisas mais duas, com números de revisão sempre a subir: uma terminada há mais de 15 dias e, a seguir, uma válida.
3. **Os instaladores com `destino` e `repor`.** Sem eles, a parte G não se faz.

Os instaladores não são assinados: os avisos do sistema são esperados.

**Equipamento:** um computador para o Servidor; dois para Postos, com sistemas diferentes entre si; uma impressora de talões ESC/POS de rede e outra USB; uma gaveta ligada à impressora; um leitor de códigos USB que envie Enter no fim; duas pens; uma rede local.

**Repetir por sistema:** partes A, B e G com o Servidor em Windows 10, Windows 11, Ubuntu 24.04, Ubuntu 26.04 e macOS Apple Silicon. Num Mac Intel só se instala o Posto. Partes E e F num Posto de cada sistema.

Em cada passo, anote o sistema, a hora, se passou e, se falhou, a mensagem exacta com uma fotografia.

### A. Instalar

| # | Fazer | Esperado |
| --- | --- | --- |
| A1 | Windows: abrir o instalador «GestPro Servidor». Ubuntu: na pasta do pacote, `sudo ./instalar.sh`. macOS: abrir o `.pkg`; se for bloqueado, autorizar em Definições do Sistema > Privacidade e segurança | Termina sem erro e sem precisar de internet |
| A2 | Windows e Ubuntu: abrir o atalho «Dados de acesso ao servidor GestPro». macOS: Aplicações > GestPro Servidor > «Dados de acesso» | Mostra o endereço (porto 8443), a impressão digital e o código de arranque |
| A3 | Instalar o Posto («GestPro») nos outros dois computadores; em macOS, pelo `.dmg` | A aplicação abre e pede o servidor |
| A4 | Reiniciar o computador do Servidor e **não** iniciar sessão nele. Num Posto, tentar ligar | O servidor responde, porque corre como serviço |

Se um Posto não chegar ao Servidor: em Windows, a rede tem de estar marcada como privada; em Ubuntu e macOS o instalador não mexe na firewall, e pode ser preciso abrir o porto 8443.

### B. Primeira entrada e Licença

| # | Fazer | Esperado |
| --- | --- | --- |
| B1 | Num Posto, escrever o «Endereço do servidor» (ex.: `https://192.168.1.10:8443`) e uma «Impressão digital do certificado» com um carácter trocado. «Ligar» | Recusa a ligação |
| B2 | Repetir com a impressão digital certa. Preencher «Criar o primeiro administrador» com o código de arranque e carregar em «Criar administrador». Guardar em papel o Código de recuperação, marcar «Já guardei o Código de recuperação» e «Continuar» | Entra na aplicação |
| B3 | Administração > Licença > «Pedido de licença» > copiar, e enviar a quem emite a Licença de teste | Aparece «Copiado.» |
| B4 | Antes de ter Licença, tentar criar um cliente | Não deixa, e diz porquê |
| B5 | «Importar Licença (ficheiro .lic)» | «Licença aplicada.» e aparecem os módulos no menu |

### C. Preparar a empresa

| # | Fazer | Esperado |
| --- | --- | --- |
| C1 | Áreas > Empresa: preencher e «Gravar» | Grava |
| C2 | Importação: escolher «Produtos» e um ficheiro com um preço inválido numa linha. «Simular» | A tabela «Erros por linha» indica a linha; não se pode gravar |
| C3 | Corrigir, «Simular» e gravar. As colunas estão em `docs/contratos/importacao.md`. Incluir um produto com código de barras de um artigo real | Os produtos aparecem em Produtos |
| C4 | Criar um armazém em Armazéns. Importar «Stock inicial» com 10 unidades do artigo real | Stock mostra 10 |
| C5 | Terminais POS: criar dois terminais e, em cada um, escolher «Vende do armazém» e «Gravar o armazém» | Gravam |
| C6 | Utilizadores: criar duas pessoas com o papel Operador e uma com o papel Gestor | Aparecem na lista |

### D. Dois Postos de sistemas diferentes

| # | Fazer | Esperado |
| --- | --- | --- |
| D1 | No Posto 1, Postos > «Gerar código de emparelhamento». No Posto 2, «Emparelhar este computador» com esse código e um nome | O Posto 2 aparece na lista |
| D2 | Usar o mesmo código noutro computador | Recusado: cada código serve uma vez e dura 10 minutos |
| D3 | Em «Onde funciona cada Terminal POS», ligar um terminal a cada Posto | «Terminal POS ligado.» |
| D4 | Cada operador entra com a palavra-passe e define o PIN em «O meu PIN». Experimentar `1234` | `1234` é recusado; um PIN sem sequências nem repetidos é aceite |
| D5 | Sair e entrar «Com PIN» | Só aparece o que é do POS |
| D6 | Errar o PIN de uma pessoa 5 vezes e usar depois o PIN certo | Continua bloqueado; só desbloqueia com a palavra-passe |

### E. Impressora, gaveta e leitor

| # | Fazer | Esperado |
| --- | --- | --- |
| E1 | Posto 1, Impressora: «Pela rede», endereço da impressora e porta 9100. «Guardar a impressora» e «Imprimir folha de teste» | «Impressora guardada.»; a folha sai com acentos certos, sem linhas partidas e com corte |
| E2 | Posto 2: «Fila do sistema», escolher a impressora USB já instalada no sistema. Guardar e imprimir a folha de teste | Igual. O programa avisa que a fila nunca confirma a impressão |
| E3 | Se os acentos saírem errados, mudar a «Página de código» e o seu número, pelo manual da impressora | Ficam certos. Anotar o modelo e os valores |
| E4 | Impressora de rede: tirar o papel e «Ver o estado outra vez»; repetir com a tampa aberta e com o cabo de rede desligado | «Sem papel», «Tampa aberta» e «Não responde» |
| E5 | Em Sessões de caixa, pôr o «Fundo inicial (MT)» e «Abrir caixa». No POS, «Abrir sessão POS» e ler o artigo com o leitor | O artigo entra no carrinho sem tocar no teclado |
| E6 | Com o cursor em «Dinheiro entregue (F4)», ler outra vez o artigo | A quantidade sobe; o código não fica escrito no campo |
| E7 | F4, escrever um valor superior ao total e Enter | «Venda concluída», troco certo, um só talão, sem «2.ª via», e a gaveta abre |
| E8 | Imprimir outra vez o mesmo talão | Sai com «2.ª via» |
| E9 | Desligar a impressora e vender | A venda fica feita e o programa não manda repeti-la. O stock desce uma só vez |
| E10 | Na impressora em fila, vender e responder à pergunta «O talão saiu?» | «Saiu, seguir» permite continuar; «Não saiu» pergunta o que aconteceu |

### F. Vender em rede e falhas

| # | Fazer | Esperado |
| --- | --- | --- |
| F1 | Repor o artigo em 10 unidades. Os dois Postos vendem ao mesmo tempo, 5 vendas cada | 10 facturas com números seguidos, sem falhas nem repetidos; stock 0 |
| F2 | Deixar 1 unidade e vendê-la nos dois Postos ao mesmo tempo | Um vende; o outro recebe aviso de falta de stock |
| F3 | **Corte a meio da venda:** com o carrinho pronto, uma pessoa carrega em «Concluir a venda» e outra tira nesse instante a corrente ao Servidor. Repetir 5 vezes | Nos Postos aparece «Servidor indisponível» |
| F4 | Ligar o Servidor, esperar, voltar ao POS e carregar em «Repetir a venda» | Fica **uma** venda: uma factura, uma descida de stock, uma entrada em caixa. Confirmar em Vendas do POS, Movimentos de stock e Sessões de caixa |
| F5 | Tirar o cabo de rede só a um Posto e tentar vender | Esse Posto não vende; o outro continua |
| F6 | Operador com PIN: Vendas do POS > «Anular a venda», motivo e «Confirmar a anulação» | Pede «Aprovação do supervisor»; só avança com o PIN do Gestor. O stock volta e sai uma nota de crédito |
| F7 | «Devolver artigos»: devolver parte de outra venda em dinheiro | O valor é o que o programa indica e a gaveta abre |
| F8 | Fechar a sessão POS e «Fechar o caixa» com 50 MT a menos do que o esperado | «Caixa fechado.»; a diferença de 50 MT fica registada |
| F9 | Facturas > «Registar factura de contingência» com número, data e total de um papel; «Conferir» | Fica numa série própria, com o número e a data do papel |
| F10 | Como administrador, em Postos, «Desactivar» o Posto 2 com alguém a usá-lo | O Posto 2 volta ao emparelhamento e diz porquê |

### G. Cópias e reposição (com os instaladores novos)

Comandos, num terminal do **Servidor** com permissões de administrador. Trocar `destino "<pasta>"` por `repor "<pasta da cópia>"` para repor.

- Windows (PowerShell como administrador): `powershell -NoProfile -ExecutionPolicy Bypass -File "C:\Program Files\GestPro Servidor\pacote\instalacao\gestpro-instalacao.ps1" destino "E:\GestPro"`
- Ubuntu: `sudo /usr/lib/gestpro-servidor/pacote/instalacao/gestpro-instalacao.sh destino "/mnt/copias/gestpro"`
- macOS: `sudo "/Library/Application Support/GestPro Servidor/pacote/instalacao/gestpro-instalacao.sh" destino "/Volumes/Copias/GestPro"`

| # | Fazer | Esperado |
| --- | --- | --- |
| G1 | Ligar a pen e correr `destino` | Aceita a pasta |
| G2 | Cópias de segurança > «Código de recuperação e a nossa chave»: gerar o código, guardá-lo em papel, voltar a escrevê-lo em «Experimentar o código que guardou», e responder a «Podemos nós também abrir as cópias?» | O código é aceite e a escolha fica guardada |
| G3 | «Copiar agora» | A cópia termina e aparece na pen uma pasta com data e hora |
| G4 | **Registo em dia:** emitir mais 3 facturas, anotar o último número e correr `repor` com a cópia de G3, sem apagar mais nada | As 3 facturas desaparecem. Numeração pede uma decisão e permite «Continuar»; a factura seguinte leva o número a seguir ao anotado |
| G5 | **Computador novo:** instalar o Servidor noutro computador e repor lá, com o Código de recuperação, uma pen cuja cópia foi **copiada à parte antes** de mais facturas | Só se pode «Encerrar as séries e abrir outras». A factura seguinte sai numa série nova; nenhum número se repete |
| G6 | Tirar a pen e «Copiar agora» | Diz que falhou e porquê; continua a poder vender-se |
| G7 | Tentar repor com o código errado | Recusado, e os dados actuais ficam iguais |

Em Windows, não fechar a janela a meio de `repor`: o servidor fica parado.

### H. Leitura

| # | Fazer | Esperado |
| --- | --- | --- |
| H1 | Com um caixa aberto, importar a Licença de teste terminada há mais de 15 dias | Aparece o aviso de Leitura |
| H2 | Tentar vender | Recusado, e diz porquê |
| H3 | Consultar facturas, abrir um PDF, fechar o caixa e «Copiar agora» | Tudo funciona |
| H4 | Importar a Licença válida de revisão superior | Volta a vender sem reiniciar |

## 4. Diferenças face ao gespro

A lista completa, com um teste por diferença, está em `docs/contratos/paridade.md`. As que interessam ao negócio:

**Impostos e documentos**
- A taxa de 5% é aceite; o gespro recusa-a.
- Uma factura vencida aparece como vencida sozinha, sem carregar num botão.
- A série do ano seguinte nasce na primeira emissão desse ano. Datas futuras são recusadas.
- Há facturas de contingência, em série própria.
- As notas de crédito e de débito têm PDF. O talão do POS é um documento fiscal, e as reimpressões dizem «2.ª via».
- Não é preciso e-mail confirmado para facturar.
- O hash é o mesmo do gespro, ainda sem assinatura.

**Clientes e dívidas**
- Uma nota de crédito abate primeiro a dívida da factura. As notas de débito contam para o limite de crédito.
- O Consumidor Final nunca fica a dever.
- Um recebimento pode ser anulado ou marcado como não cobrado.

**Caixa e POS**
- O caixa pertence ao terminal e não à pessoa. Fechar o de outra pessoa exige permissão ou aprovação.
- Uma sangria não pode passar do dinheiro em caixa. O caixa fecha mesmo sem Licença válida.
- No POS, o preço e a taxa são os do produto, sem descontos.
- Anular uma venda gera uma nota de crédito. Uma devolução faz-se num só pedido.
- A contabilidade da venda é sempre imediata.

**Stock**
- As quantidades têm 4 casas decimais. Os serviços não têm stock.
- Há uma contagem de cada vez por armazém; não desfaz o que se vendeu entretanto; diferenças acima de 5% pedem aprovação.
- O custo das vendas não é lançado (ver a parte 6).

O próprio `paridade.md` tem linhas desactualizadas (ver a parte 7).

## 5. O que depende do dono do produto ou de terceiros

| De quem | O quê | O que trava |
| --- | --- | --- |
| Autoridade Tributária | Formato oficial do ficheiro mensal | Critério 9 |
| Autoridade Tributária | Aceitação de uma chave de assinatura por instalação; conteúdo do QR | Assinatura e QR, fora desta fase |
| Parecer fiscal | Contingência e documentos perdidos num restauro (questão C7); Factura-Recibo a Consumidor Final sem NUIT e valor máximo; talão de 80 mm como documento fiscal | Uso legal no piloto |
| Contabilista | Custo das vendas; contas para sangrias e diferenças de caixa; contas das notas de débito; dedução a 5%; documentos afectados por taxas tardias | Contas fiáveis no piloto |
| Dono do produto | Chaves de produção de Licenças, taxas e recuperação (os três ficheiros estão vazios) e o Licenciador (#5) | Qualquer instalação com Licença, incluindo o teste manual |
| Dono do produto | Certificados de assinatura de Windows e macOS | Distribuição sem avisos |
| Jurista | Cláusula sobre a nossa chave que abre cópias do cliente (ADR 0003) | Oferecer essa opção |
| Dono do produto | Equipamento e pessoas para o guião da parte 3 | Critérios 2 e 7 |
| Dono do produto | Cliente-piloto | Fase 3 |
| Dono do produto | Decidir se a fase fecha sem o ficheiro da AT; ordem para juntar a `main` (PR #45, em rascunho) | Fecho da fase |

## 6. Limites conhecidos e aceites

**Vender e emitir**
- Sem servidor não se vende; para isso há as facturas de contingência em papel.
- Cada emissão espera cerca de 43 ms pela gravação do registo das séries: cerca de 16 por segundo com 8 Postos (medição do RUN.md, não repetida por mim).
- Quem emitir com o relógio adiantado só volta a emitir esse tipo de documento quando essa data chegar.
- Não se emite com data de um ano passado que não tenha série.

**Contas**
- Não há custo das vendas nem fecho de períodos: **os resultados aparecem maiores do que são**. O cliente-piloto e o contabilista têm de o saber.
- Sangrias, reforços e diferenças de caixa não geram lançamentos.

**Contingência e taxas**
- A contingência é provisória, não mexe no stock, não se corrige e perde-se se for posterior à cópia reposta.
- Não se registam papéis anteriores a 2023-01-01, nem com uma taxa antiga depois de chegar um pacote de taxas tardio.

**Impressão**
- Uma fila do sistema nunca confirma que o papel saiu.
- Depois de uma reposição, documentos já impressos podem voltar a sair sem «2.ª via».
- Mudar o texto do talão muda também as segundas vias antigas.

**Cópias**
- Só para discos e pens locais. O índice da cópia não é assinado, e ainda não se abre uma cópia com a nossa chave.
- Repor outra vez uma cópia anterior ao Período provisório dá mais 7 dias. Fecha-se na fase 3.

**Segurança e sistemas**
- O hash não tem chave: não detecta quem refaça a cadeia inteira.
- Em Mac Intel só há Posto.

## 7. Lacunas, por gravidade

### Impedem dizer «fase 2 terminada»

1. **Não há ficheiro mensal da AT** (critério 9). `docs/contratos/api-v1.yaml:1338`, `cliente/src/DocumentosDoMes.tsx:22`. Depende da AT.
2. **Não há exportação de dados, e o programa promete-a.** A análise exige-a mesmo sem Licença (`docs/analise/analise-e-arquitectura.md:269`, `:272`, `:380`) e os avisos dizem «pode consultar e exportar»: `cliente/src/servidor.ts:43` e `:47`, `cliente/src/Avisos.tsx:42`, `cliente/src/Area.tsx:358`. Não existe nenhuma operação que o faça.
3. **Uma instalação feita com a integração actual não consegue fazer cópias.** O ecrã manda correr `destino` e `repor` (`cliente/src/Copias.tsx:184-240`), que não existem em `instaladores/linux/gestpro-instalacao.sh:144` nem no `.ps1`. Estão num ramo por juntar (`44cef08`), já com os quatro instaladores verdes.
4. **O código final não tem CI.** `721697a` não correu, e o ramo dos instaladores altera o servidor sem ter corrido a sua suite. É preciso juntar tudo e ter os 13 trabalhos verdes nesse commit.
5. **Nunca se vendeu com Postos reais de sistemas diferentes.** É o critério de saída da fase.
6. **Nunca se usou uma impressora, uma gaveta ou um leitor reais** (critério 7).
7. **Nenhum ecrã da fase 2 correu contra o servidor verdadeiro.** `cliente/e2e/janela.mjs:474`.
8. **O teste manual não se pode fazer hoje.** Não há pacotes que aceitem uma Licença (`servidor/src/main/resources/licenciamento/chaves-publicas.json`) nem Licença de teste com os quatro módulos. Sem isto, as lacunas 5 e 6 não se fecham.

### Importantes, a decidir antes do piloto

9. **Ninguém consegue verificar se as facturas foram adulteradas.** A verificação existe no servidor (`OperacoesDeFaturacao.java:158`, `api-v1.yaml:638`), mas nenhum ecrã a usa e nada a corre sozinho.
10. **Não há ecrã para criar ou alterar categorias nem a sua conta de vendas.** O servidor tem-no (`api-v1.yaml:682-724`); `cliente/src/Produtos.tsx:16` só as lê. Hoje só nascem por importação.
11. **Não há ecrã do balancete nem dos lançamentos** (`api-v1.yaml:568` e `:583`).
12. **O registo de impressões e segundas vias não se vê em ecrã nenhum** (`api-v1.yaml:1805`, `:1835`, `:1861`).
13. **Desligar um módulo esconde também o que já foi gravado**, até se voltar a ligar. Contraria a letra do prompt; coincide com a análise (linha 268).
14. **Windows 10 e 11 nunca foram provados.** O CI só usa Windows Server 2025. Windows em português também está por provar (#13).
15. **Pontos da #15 em aberto:** a recuperação de acesso não limita tentativas (`identidade/Acesso.java:203-220`); não há limite de ligações por endereço (`application.yaml:21`); o número de verificações de palavra-passe em simultâneo é fixo (`PalavrasPasse.java:22`).

### Menores

16. As mutações só estão contadas no RUN.md e não se conseguem repetir.
17. `paridade/gerar.sh` não corre no CI.
18. Em macOS não se provou uma fila de impressão verdadeira.
19. A ponta a ponta da importação só cobre clientes em CSV.
20. Documentação desactualizada: `CLAUDE.md:7` diz que não há stock, caixa nem POS; `docs/contratos/paridade.md:24-32` diz que não há pagamentos e que tudo vai para a conta 711; `docs/contratos/licenca-v1.md` não fala do Período provisório; a tabela de tarefas do RUN.md dá por fazer o que está feito.
21. As issues #8, #13 e #15 têm caixas por marcar.
22. O ramo dos instaladores traz um workflow temporário, `.github/workflows/prova-windows-ferramenta.yml`, a retirar antes de juntar.

## O que não foi possível verificar

- **Suites:** não corri nenhuma. Para `721697a` falta correr `./gradlew build` no servidor e os 13 trabalhos de CI.
- **A junção do ramo dos instaladores com `721697a`:** ainda não existe, por isso não tem prova.
- **Referência de paridade:** não confirmei que se regenera igual. Confirma-se com `GESPRO=../gespro paridade/gerar.sh`.
- **Mutações e medições de desempenho:** só as conheço pelo RUN.md.
- **Registos do CI:** vi o resultado de cada trabalho, não li os registos completos.
- **Equipamento, Windows 10 e 11, e o aspecto dos talões e PDFs em papel.**
- **O repositório do Licenciador:** não o abri.
- **O guião da parte 3:** os nomes de menus, botões e comandos foram lidos no código; ninguém o seguiu do princípio ao fim.
