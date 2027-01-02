# Guia de apoio por telefone (rascunho para o piloto)

Não há acesso remoto. Você só vê o que o cliente lhe ler, fotografar ou enviar. O guia do cliente é [cliente.md](cliente.md).

## Nunca faça, nem peça ao cliente que faça

- **Mexer na base de dados** (SQL, ferramentas de base de dados).
- **Apagar ficheiros** do GestPro. Em especial: `series/registo.json`, `mostrado.json`, as pastas de dados, as bases `gestpro_antes_…`, a pasta `salvaguardas/`, as cópias.
- **Recuar o relógio** para contornar a Licença. Não funciona e bloqueia a emissão.
- **Instalar uma versão antiga.** O programa recusa, e não se tenta contornar.
- Pedir palavras-passe, PIN ou o Código de recuperação. O cliente escreve-os ele próprio.
- Decidir a numeração sem perceber o motivo. **Não se desfaz.**
- Reinstalar «do zero» para resolver um erro.

## Passar à equipa técnica de imediato

- «Perigo: certificado do servidor inesperado» sem uma razão conhecida (Servidor novo, reinstalação).
- Facturas ou notas que não batem certo, «FATURA_ALTERADA», «PDF_ALTERADO».
- Qualquer decisão em «Numeração» com registo em falta, ilegível ou divergente.
- Restauro que falha com os códigos 3, 8 ou 9, ou mensagem que não está neste guia.
- «ERRO_INTERNO» repetido.
- Dados que parecem desaparecidos, ou suspeita de acesso indevido.
- Código de recuperação perdido **e** Servidor avariado.
- Qualquer caso em que a solução pareça ser apagar ou alterar algo.

Ao passar o caso, envie: a mensagem exacta, o diagnóstico, o que foi feito, a que horas, e o que se tentou.

## Perguntas a fazer

1. O que diz o ecrã, palavra por palavra? (Peça fotografia.)
2. O que estava a fazer? Quando começou?
3. Acontece em todos os Postos ou só num?
4. O computador do Servidor está ligado? Houve falha de energia ou de rede?
5. Mudou algo: computador, router, data, actualização, antivírus?
6. Há venda ou documento a meio? **Se sim, não repetir à mão.** Ver «Vendas do POS» ou «Facturas».
7. Qual a versão? (no diagnóstico, `versoes.json`)
8. Quando foi a «Última cópia boa»?

## Pacote de diagnóstico

1. O cliente entra como administrador **com nome de utilizador e palavra-passe** (com PIN não aparece), abre «Licença» e carrega em «Guardar o diagnóstico».
2. Aparece «Ficheiro guardado em …» (pasta das transferências). Nome: `gestpro-diagnostico-AAAAMMDD-HHMM.zip`.
3. O cliente envia-o.

Contém: versões, base de dados (versão, tamanho, migrações, contagem de linhas por tabela), disco, configuração (só chaves escolhidas), situação da Licença (revisão, validade, limites, módulos), estado das cópias, das séries e das taxas, e os últimos 500 registos desde o arranque.

**Nunca contém**: nomes, clientes, produtos, documentos, NUIT, palavras-passe, segredos, o destino das cópias, nem as mensagens de excepção.

Só sai com o Servidor a responder e com sessão iniciada. Se não der, peça os registos:

| Sistema | Onde |
|---|---|
| Windows | `C:\ProgramData\GestPro\logs` |
| Ubuntu | `journalctl -u gestpro-servidor` |
| macOS | `/Library/Logs/GestPro` |

Os registos em bruto podem ter mais do que o diagnóstico. Trate-os como confidenciais.

## Problemas por mensagem

O ecrã mostra a **mensagem**, não o código. O código (entre parênteses) serve para falar com a equipa técnica.

### Ligação e Servidor

| Mensagem ou ecrã | Causa provável | O que fazer |
|---|---|---|
| «O servidor não responde. …» (SERVIDOR_INACESSIVEL) / «Servidor indisponível» | Servidor desligado, rede, endereço, firewall | Servidor ligado? Serviço «Servidor GestPro» a correr? Mesma rede? Windows: rede privada, não pública. Ubuntu: `sudo ufw allow 8443/tcp`. Depois «Tentar novamente». |
| «Base de dados indisponível» | Serviço da base parado, disco cheio | Reiniciar o computador do Servidor, esperar 2 minutos. Ver o espaço do disco. |
| «Perigo: certificado do servidor inesperado» | Servidor reinstalado ou outro na rede | Confirmar a causa. Só então «Indicar a ligação de novo» com a impressão digital de «Dados de acesso». Sem causa: escalar. |
| «Versão diferente do servidor» | Posto e Servidor com versões diferentes | Actualizar (Servidor primeiro). Nunca baixar a versão. |
| «O servidor não arrancou.» (na instalação) | Pacote de teste sobre normal, dados em falta, versão antiga | Pedir as últimas linhas dos registos. Escalar. |
| «O ecrã bloqueou por falta de uso.» | PIN parado 10 minutos | Entrar outra vez. |

