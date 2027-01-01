# Entrega da fase 2: o que está provado e o que falta

Começou por uma auditoria independente a 721697a, só de leitura, em 2027-01-01. Foi actualizada no mesmo dia pela frente F2, depois de entrarem os PR #58 a #63 e o do fecho (#65). «Provado» quer dizer que um teste verifica o critério e que essa execução do CI ficou verde.

**Conclusão: o código da fase 2 está completo, menos o ficheiro mensal da AT.** O utilizador aceitou, em 2027-01-01, fechar a fase sem ele. Continuam por provar, porque pedem equipamento real: Postos de sistemas diferentes a vender ao mesmo tempo (critério 2) e impressora, gaveta e leitor (critério 7).

**Facturas legais:** enquanto a AT não der o formato do ficheiro e a autorização, as facturas legais do cliente saem do sistema que ele já usa. O GestPro não as substitui.

## O que foi provado e onde

| O quê | Commit | Prova de CI |
| --- | --- | --- |
| Exportação, ecrãs em falta, V23 e CI leve | 65e8447, a mesma árvore da integração 0a05f08 | 53167946826: 13 trabalhos em 13 |
| Fecho: robustez, recuperação e janela | 256c451, o commit da integração (PR #65) | 53210418466: 13 trabalhos em 13, à primeira tentativa |

O CI corre o servidor e o cliente em Windows Server 2025, Ubuntu 24.04, macOS 15 Apple Silicon e macOS 15 Intel, a ponta a ponta com a janela verdadeira em Ubuntu, e os quatro instaladores. Uma matriz só corre com um PR aberto: um ramo sem execução não está verde.

Os testes do servidor estão em `servidor/src/test/java/mz/gestpro/`. Os caminhos das tabelas partem daí, salvo indicação.

## 1. Os 11 critérios de aceitação

| # | Critério | Estado | Prova | O que falta |
| --- | --- | --- | --- | --- |
| 1 | Venda numa só transacção | **Provado** | `vendaspos/AtomicidadeTest.umaAvariaEmQualquerPassoDaVendaNaoDeixaNada` e `.umaAvariaEmQualquerPassoDaAnulacaoOuDaDevolucaoNaoDeixaNada` | Nada |
| 2 | Vários Postos ao mesmo tempo | **Provado em parte** | `vendaspos/PosConcorrenciaTest.variosPostosAoMesmoTempoSemImpassesESemPerderNada` (19 fios, 4 balcões); `StockDaVendaTest`, `SeriesTest`, `FaturasTest` | Os Postos do teste são simulados numa só máquina. Nunca houve uma venda com Postos reais de sistemas diferentes, que é o critério de saída da análise |
| 3 | Repetir o pedido não duplica | **Provado** | `vendaspos/VenderTest.oMesmoPedidoAoMesmoTempoDaUmaSoVenda`; `FaturasTest`; `cliente/e2e/janela.mjs`, passo «Venda ao balcão e a sua anulação, repetidas sem duplicar» (API, 4 sistemas) | Nada |
| 4 | Paridade com o gespro | **Provado** | `PosParidadeTest` (71 de 72 passos), `StockParidadeTest` (68 de 72), `CaixaParidadeTest`, `FaturaParidadeTest`, `HashDaFaturaParidadeTest`, `LancamentosParidadeTest` | Os passos saltados são diferenças previstas ou estão noutro teste. A referência guardada confirma-se à mão: `paridade/gerar.sh` deu «Referência confirmada» em 03cfb31 (fatura, stock e pos) |
| 5 | Postos: emparelhar, limitar, desactivar | **Provado** | `api/PostosTest` (incl. `desactivarUmPostoTerminaASuaSessaoELibertaONome`), `api/LimiteDePostosTest`, `PostosSemLicencaTest`; Rust `cliente/src-tauri/tests/ligacao/main.rs`; ponta a ponta pela API e na janela (`cliente/e2e/loja.mjs`) | Nada |
| 6 | PIN e aprovação do supervisor | **Provado** | `api/PinTest` (bloqueio à 5.ª falha, mesmo com 20 tentativas ao mesmo tempo); `vendaspos/DevolverTest.porPinVendeSeEUmSupervisorAprovaAAnulacaoFicandoOsDois`; ponta a ponta pela API e na janela | Nada |
| 7 | Talão, gaveta e leitor | **Provado em parte** | `vendaspos/ImpressoesTest` (incl. `aImpressoraFalharNaoTocaNaVenda` e `aPrimeiraSaiSemMarcaEAsSeguintesComEla`), `TaloesDeReferenciaTest`, `nucleo/TalaoTest`; Rust `tests/impressora/rede.rs` e `fila_windows.rs` | Todo o equipamento: papel, corte, acentos, gaveta e leitor. A rede usa uma impressora falsa. Em macOS não se provou uma fila verdadeira |
| 8 | Restauro sem números repetidos | **Provado** | `nucleo/series/RestauroDasSeriesTest` (incl. `umRegistoAntigoPostoAMaoNaoProva`), `HistoriasDasSeriesTest`, `copias/RestauroTest` (ferramenta e `pg_dump` verdadeiros) | Em computadores reais, a parte G do guião. Há um caso por decidir com pacotes de teste (parte 6) |
| 9 | Ficheiro mensal da AT | **Pendente, bloqueado pela AT, aceite pelo utilizador em 2027-01-01** | Há a consulta e o CSV para o contabilista, que não é oficial: `faturacao/DocumentosDoMesTest` | O ficheiro não existe. Faltam o formato oficial e a autorização |
| 10 | Importação | **Provado** | `nucleo/cadastros/ImportacaoTest` (todos os erros por linha e nada gravado), `inventario/ImportacaoDeStockTest` (CSV e Excel), `nucleo/importacao/LeituraDeFicheirosTest` | Na janela provam-se produtos e stock em CSV; o Excel só no servidor |
| 11 | Limites e módulos da Licença | **Provado** | `api/PontoUnicoTest`, `api/LimiteDePostosTest`, `inventario/InventarioELicencaTest`, `vendaspos/PosELicencaTest`, `api/OperacoesDoContratoTest` | Nada |

Nota ao critério 1: se o ficheiro externo das séries não se conseguir gravar **depois** de a venda estar na base, o servidor responde com erro mas a venda fica feita. Repetir o pedido devolve a mesma venda (`FalhasDoRegistoTest`). É um comportamento decidido.

## 2. Provas obrigatórias do prompt

| Prova | Estado | Onde | O que falta |
| --- | --- | --- | --- |
| Impasses, com operações em ordem cruzada | **Provado** | `vendaspos/PosConcorrenciaTest` | Nada |
| Avaria depois de cada passo da venda | **Provado** | `vendaspos/AtomicidadeTest`, com retrato de todas as tabelas antes e depois | Nada |
| Reposição com o registo em dia | **Provado** | `RestauroDasSeriesTest` (o n.º 9 segue o 8); `copias/RestauroTest` | Nada |
| Reposição com o registo atrasado | **Provado** | `RestauroDasSeriesTest.umRegistoAntigoPostoAMaoNaoProva` e `.encerrarNuncaFalhaPeloEstadoDasSeries`, que encerra, emite numa série nova e confere a integridade | Nada |
| Reposição sem registo | **Provado** | `RestauroDasSeriesTest` (sem repetidos, mesmo repondo duas vezes); `RestauroTest.numComputadorNovoAbreComOCodigoESoEncerrarPassa` | Nada |
| Cópias e códigos de recuperação | **Provado** | `copias/CopiasTest.abreComOCodigoEComOOpensslEContinuaAAbrirDepoisDeOTrocar`, `CifraTest`, `RestauroTest` | Nada |
| Leitura: fecha caixa, copia, não vende | **Provado** | `caixa/CaixaEmLeituraTest`, `vendaspos/PosELicencaTest`, `CopiasTest.emLeituraCopiaSeDecideSeEGeraSeCodigo` | Nada |
| Leitura: exporta | **Provado** | `vendaspos/ExportacaoELicencaTest`, `ExportacaoTest` | Nada |
| Leitura: produz o ficheiro da AT | **Pendente** | Nenhuma | Critério 9 |
| Dependências entre módulos | **Provado em parte** | `vendaspos/PosELicencaTest`, `NotasEmLeituraTest.comOModuloDesligadoNadaResponde` | Fora da Licença, o POS passa a Leitura e consulta-se. **Desligado à mão, a consulta também é recusada** até se voltar a ligar: segue a análise, mas contraria a letra do prompt. Desligar um módulo de que o POS depende é recusado |
| Mutações apanhadas pelos testes | **Provado** | `mutacoes/` ao lado deste ficheiro: 20 mutações de dinheiro, stock e numeração, com o programa que as repete. 19 apanhadas em 03cfb31; a outra (IVA do POS sobre o valor por arredondar) é apanhada por um caso novo de `VendasTest`, em 9b8dea8. Antes disso a D4 também tinha sobrevivido, por faltar na lista a classe que a apanha | É uma amostra escolhida: não muta as tabelas de taxas nem a cadeia de hash. Só correu em macOS Intel |
| Estado que só os testes sabem criar | **Sem problemas** | Revi os testes que escrevem por SQL: são adulterações propositadas, gatilhos ou migrações | Nada |
| Ecrãs contra o servidor verdadeiro | **Provado em Ubuntu** | `cliente/e2e/loja.mjs`: um dia de loja na janela verdadeira, com Postos, PIN, caixa, POS, devolução, cheque, notas, contingência, cópias, CSV do mês, exportação, integridade, categorias, balancete e impressões (estes seis últimos, desde 03cfb31) | O CI não guia a janela em Windows nem em macOS. «Numeração» depois de uma reposição e o ecrã da impressora não passam pela janela |

## 3. Guião de testes manuais

### Antes de começar

Quem preparar o teste tem de entregar primeiro:

1. **Pacotes de teste com uma chave de Licença de teste.** Fazem-se com o workflow «Pacotes de teste» (`.github/workflows/pacotes-de-teste.yml`), que só se pode lançar depois de estar em `main` e **nunca correu**: todo o guião depende dele. Os documentos que emitem dizem que não têm valor fiscal.
2. **Uma Licença de teste** com Facturação, Inventário, Caixa e POS, para pelo menos 3 Postos, feita depois de receber o Pedido de licença do passo B3. Para a parte H são precisas mais duas, com números de revisão sempre a subir: uma terminada há mais de 15 dias e, a seguir, uma válida.

Os instaladores não são assinados: os avisos do sistema são esperados.

**Equipamento:** um computador para o Servidor e outro, sem o GestPro, para os passos G5 e G7; dois para Postos, com sistemas diferentes entre si; uma impressora de talões ESC/POS de rede e outra USB; uma gaveta ligada à impressora; um leitor de códigos USB que envie Enter no fim; duas pens; uma rede local.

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

### G. Cópias e reposição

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
| G7 | **No computador novo, antes de G5**, tentar repor com o código errado. No Servidor original o código não chega a ser pedido: a chave dele abre a cópia | Recusado (saída 5), e nada muda |
| G5 | **Computador novo:** instalar o Servidor noutro computador e repor lá, com o Código de recuperação, uma pen cuja cópia foi **copiada à parte antes** de mais facturas. Ligar a janela com o endereço e a impressão digital novos. Em Numeração, encerrar; depois, em Licença, «Iniciar o Período provisório» e «Iniciar agora» (ou importar uma Licença para esta Instalação) | Só se pode «Encerrar as séries e abrir outras». Antes disso não se emite. Depois, a factura sai numa série nova; nenhum número se repete |
| G6 | Tirar a pen e «Copiar agora» | Diz que falhou e porquê; continua a poder vender-se |

Em Windows, não fechar a janela a meio de `repor`: o servidor fica parado.

### H. Leitura

| # | Fazer | Esperado |
| --- | --- | --- |
| H1 | Com um caixa aberto, importar a Licença de teste terminada há mais de 15 dias | Aparece o aviso de Leitura |
| H2 | Tentar vender | Recusado, e diz porquê |
| H3 | Consultar facturas, abrir um PDF, fechar o caixa e «Copiar agora» | Tudo funciona |
| H4 | Importar a Licença válida de revisão superior | Volta a vender sem reiniciar |

## 4. Diferenças face ao gespro

A lista completa, com um teste por diferença, menos as marcadas com †, está em `docs/contratos/paridade.md`. As que interessam ao negócio:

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
| Contabilista | Um documento cancelado noutro mês leva `efeito` 0 no mês em que foi emitido? | CSV do mês |
| Dono do produto | libiconv e libintl (LGPL) no PostgreSQL de macOS: compilar sem elas? | Vender em macOS |
| Jurista | Cláusula sobre a nossa chave que abre cópias do cliente (ADR 0003) | Oferecer essa opção |
| Dono do produto | Equipamento e pessoas para o guião da parte 3 | Critérios 2 e 7 |
| Dono do produto | Cliente-piloto | Fase 3 |
| Dono do produto | Ordem para juntar a `main` (PR #45, em rascunho) | Pacotes de teste e fase 3 |

## 6. Limites conhecidos e aceites

**Vender e emitir**
- Sem servidor não se vende; para isso há as facturas de contingência em papel.
- Cada emissão espera cerca de 43 ms pela gravação do registo das séries: cerca de 16 por segundo com 8 Postos (medição do RUN.md, não repetida por mim).
- Quem emitir com o relógio adiantado só volta a emitir esse tipo de documento quando essa data chegar.
- Não se emite com data de um ano passado que não tenha série.

**Contas**
- Só há armazéns, sem localizações dentro deles.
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
- Sem base nenhuma e com uma pasta de dados verdadeira, um pacote de teste ainda repõe uma cópia de teste, que fica com o registo de séries verdadeiro. A pasta não diz de que tipo é.
- O CSV do mês de um pacote de teste não diz «sem valor fiscal»; a exportação integral di-lo em `dados/origem.csv`.
- Repor outra vez uma cópia anterior ao Período provisório dá mais 7 dias. Fecha-se na fase 3.

**Segurança e sistemas**
- O hash não tem chave: não detecta quem refaça a cadeia inteira.
- Em Mac Intel só há Posto.

## 7. Lacunas

### Aceites pelo utilizador para fechar a fase

1. **Não há ficheiro mensal da AT** (critério 9). Depende do formato e da autorização da AT.

### Só se fecham com equipamento e pessoas

2. **Nunca se vendeu com Postos reais de sistemas diferentes** (critério 2, e critério de saída na análise). Guião, partes D e F.
3. **Nunca se usou uma impressora, uma gaveta ou um leitor reais** (critério 7). Guião, parte E. Na prova, o leitor é um teclado simulado e a impressora de rede é falsa.
4. **Windows 10 e 11 nunca foram provados.** O CI usa Windows Server 2025. Windows em português (#13) e pens FAT32 e exFAT também estão por provar.

### A decidir antes do piloto

5. **Desligar um módulo esconde também o que já foi gravado**, até se voltar a ligar. Contraria a letra do prompt; coincide com a análise.
6. **Pontos da #15 em aberto:** a recuperação de acesso não limita tentativas; não há limite de ligações por endereço; o número de verificações de palavra-passe em simultâneo é fixo; HTTP malformado não tem tratamento próprio; ao mudar de servidor, um pedido pode levar o testemunho antigo ao servidor novo (visto no código, não reproduzido).

### Menores

7. Na «Impressora», «Ver o estado outra vez» e «Imprimir folha de teste», e no Início as ligações dos avisos, podem mudar de sítio enquanto o que está por cima carrega. Lido no código, não medido: é o defeito já corrigido em Postos, Licença, Taxas e Cópias.
8. `paridade/gerar.sh` não corre no CI: corre-se à mão.
9. Em macOS não se provou uma fila de impressão verdadeira.
10. `recuperacao.test.tsx` falhou uma vez, sob carga, num caso de «Sair». A causa não se demonstrou e não voltou a acontecer.
11. Nenhum `provar.sh` passa pela saída 12 de `repor`: está provada na ferramenta e só lida nos scripts.
12. Documentação desactualizada: `CLAUDE.md` diz que não há stock, caixa nem POS; `docs/contratos/paridade.md`, na parte da fase 1, diz que não há pagamentos; `docs/contratos/licenca-v1.md` não fala do Período provisório.
13. As issues #8, #13 e #15 têm caixas por marcar.

### Fechadas desde a primeira auditoria

Exportação de dados (#61); comandos de cópia e reposição nos instaladores (#58); ecrãs contra o servidor verdadeiro (#60 e #65); integridade, categorias, balancete e registo de impressões em ecrã (#62); CI no código final. O workflow dos pacotes de teste (#62) está escrito, mas nunca correu.

## O que não foi possível verificar

- **Equipamento, Windows 10 e 11, e o aspecto dos talões e PDF em papel.**
- **Medições de desempenho:** só constam do RUN.md.
- **O repositório do Licenciador:** não se abriu.
- **O guião da parte 3:** os nomes de menus, botões e comandos foram lidos no código; ninguém o seguiu do princípio ao fim.
