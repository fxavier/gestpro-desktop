# Desenho: o que só existe no desktop (fase 2)

Postos, PIN, cópias e restauro, periféricos e pacote de taxas. O gespro não tem nada disto, por isso não há paridade a cumprir. É uma proposta: nada aqui foi construído. Base: `CLAUDE.md`, `GLOSSARY.md`, ADR 0001 a 0003, a análise, `docs/contratos/`, issues #8, #13 e #15, e o código do worktree `fase2` em 2026-12-30 (com a V12 a V14 ainda por gravar no git).

Convenções:

- **«Por confirmar»**: afirmação legal ou fiscal sem fonte.
- As colunas «Classe», «Permissão» e «Tx» são `x-classe`, `x-permissao` e `x-transaccao`. Tx vazia: a transacção do ponto único.
- «Testado aqui»: experiência feita na pasta temporária desta sessão, fora do repositório, com o BouncyCastle 1.84 que o servidor já usa.

## 0. O que muda para todos

### Contradições encontradas

Não alterei nenhum destes documentos. Cada linha precisa de decisão, ou de uma frase nova no documento.

| # | Onde | Conflito | Proposta |
| --- | --- | --- | --- |
| K-1 | ADR 0002: o Período provisório só começa «depois de confirmado o último número de cada série» | O `CLAUDE.md`, mais recente, deixa fechar a série e abrir outra quando não há prova | Ler «confirmado» como «decidido»: continuar com prova, ou encerrar |
| K-2 | ADR 0002: «uma vez por Revisão» | Repor a mesma cópia noutra máquina apaga o registo do uso. Sem internet não se consegue impedir | Aceitar: o ADR já aceita o risco de uma cópia indevida. Dizê-lo no ADR |
| K-3 | `GLOSSARY.md`: o Registo externo é «a prova» do último número | A cópia do registo no destino pode estar atrasada sem se notar (C.3). Só o registo local prova | Precisar o termo |
| K-4 | #15: a chave privada das cópias só abre com o Código de recuperação | Assim o servidor não consegue testar o restauro sozinho, e a análise pede esse teste | Um destinatário local só para o teste (C.2) |
| K-5 | `CLAUDE.md`: o PDF guarda-se uma vez com o seu SHA-256; e toda a impressão depois da primeira leva «2.ª via» | O ficheiro guardado não pode levar a marca | A marca junta-se ao entregar; o guardado não muda (D.4) |
| K-6 | `caixa-e-pos.md`, P-29: o talão «não serve de factura» | «Segunda via» é só de documentos fiscais. Uma loja só com impressora de talões não entregaria factura | Pergunta Q-1 |
| K-7 | `CLAUDE.md`: as taxas chegam «por internet ou USB» | O serviço de internet só existe na fase 3 | Nesta fase, só por ficheiro |
| K-8 | `ligacao-nativa.md`: o Rust só tem quatro comandos e não guarda segredos | O Posto passa a ter um segredo e há comandos de impressão | Alterar o contrato em série, antes das pistas |

### Alterações ao ponto único

A ordem não muda: sessão, módulo, permissão, transacção. O Posto faz parte da sessão. `@Operacao` ganha três marcas, com o valor seguro por omissão:

| Marca (OpenAPI) | Por omissão | Efeito |
| --- | --- | --- |
| `semPosto` (`x-sem-posto`) | falso | Só `consultarSaude`, `consultarArranque`, `criarPrimeiroAdministrador`, `recuperarAdministrador` e `emparelharPosto` dispensam o Posto |
| `porPin` (`x-por-pin`) | falso | Uma sessão aberta por PIN só passa onde for verdadeiro |
| `aprovavel` (`x-aprovavel`) | falso | As permissões fortes que o serviço exige podem vir de um aprovador |

Uma operação nova esquecida fica fechada ao PIN e a máquinas por emparelhar. `OperacoesDoContratoTest` passa a comparar também estas marcas.

`UtilizadorAutenticado` ganha `posto` e `origem`. `Direito` ganha `postos`, com as mesmas regras de `utilizadores` e `armazens`.

### Quem escreve cada coluna de decisão

| Coluna | Lida por | Único escritor |
| --- | --- | --- |
| `posto.desactivado_em` | ponto único, limite | `desactivarPosto`, e a troca feita por `recuperarAdministrador` |
| `sessao.origem`, `sessao.posto` | ponto único | a abertura da sessão; nunca mudam |
| `pin.falhas` | entrada por PIN, aprovação | a tentativa soma; entrar com a palavra-passe ou definir o PIN põe a zero |
| `terminal_pos.posto` | caixa e POS | `ligarTerminalAoPosto` |
| `serie_documento.encerrada_em` | `Series.numerar` | `decidirSeries` |
| `restauro.decidido_em`, `decisao` | `Series.numerar`, Período provisório | `decidirSeries` |
| `copia_config.chave_do_fornecedor` | a cópia | `escolherChaveDoFornecedor` |
| `taxa_iva.vigente_ate` | emissão | aplicação do pacote de taxas |

A idade da última cópia, o bloqueio do PIN, «2.ª via», o fim do Período provisório e o estado do registo externo calculam-se sempre. Não têm coluna.

---

## A. Postos

### Escolha

**Segredo por Posto.** O Emparelhamento troca um código de uso único por um segredo aleatório de 256 bits. O Rust guarda-o e junta-o a todos os pedidos no cabeçalho `X-GestPro-Posto`; a interface nunca o vê. O servidor guarda só o SHA-256.

**A sessão pertence ao Posto.** `sessao.posto` tem de ser o Posto do pedido. Um testemunho levado para outra máquina não serve. Isto também fecha o efeito do ponto «Mudar de servidor» da #15: um testemunho enviado por engano a outro servidor não vale lá nem se pode usar cá sem o segredo.

**Uma sessão aberta por Posto.** Abrir uma termina a anterior desse Posto. Resolve a troca de operador e a janela esquecida pelo gerente.

**Como entra o certificado de um servidor na rede.** Nunca se confia no primeiro certificado visto. O administrador gera um **convite** com três linhas: endereços do servidor, impressão digital e código. No Posto novo cola-se o convite (pen, mensagem) ou escrevem-se os campos. O Rust fixa a impressão digital primeiro e só depois envia o código, por isso um servidor falso nunca o recebe. Os endereços vêm do servidor, porque a janela que gera o convite pode estar em `localhost`.

Como o nome não conta para a confiança, mudar de endereço não obriga a emparelhar de novo: `definir_ligacao` mantém o segredo se a impressão digital for a mesma e apaga-o se for outra. Num servidor com IP por DHCP, o guia recomenda reservar o endereço.

**O primeiro Posto e a última saída.** Se só Postos emparelhados entram, ninguém poderia gerar o primeiro código.

- `criarPrimeiroAdministrador` emparelha a janela que o chama. O código de arranque prova o acesso ao servidor.
- `recuperarAdministrador` faz o mesmo. É a saída quando o único Posto se avariou.
- Se o limite estiver cheio, a recuperação **substitui** o Posto usado há mais tempo e diz qual foi. De outro modo, cada recuperação somava um Posto acima da Licença.

**Alternativas rejeitadas**

| Alternativa | Porquê não |
| --- | --- |
| Endereço MAC ou nome da máquina como identidade | Falsificam-se e mudam. É a mais simples, mas não identifica nada |
| Certificado de cliente (mTLS) | Mais seguro em teoria, mas exige emitir e renovar certificados e mexer no TLS do servidor. Sobre um canal já fixado, o ganho é pequeno |
| Provar o certificado com o código (HMAC), sem impressão digital | Poupa escrever 64 caracteres, mas é um protocolo criptográfico nosso. O convite copiado resolve o mesmo |

### Terminal POS

`terminal_pos.posto` liga os dois: um Posto tem no máximo um Terminal, e o contrário. Mudar de computador é mudar esta coluna; as sessões de caixa e o histórico ficam no Terminal.

- A mudança é permitida **com o caixa aberto**: é o que se precisa quando o computador se avaria a meio do dia.
- Abrir caixa, vender e movimentar dinheiro exigem que o Posto do pedido seja o do Terminal (`TERMINAL_DE_OUTRO_POSTO`). Fechar o caixa não exige, senão um Posto avariado deixava-o aberto.
- Desactivar um Posto não desfaz a ligação; o Terminal aparece «sem Posto activo» até receber outro.

