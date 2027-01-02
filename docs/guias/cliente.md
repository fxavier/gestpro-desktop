# Guia da loja (rascunho para o piloto)

Para o dono e os empregados de uma loja. Os textos entre «aspas» são os que aparecem no ecrã.

## Antes de começar

- **Servidor**: o computador que guarda todos os dados. Fica sempre ligado.
- **Posto**: um computador onde se trabalha, ligado ao Servidor pela rede da loja. O computador do Servidor também serve para trabalhar.
- **Terminal POS**: um ponto de venda (um balcão). Liga-se a um Posto.
- **Licença**: o ficheiro que autoriza o uso. Somos nós que o enviamos.
- O GestPro não precisa de internet para vender.

Importante:

- Durante o piloto, **os documentos do GestPro não substituem os do seu sistema legal actual**. Continue a facturar aos seus clientes pelo sistema actual até a Autoridade Tributária (AT) autorizar o GestPro.
- O IVA que o GestPro mostra **não é o imposto a entregar**. Quem faz esse apuramento é o seu contabilista.
- Os instaladores **ainda não estão assinados**. O computador avisa que não conhece o programa. Instale apenas os ficheiros que nós lhe entregarmos.

## 1. Instalar o Servidor

Escolha um computador que possa ficar ligado, de preferência com UPS (bateria). No macOS, o Servidor só se instala em Macs com processador Apple (M1 ou posterior).

**Windows 10 ou 11**

1. Abra o ficheiro do instalador do GestPro Servidor.
2. Se o Windows avisar, carregue em «Mais informações» e depois em «Executar assim mesmo».
3. Aceite o pedido de administrador e siga os passos até ao fim.
4. Se aparecer «O servidor GestPro não ficou instalado», leia os pormenores e repita. Os dados não se perdem. Se falhar outra vez, ligue para o apoio.

**Ubuntu 24.04 ou 26.04**

1. Extraia a pasta que recebeu. Há uma para cada versão do Ubuntu.
2. Abra um terminal nessa pasta.
3. Escreva `sudo ./instalar.sh` e dê a palavra-passe do computador.
4. Se houver outros Postos, escreva também `sudo ufw allow 8443/tcp`.

Aviso: esta forma de instalar **não verifica a assinatura** dos ficheiros. Use só a pasta que nós lhe entregámos.

**macOS 13 ou posterior**

1. Abra o ficheiro `.pkg`.
2. Se o macOS recusar, autorize em Definições > Privacidade e segurança.
3. Siga os passos até ao fim.

Nota: o computador do Servidor recebe os outros Postos pela porta 8443. No Windows, isso só funciona se a rede da loja estiver marcada como privada (ou de domínio), não pública.

## 2. Instalar um Posto

Faça isto em cada computador onde vai trabalhar, **menos no do Servidor** (esse já tem tudo). O Posto e o Servidor têm de ter a mesma versão.

**Windows**

1. Abra o ficheiro do instalador do GestPro **Posto**.
2. Se o Windows avisar, carregue em «Mais informações» e depois em «Executar assim mesmo».
3. Aceite o pedido de administrador e siga os passos até ao fim.

**Ubuntu**

1. Extraia a pasta do Posto para a sua versão do Ubuntu.
2. Abra um terminal nessa pasta.
3. Escreva `sudo ./instalar.sh` e dê a palavra-passe do computador.

**macOS 13 ou posterior**

1. Abra o ficheiro `.dmg` certo para o computador (processador Apple ou Intel). Se não souber, pergunte ao apoio.
2. Arraste o GestPro para a pasta Aplicações.
3. Abra-o. Se o macOS recusar, autorize em Definições > Privacidade e segurança.

Depois, ligue o Posto ao Servidor (ponto 5).

## 3. Primeira entrada

Faça isto no computador do Servidor.