Na primeira ligação, o ecrã fala nos ficheiros `impressao-digital.txt` e `arranque/codigo-administrador.txt`. **Não mande o cliente procurá-los.** Use o atalho «Dados de acesso ao servidor GestPro» (macOS: «Dados de acesso»).

### Entrada e Postos

| Mensagem | O que fazer |
|---|---|
| «Esta conta está bloqueada …» (CONTA_BLOQUEADA) | Esperar 15 minutos. |
| PIN bloqueado (PIN_BLOQUEADO) | Entrar com a palavra-passe; o administrador pode usar «Apagar PIN». |
| «Este computador ainda não é um Posto desta Instalação.» (POSTO_NAO_EMPARELHADO) | Novo código em «Postos»: «Gerar código de emparelhamento». |
| Código de emparelhamento recusado (CODIGO_EMPARELHAMENTO_INVALIDO) | Dura 10 minutos, uma vez. Gerar outro. |
| Limite de Postos (LIMITE_DE_POSTOS) | «Desactivar» um que não se use, ou Licença maior. |

### Licença e relógio

| Mensagem | O que fazer |
|---|---|
| «Instalação em Leitura.» (INSTALACAO_EM_LEITURA) | Ler o motivo em «Licença»; importar Licença. |
| «O ficheiro não foi emitido para este produto, ou o GestPro está desactualizado.» (CHAVE_DESCONHECIDA) | Confirmar que é o ficheiro certo e o pacote certo (teste ou normal). Escalar. |
| Assinatura inválida, outra instalação, revisão inferior (ASSINATURA_INVALIDA, OUTRA_INSTALACAO, REVISAO_INFERIOR) | Pedir o ficheiro certo: pedido novo com «Copiar». Não editar o ficheiro. |
| «O relógio do servidor está atrasado …» (RELOGIO_RECUADO) | Ver abaixo. |
| «Esta Instalação e a Licença não condizem …» (NATUREZA_DIFERENTE) | A base é de ensaio e a Licença não, ou ao contrário. Importar a Licença do tipo certo; se o cliente quer passar do ensaio ao trabalho a sério, ver «Ensaio». |
| «Importe primeiro a Licença desta Instalação …» (LICENCA_EM_FALTA) | Importar a Licença antes de decidir a numeração. |

**Relógio atrasado**

1. Peça a data e a hora do computador do Servidor. Compare com a hora real (tolerância de 5 minutos).
2. Se estiver atrasado, **acerte-o para a hora certa**. Nunca para outra.
3. Se já está certo, o «último instante visto» está errado (o relógio esteve adiantado). Peça à equipa um ficheiro `.desbloqueio`.
4. O administrador importa-o em «Licença»: «Importar desbloqueio do relógio (ficheiro .desbloqueio)».
5. Depois, confirme se há aviso de séries que só aceitam datas futuras. Se houver, escalar.

**Ensaio**

Com uma Licença `DEMONSTRACAO`, a base fica de ensaio logo no primeiro documento: números com `ENS-`, «SEM VALOR FISCAL: DOCUMENTO DE ENSAIO» nos documentos e a faixa «Base de ensaio» em todos os ecrãs. **Não volta a mudar**, nem com outra Licença. Não é a marca «PACOTE DE TESTE, SEM VALOR FISCAL», que é dos pacotes de teste.

Passar a trabalhar a sério é com a equipa técnica: outra Instalação, com base e pasta de dados novas, e outra Licença, pedida por ela. Uma base nova na mesma pasta volta a ficar de ensaio, e uma cópia do ensaio traz a marca. Não peça ao cliente que apague nada: o passo a passo está em `instalacao.md`, «Do ensaio ao trabalho a sério». Produtos, clientes, fornecedores e stock inicial entram por ficheiro; os documentos não passam.

### Emissão, documentos e numeração

