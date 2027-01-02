# GestPro Desktop

A edição do GestPro que corre num servidor do próprio cliente, com ou sem internet. Os termos de negócio que não estão aqui mantêm o sentido do glossário do `gespro-frontend`.

## Instalação e postos

**Instalação**:
Um servidor GestPro de uma só empresa, com um só NUIT. Um cliente com duas empresas tem duas Instalações.
_Evitar_: Tenant, instância

**Posto**:
Um computador emparelhado com a Instalação. A Licença limita quantos podem estar activos.
_Evitar_: Terminal, cliente, máquina

**Terminal POS**:
Um ponto de venda, com as suas próprias sessões de caixa. Mantém o histórico quando se troca o Posto onde funciona.
_Evitar_: Posto, caixa

**Base de ensaio**:
Uma Instalação para experimentar e aprender, com uma Licença de demonstração. Todos os seus números começam por `ENS-`, nada do que emite tem valor fiscal, e nunca passa a ser a sério: para isso instala-se outra.
_Evitar_: Modo de teste, demonstração, sandbox

**Emparelhamento**:
O acto de juntar um Posto à Instalação, autorizado por um administrador com um código de uso único.
_Evitar_: Registo, activação

## Licenciamento

**Licença**:
O direito, assinado por nós e com data de fim, de uma Instalação usar uma lista exacta de Módulos dentro de certos limites. Há uma só activa por Instalação.
_Evitar_: Assinatura, subscrição, plano

**Revisão**:
A versão numerada de uma Licença. Uma Revisão superior substitui por inteiro a anterior.

**Licenciador**:
A ferramenta interna com que emitimos Licenças. O cliente nunca a recebe.

**Tolerância**:
Os 15 dias depois do fim da Licença em que tudo continua activo.
_Evitar_: Período provisório, carência

**Período provisório**:
Os 7 dias em que uma Instalação reposta noutro servidor pode operar com a Licença anterior, uma vez por Revisão.
_Evitar_: Tolerância

**Leitura**:
O estado da Instalação inteira sem Licença válida, passada a Tolerância. Consulta-se, exporta-se e fecha-se o que ficou a meio; não se inicia nem se emite nada.
_Evitar_: Bloqueado, suspenso, expirado

**Módulo em Leitura**:
Um só Módulo já usado que perdeu o direito ou uma dependência, enquanto o resto da Instalação continua a gravar.
_Evitar_: Leitura (sem qualificar)

**Excedido**:
Uma Instalação com mais do que a Licença permite, por exemplo depois de renovar com limites mais baixos. Continua a usar o que tem e não pode acrescentar mais.

## Documentos fiscais e cópias

**Série de contingência**:
A série onde se registam as facturas passadas em papel durante uma paragem, com o número e a data originais.
_Evitar_: Série manual

**Registo externo de séries**:
A prova, guardada no servidor mas fora da base de dados, do último número emitido em cada série. Só ela permite continuar uma série depois de um restauro. A cópia que vai com as cópias de segurança pode estar atrasada, por isso não prova.

**Apuramento do IVA**:
As contas do IVA das vendas de um mês acabado, saldadas num só lançamento. A partir daí não se emite nada com data desse mês. Não conta o IVA das compras, por isso não diz quanto há a pagar.
_Evitar_: Fecho do IVA, IVA a pagar

**Estorno do apuramento**:
Desfaz o último apuramento, enquanto o mês não estiver fechado nem declarado, e deixa emitir nele outra vez.
_Evitar_: Anulação, reabertura

**Declaração do IVA**:
O registo de que a declaração de um mês apurado foi entregue, fora do GestPro. É definitivo.
_Evitar_: Submissão, envio à AT

**Fecho do mês**:
O acto que impede qualquer lançamento num mês e nos anteriores, com o balancete guardado. É o fecho do IVA e das receitas, não um resultado.
_Evitar_: Encerramento, fecho de contas, fecho do caixa

**Reabertura**:
Desfaz o último Fecho do mês, com um motivo. Não desfaz o Apuramento do IVA.
_Evitar_: Estorno

**Mês saltado**:
Um mês sem apuramento próprio, anterior ao último apurado. Já não aceita lançamentos, não se apura nem se fecha.
_Evitar_: Mês em falta

**Impedimento**:
O que ainda falta acabar para se poder fechar um mês, como um caixa aberto ou o IVA por apurar.
_Evitar_: Erro, bloqueio

**Código de recuperação**:
O código impresso, entregue ao cliente na instalação, que abre as cópias de segurança e repõe o acesso do administrador.
_Evitar_: Palavra-passe mestra

**Segunda via**:
Qualquer impressão de um documento fiscal depois da primeira bem-sucedida, marcada como «2.ª via».
_Evitar_: Cópia, duplicado

**Exportação integral**:
Tudo o que é da empresa em ficheiros que se abrem sem o GestPro, para o cliente ficar com os seus dados mesmo que deixe de o usar. Não serve para repor a Instalação.
_Evitar_: Cópia de segurança, ficheiro da AT

**Categoria de IVA**:
Normal, reduzida ou isenta: o que um produto é para o IVA. A taxa de cada uma muda com a lei; a categoria do produto não.
_Evitar_: Taxa do produto

**Pacote de taxas**:
O conjunto de taxas legais (IVA, IRPS, INSS) com datas de vigência, assinado por nós. O cliente instala-o, mas não o altera.
_Evitar_: Tabela fiscal, actualização