1. Abra os dados de acesso. É um atalho, não uma pasta:
   - **Windows**: abra o menu Iniciar, escreva «Dados de acesso» e abra «Dados de acesso ao servidor GestPro». Aceite o pedido de administrador.
   - **Ubuntu**: procure nas aplicações «Dados de acesso ao servidor GestPro» e escreva a palavra-passe do computador.
   - **macOS**: no Finder, abra Aplicações, depois a pasta «GestPro Servidor», e depois «Dados de acesso».
2. Aponte o «Endereço», a «Impressão digital» e o «Código de arranque». A impressão digital é uma sequência longa que identifica o seu Servidor.
3. Abra o GestPro. Aparece «Ligar ao servidor».
4. Escreva o «Endereço do servidor» e a «Impressão digital do certificado». Carregue em «Ligar».
5. Aparece «Criar o primeiro administrador». Preencha «Código de arranque», «Nome de utilizador», «Nome», «Palavra-passe» (10 caracteres ou mais) e «Repetir a palavra-passe».
6. Carregue em «Criar administrador».
7. Aparece «Guarde o Código de recuperação». **Escreva-o em papel e guarde-o fora do computador, fechado à chave.** Não volta a ser mostrado.
8. Marque «Já guardei o Código de recuperação» e carregue em «Continuar».

Se o ecrã disser «Não se sabe se o administrador ficou criado», carregue outra vez em «Criar administrador». Se já existir, passa à entrada **sem ter mostrado o Código de recuperação**: entre e, no «Início», carregue em «Gerar outro código». Escreva o código novo.

Enquanto aparecer «O código novo vem a caminho. Espere por ele: só se mostra uma vez.», não feche o GestPro.

Sem o Código de recuperação não se abrem as cópias de segurança noutro computador. **Se o perder e o Servidor avariar, os dados podem perder-se. Nós não os conseguimos recuperar nesta versão.**

## 4. Preparar a loja

Faça por esta ordem, com o menu do lado.

1. «Licença»: importe a Licença (ponto 6).
2. «Empresa»: preencha o endereço, os contactos e o «Regime de IVA». Carregue em «Gravar». Sem isto não se emite nada. O nome e o NUIT vêm da Licença.
3. «Utilizadores»: crie uma pessoa para cada empregado, com «Novo utilizador» e «Criar utilizador». Escolha o papel: «Administrador», «Gestor», «Financeiro», «Operador» (quem está ao balcão) ou «Só leitura». Não partilhem contas.
4. «Armazéns»: «Criar armazém».
5. «Produtos»: «Criar produto», um a um. Ou «Importação» para carregar de um ficheiro CSV ou XLSX: escolha «O que importar», «Escolher ficheiro CSV ou XLSX», carregue em «Simular», corrija os erros e só depois grave.
6. «Terminais POS»: preencha «Código» e «Nome» e carregue em «Criar Terminal POS». Em «Armazém», diga de que armazém vende e carregue em «Gravar o armazém».
7. «Postos»: emparelhe os computadores e ligue cada Terminal POS (ponto 5).
8. «Impressora»: em cada computador com impressora (ponto 8).
9. «Cópias de segurança»: configure **no primeiro dia** (ponto 12).

## 5. Emparelhar Postos

O computador onde criou o administrador já fica emparelhado. Para cada um dos outros:

1. No computador do administrador, abra «Postos». Em «Emparelhar outro computador», carregue em «Gerar código de emparelhamento».
2. Aparecem o código, os «Endereços do servidor» e a «Impressão digital».
3. No computador novo, abra o GestPro, escreva o endereço e a impressão digital e carregue em «Ligar».
4. Entre. Aparece «Emparelhar este computador».
5. Escreva o «Código de emparelhamento» e o «Nome deste computador» (por exemplo, «Balcão»). Carregue em «Emparelhar».

O código vale 10 minutos e serve uma só vez.

Para ligar um balcão ao computador: em «Postos», em «Onde funciona cada Terminal POS», escolha o «Terminal POS», escolha o computador em «Passa a funcionar em» e carregue em «Ligar o Terminal POS».