### Limite da Licença

Igual ao dos utilizadores: tranca consultiva `api:limite-de-postos`, contar antes e depois, recusar com `LIMITE_DE_POSTOS`. Uma Licença com limite mais baixo deixa a Instalação Excedida: ninguém perde o Posto e não se junta outro.

**Em Leitura também se emparelha.** Se o único computador se avariar com a Licença expirada, recusar um novo impediria o cliente de ver os seus documentos, o que o `CLAUDE.md` proíbe. O limite é então o da última Licença verificável, mesmo expirada; sem nenhuma, um Posto, ou os que já estiverem activos. Acima disso, primeiro desactiva-se outro.

### Tabelas (dono: `identidade`, salvo indicação)

```sql
CREATE TABLE posto (
    id              uuid        PRIMARY KEY,
    nome            text        NOT NULL CHECK (length(btrim(nome)) BETWEEN 1 AND 60),
    segredo_sha256  bytea       NOT NULL UNIQUE CHECK (octet_length(segredo_sha256) = 32),
    emparelhado_em  timestamptz NOT NULL,
    autorizado_por  uuid        REFERENCES utilizador, -- nulo: código de arranque ou de recuperação
    ultimo_uso_em   timestamptz NOT NULL,              -- ao minuto, como na sessão
    desactivado_em  timestamptz,                       -- nulo = activo; não se reactiva, emparelha-se de novo
    desactivado_por uuid        REFERENCES utilizador
);
CREATE UNIQUE INDEX posto_nome_activo ON posto (lower(nome)) WHERE desactivado_em IS NULL;

CREATE TABLE codigo_emparelhamento (                   -- gasta-se com DELETE ... RETURNING: só um pedido o apanha
    codigo_sha256 bytea       PRIMARY KEY CHECK (octet_length(codigo_sha256) = 32),
    criado_por    uuid        NOT NULL REFERENCES utilizador,
    expira_em     timestamptz NOT NULL
);

DELETE FROM sessao;                                    -- as antigas não têm Posto
ALTER TABLE sessao
    ADD posto  uuid NOT NULL UNIQUE REFERENCES posto,  -- uma sessão por Posto
    ADD origem text NOT NULL CHECK (origem IN ('PALAVRA_PASSE', 'PIN'));

ALTER TABLE terminal_pos ADD posto uuid UNIQUE REFERENCES posto; -- dono: caixa
```

O código tem 16 caracteres do alfabeto de `Codigo` (80 bits) e vale 10 minutos. Basta o SHA-256, e não é preciso bloqueio por tentativas. As falhas **não** gravam uma linha cada uma, para não repetir o defeito de `/recuperacao` descrito na #15: contam-se em memória e registam-se no máximo uma vez por minuto.

### Endpoints

| Operação | Classe | Permissão | Tx | Notas |
| --- | --- | --- | --- | --- |
| `POST /postos/codigos` `gerarCodigoDeEmparelhamento` | MANUTENCAO | `core_tenancy:configurar` | | Devolve código, prazo, impressão digital e endereços. Anula o código anterior de quem o pede |
| `POST /postos` `emparelharPosto` | MANUTENCAO | pública, `x-sem-posto` | | Código e nome |
| `GET /postos` `listarPostos` | CONSULTA | `core_tenancy:ver` | | Com o último uso |
| `DELETE /postos/{id}/activacao` `desactivarPosto` | MANUTENCAO | `core_tenancy:configurar` | | Termina a sessão desse Posto. Recusa o próprio (`POSTO_EM_USO`) |
| `PUT /terminais-pos/{id}/posto` `ligarTerminalAoPosto` | ENCERRAMENTO | `caixa:configurar` | | Também em Leitura, para se poder fechar o caixa |

O segredo segue no cabeçalho de resposta `X-GestPro-Posto-Novo`, nunca no corpo. O Rust apanha-o em qualquer resposta de `pedir`, grava-o com a ligação e retira-o do que entrega. Um só mecanismo serve o Emparelhamento, o arranque e a recuperação, **sem comandos Rust novos**.

Códigos novos: `POSTO_NAO_EMPARELHADO` (401), `CODIGO_EMPARELHAMENTO_INVALIDO` (403; igual para errado, gasto e expirado), `LIMITE_DE_POSTOS`, `POSTO_EM_USO`, `NOME_DE_POSTO_EM_USO`, `TERMINAL_DE_OUTRO_POSTO`. No Rust: `POSTO_NAO_GUARDADO`.

### Falhas

| Caso | O que acontece |
| --- | --- |
| A resposta do Emparelhamento perde-se, ou o disco do Posto está cheio | O código está gasto e fica um Posto sem dono, que conta para o limite. Aparece «nunca usado» e o administrador desactiva-o |
| Dois Postos usam o mesmo código | O `DELETE` só devolve a linha a um |
| Dois códigos para o último lugar | A tranca serializa; o segundo é recusado e o código não se gasta, porque a recusa desfaz a transacção |
| Alguém copia a configuração do Posto para outro computador | Os dois passam por um só Posto e expulsam-se um ao outro da sessão, o que se nota. Não se impede |
| Duas contas do sistema operativo no mesmo computador | Cada uma tem a sua configuração e conta como dois Postos. **Limitação aceite:** no guia, uma conta por Posto |
| Reposição de uma cópia antiga | Postos já desactivados voltam a estar activos (ver C.4) |

### Provas

1. Sem cabeçalho, com segredo errado e com segredo de um Posto desactivado: todas as operações sem `x-sem-posto` recusam. O teste percorre o contrato inteiro e falha se uma nova escapar.
2. Testemunho do Posto A usado com o segredo do Posto B: `SESSAO_INVALIDA`.
3. Dois emparelhamentos simultâneos com o mesmo código, e dois códigos para um lugar: entra exactamente um.
4. O relógio de teste avança 10 minutos e 1 segundo: o código já não serve.
5. Rust: um servidor com outro certificado nunca recebe o código; o segredo não aparece no que `pedir` devolve; mudar o endereço com a mesma impressão digital mantém o segredo, e com outra apaga-o.
6. Licença expirada: substitui-se o único Posto e lê-se uma factura.
7. Recuperação com o limite cheio: o total de Postos activos não aumenta.

**Sem prova automática:** resolução de nomes, DHCP e firewall numa rede com três sistemas reais.

---

## B. PIN do operador

### Escolha

**O PIN abre uma sessão marcada**, `origem = 'PIN'`, e o ponto único só a deixa passar nas operações com `x-por-pin`. A decisão está num só sítio e fecha por omissão.

Alternativa mais simples, rejeitada: abrir uma sessão normal com menos permissões. Falha porque há operações sem permissão, como mudar a palavra-passe, que passariam; e porque um administrador precisa de `vendas:cancelar` no POS sem ficar com `core_tenancy:configurar`.

| O que o PIN pode fazer | O que não pode |
| --- | --- |
| Consultar a sessão, sair, listar módulos e Licença | Mudar palavra-passe ou PIN |
| Produtos do POS, abrir sessão POS, vender, consultar as vendas, imprimir | Cadastros, facturas fora do POS, contabilidade |
| Abrir caixa, reforço, sangria e fecho **(Q-2)** | Utilizadores, Postos, cópias, taxas, Licença, séries |
| Pedir a aprovação de um supervisor | Exportar |

A marca não substitui a permissão: quem entra por PIN continua a precisar de `pos:operar`.

**Regras**

- 4 a 6 algarismos. Recusam-se os repetidos (`0000`) e as sequências (`1234`).
- Cada pessoa define o seu, com sessão por palavra-passe e a palavra-passe actual. Um administrador pode apagá-lo, mas não escolhê-lo.
- Escolhe-se o nome no ecrã e escreve-se o PIN. Só o PIN, sem nome, obrigaria a PINs únicos e diria a quem o define que outro já o usa.
- **Bloqueio sem prazo:** à quinta falha seguida, o PIN dessa pessoa deixa de servir em todos os Postos até ela entrar com a palavra-passe. Um bloqueio de 15 minutos deixaria experimentar 480 PINs por dia, e um de 4 algarismos caía em três semanas. A tentativa conta-se **antes** de comparar, como em `Falhas`.
- A sessão por PIN acaba com 15 minutos sem uso ou 12 horas no total. O ecrã bloqueia-se antes disso e guarda o carrinho só para o mesmo operador.
- O PIN guarda-se em Argon2id, com o mesmo limite de cálculos simultâneos. Quem roubar a base descobre um PIN de 4 algarismos em pouco tempo; por isso ele nunca vale fora de um Posto emparelhado.