| Mensagem | O que fazer |
|---|---|
| Dados da empresa por preencher (EMPRESA_POR_PREENCHER) | «Empresa», preencher e «Gravar». |
| Numeração por confirmar (SERIES_POR_CONFIRMAR) | Ver «Decidir a numeração». |
| «O servidor não consegue gravar o Registo externo de séries. Veja se o disco do servidor tem espaço…» (REGISTO_DE_SERIES_INDISPONIVEL) | **Abaixo de 200 MB livres no disco do Servidor, a emissão pára com esta mensagem.** Não há aviso antes. Libertar espaço fora do GestPro e repetir o pedido. Se houver «Não apague o ficheiro…», escalar. |
| Data anterior ao último documento da série | Usar a data de hoje. Se o último documento tem data futura, o relógio esteve errado: escalar. |
| Stock insuficiente (STOCK_INSUFICIENTE) | Dar entrada em «Stock» ou corrigir por contagem. |
| Falta a taxa de IVA para a data (TAXA_IVA_SEM_VIGENCIA) | Importar o ficheiro `.taxas` em «Taxas». |
| Factura ou PDF alterado (FATURA_ALTERADA, PDF_ALTERADO) | Não mexer. Diagnóstico e escalar. |
| «Não se sabe se a venda ficou registada.» | «Repetir a venda». Não vende duas vezes. |
| «Não foi possível…» ou ERRO_INTERNO | Anotar hora, diagnóstico, escalar se repetir. |

### Caixa e POS

| Situação | O que fazer |
|---|---|
| «Este computador não tem um Terminal POS.» | «Postos»: «Ligar o Terminal POS». |
| «O caixa do Terminal POS … está fechado.» | «Sessões de caixa»: «Abrir caixa». |
| Terminal sem armazém (TERMINAL_SEM_ARMAZEM) | «Terminais POS»: «Gravar o armazém». |
| «Ninguém pode aprovar neste Posto.» | O supervisor define o PIN em «O meu PIN». |
| Diferença no fecho | Não se apaga. Conferir vendas, reforços e sangrias do caixa. |

### Impressão

1. Em «Impressora»: estado «Pronta», «Sem papel», «Tampa aberta», «Não responde» ou «Desconhecido».
2. «Imprimir folha de teste».
3. A venda está feita: **nunca a repetir**.
4. Reimpressão sai «2.ª via».

### Cópias de segurança

| Aviso | O que fazer |
|---|---|
| Sem destino ou sem escolha | Configurar (ver comandos). |
| Destino indisponível, cheio | Ligar o disco; libertar espaço. Um disco FAT32 não aceita ficheiros grandes: usar outro formato. |
| Destino de outra instalação | Não apagar. Usar uma pasta nova. |
| macOS não lê o disco | Dar «Acesso total ao disco». Escalar se não resolver. |
| Teste do restauro falhou | «Copiar agora»; se repetir, escalar. |

## Palavra-passe perdida

- **Administrador:** no ecrã de entrada, «Repor o acesso do administrador»: «Código de recuperação», «Nome de utilizador», «Nova palavra-passe», «Repetir a palavra-passe», «Repor o acesso». Também emparelha esse computador.
- Se a ligação falhar a meio: «Não se sabe se o acesso foi reposto.» → experimentar entrar com a palavra-passe nova; se entrar, gerar outro código; se não, repetir. No primeiro administrador: «Não se sabe se o administrador ficou criado.» → carregar outra vez em «Criar administrador». Se passar à entrada, ninguém viu o Código de recuperação: entrar e, no «Início», carregar em «Gerar outro código».
- «Não se confirmou que o último Código de recuperação ficou guardado.» ou «Não se sabe se o código mudou.»: o cliente gera outro e **não deita fora os antigos**.
- **Outro utilizador:** nesta versão, **o administrador não consegue mudar a palavra-passe de outra pessoa.** Crie um utilizador novo (outro nome) e carregue em «Desactivar» no antigo.
- **Sem Código de recuperação e sem nenhum administrador a entrar:** escalar. Não prometa recuperação.

Código de recuperação perdido, mas o administrador entra: ecrã «Código de recuperação», «Não tenho o código actual», «Gerar um código novo». As cópias antigas podem precisar do código antigo: fazer uma cópia nova a seguir.

## Comandos no computador do Servidor

Windows, PowerShell como administrador:

```
powershell -NoProfile -ExecutionPolicy Bypass -File "C:\Program Files\GestPro Servidor\pacote\instalacao\gestpro-instalacao.ps1" destino "E:\GestPro"
```