«Desactivar» um Posto tira-lhe o acesso. Não se volta a activar: emparelha-se de novo.

## 6. Licença

### Pedir e importar

1. Abra «Licença». Em «Pedido de licença», carregue em «Copiar» e envie-nos o texto.
2. Quando receber o ficheiro `.lic`, abra «Licença».
3. Em «Importar», escolha o ficheiro em «Importar Licença (ficheiro .lic)».
4. Aparece «Licença aplicada.».

### Ensaiar antes de trabalhar a sério

Podemos enviar-lhe uma Licença de ensaio (do tipo `DEMONSTRACAO`), para experimentar sem emitir nada verdadeiro:

- Todos os ecrãs mostram a faixa «Base de ensaio. O que aqui se emite não tem valor fiscal.».
- Os números começam por `ENS-` (por exemplo, `ENS-FAT/2027/000001`), e as facturas, notas e talões dizem «SEM VALOR FISCAL: DOCUMENTO DE ENSAIO». Os ficheiros para o contabilista (documentos do mês e mapa do IVA) também o dizem, em cada linha.
- Não é o mesmo que o pacote de teste, em baixo: aqui o programa é o normal, e é a Licença que é de ensaio.

**Uma base de ensaio não volta a mudar**, nem com outra Licença. Para trabalhar a sério é preciso outra instalação do Servidor, com dados novos, e por isso outra Licença. **Chame o apoio**, e não apague nada sozinho. Produtos, clientes, fornecedores e stock inicial entram por ficheiro, em «Importação». Os documentos de ensaio não passam, e os Postos emparelham-se de novo.

### Pacote de teste

Um pacote de teste mostra uma faixa amarela («Pacote de teste. O que aqui se emite não tem valor fiscal.») e marca os documentos fiscais com «PACOTE DE TESTE, SEM VALOR FISCAL». Um pacote de teste e um pacote normal **não partilham dados**: um não arranca com a base criada pelo outro, nem repõe as cópias dele.

### Avisos e tolerância

| Aviso no ecrã | O que fazer |
|---|---|
| «A Licença termina dentro de … dias» | Peça-nos a renovação. |
| «A Licença terminou a … Tolerância: faltam … dias» | Tem 15 dias depois do fim. Peça já a renovação. |
| «Instalação em Leitura.» | Importe uma Licença nova. |
| «Excedido: há mais utilizadores activos do que a Licença permite» | Desactive utilizadores ou peça uma Licença maior. |
| «O relógio do servidor está atrasado» | Acerte a data e a hora do computador do Servidor. Se já estiverem certas, ligue-nos. |

Os avisos de fim de Licença só aparecem ao administrador.

### O que se pode fazer em Leitura

- **Pode**: consultar, exportar, fazer cópias de segurança, importar uma Licença e fechar o que ficou a meio, incluindo fechar um caixa aberto.
- **Não pode**: vender, emitir documentos nem começar nada novo.

Sem Licença, a instalação está em Leitura. Os seus documentos ficam sempre consigo.

### Computador novo

Depois de repor uma cópia noutro computador, peça uma Licença nova. Enquanto espera, em «Licença» pode usar «Iniciar o Período provisório» e depois «Iniciar agora» (até 7 dias, uma só vez). Antes, trate da numeração no ecrã «Numeração» (ponto 14).

## 7. Entrar, sair e PIN

1. Escolha «Entrar» e escreva o nome de utilizador e a palavra-passe.
2. No fim, carregue em «Sair».

**PIN** (só para o balcão, só em Postos emparelhados):

1. Entre com a palavra-passe e abra «O meu PIN».
2. Escreva a «Palavra-passe actual», o «Novo PIN» (4 a 6 algarismos; não se aceitam todos iguais, como 0000, nem sequências, como 1234) e «Repetir o PIN». Carregue em «Definir o PIN».
3. Da próxima vez: em «Com PIN», escolha o seu nome, escreva o «PIN» e carregue em «Entrar com o PIN».
4. Para passar a outra pessoa, carregue em «Trocar de operador».

