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

Em cada computador onde vai trabalhar, que não seja o Servidor, instale o GestPro **Posto**. Os avisos do computador são os mesmos do ponto 1.

O Posto e o Servidor têm de ter a mesma versão.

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
2. Escreva a «Palavra-passe actual», o «Novo PIN» (4 a 6 algarismos, sem repetidos nem sequências) e «Repetir o PIN». Carregue em «Definir o PIN».
3. Da próxima vez: em «Com PIN», escolha o seu nome e carregue em «Entrar com o PIN».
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
7. Imprima com «Imprimir talão» e comece outra com «Nova venda».

Atalhos: F2 código, F4 dinheiro, F8 valor certo, F9 ou Enter concluir, Esc voltar.

A venda «A crédito» precisa de um cliente escolhido e não está disponível a quem entrou com PIN.

**Se aparecer «Não se sabe se a venda ficou registada»**, carregue em «Repetir a venda». Não vende duas vezes. Não faça a venda de novo à mão.

**Se o talão não sair**, a venda está feita. **Não a repita.** Resolva o papel ou a impressora e imprima de novo. O GestPro pode perguntar «O talão saiu?»: responda com a verdade. Uma nova impressão sai marcada «2.ª via».

### Reforço e sangria

1. Em «Sessões de caixa», carregue em «Ver o caixa aberto».
2. Para pôr dinheiro, carregue em «Reforçar». Para tirar, «Fazer sangria».
3. Escreva «Valor (MT)» e «Motivo» e registe.

### Fechar o caixa

1. No fim do turno, no «POS», carregue em «Fechar a sessão POS» e confirme com «Fechar a sessão».
2. Em «Sessões de caixa», abra o caixa e carregue em «Fechar o caixa».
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

**Configurar (uma vez)**

1. Ligue um disco externo ou uma pen **ao computador do Servidor**. Não use uma pasta da rede.
2. Escolha o destino das cópias. Isto faz-se com um comando no computador do Servidor. **Peça ajuda ao apoio** para este passo.
3. Abra «Cópias de segurança» e confirme o «Destino».
4. No ecrã «Código de recuperação», escreva o seu código em «Experimentar o código que guardou» e carregue em «Experimentar».
5. Responda a «Podemos nós também abrir as cópias?» e carregue em «Guardar a escolha». Nesta versão, mesmo que autorize, ainda não conseguimos abrir as suas cópias.
6. Carregue em «Copiar agora» e confirme «Cópia feita».

**Todas as semanas**, abra «Cópias de segurança» e veja «Última cópia boa» e os avisos. Se houver um aviso no «Início», trate-o no mesmo dia.

- Guarde uma cópia fora da loja: um segundo disco que leva consigo.
- Uma cópia no mesmo disco dos dados não protege de uma avaria.
- Se perder o Código de recuperação, gere outro com «Gerar um código novo», enquanto o Servidor funciona.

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

1. Faça uma cópia com «Copiar agora».
2. Confirme que tem o Código de recuperação.
3. Instale o Servidor no computador novo e reponha a cópia com o apoio.
4. Peça uma Licença nova.
5. Decida a numeração com o apoio.
6. Escolha outra vez o destino das cópias.
7. Emparelhe **todos** os Postos outra vez (em baixo).

**Os Postos depois de mudar de Servidor.** O computador novo tem uma «Impressão digital» nova. Os Postos antigos vêm na cópia, mas já não servem.

1. No Servidor novo, ligue a janela com os dados de acesso novos.
2. Escolha «Repor o acesso do administrador», com o Código de recuperação. Este computador fica emparelhado.
3. **Escreva o Código de recuperação novo** que aparece. Guarde também o antigo, para as cópias já feitas.
4. Em «Postos», use «Desactivar» nos Postos antigos e gere um código para cada computador.
5. Em cada Posto, use «Mudar de servidor» ou «Indicar a ligação de novo», escreva o endereço e a impressão digital novos e emparelhe (ponto 5).
6. Em «Postos», ligue outra vez cada Terminal POS ao seu computador.

Não apague nada no computador antigo antes de confirmar que o novo funciona.

## 16. Avisos e o que fazer

| Aviso | O que fazer |
|---|---|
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
3. Abra «Licença» e carregue em «Guardar o diagnóstico». O ficheiro fica na pasta das transferências. Envie-o ao apoio.

O ficheiro não leva clientes, produtos, documentos nem palavras-passe. Não há acesso remoto: ninguém entra no seu computador à distância.

**Nunca** diga a sua palavra-passe, o seu PIN ou o Código de recuperação a quem liga a pedi-los.

Contacto do apoio: ______________________

## 18. Actualizar

1. Faça uma cópia com «Copiar agora».
2. Use só o instalador que nós enviarmos.
3. **Primeiro o Servidor, depois os Postos.** No Windows, corra o instalador novo por cima.
4. Se um Posto disser «Versão diferente do servidor», actualize-o.

Nunca instale uma versão mais antiga.

## 19. Fechar o mês

Nesta versão não há um fecho do mês. Pode:

1. Abrir «Documentos do mês» e escolher o «Mês» para conferir os documentos emitidos, no ecrã.
2. Abrir «Balancete» para ver os saldos.
3. Continuar a entregar à AT o que entrega hoje, a partir do seu sistema actual.

## Ainda não disponível nesta versão

Já está decidido como vai ser, mas **ainda não está feito**. Não conte com isto:

- **Piloto em ensaio:** Licença do tipo `DEMONSTRACAO`, séries começadas por `ENS-` e documentos marcados «SEM VALOR FISCAL: DOCUMENTO DE ENSAIO». Não é a marca «PACOTE DE TESTE, SEM VALOR FISCAL», que já existe e é só dos pacotes de teste.
- **Passar a produção:** começa-se numa base nova. Produtos, clientes e stock entram por ficheiro CSV. Os documentos de ensaio não passam.
- **Actualizar os Postos** a partir do Servidor, e voltar atrás sozinho se falhar. No Ubuntu, o próprio programa instala o `.deb`; a pasta sem internet, com `instalar.sh`, fica como recurso.
- **Fecho do mês:** sem o custo das vendas, com um aviso que fica gravado. Mostra só o IVA das vendas. O contabilista ainda não validou esta forma de fechar.
- Ficheiro mensal para a AT.
- Renovar a Licença pela internet.
- Uma página com todos os avisos.