Ubuntu:

```
sudo /usr/lib/gestpro-servidor/pacote/instalacao/gestpro-instalacao.sh destino /mnt/copias/gestpro
```

macOS:

```
sudo "/Library/Application Support/GestPro Servidor/pacote/instalacao/gestpro-instalacao.sh" destino "/Volumes/Copias/GestPro"
```

Para repor, troque `destino "…"` por `repor "<pasta da cópia>"`.

Regras do destino: pasta nova ou vazia, disco local ou pen (não rede), fora das pastas do GestPro. Ubuntu: não em `/home`, `/tmp`, `/run` ou `/root`; montar em `/mnt` com `nofail`. Windows: com letra de unidade, sem `$`, `#{` nem aspas no nome. O Servidor reinicia: combine a hora.

## Restauro

Antes:

1. Confirme com o cliente que repor **substitui os dados actuais** e que o feito depois da cópia **não está nela e perde-se**.
   - Mande **parar de vender e de registar** (se for preciso, facturas em papel).
   - Se o Servidor antigo ainda trabalhar, mande fazer uma última cópia com «Copiar agora».
   - Ao mudar de computador: **desligar o Servidor antigo e não o voltar a ligar à rede**. Os Postos continuam presos a ele: perdiam-se vendas e dois servidores emitiam.
2. Escolha a pasta com data que tem `manifesto.json` e `base.cms`.
3. Tenha o Código de recuperação (pedido noutro computador: «Código de recuperação:»). O cliente escreve-o.
4. Em computador novo: instalar o Servidor, arrancar uma vez, depois repor. Se existir, copie `registo.json` do computador antigo para a pasta `series` dos dados, só com a equipa técnica.

Durante: **não fechar a janela**. Se se fechar, repetir o mesmo comando.

Fim: veja o **código de saída**. «O servidor GestPro está outra vez a responder.» **não é sinal de êxito**: também aparece depois de uma falha. Correu bem só com código 0 (a ferramenta diz que a cópia «está reposta»).

Ler o código, logo a seguir ao comando, na mesma janela: Windows (PowerShell) `$LASTEXITCODE`; Ubuntu e macOS `echo $?`.

| Código de saída | Significado | O que fazer |
|---|---|---|
| 0 | Correu bem | Seguir «Depois». |
| 1 | Recusado antes de começar, ou o servidor não voltou a arrancar | Ler a mensagem, que diz qual. Se não arrancou, escalar. |
| 2 | Argumentos ou configuração em falta | Rever o comando. |
| 3 | Cópia incompleta (falta `base.cms`), danificada ou alterada | Experimentar a cópia anterior; escalar. |
| 4 | Cópia de versão mais nova | Actualizar o Servidor primeiro. |
| 5 | Código de recuperação errado | Confirmar o papel. |
| 6 | Servidor ainda a correr ou outro restauro | Esperar e repetir. |
| 7 | Não conseguiu guardar a base actual | Escalar antes de usar `--sem-salvaguarda` (Windows `-SemSalvaguarda`). |
| 8 | Falhou a meio. Se disse «Faltam os documentos.», a base já é a da cópia | Escalar; se for o caso, `--so-documentos`. |
| 9 | Base reposta, faltam PDF ou a Licença anterior | Repetir com `--so-documentos` (Windows `-SoDocumentos`). |
| 10 | Destino inutilizável | Rever as regras do destino. |
| 11 | Disco sem espaço | Libertar espaço. |
| 12 | Pacote de teste e normal misturados, ou um pacote de teste não conseguiu ver de que tipo são os dados do computador | Ler a mensagem, que diz o que fazer. Nada foi alterado. Em caso de dúvida, escalar **antes** de remover ou apagar seja o que for. |

Depois:

1. Decidir a numeração (abaixo).
2. Rever «Postos» e «Utilizadores»: a cópia pode trazer de volta Postos desactivados e pessoas que já saíram. Em computador novo, **todos os Postos se emparelham outra vez** (abaixo).
3. Em computador novo, pedir Licença nova; até lá, «Iniciar o Período provisório» (7 dias).
4. Confirmar o Código de recuperação e o destino das cópias.
5. Reimportar as taxas, se o aviso o pedir.
6. Registar de novo as facturas de contingência feitas depois da cópia.

## Postos depois de um restauro

**Mesmo computador:** a impressão digital não muda. Os Postos que vêm na cópia continuam emparelhados; os emparelhados depois da cópia emparelham-se outra vez. Todos têm de entrar de novo.