Com o PIN, o ecrã bloqueia após 10 minutos sem uso. Após 5 PIN errados, o PIN bloqueia: entre com a palavra-passe. Após 10 palavras-passe erradas, a conta bloqueia 15 minutos.

## 8. Impressora e gaveta

1. No computador com impressora, abra «Impressora».
2. Escolha «Pela rede» (escreva o «Endereço da impressora» e a «Porta») ou «Fila do sistema» (escolha a «Fila»).
3. Carregue em «Guardar a impressora» e depois em «Imprimir folha de teste».

A gaveta liga-se à impressora e abre numa venda a dinheiro.

## 9. Caixa e vendas no POS

### Abrir o caixa

1. Abra «Sessões de caixa».
2. Conte o dinheiro que está na gaveta antes de começar.
3. Escreva o valor em «Fundo inicial (MT)» (use vírgula: `1500,50`).
4. Carregue em «Abrir caixa».

### Vender

1. Abra «POS» e carregue em «Abrir sessão POS».
2. Leia o código de barras, ou escreva em «Código ou nome do produto (F2)».
3. Confirme as quantidades. «Retirar» tira uma linha.
4. Se for preciso, escolha o cliente em «Pesquisar cliente».
5. Em «Pagamento», escreva «Dinheiro entregue (F4)» ou o valor em «Cartão», «M-Pesa», «e-Mola» ou «Transferência». O ecrã mostra o troco.
6. Carregue em «Concluir a venda (F9)».
7. O talão sai sozinho. Carregue em «Nova venda». Só use «Imprimir talão outra vez» se precisar de outro: sai marcado «2.ª via».

Atalhos: F2 código, F4 dinheiro, F8 valor certo, F9 ou Enter concluir, Esc voltar.

A venda «A crédito» precisa de um cliente escolhido e não está disponível a quem entrou com PIN.

**Se aparecer «Não se sabe se a venda ficou registada»**, carregue em «Repetir a venda». Não vende duas vezes. Não faça a venda de novo à mão.

**Se o talão não sair**, a venda está feita. **Não a repita.** Resolva o papel ou a impressora e imprima de novo. O GestPro pode perguntar «O talão saiu?»: responda com a verdade. Uma nova impressão sai marcada «2.ª via».

### Reforço e sangria

1. Em «Sessões de caixa», carregue em «Ver o caixa aberto».
2. Para pôr dinheiro, carregue em «Reforçar». Para tirar, «Fazer sangria».
3. Escreva «Valor (MT)» e «Motivo» e registe.

### Fechar o caixa

1. No fim do turno, no «POS», carregue em «Fechar a sessão POS». Se houver artigos por vender, o GestPro pede confirmação: «Fechar a sessão».
2. Em «Sessões de caixa», carregue em «Ver o caixa aberto» e depois em «Fechar o caixa».
3. Conte o dinheiro e escreva em «Dinheiro contado (MT)». O ecrã só mostra o esperado depois.
4. Carregue em «Confirmar o fecho».
5. Veja a «Diferença» (falta ou sobra dinheiro) e carregue em «Imprimir o resumo».

«Cancelar o caixa» só serve para um caixa aberto por engano, sem movimentos.

## 10. Anular e devolver uma venda do POS

A venda não se apaga. O GestPro cria uma nota de crédito.

- **Anular** desfaz a venda toda. **Devolver** desfaz só alguns artigos.
- O stock volta a entrar.

1. Abra «Vendas do POS» e carregue no número da venda.
2. Carregue em «Anular a venda» ou em «Devolver artigos».
3. Escreva o «Motivo» (5 caracteres ou mais). Na devolução, indique as quantidades.
4. Em «Dinheiro a devolver, se houver», indique quanto devolve e por que meio.
5. Carregue em «Confirmar a anulação» ou «Confirmar a devolução».