### Aprovação do supervisor

**A aprovação vai no próprio pedido que autoriza.** O Posto repete, por exemplo, `POST /pos/vendas/{id}/devolucoes` com `X-GestPro-Aprovador` (utilizador) e `X-GestPro-Aprovacao` (PIN). O ponto único, depois da sessão e do módulo:

1. Verifica a permissão da operação no **operador**, como sempre. A aprovação não a substitui.
2. Se vierem os cabeçalhos numa operação sem `x-aprovavel`, recusa com `PEDIDO_INVALIDO`.
3. Conta a tentativa numa transacção própria, compara o PIN e recusa com `PIN_ERRADO` ou `PIN_BLOQUEADO`. Exige que o aprovador esteja activo e não seja o próprio operador.
4. Entrega o aprovador ao serviço, dentro de `UtilizadorAutenticado`. As permissões fortes já se verificam no serviço, porque dependem do pedido: sem linhas, `devolverVenda` exige `vendas:cancelar`; com linhas, `vendas:devolucoes:processar`; e o meio de pagamento pode exigir outras. Todas passam por uma só função, `exigir(permissao)`: aceita se o operador a tiver ou, senão, se o aprovador a tiver. De outro modo recusa com `APROVACAO_NECESSARIA`.
5. O serviço grava quem aprovou, na transacção da operação: em `venda_devolucao.aprovada_por`, que a V14 já tem, ou no `Auditoria.registar`. Se a operação falhar, a aprovação não existiu. Não é precisa uma tabela nova.

É de uso único e presa à acção por construção: não sobra nada que se possa reutilizar. Se a rede falhar, o supervisor volta a escrever o PIN; o `id` da devolução impede que se faça duas vezes.

Alternativa rejeitada: um pedido de aprovação que devolve um código para usar depois. Exige tabela de pendentes, prazo, consumo e um resumo do pedido para o prender à acção. Só compensa se o supervisor aprovar à distância, o que não se pediu.

Operações aprováveis nesta versão: `devolverVenda`, e `fecharCaixa` e `cancelarCaixa` quando o caixa é de outra pessoa.

O que isto não garante: o supervisor confia no que o ecrã mostra. Uma janela adulterada podia mostrar uma venda e anular outra. O trilho regista a que foi anulada.

### Tabela (dono: `identidade`)

```sql
CREATE TABLE pin (
    utilizador  uuid        PRIMARY KEY REFERENCES utilizador,
    pin         text        NOT NULL,           -- Argon2id
    falhas      integer     NOT NULL DEFAULT 0 CHECK (falhas BETWEEN 0 AND 5), -- 5 = bloqueado
    definido_em timestamptz NOT NULL
);
```

### Endpoints

| Operação | Classe | Permissão | Tx | Notas |
| --- | --- | --- | --- | --- |
| `GET /sessao/operadores` `listarOperadores` | CONSULTA | pública, com Posto | | Nome de quem tem PIN, `pos:operar` e conta activa |
| `POST /sessao/pin` `entrarComPin` | MANUTENCAO | pública, com Posto | própria | Troca de operador: termina a sessão anterior do Posto |
| `PUT /sessao/pin` `definirPin` | MANUTENCAO | sessão por palavra-passe | própria | Pede a palavra-passe actual |
| `DELETE /utilizadores/{id}/pin` `apagarPin` | MANUTENCAO | `admin:gerir_utilizadores` | | Regra «quem pode gerir quem» |

`definirPin` é `propria` pela mesma razão de `mudarPalavraPasse`: a falha tem de ficar gravada mesmo quando recusa. `Pedido`, no Rust, ganha `aprovacao: { utilizador, pin }` opcional, que passa a cabeçalhos. Códigos novos: `EXIGE_PALAVRA_PASSE`, `PIN_ERRADO`, `PIN_BLOQUEADO`, `PIN_FRACO`, `APROVACAO_NECESSARIA`.

### Provas

1. O teste percorre o contrato com uma sessão por PIN de um ADMIN: só passam as operações com `x-por-pin`, e a lista está escrita no teste. Marcar outra por engano fá-lo falhar.
2. 20 PINs errados em simultâneo: no máximo 5 comparações, e fica bloqueado. A palavra-passe desbloqueia; esperar um dia não.
3. PIN certo sem Posto, ou com Posto desactivado: recusado.
4. Anular sem permissão: recusado; com PIN de quem não a tem: recusado; com o do supervisor: passa, e ficam gravados os dois nomes. Falha provocada depois da aprovação: nem anulação nem registo.
5. Repetir o pedido sem PIN: recusado. Os cabeçalhos numa operação que não seja aprovável: recusado.
6. Nenhum PIN nos registos do servidor nem nas mensagens de erro: procura-se o valor no que foi escrito.

---

## C. Cópias, restauro e Registo externo de séries

### C.1 A cópia