**Computador novo:** a impressão digital é nova e cada Posto cria um segredo novo. O emparelhamento que vem na cópia já não serve a ninguém.

1. No Servidor novo, ligar a janela com os «Dados de acesso» novos.
2. «Repor o acesso do administrador» com o Código de recuperação: emparelha essa janela sem código. Pede o «Código de recuperação», o «Nome de utilizador» de um administrador activo e uma «Nova palavra-passe». **Muda essa palavra-passe e o Código de recuperação.** O cliente escreve o novo e guarda o antigo para as cópias já feitas. Com o limite de Postos cheio, substitui o Posto usado há mais tempo.
3. Em «Postos», «Desactivar» os antigos: continuam a contar para o limite.
4. Em cada computador: «Indicar outro servidor» (ecrã «Servidor indisponível») ou «Mudar de servidor» (ecrã de entrada); só com o aviso de certificado é «Indicar a ligação de novo». Depois, endereço e impressão digital novos e «Emparelhar».
5. Ligar outra vez cada Terminal POS.

## Decidir a numeração

Ecrã «Numeração» (administrador). «Voltar a verificar» primeiro. Compare «Último número na base» com «Último número no registo».

- **«Continuar»**: as séries seguem a partir do último número provado. Os números perdidos ficam marcados; **os documentos não voltam**. Só quando o registo prova o último número.
- **«Encerrar as séries e abrir outras»**: séries novas, com 4 caracteres ao acaso (por exemplo, `FAT-7F3K`). Definitivo. É a escolha quando o registo não prova o último número, ou quando tem séries de ensaio e a base é a sério (ou ao contrário). Se a confirmação disser que a base fica de ensaio e o cliente quer trabalhar a sério, **não confirmar** e escalar.

**Em caso de dúvida, não carregue. Escale.** Avise o cliente de que, até decidir, nada se emite: usar facturas em papel.

## Energia, rede e papel

Durante a paragem, o cliente passa facturas em papel. Depois, «Facturas» → «Registar factura de contingência» («Administrador», «Gestor» ou «Financeiro»). Não se corrige depois, o stock não baixa, o dinheiro entra no caixa aberto com a data de hoje. Papéis anteriores a 2023 não se registam. Provisório até resposta da AT.

## Actualizar

1. «Copiar agora».
2. Servidor primeiro, depois os Postos.
3. Nunca uma versão antiga. Não há volta atrás automática: se falhar, escalar sem apagar nada.

## Fechar o mês

Passo a passo no guia do cliente, ponto 19. Ecrã «IVA e fecho do mês»: «Apurar o IVA», «Registar a declaração», «Fechar o mês», e para corrigir «Estornar o apuramento» e «Reabrir o mês».

- É só o IVA das vendas, sem custo das vendas nem IVA das compras; o fecho fica gravado com esse aviso. **Validação do contabilista por obter.** O que se entrega à AT continua a sair do sistema actual.
- Recusado ao fechar: «O que falta para fechar» diz o quê. Caixas abertos e mês anterior por fechar resolve-os o cliente; «Verificar agora» faz a verificação que faltar.
- Facturas ou notas que não batem certo: diagnóstico e escalar. Só quem pode reabrir (Administrador) fecha mesmo assim, com um motivo que fica gravado; não o sugerir sem ver o diagnóstico.
- Débitos e créditos diferentes: não devia acontecer. Diagnóstico e escalar.
- Declaração registada por engano: não se desfaz. Escalar.
- Relógio atrasado: não se apura nem se fecha até o acertar.

## O que dizer com honestidade

- Os instaladores não estão assinados; o Windows e o macOS avisam.
- Em Ubuntu, instalar com `apt` um `.deb` local (ou com o `instalar.sh`) não verifica a assinatura.
- Os documentos do piloto não substituem os do sistema legal actual até a AT autorizar.
- O IVA mostrado não é o imposto a entregar.

## Ainda não disponível nesta versão

Decidido, mas **ainda não feito**:

- Actualização dos Postos pelo próprio programa, com reversão automática. Ubuntu: `.deb`, com a pasta sem internet como recurso.

Também em falta:

- Pacote de Windows só para actualizar (cerca de 3 MB, sem o WebView2).
- Diagnóstico por comando, com o Servidor parado.
- Ficheiro mensal para a AT, renovação pela internet, página de avisos.
- Abrir cópias com a nossa chave.