Um «Operador» precisa de um supervisor: no quadro «Aprovação do supervisor», o supervisor escolhe o seu nome em «Supervisor», escreve o «PIN do supervisor» e carrega em «Aprovar». O supervisor tem de ter definido antes o PIN. Devolver por cartão, M-Pesa, e-Mola ou transferência pede um supervisor com permissão para mexer em contas bancárias.

Para devolver dinheiro, precisa de uma sessão POS sua aberta nesse computador.

## 11. Facturas e notas

Não é ao balcão: é para quem tem papel de «Administrador», «Gestor» ou «Financeiro». Nenhum documento emitido se altera ou apaga.

**Factura**

1. Abra «Facturas» e carregue em «Nova factura».
2. Escolha o cliente em «Pesquisar cliente», as datas e as linhas («Juntar linha»).
3. Carregue em «Emitir factura», confira e carregue em «Confirmar e emitir».

**Receber o pagamento**: abra a factura, carregue em «Receber», preencha e carregue em «Registar recebimento».

**Anular um recebimento**: na factura, use «Anular», escreva o «Motivo da anulação» e «Confirmar anulação».

**Nota de crédito** (reduz o valor): na factura, «Emitir nota de crédito». Escreva o «Motivo», as quantidades, «Rever a nota de crédito» e «Confirmar e emitir». **A nota de crédito não repõe stock.** Numa venda do POS, devolva no POS.

**Nota de débito** (aumenta o valor: juros, penalização, acerto de preço): na factura, «Emitir nota de débito», ou em «Notas de débito», «Nova nota de débito».

Para ver o documento: «Abrir PDF». Cada abertura fica registada, e as seguintes saem como «2.ª via».

## 12. Cópias de segurança e chave de recuperação

O GestPro copia de 4 em 4 horas, com o Servidor ligado, e testa o restauro de 7 em 7 dias.

**Configurar (uma vez)**, por esta ordem:

1. Ligue um disco externo ou uma pen **ao computador do Servidor**. Não use uma pasta da rede.
2. Escolha o destino das cópias. Isto faz-se com um comando no computador do Servidor. **Peça ajuda ao apoio** para este passo.
3. Abra «Cópias de segurança» e confirme o «Destino».
4. Carregue em «Código de recuperação e a nossa chave». Em «Podemos nós também abrir as cópias?», responda e carregue em «Guardar a escolha». Sem resposta, não se fazem cópias. Nesta versão, mesmo que autorize, ainda não conseguimos abrir as suas cópias.
5. Volte a «Cópias de segurança», carregue em «Copiar agora» e confirme «Cópia feita».
6. Só agora experimente o código: abra outra vez «Código de recuperação e a nossa chave», escreva-o em «Experimentar o código que guardou» e carregue em «Experimentar».

**Todas as semanas**, abra «Cópias de segurança» e veja «Última cópia boa» e os avisos. Se houver um aviso no «Início», trate-o no mesmo dia.

**Um disco ou dois?** O GestPro escreve num só destino de cada vez.

- **Com um só disco:** deixe-o sempre ligado ao Servidor. Não o leve para casa: as cópias param. Protege de uma avaria, mas não de um roubo ou incêndio.
- **Com dois discos:** um fica ligado, o outro fica fora da loja. O segundo também tem de ser preparado com o comando do destino, antes de servir. Combine as trocas com o apoio, que pode ter de repetir o comando. Depois de cada troca, carregue em «Copiar agora».
- Uma cópia no mesmo disco dos dados não protege de uma avaria.

Se perder o Código de recuperação, gere outro com «Gerar um código novo», enquanto o Servidor funciona. **Não deite fora o código antigo**, se o tiver: as cópias antigas podem precisar dele.

**Repor uma cópia** é trabalho para o apoio. Não tente sozinho.

## 13. Falhas de energia e de rede

Se aparecer «Servidor indisponível», «Base de dados indisponível» ou «O servidor não responde»:

1. **Não repita vendas à mão no programa.** Se ficou a meio, depois verifique em «Vendas do POS» se ficou registada.
2. Confirme que o computador do Servidor está ligado. Espere 2 minutos.
3. Confirme os cabos e o router.
4. Carregue em «Tentar novamente».
5. Se continuar, ligue para o apoio.

Se precisar de vender durante a paragem, use **facturas em papel**.

Se aparecer «Perigo: certificado do servidor inesperado», **não continue**. Avise o administrador e o apoio.

## 14. Facturas em papel (paragem)

Durante a paragem:

1. Passe cada venda num livro de facturas manual, com número e data.
2. Aponte como foi paga.

Depois de tudo voltar, uma pessoa com papel de «Administrador», «Gestor» ou «Financeiro» (o «Operador» não pode):

1. Abra «Facturas» e carregue em «Registar factura de contingência».
2. Escolha o cliente, ou «Consumidor Final».
3. Escreva o «Número do papel», a «Data do papel», a «Data de vencimento», as linhas e o «Total do papel, com IVA (MT)».
4. Escreva os pagamentos.
5. Carregue em «Conferir», compare com o papel e carregue em «Confirmar e registar».

Atenção:

- Depois de registada, **não se pode corrigir**.
- O stock não baixa: registe a saída em «Stock», com «Nova saída».
- O dinheiro entra no caixa que estiver aberto agora, com a data de hoje.
- Não há talão nem PDF. Guarde o papel original.

Este procedimento é provisório até termos a resposta da AT.

### Numeração depois de um restauro ou de um problema

Se o «Início» disser «A numeração está por confirmar», não se emite nada. **Ligue para o apoio antes de decidir.** No ecrã «Numeração», as opções «Continuar» e «Encerrar as séries e abrir outras» **não se desfazem**.

## 15. Mudar de computador

**Mudar um Posto:** instale o Posto no computador novo, emparelhe-o (ponto 5), ligue-lhe o Terminal POS, configure a impressora e «Desactivar» o antigo.

**Mudar o Servidor:** chame o apoio. Em resumo:

1. **Pare de vender e de registar.** O que fizer depois da última cópia não passa para o computador novo. Se precisar de vender, use facturas em papel (ponto 14).
2. Se o Servidor antigo ainda trabalha, faça uma última cópia com «Copiar agora» e confirme «Cópia feita».
3. **Desligue o Servidor antigo e não o volte a ligar à rede.** Os Postos continuam ligados a ele: perdiam-se vendas e ficavam dois servidores a emitir documentos.
4. Confirme que tem o Código de recuperação.
5. Instale o Servidor no computador novo e reponha a cópia com o apoio.
6. Peça uma Licença nova.
7. Decida a numeração com o apoio.
8. Escolha outra vez o destino das cópias.
9. Emparelhe **todos** os Postos outra vez (em baixo).

Se o Servidor antigo avariou, o que se vendeu depois da cópia que vai repor **não está nela**. Guarde os talões e os papéis e trate disso com o apoio.

**Os Postos depois de mudar de Servidor.** O computador novo tem uma «Impressão digital» nova. Os Postos antigos vêm na cópia, mas já não servem.

1. No Servidor novo, ligue a janela com os dados de acesso novos.
2. Escolha «Repor o acesso do administrador». Escreva o «Código de recuperação», o «Nome de utilizador» de um administrador e uma «Nova palavra-passe» (duas vezes). Carregue em «Repor o acesso». Este computador fica emparelhado.
3. **Escreva o Código de recuperação novo** que aparece. Guarde também o antigo, para as cópias já feitas.
4. Em «Postos», use «Desactivar» nos Postos antigos e gere um código para cada computador.
5. Em cada Posto, carregue em «Indicar outro servidor» (aparece com «Servidor indisponível»; no ecrã de entrada é «Mudar de servidor»). Se aparecer «Perigo: certificado do servidor inesperado», o botão é «Indicar a ligação de novo». Escreva o endereço e a impressão digital novos e emparelhe (ponto 5).
6. Em «Postos», ligue outra vez cada Terminal POS ao seu computador.