**Escolha.** O servidor corre `pg_dump -Fc` do seu próprio pacote e cifra a saída à medida que a lê, directamente para o destino. Nada fica decifrado no disco. O `pg_dump` tira um retrato coerente sem parar as vendas ([PostgreSQL 18](https://www.postgresql.org/docs/18/app-pgdump.html)).

Cada cópia é uma pasta que se escreve como `.parte` e só recebe o nome final quando está completa e relida:

| Ficheiro | Conteúdo |
| --- | --- |
| `<data>/base.cms` | O `pg_dump`, cifrado |
| `<data>/chave.p8` | A chave privada das cópias, cifrada com o Código de recuperação |
| `<data>/licenca.cms` | A Licença em vigor, para o Período provisório |
| `<data>/registo-series.json` | O Registo externo no momento da cópia |
| `<data>/manifesto.json` | Versões, `id` da Instalação, SHA-256 e tamanhos |
| `documentos/<id>.cms` | Cada PDF, cifrado, copiado uma só vez |

- **PDF à parte**, porque nunca mudam: levá-los em cada cópia encheria o destino. Copiam-se **depois** do `pg_dump`: a linha de `fatura_pdf` só se grava com o ficheiro já em disco, por isso todos os que o retrato refere já existem.
- **Não vão na cópia:** a chave da Instalação (levava a Licença para qualquer máquina e contornava o ADR 0002), a chave HTTPS (quem abrisse a cópia podia fazer-se passar pelo servidor) e a chave local de teste. Noutra máquina, a impressão digital é outra, por isso **todos os Postos se emparelham de novo**: o Rust apaga o segredo quando ela muda (A). O administrador entra primeiro com o Código de recuperação, que emparelha a sua janela, e desactiva os Postos antigos para libertar lugares.
- **Quando:** de 15 em 15 minutos o servidor vê se a última cópia boa tem mais de 4 horas. Um computador desligado à hora marcada apanha a cópia ao arrancar, sem mais mecanismo nenhum.
- **Quantas ficam:** as 30 mais recentes e a primeira de cada um dos últimos 12 meses. Nunca se apaga a última que passou o teste.

**O destino indica-se no servidor, com privilégios de administrador:** `gestpro-instalacao destino <pasta>`. Não se escolhe na janela, por três razões:

- em Linux, o serviço tem `ProtectSystem=strict`: só escreve onde uma regra do systemd o permita, e o script tem de a acrescentar;
- em Windows, a conta do serviço precisa de acesso à pasta. Uma conta virtual usa na rede as credenciais do **computador** ([Microsoft](https://learn.microsoft.com/en-us/windows-server/identity/ad-ds/manage/understand-service-accounts)), por isso uma pasta partilhada num grupo de trabalho sem domínio provavelmente recusa-a (**por experimentar**);
- em macOS, um serviço pode precisar de autorização para discos externos (**por experimentar**).

O script cria no destino um ficheiro com o `id` da Instalação. **Sem ele, o servidor não escreve:** uma pen retirada deixa uma pasta vazia, e as cópias iriam para o disco do sistema sem ninguém dar por isso. Se o destino estiver no mesmo volume dos dados, avisa que não protege contra a avaria do disco. Primeira versão: disco ou pen locais; uma pasta de rede só depois de provada.

Alternativas rejeitadas: `pg_basebackup` com arquivo contínuo (perda quase nula, mas é um sistema que ninguém administra numa PME); os Postos guardarem as cópias (dependia de uma janela aberta).

### C.2 Cifra e chaves

**Escolha: CMS** (RFC 5652 e 5083), com AES-256-GCM no conteúdo e RSA-3072 com OAEP para cada destinatário. O `bcpkix`, que já é dependência, faz tudo.

*Testado aqui:* 50 MB cifrados para dois destinatários em cerca de 1,1 s, com 300 MB de memória no máximo. O `openssl cms` 3.6.2 abriu-os só com a chave protegida pelo código, e os dados saíram iguais. Um código errado, um ficheiro cortado e um alterado deram erro. **Atenção:** no ficheiro alterado, o `openssl` escreveu na mesma os dados antes de dar pelo erro; quem abre tem de apagar o resultado se a verificação final falhar.

A vantagem sobre um formato nosso: daqui a dez anos abre-se sem o GestPro.

| Destinatário | Quem abre | Onde vive a privada |
| --- | --- | --- |
| Par das cópias | Quem tem o Código de recuperação | Na base e em cada cópia, em PKCS#8 cifrado com o código (PBKDF2, AES-256) |
| Chave do fornecedor (ADR 0003) | Só nós, se o cliente não recusou | Fora do produto. **Nunca a geramos aqui** |
| Chave local de teste | Só este servidor | Pasta de dados. Nunca vai na cópia |

- **Chave do fornecedor:** recurso embebido `/copias/chaves-de-recuperacao.json`, com o mesmo formato e a mesma regra de `chaves-publicas.json`: nenhum ficheiro externo a altera. Até haver chave de produção é `{}`, as cópias fazem-se só para o cliente, e o ecrã di-lo. O administrador tem de escolher sim ou não ao activar as cópias; não há resposta por omissão. A escolha vale para as cópias seguintes. O texto do contrato é nosso (**por confirmar** com jurista).
- **Chave local de teste:** resolve K-4. Quem a roubar já tem a base inteira no mesmo disco; o que ganha são as cópias antigas. Perdê-la não custa nada: cria-se outra.
- **Trocar o código** segue a decisão da #15: volta a cifrar-se a mesma chave privada, e as cópias antigas abrem com a `chave.p8` de uma cópia posterior e o código novo.
- **Código perdido, com acesso à aplicação:** o administrador gera outro. Sem o antigo não há como abrir a chave privada, por isso nasce um par novo e o ecrã avisa que as cópias anteriores só abrem com o código antigo ou connosco. É também o caminho das instalações da fase 0, que só têm o hash.

### C.3 Registo externo de séries

O centro desta parte. Objectivo: **um número que saiu para um cliente nunca volta a ser dado a outro documento.**

**O que guarda.** Um ficheiro pequeno, `series/registo.json`, na pasta de dados e fora da base: `id` da Instalação e, por série (`FAT/2026`), o último número, a sua data, o hash e o segundo hash. Escreve-se ao lado, sincroniza-se e troca-se, com o `FicheirosNaPasta.substituir` que já existe. A chave é o prefixo com o ano, e não o `uuid` da série: depois de uma reposição, a mesma série pode renascer com outro `uuid`.

**A ordem: COMMIT, depois registo, depois resposta.**

1. *Antes de numerar*, com a série trancada, compara-se a base com o registo. Se não baterem, resolve-se ou recusa-se. Recusa-se também com menos de 200 MB livres (valor por afinar).
2. A transacção grava o documento e o `ultimo_hash` da série. COMMIT.
3. *Depois do COMMIT* e antes de responder, escreve-se no registo o último número **já gravado**, lido da base.
4. Só então o Posto recebe a resposta.
5. Imprimir ou entregar o PDF exige também que o registo já tenha esse número. Fecha o instante em que outro Posto podia ver o documento entre os passos 2 e 3.

O Spring permite-o: uma excepção em `afterCommit` chega a quem chamou, com a transacção já gravada ([documentação](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/transaction/support/TransactionSynchronization.html)). A leitura do passo 3 precisa de uma transacção própria.

Daqui saem duas garantias:

- *tudo o que saiu está no registo*;
- *numa Instalação sã, o registo nunca está à frente da base.* Se estiver, a base recuou. Não há outra explicação.

**Porque não antes do COMMIT.** É a ideia mais intuitiva e está errada. Um COMMIT pode falhar (os gatilhos diferidos que conferem o equilíbrio e as linhas correm aí), e o registo ficava à frente sem a base ter recuado. Um falso alarme e uma reposição verdadeira seriam iguais, e o cliente acabaria a fechar séries sem razão. Escrever antes e depois resolve, mas cria um terceiro estado para interpretar. Escrever em segundo plano, depois de responder, deixa sair um número sem prova.

**O que acontece em cada falha**

| Falha | Base | Registo | Resultado |
| --- | --- | --- | --- |
| Erro antes do COMMIT | n−1 | n−1 | Nada aconteceu; o número não se gasta |
| O COMMIT falha | n−1 | n−1 | Igual |
| A ligação cai durante o COMMIT e não se sabe o resultado | n−1 ou n | n−1 | O Posto repete com o mesmo `id`: recebe o documento, ou emite-o. O passo 1 acerta o registo |
| Corte de energia entre COMMIT e registo | n | n−1 | Nada saiu. Ao arrancar, o registo avança |
| Disco cheio ou erro no passo 3 | n | n−1 | Responde `REGISTO_DE_SERIES_INDISPONIVEL` (503) e diz que o documento **foi** emitido. Não se imprime nem se emite mais até o registo se poder escrever. Repetir o pedido acerta-o e devolve o documento |
| Disco cheio antes de numerar | n−1 | n−1 | Recusa sem gastar número |
| Disco avariado, registo e base perdidos | — | — | Restauro sem prova (C.4) |

**Quando não batem certo**

| Situação | Significa | O que se faz |
| --- | --- | --- |
| Registo = base, hash igual | Normal | Emite |
| Registo < base, e o hash do registo é o desse número na base | O registo atrasou-se | Avança-se o registo sozinho |
| Registo ≤ base, mas o hash é outro | Duas histórias diferentes: alguém emitiu numa base reposta | Bloqueia. Só se resolve encerrando a série |
| **Registo > base** | A base recuou | Bloqueia. O registo **prova** o último número: pode continuar-se |
| O registo tem uma série que a base não conhece | A base recuou para antes de ela existir, por exemplo na passagem de ano | Igual à anterior. **Não se cria a série do zero** |
| Falta o registo, ou não se lê, ou é de outra Instalação, e a base já o tinha usado | Outra máquina, ou ficheiro apagado | Bloqueia, sem prova |
| Falta o registo e a base nunca o usou | Primeira execução desta versão | Cria-se a partir da base |

Bloqueia-se a numeração de **todos** os tipos com `SERIES_POR_CONFIRMAR`. Consultar, exportar, copiar e fechar o caixa continuam.

**A cópia do registo no destino não prova.** O `CLAUDE.md` pede-a e deve existir, mas escreve-se depois da resposta e sem travar a venda: a pen pode estar fora. Uma cópia parada no 110 não distingue «o último foi o 110» de «o último foi o 120 e a pen estava fora». O servidor que o saberia é o que se perdeu. Para provar, a venda teria de parar sempre que o destino faltasse. Serve para três coisas:

- mostrar **pelo menos** até onde se emitiu;
- descobrir que o registo local também recuou, por exemplo numa imagem do disco reposta por inteiro: se o destino está à frente do local, o local deixa de provar;
- evitar nomes de série já usados.

*Limite que fica:* repor uma imagem completa da máquina com o destino desligado não se detecta. Vai no guia: repor sempre pela ferramenta do GestPro.

**Continuar** (com prova). A série salta para o número seguinte ao do registo e herda dele a data e os hashes. Os números perdidos ficam em `serie_lacuna`. A cadeia de hash deixa de ler o documento anterior e passa a ler `ultimo_hash`; hoje, `Faturas.hashAnterior` recusaria com `SERIE_INCOMPLETA`. A verificação de integridade mostra-os como «perdidos no restauro», e não como alteração.

**Encerrar** (sem prova, ou por escolha). As séries abertas recebem `encerrada_em` e nascem outras, com três cuidados:

- **O nome leva quatro caracteres ao acaso**, `FAT-7F3K/2026/000001`, e não `FAT-2`. Se um cliente repuser duas vezes a mesma cópia, a base não sabe que já houve um `FAT-2`, e os números repetiam-se. É o erro mais fácil de cometer aqui. O formato aceite pela AT está **por confirmar**.
- **Vale também para o ano corrente e o seguinte**, mesmo que a base não tenha ainda essas séries. Uma cópia de Dezembro reposta em Janeiro criaria `FAT/2027` do zero, que já podia ter saído. Só dois anos depois se volta ao prefixo simples.
- **A data mínima é o dia da decisão**, para não nascer uma série com datas anteriores às perdidas.

Os documentos perdidos existem em papel e não na base. Se e como se voltam a registar está **por confirmar** (questão C7 do gespro). Nesta versão, o ecrã lista os números e o contabilista trata do resto; o stock e o caixa acertam-se com os movimentos normais.

### C.4 Teste do restauro e restauro

**Teste periódico.** Uma vez por semana, e depois da primeira cópia, o servidor lê a cópia **do destino**, abre-a com a chave local, repõe-na na base vazia `gestpro_prova` e confere: versão das migrações, contagens, débitos iguais a créditos, e último número e hash de cada série iguais aos do `registo-series.json` da cópia. Depois esvazia a base. O instalador cria-a, com o dono `gestpro`: não é preciso dar ao servidor o direito de criar bases. Sem espaço para a segunda base, o teste falha e diz porquê.

O teste não prova que o cliente ainda tem o código impresso. O ecrã de cópias tem «Confirmar o meu código», que o experimenta contra a `chave.p8` do destino.

**Restauro.** `gestpro-instalacao repor <pasta da cópia>`, no servidor e como administrador. Não é um botão da janela: troca a base inteira, e a máquina pode ser nova.

1. Verifica o manifesto e recusa uma cópia de versão mais recente do que o programa.
2. Pede o código. Na mesma máquina, a chave local dispensa-o.
3. Pára o servidor. Se houver base, faz dela uma cópia de salvaguarda.
4. Repõe numa base **nova**, com a conta `gestpro` e nunca com o administrador do PostgreSQL: um ficheiro adulterado pode trazer instruções, e a documentação do [`pg_restore`](https://www.postgresql.org/docs/18/app-pgrestore.html) avisa que se executam. Opções: `--exit-on-error --no-owner --no-privileges`.
5. Acrescenta a linha em `restauro` e apaga as sessões.
6. Troca os nomes das duas bases. Até aqui, uma falha deixa a anterior intacta.
7. Repõe os PDF em falta. **Não apaga** os que sobram: são a prova dos documentos perdidos.
8. **Nunca toca no registo local de séries.** Pôr lá o da cópia apagava a prova.
9. Arranca. As migrações trazem a base à versão instalada.

Depois, a janela pede ao administrador a decisão das séries e mostra os Postos e utilizadores activos **para rever**: a cópia pode ter ressuscitado um Posto desactivado, uma conta de quem já saiu ou uma palavra-passe antiga. O pacote de taxas volta também ao que era e tem de se importar de novo.

### C.5 Período provisório (ADR 0002)

- Só noutra máquina: a Licença da cópia é válida, mas para outra Instalação. Verifica-se tudo menos a regra 7.
- Começa quando o administrador decide as séries e o pede. Dura 7 × 24 h, medidas com o último instante visto, e nunca passa do fim da Tolerância da própria Licença.
- Situação nova `PROVISORIA`, com os módulos e limites da Licença anterior. Calcula-se de `periodo_provisorio.iniciado_em`.
- Importar a Licença da Instalação nova termina-o. Ao fim dos 7 dias sem ela, Leitura. O titular dos documentos continua a ser o da Licença antiga.
- Se o servidor antigo ainda trabalhar, os dois emitem ao mesmo tempo. Não repetem números, porque a máquina nova não tem registo local e abre séries com nome próprio.

### Tabelas

```sql
-- nucleo (séries)
ALTER TABLE serie_documento
    ADD ultimo_hash    text,          -- nulo nas séries sem cadeia: VENDA, SESSAO_CAIXA
    ADD ultimo_hash_completo text,    -- o segundo hash (V13)
    ADD encerrada_em   timestamptz,
    ADD encerrada_por  uuid,
    DROP CONSTRAINT serie_documento_tipo_ano_key;
CREATE UNIQUE INDEX serie_aberta ON serie_documento (tipo, ano) WHERE encerrada_em IS NULL;
-- UNIQUE (prefixo, ano) mantém-se. O gatilho so_avancar_serie passa a recusar reabrir e numerar uma encerrada.

CREATE TABLE serie_lacuna (           -- só acréscimos
    serie        uuid        NOT NULL REFERENCES serie_documento,
    desde        integer     NOT NULL CHECK (desde >= 1),
    ate          integer     NOT NULL,
    decidida_por uuid        NOT NULL,
    decidida_em  timestamptz NOT NULL,
    PRIMARY KEY (serie, desde),
    CHECK (ate >= desde)
);

CREATE TABLE restauro (
    id           uuid        PRIMARY KEY,
    motivo       text        NOT NULL CHECK (motivo IN ('REPOSICAO', 'BASE_ATRASADA', 'REGISTO_EM_FALTA', 'REGISTO_DIVERGENTE')),
    detectado_em timestamptz NOT NULL,
    copia_de     timestamptz,          -- só em REPOSICAO
    decisao      text        CHECK (decisao IN ('CONTINUAR', 'ENCERRAR')),
    decidido_por uuid,
    decidido_em  timestamptz,
    CHECK (num_nulls(decisao, decidido_por, decidido_em) IN (0, 3))
);
CREATE UNIQUE INDEX um_restauro_por_decidir ON restauro ((true)) WHERE decidido_em IS NULL;

CREATE TABLE registo_externo (        -- diz que o registo já existiu: sem ele, bloqueia
    unica       boolean     PRIMARY KEY DEFAULT true CHECK (unica),
    iniciado_em timestamptz NOT NULL
);

-- copias (módulo novo, sempre incluído como o Núcleo)
CREATE TABLE chave_das_copias (
    unica           boolean     PRIMARY KEY DEFAULT true CHECK (unica),
    publica         bytea       NOT NULL,
    privada_cifrada bytea       NOT NULL,
    criada_em       timestamptz NOT NULL
);
CREATE TABLE copia_config (
    unica                boolean     PRIMARY KEY DEFAULT true CHECK (unica),
    chave_do_fornecedor  boolean     NOT NULL,
    decidido_por         uuid        NOT NULL,
    decidido_em          timestamptz NOT NULL
);
CREATE TABLE copia (                  -- uma linha no fim de cada tentativa; não há «em curso»
    id           uuid        PRIMARY KEY,
    tipo         text        NOT NULL CHECK (tipo IN ('COPIA', 'TESTE')),
    iniciada_em  timestamptz NOT NULL,
    terminada_em timestamptz NOT NULL,
    pasta        text,
    erro         text,                -- nulo = correu bem; um código, nunca a saída do pg_dump
    CHECK (pasta IS NOT NULL OR erro IS NOT NULL)
);

-- licenciamento
CREATE TABLE periodo_provisorio (     -- só acréscimos
    instalacao_anterior text        NOT NULL,
    revisao             integer     NOT NULL,
    iniciado_em         timestamptz NOT NULL,
    iniciado_por        uuid        NOT NULL,
    PRIMARY KEY (instalacao_anterior, revisao)
);
```

`restauro` escreve-se em dois momentos: a ferramenta ou o arranque criam a linha, `decidirSeries` completa-a uma vez. `identidade` define um gancho para a troca do Código de recuperação e `copias` implementa-o, na mesma transacção. Um teste confirma que está registado.

### Endpoints

| Operação | Classe | Permissão | Tx | Notas |
| --- | --- | --- | --- | --- |
| `GET /copias` `consultarCopias` | CONSULTA | `core_tenancy:ver` | | Idade, último teste, destino, erro. Avisa a partir de 24 h |
| `POST /copias` `copiarAgora` | MANUTENCAO | `core_tenancy:configurar` | própria | Responde 202 e continua em segundo plano |
| `PUT /copias/chave-do-fornecedor` `escolherChaveDoFornecedor` | MANUTENCAO | `core_tenancy:configurar` | | |
| `POST /codigo-de-recuperacao` `gerarCodigoDeRecuperacao` | MANUTENCAO | `core_tenancy:configurar` | própria | Palavra-passe, e o código actual se o tiver |
| `POST /codigo-de-recuperacao/confirmacao` `confirmarCodigo` | MANUTENCAO | `core_tenancy:configurar` | própria | Só diz se abre |
| `GET /series/registo` `consultarRegistoDeSeries` | CONSULTA | `core_tenancy:ver` | | Base, registo local e destino, lado a lado |
| `POST /series/decisao` `decidirSeries` | MANUTENCAO | `core_tenancy:configurar` | | `CONTINUAR` recusado com `SEM_PROVA` se o registo local não provar |
| `POST /licenca/periodo-provisorio` `iniciarPeriodoProvisorio` | MANUTENCAO | `core_tenancy:configurar` | | Recusas: `SERIES_POR_CONFIRMAR`, `PERIODO_PROVISORIO_JA_USADO` |

Todas passam em Leitura. Nenhuma aceita sessão por PIN.

### Falhas das cópias

| Caso | Resposta |
| --- | --- |
| O `pg_dump` morre a meio | O fluxo acaba como se tivesse corrido bem. Só o código de saída o distingue: verifica-se **antes** de dar o nome final |
| Destino cheio, retirado ou trocado | Falha registada, `.parte` apagada na vez seguinte, aviso no ecrã. As vendas continuam |
| Disco FAT32 com ficheiro acima de 4 GB | Falha com mensagem própria |
| Serviço parado a meio | O `pg_dump` filho é terminado; a próxima verificação repete |
| Cópia adulterada no destino | O GCM recusa-a. Uma cópia **falsa**, feita de raiz com a chave pública, passaria: por isso o passo 4 não usa o administrador da base |
| Código perdido e chave do fornecedor recusada | As cópias perdem-se. É o que o ADR 0003 diz, e o ecrã repete-o ao recusar |

### Provas

**Séries**

1. *Restauro com registo em dia:* emitir 5, copiar, emitir 3, repor. Emitir é recusado; continuar dá o número 9; o hash do 9 liga ao do 8; a integridade mostra 6 a 8 como perdidos.
2. *Restauro sem registo:* o número seguinte tem outro prefixo. Repor **duas vezes** a mesma cópia e emitir de cada vez: nenhum número se repete. O teste falha com um sufixo sequencial.
3. *Registo atrasado:* só com a cópia do destino, `CONTINUAR` dá `SEM_PROVA`.
4. *Passagem de ano:* cópia em Dezembro, emissão em Janeiro, reposição sem registo: não nasce `FAT/2027`. Com registo local, bloqueia porque o registo tem uma série que a base não conhece.
5. *Falhas injectadas* em cada passo: COMMIT que falha num gatilho diferido (o registo não avança), registo que não se escreve (503, sem PDF, sem nova emissão; repetir devolve o mesmo número).
6. *Processo morto* entre COMMIT e registo, com um processo real terminado à força: ao arrancar, o registo avança sozinho.
7. *Propriedade:* 8 Postos a emitir com falhas ao acaso. Todo o número que chegou a uma resposta está no registo.
8. *Mutação:* trocar a ordem para «registo antes do COMMIT» tem de fazer falhar o teste 5.

**Cópias**

9. Abre com o código e com o `openssl`; não abre com outro código nem sem chave; continua a abrir depois de trocar o código, com a `chave.p8` nova.
10. Matar o `pg_dump` a meio: não aparece cópia nova e a idade não rejuvenesce.
11. Sem o ficheiro que marca o destino: nada se escreve.
12. O teste do restauro falha se se alterar um octeto da cópia, ou uma linha de `partida` antes de a fazer.
13. Procurar na cópia a chave da Instalação e o NUIT às claras: não estão lá.
14. Em Leitura: copia-se, decide-se e gera-se código.
15. No CI, em cada sistema com instalador: `destino`, cópia, `repor`, emitir.

**Sem prova automática:** corte de energia verdadeiro, discos que mentem no `fsync`, pen arrancada a meio, pasta partilhada de Windows, autorizações de disco externo no macOS, suspensão do computador.

---

## D. Periféricos

### D.1 Quem decide o quê

**O servidor compõe os octetos ESC/POS e o Rust entrega-os.** O que diz o talão, a «2.ª via», a largura, os acentos, o corte e o impulso da gaveta são do servidor, em Java. O Rust não conhece talões, só uma impressora e uma sequência de octetos.

- As regras ficam num só sítio e testam-se sem Tauri.
- O Java já tem as páginas de código; em Rust seria mais uma tabela ou dependência.
- O contrato entre os dois é mínimo e muda pouco.

Alternativa rejeitada: o servidor manda linhas e estilos e o Rust gera o ESC/POS. Obriga a um formato intermédio, com testes dos dois lados. Só faria sentido para impressoras com outra linguagem, que não estão no âmbito.

### D.2 Como chegam à impressora

| Ligação | Windows 10 e 11 | Ubuntu 24.04 e 26.04 | macOS |
| --- | --- | --- | --- |
| **Rede**, TCP 9100 | `std::net::TcpStream` | igual | igual |
| **USB**, pela fila do sistema | Spooler, dados `RAW` | `lp -o raw` (CUPS) | `lp -o raw` (CUPS) |

**USB pela fila do sistema, e não directamente.** O acesso directo exigiria, segundo a documentação do [`nusb`](https://docs.rs/nusb/latest/nusb/), o controlador WinUSB em Windows, regras `udev` em Linux, e não funciona em macOS com um dispositivo que o sistema já controle. Obrigava a trocar o controlador da impressora de cada cliente.

O que verifiquei:

- **Windows:** `OpenPrinter`, `StartDocPrinter` com `RAW`, `WritePrinter` é o caminho documentado pela [Microsoft](https://learn.microsoft.com/en-us/windows/win32/printdocs/sending-data-directly-to-a-printer). Os controladores de fabricantes deixam de ter actualizações normais em Julho de 2027, mas continuam a instalar-se e a funcionar ([plano](https://learn.microsoft.com/en-us/windows-hardware/drivers/print/end-of-servicing-plan-for-third-party-printer-drivers-on-windows)). Um controlador que não aceite `RAW` obriga a usar o «Generic / Text Only».
- **Ubuntu:** o 24.04 tem o CUPS 2.4.7 e o 26.04 o 2.4.16 (Launchpad, consultado hoje). Nos dois, a opção `raw` está no código-fonte (`cups/util.c`), embora o manual do `lp` não a mencione.
- **macOS:** esta máquina tem o CUPS 2.3.4. Outras versões estão por ver.
- **Risco a prazo:** as filas «raw» estão anunciadas para sair no [CUPS 3.0](https://github.com/OpenPrinting/cups/issues/103). Nenhum dos sistemas suportados o usa. A impressora de rede não depende disto, por isso **recomendamos rede** a quem ainda vai comprar.

**Dependências.** Rede e `lp` só precisam da biblioteca padrão. Windows precisa de `windows-sys`, já presente no `Cargo.lock` por via de outras dependências. Como o cliente proíbe `unsafe`, essas chamadas ficam num crate pequeno à parte, só para Windows; a proibição mantém-se no resto.

**O crate [`printers`](https://crates.io/crates/printers) 2.3.0 parecia servir e não serve.** Li o código: em Linux e macOS grava o talão em `/tmp` com um nome previsível e não o apaga; em Windows ignora o resultado do `WritePrinter` e diz que correu bem mesmo quando falhou.

### D.3 Talão, acentos, papel e gaveta

- **Página de código por impressora.** O número a enviar com `ESC t` depende do modelo. Na lista da Epson, 3 é PC860, 16 é WPC1252 e 19 é PC858; outros fabricantes usam outros números. *Testado aqui no Java 25:* `windows-1252` cobre todas as letras portuguesas, `«»`, `–` e `€`; PC858 só não tem `–`; PC860 e PC850 não têm `–` nem `€`. Por omissão, 1252. O que não existir na página troca-se por um equivalente («–» por «-»), nunca por lixo.
- **Folha de teste:** imprime «ção, ÁÉÍÓÚ, ãõ, ª º» em cada página, com o número ao lado. Quem instala escolhe a linha que saiu bem.
- **Largura:** 32 colunas em 58 mm; 42 ou 48 em 80 mm, conforme o modelo. A folha de teste traz uma régua.
- **Gaveta:** o impulso (`ESC p`) vai nos mesmos octetos, só na primeira impressão de uma venda com dinheiro. Uma «2.ª via» nunca a abre. Sangria e reforço também a abrem. Não há botão de abrir sem movimento: se a impressora falhar, usa-se a chave.
- **Quem compõe:** Faturação compõe os documentos fiscais; o Caixa, o resumo do fecho.

### D.4 «2.ª via» e registo de impressões

O registo é de Faturação. Regra: **é «2.ª via» se já houve alguma impressão desse documento que não se saiba ter falhado.**

1. O Posto pede a impressão, com um `id` seu. O servidor tranca o documento, decide a marca, grava a linha e devolve os octetos.
2. O Rust envia-os e diz o que aconteceu.
3. O Posto comunica o resultado. Só `FALHOU` faz com que a próxima volte a ser a primeira.

Se o Posto morrer entre 1 e 3, não se sabe se saiu papel, e a seguinte leva «2.ª via». O contrário deixaria circular dois originais.

| Ligação | Como se sabe que imprimiu |
| --- | --- |
| Rede | Antes, pergunta-se o estado (`DLE EOT`): tampa aberta ou falta de papel recusam logo. No fim dos dados envia-se `GS r 1`. Não é um comando imediato, e sem papel a impressora [não o executa](https://www.manualslib.com/manual/1597302/Epson-Tm-T88.html?page=43): uma resposta indica que tudo o que vinha antes foi tratado. Sem resposta em 10 s, `SEM_CONFIRMACAO` |
| Fila do sistema | Só se sabe que a fila aceitou. O próprio Windows avisa que pode marcar «impresso» logo ao entregar ([documentação](https://learn.microsoft.com/en-us/windows/win32/printdocs/job-info-1)). O resultado é sempre `SEM_CONFIRMACAO` |

`SEM_CONFIRMACAO` conta como impresso. Se o papel não saiu, o operador carrega em «Não saiu»: grava-se `FALHOU` com o seu nome. É um caminho para tirar dois originais, por isso o relatório de impressões mostra-o. Com a fila parada, o trabalho pode sair mais tarde; antes de «Não saiu», o ecrã lembra que se deve limpar a fila.

**A4.** O PDF abre no programa do sistema, como hoje (`abrir_pdf`), e imprime-se daí, com o diálogo do sistema. Não é preciso código novo no Rust. Mas quem tem o ficheiro aberto pode imprimi-lo as vezes que quiser, e não o sabemos. Por isso **conta a entrega do ficheiro**: a primeira vai sem marca e as seguintes com «2.ª via», escrita pelo PDFBox sobre uma cópia em memória. O ficheiro guardado e o seu SHA-256 não mudam. Consultar a factura faz-se no ecrã, sem PDF.

### D.5 Leitor de códigos

É um teclado. Não há código Rust. No ecrã do POS, uma rajada de teclas com menos de 50 ms entre elas, terminada em Enter, é uma leitura; o foco nunca se perde. O leitor configura-se para acabar em Enter. Códigos só com algarismos funcionam em qualquer teclado; num teclado português, os símbolos podem sair trocados se o leitor estiver em inglês. Teste no guia de instalação.

### Tabelas (dono: `faturacao`)

```sql
CREATE TABLE impressao (              -- só acréscimos
    id             uuid        PRIMARY KEY,        -- do Posto: repetir devolve o mesmo
    documento_tipo text        NOT NULL,
    documento_id   uuid        NOT NULL,
    formato        text        NOT NULL CHECK (formato IN ('TALAO', 'A4')),
    segunda_via    boolean     NOT NULL,           -- o que foi impresso; não se recalcula
    pedida_por     uuid        NOT NULL,
    posto          uuid        NOT NULL,
    pedida_em      timestamptz NOT NULL
);
CREATE INDEX impressao_documento ON impressao (documento_tipo, documento_id);

CREATE TABLE impressao_resultado (    -- só acréscimos; sem linha = não se sabe
    impressao     uuid        PRIMARY KEY REFERENCES impressao,
    resultado     text        NOT NULL CHECK (resultado IN ('IMPRESSA', 'SEM_CONFIRMACAO', 'FALHOU')),
    motivo        text,
    registado_por uuid        NOT NULL,
    registado_em  timestamptz NOT NULL
);
```

Só cabe um resultado por impressão. Por isso, numa impressão pela fila, o Posto só o envia quando o operador responde «Não saiu» ou passa à venda seguinte. Até lá vale «não se sabe», que conta como impresso.

A impressora escolhida é do Posto e vive na configuração do Rust: ligação, largura e página de código. A interface envia as duas últimas em cada pedido de impressão.

### Endpoints

| Operação | Classe | Permissão | PIN | Notas |
| --- | --- | --- | --- | --- |
| `POST /faturas/{id}/impressoes` `imprimirDocumento` | MANUTENCAO | `faturacao:ver` | sim | Talão em base64. As notas têm a sua, com `faturacao:leitura` |
| `PUT /impressoes/{id}/resultado` `registarResultado` | MANUTENCAO | `faturacao:ver` | sim | |
| `GET /faturas/{id}/impressoes` `listarImpressoes` | CONSULTA | `faturacao:ver` | não | |
| `POST /impressoes/prova` `folhaDeTeste` | CONSULTA | sessão | sim | Não grava nada |
| `GET /faturas/{id}/pdf` `descarregarFatura` (já existe) | passa a MANUTENCAO | `faturacao:ver` | não | Passa a registar a entrega. Continua com transacção própria |

As de impressão são MANUTENCAO e não ESCRITA: em Leitura, o cliente imprime os seus documentos.

### Comandos Rust

| Comando | Argumentos | Resultado |
| --- | --- | --- |
| `listar_impressoras` | — | Nomes das filas do sistema |
| `obter_impressora`, `definir_impressora` | ligação, largura, página de código | A configuração deste Posto |
| `estado_impressora` | — | `PRONTA`, `SEM_PAPEL`, `TAMPA_ABERTA`, `INACESSIVEL`, `DESCONHECIDO` |
| `imprimir` | `conteudo` em base64, até 1 MB | `IMPRESSA`, `SEM_CONFIRMACAO` ou falha |

Falhas: `SEM_IMPRESSORA`, `IMPRESSORA_INACESSIVEL`, `SEM_PAPEL`, `TAMPA_ABERTA`, `ENVIO_INTERROMPIDO`. O último é o caso ambíguo: a ligação caiu a meio e pode ter saído papel. Conta como `SEM_CONFIRMACAO`. O nome da fila vai como argumento separado para o `lp`, nunca por uma shell. Um trabalho de cada vez por impressora.

**Uma falha aqui nunca toca na venda:** imprime-se depois do COMMIT e da resposta.

### Provas

1. Octetos do talão comparados com ficheiros de referência, em 32, 42 e 48 colunas e em cada página de código. Nenhuma linha passa da largura, com nomes de 200 letras e valores no limite.
2. Impressora falsa em TCP, nos quatro alvos do CI: recebe exactamente os octetos; simula falta de papel, tampa aberta, silêncio, resposta lenta e ligação cortada a meio. Cada caso dá o resultado esperado.
3. Fila falsa: em Linux, um CUPS no CI com uma fila que escreve para ficheiro; compara octeto a octeto. Em Windows, uma fila com porta para ficheiro (**por experimentar no runner**). Em macOS, um `lp` substituto que confirma os argumentos.
4. Vias: primeira sem marca; segunda com marca; primeira `FALHOU` e a seguinte sem marca; primeira sem resultado e a seguinte com marca; duas ao mesmo tempo, só uma sem marca.
5. A gaveta só abre na primeira via de uma venda com dinheiro.
6. A impressora falha: a venda, o stock e o caixa estão gravados.
7. Duas entregas do PDF: a segunda tem o texto «2.ª via»; o ficheiro guardado tem o mesmo SHA-256.

**Só com hardware:** que o papel sai legível, corta e abre a gaveta; os acentos em cada modelo; `RAW` com cada controlador; `GS r` em impressoras de outras marcas; o leitor com teclado português.

---

## E. Pacote de taxas

### Escolha

**O mesmo envelope da Licença, com outra chave.** Um JWS num ficheiro `.taxas`, com o cabeçalho exacto `{"alg":"Ed25519","kid":"<kid>","typ":"gestpro-taxas+jws"}`. As chaves públicas estão em `/taxas/chaves-publicas.json`, `{}` até haver as de produção. A chave das licenças nunca serve aqui, e o `typ` impede a troca. A verificação dos passos 1 a 3 sai de `VerificadorDeFicheiros` para um sítio comum.

```json
{ "versao": 1, "numero": 4, "emitidoEm": "2027-01-10T08:00:00Z",
  "iva": [ { "taxa": "0.16", "desde": "2023-01-01", "ate": null } ],
  "irps": [], "inss": [] }
```

- **Leva sempre a tabela inteira**, não só o que mudou: quem saltou três pacotes instala só o último.
- `numero` só cresce (`PACOTE_ANTERIOR`). Repetir o mesmo não faz nada. Serve em qualquer Instalação.
- **O pacote não reescreve o passado:** pode acrescentar taxas e mudar `vigente_ate`. Se faltar uma linha que a base já tem, recusa-se inteiro (`TAXAS_INCOMPLETAS`). Encurtar uma vigência para antes de um documento já emitido também se recusa.
- IRPS e INSS guardam-se dentro do ficheiro original e só se interpretam quando houver RH.
- As taxas da migração contam como pacote 0, com a data da versão do programa.
- Idade: mostra-se «taxas de 10/01/2027». Aviso ao fim de 12 meses, sem bloquear.

Alternativa rejeitada: pôr as taxas na Licença. Junta duas chaves com riscos diferentes, e um cliente com a Licença expirada ficaria com taxas antigas.

**O problema que isto não resolve sozinho.** Hoje `produto.taxa_iva` guarda o número 0,16. No dia em que a lei passar a 0,17, todos os produtos continuam a 0,16 e **todas as vendas são recusadas** com `TAXA_IVA_SEM_VIGENCIA` até alguém os editar um a um. Proposta: cada taxa leva uma categoria (`NORMAL`, `REDUZIDA`, `ISENTA`), o produto guarda a categoria e a emissão procura a taxa em vigor. Os documentos continuam a guardar o valor, e a paridade não muda. É uma alteração a `produto`, à API e à importação, por isso custa pouco agora e muito depois (Q-4).

### Tabelas (dono: `nucleo`)

```sql
CREATE TABLE pacote_taxas (           -- só acréscimos
    numero       integer     PRIMARY KEY CHECK (numero > 0),
    emitido_em   timestamptz NOT NULL,
    ficheiro     text        NOT NULL, -- o JWS inteiro
    aplicado_por uuid        NOT NULL,
    aplicado_em  timestamptz NOT NULL
);
-- Se Q-4 for aceite:
ALTER TABLE taxa_iva ADD categoria text NOT NULL CHECK (categoria IN ('NORMAL', 'REDUZIDA', 'ISENTA'));
-- e uma restrição de exclusão: uma só taxa por categoria em cada dia.
```

### Endpoints

| Operação | Classe | Permissão | Notas |
| --- | --- | --- | --- |
| `PUT /taxas` `importarTaxas` | MANUTENCAO | `core_tenancy:configurar` | Passa em Leitura, como o `CLAUDE.md` exige |
| `GET /taxas` `consultarTaxas` | CONSULTA | sessão | Número, data e idade |

### Provas

1. Vectores num ficheiro do contrato, como os da Licença: assinado por chave de licença, `typ` trocado, alterado, incompleto, número inferior. Cada um dá o seu código.
2. Uma taxa que muda à meia-noite de Maputo: a factura das 23:59 leva a antiga e a das 00:00 a nova, sem editar o produto.
3. Uma factura antiga continua a passar na verificação de integridade.
4. Em Leitura, importa-se.
5. Falha a meio: ou entra tudo, ou nada.

---

## F. Leitura: resumo

| Área | Continua | Pára |
| --- | --- | --- |
| Postos | Emparelhar dentro do limite da última Licença, desactivar, mudar o Terminal de Posto | — |
| PIN | Entrar, trocar, fechar o caixa | Vender, abrir caixa, sangria, reforço |
| Aprovação | Nas operações que passam | Anular: é EMISSAO |
| Cópias | Tudo: agendadas, à mão, teste, restauro, códigos | — |
| Séries | Decidir depois de um restauro | Emitir |
| Impressão | Documentos existentes, com «2.ª via» | — |
| Taxas | Importar | — |

Um Módulo em Leitura não pára nada disto: Postos, cópias e taxas são do Núcleo.

---

## G. Pistas

### Primeiro, em série (N-D)

Na thread principal, porque são ficheiros que todos lêem:

1. Decisões K-1 a K-8 e Q-1 a Q-5.
2. Migrações, uma por pista, e jOOQ.
3. `api-v1.yaml`, `CodigoErro`, as três marcas de `@Operacao`, `UtilizadorAutenticado`, `Direito.postos`, `Situacao.PROVISORIA`.
4. `ligacao-nativa.md`, `instalacao.md` e o contrato novo `taxas-v1.md` com vectores.
5. Em `Series`: `numerar` passa a ter o par `registarHash`, e a emissão lê o hash anterior da série. **Deve entrar já no núcleo de emissão do bloco 1.** Hoje `Faturas.hashAnterior` lê o documento anterior, e `Series.java` está a ser alterado neste momento sem o hash; as notas e a Factura-Recibo copiariam a leitura antiga.

### Em paralelo

| Pista | Escreve só em | Depende de | Pode começar |
| --- | --- | --- | --- |
| D1 Postos, PIN e aprovação | `identidade`, `api` | N-D | Já. A aprovação prova-se com uma operação de teste até haver anulação |
| D2 Registo externo de séries | `nucleo.series` | N-D, núcleo de emissão | Com o bloco 1 integrado |
| D3 Cópias, teste e restauro | `copias`, `instaladores/*` | N-D; o ponta a ponta precisa de D2; macOS precisa do nó M | Já, menos a prova final |
| D4 Composição e registo de impressões | `faturacao` (impressões) | N-D, Factura-Recibo | Depois da pista de documentos |
| D5 Periféricos | `cliente/src-tauri` | N-D | Já: só recebe octetos |
| D6 Taxas | `nucleo.cadastros` | N-D, Q-4 | Já |
| D7 Período provisório | `licenciamento` | D2, D3 | No fim. É pequena |
| D8 Interface | `cliente/src` | Contrato; fecha com cada uma | Em fatias |

- **D1 e D5** tocam ambos no Rust: o segredo do Posto em `ligacao.rs` é de D1 e tem de entrar antes de D5, que só acrescenta ficheiros.
- **D2 é a mais delicada** e a única que altera o caminho de todas as emissões. Precisa de revisão independente e da prova de mutação 8 antes de se juntar.
- **Ordem de integração:** D1, D5, D6, D2, D4, D3, D7. D8 acompanha.
- **Com 3 executores:** D1, D5 e D6; depois D2, D3 e D4; por fim D7 e o ponta a ponta.

### Precisa de máquinas e hardware

Impressora de rede e USB de duas marcas, com gaveta e leitor; dois Postos com sistemas diferentes contra um servidor; um restauro numa máquina nova; uma pen retirada a meio de uma cópia; um corte de energia durante vendas.

---

## H. Perguntas

**Q-1. O talão de 80 mm é a Factura-Recibo ou só um comprovativo?** O gespro imprime «não serve de factura». *Recomendo* que o talão **seja** a Factura-Recibo, com todas as menções legais, porque a maioria das lojas não tem impressora A4 no balcão. As menções exigidas neste formato estão **por confirmar** com a AT. Se for só comprovativo, a «2.ª via» só se aplica ao A4.

**Q-2. O PIN chega para abrir, movimentar e fechar o caixa?** *Recomendo* que sim: é trabalho de POS e fica registado quem o fez. Se não, cada operador precisa da palavra-passe pelo menos duas vezes por dia.

**Q-3. Depois de o disco do servidor se avariar, a numeração muda sempre para uma série nova.** *Recomendo* aceitar: a cópia do registo no destino não prova o último número. A alternativa é parar as vendas sempre que a pen ou o disco externo estiver desligado.

**Q-4. O produto guarda a categoria de IVA em vez do valor?** *Recomendo* que sim, e já no N-D, antes da importação de produtos.

**Q-5. Cópias só para disco ou pen locais nesta versão?** *Recomendo* que sim. A pasta partilhada em Windows só entra depois de provada numa rede sem domínio.

**Para a AT e o contabilista**, junto com a C7: se se pode encerrar uma série a meio do ano e abrir outra com letras no nome; como se comunicam e voltam a registar os documentos perdidos num restauro. **Para o jurista:** a cláusula da chave do fornecedor.