Não apague nada no computador antigo antes de confirmar que o novo funciona.

## 16. Avisos e o que fazer

| Aviso | O que fazer |
|---|---|
| «Não se confirmou que o último Código de recuperação ficou guardado.» ou «Não se sabe se o código mudou.» | Gere outro código, mesmo que tenha um escrito: pode já não ser o que está a valer. Guarde o novo e **não deite fora os antigos**: abrem as cópias já feitas. |
| «Não se sabe se o acesso foi reposto.» | Volte e experimente entrar com a palavra-passe nova. Se entrar, gere outro Código de recuperação. Se não, repita. |
| «As cópias de segurança precisam de atenção.» | «Ver as cópias de segurança». Ligue o disco. Se continuar, apoio. |
| «A numeração está por confirmar» | Apoio, antes de decidir. |
| «Há séries que só aceitam datas futuras» | Confirme a data do Servidor. Ligue para o apoio. |
| «Há facturas ou notas que não batem certo.» | «Ver a integridade das facturas». Não mexa em nada. Guarde o diagnóstico (ponto 17) e ligue já. |
| «A última verificação das facturas não chegou ao fim.» | Deixe o Servidor ligado de noite. Se repetir, apoio. |
| «Este computador não tem um Terminal POS.» | O administrador liga-o em «Postos». |
| «A gaveta não abriu.» | Abra com a chave. Confirme o cabo da gaveta. |
| «O talão da venda … não saiu.» | Não repita a venda. Reimprima. |

O disco do Servidor não pode ficar cheio. Com menos de 200 MB livres, o GestPro deixa de emitir documentos e não avisa antes. Veja o espaço do disco de vez em quando.

## 17. Pedir ajuda

1. Aponte a mensagem **exacta** do ecrã, ou tire uma fotografia.
2. Aponte o que estava a fazer e a hora.
3. Um administrador entra com o nome de utilizador e a palavra-passe (com o PIN não dá), abre «Licença» e carrega em «Guardar o diagnóstico». O ficheiro fica na pasta das transferências. Envie-o ao apoio.

O ficheiro não leva clientes, produtos, documentos nem palavras-passe. Não há acesso remoto: ninguém entra no seu computador à distância.

**Nunca** diga a sua palavra-passe, o seu PIN ou o Código de recuperação a quem liga a pedi-los.

Contacto do apoio: ______________________

## 18. Actualizar

Antes: faça uma cópia com «Copiar agora», feche o GestPro nos computadores e use só os ficheiros que nós enviarmos. **Primeiro o Servidor, depois cada Posto.** Não remova a versão que está instalada: instale por cima.

| Computador | Servidor | Posto |
|---|---|---|
| Windows | Abra o instalador novo do Servidor e siga os passos. | Abra o instalador novo do Posto e siga os passos. |
| Ubuntu | Extraia a pasta nova, abra um terminal nela e escreva `sudo ./instalar.sh`. | O mesmo, com a pasta nova do Posto. |
| macOS | Abra o `.pkg` novo e siga os passos. | Abra o `.dmg` novo, arraste o GestPro para Aplicações e substitua o antigo. |

No fim, abra cada Posto. Se disser «Versão diferente do servidor», falta actualizar esse Posto. Nunca instale uma versão mais antiga.

## 19. Fechar o mês

Depois de um mês acabar, apura-se o IVA das vendas e fecha-se o mês. Faz-se em «IVA e fecho do mês», no menu, a quem entrou com a palavra-passe; com PIN não aparece. Combine primeiro com o seu contabilista: ele **ainda não validou esta forma de fechar**.

O que este fecho **não** é:

- Não é um resultado. Não tem o custo das vendas: os resultados aparecem maiores do que são.
- Não é o imposto a entregar. Falta o IVA das compras, que o contabilista desconta fora do GestPro.
- Não entrega nada à AT. Continue a entregar o que entrega hoje, a partir do seu sistema actual.

Quem pode: «Administrador» e «Financeiro» apuram, declaram e fecham; «Gestor» só apura e estorna; só o «Administrador» reabre.

**Apurar e fechar**

1. Registe primeiro as facturas em papel com data desse mês (ponto 14).
2. Abra «IVA e fecho do mês» e escolha o mês. Se não estiver na lista, por não ter movimentos, indique-o em «Mês» e carregue em «Abrir o mês».
3. Carregue em «Apurar o IVA». A partir daí já não entram documentos com data desse mês nem dos anteriores. Confira as linhas e o saldo. Se aparecer uma divergência, mostre-a ao contabilista.
4. «Guardar o mapa do IVA (CSV)»: o apuramento num ficheiro, para o contabilista.
5. Veja «O que falta para fechar» e resolva cada ponto:
   - O IVA por apurar: passo 3.
   - Um mês anterior por fechar: feche primeiro esse.
   - Facturas e notas por verificar: «Verificar agora». Também se faz sozinho, uma vez por noite, se o Servidor estiver ligado.
   - Caixas abertos: feche-os (ponto 9).
   - Numeração por confirmar: um administrador decide em «Numeração».
   - Facturas ou notas que não batem certo, ou débitos e créditos diferentes: não mexa em nada e ligue-nos (ponto 17).

   Depois, «Ver outra vez o que falta».
6. Carregue em «Fechar o mês», diga se há facturas em papel por registar, e «Confirmar o fecho». O balancete fica guardado, e não entra mais nada com data desse mês nem dos anteriores.

**Registar a declaração**

Depois de entregar a declaração do IVA à AT, por fora, pode registá-lo: «Registar a declaração», a data e a referência da entrega, e «Confirmar a declaração». Confira antes o saldo que o ecrã mostra. **É definitivo**: depois o apuramento já não se estorna e o mês, fechado, já não se reabre.

**Corrigir**

- Apurado e por fechar: «Estornar o apuramento», escreva o motivo, e «Confirmar o estorno». Só o do último mês apurado. O mês volta a aceitar documentos, e é preciso apurar outra vez.
- Fechado: um administrador carrega em «Reabrir o mês», escreve o motivo, e «Confirmar a reabertura». Só o último mês fechado. O IVA continua apurado: para emitir ou registar documentos desse mês é preciso também estornar o apuramento.
- Se outra pessoa mexer no mês enquanto o está a ver, o GestPro avisa. Confira os valores novos antes de confirmar.

**Os documentos do mês, para o contabilista**

No mesmo ecrã, ou em «Documentos do mês» escolhendo o «Mês», carregue em «Guardar para o contabilista (CSV)». Não é o ficheiro oficial da AT. Só aparece a quem pode exportar a facturação e entrou com a palavra-passe.

Enquanto o mês não estiver fechado, o ficheiro que já entregou **deixa de estar certo** se depois emitir um documento com data desse mês, registar uma factura de contingência com data desse mês, ou cancelar (mesmo noutro mês) uma nota de crédito ou de débito dele. Se isso acontecer, guarde o ficheiro de novo e entregue-o outra vez.

Para ver os saldos, abra «Balancete».

## 20. Levar os seus dados

Um administrador, com palavra-passe, pode abrir «Exportar os dados» e carregar em «Exportar tudo». Funciona também em Leitura. O ficheiro **não é uma cópia de segurança**, não está cifrado e tem dados pessoais: guarde-o num sítio seguro.

## Ainda não disponível nesta versão

Já está decidido como vai ser, mas **ainda não está feito**. Não conte com isto:

- **Actualizar os Postos** a partir do Servidor, e voltar atrás sozinho se falhar. No Ubuntu, o próprio programa instala o `.deb`; a pasta sem internet, com `instalar.sh`, fica como recurso.
- **Pacote de Windows só para actualizar**, mais pequeno (cerca de 3 MB, sem o WebView2).
- Ficheiro mensal para a AT.
- Renovar a Licença pela internet.
- Uma página com todos os avisos.
