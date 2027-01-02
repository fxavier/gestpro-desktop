# Fase 5 (SaaS): o que o núcleo Java hoje assume

Fonte: `origin/fase-2/integracao` c103b99. Só leitura; nada foi compilado nem testado. Caminhos relativos a `servidor/src/main/java/mz/gestpro/`. O que é dedução leva «(suposição)».
Cenário: um processo (ou vários iguais) serve muitos clientes, uma base por cliente escolhida no início do pedido.
«Quando»: **agora** = barato hoje, caro depois; **F5** = só na fase 5; **nada** = já resolvido.

## As quatro interfaces

| Interface | Existe? | Quem a contorna |
| --- | --- | --- |
| Identidade: `contratos.Autenticacao` | Sim, mas estreita: só «testemunho + Posto → utilizador» | `api/PontoUnico.java:42-48` usa `identidade.Postos` e `identidade.Acesso` (PIN) concretos; `api/OperacoesDeIdentidade` usa contas e palavras-passe concretas |
| Direito: `contratos.DireitoAosModulos` | Sim | `api/OperacoesDeLicenciamento.java:57` usa `LicencaDaInstalacao` concreta (operações próprias do desktop) |
| Ficheiros: `contratos.Ficheiros` | Sim, sem noção de cliente | chave, certificado, cópias, restauro e diagnóstico usam `Path`/`Files` |
| Base de dados | **Não.** `contratos/package-info.java:8` diz que o `DataSource` «já é essa interface»; não há implementação nem resolução do cliente | `arranque/BaseDeDadosLocal.java:31-36` recusa outro `DataSource`; `copias/ConfiguracaoDasCopias.java:21-23` lê `spring.datasource.*` |

## Base de dados

| Id | Onde | Assume → no SaaS | Grav. | Atrás de interface? | Fazer / quando |
| --- | --- | --- | --- | --- | --- |
| F5-1 | `arranque/BaseDeDadosLocal.java:31-36` | base; só `HikariDataSource` local: um encaminhador por cliente é recusado no arranque | alta | não | perfil desktop para este bean. F5 |
| F5-2 | `arranque/OrigemDosDados.java:20-27`, `nucleo/Origem.java:29` | base; o Flyway migra uma base, no arranque: as outras ficam por migrar e não há criação de cliente | alta | `FlywayMigrationStrategy` | ciclo por base e provisionamento. F5; manter migrações sem passos à mão |
| F5-3 | `nucleo/series/RegistoDeSeries.java:111-112,132-133,434` | instância+base; `iniciado`/`porqueNaoIniciou` são do processo. Depois do cliente A, o B nunca corre `aoArrancar` e o registo em falta vira `REGISTO_EM_FALTA`: emissão bloqueada | **muito alta** | `RegistoExterno` | estado por base. F5; não criar mais estado destes |
| F5-4 | `faturacao/Verificacoes.java:53-57,148` | instância; `porGravar` e `vez` são únicos e a base distingue-se pelo `oid`. Em vários aglomerados PostgreSQL o `oid` pode repetir-se e mostrar o resultado de outro cliente (suposição) | média | `Ficheiros` | mapa por cliente. F5 |
| F5-5 | `resources/application.yaml:3-8` | base; 10 ligações por omissão **por base**: com `max_connections` 100, cerca de 9 clientes por servidor PostgreSQL (suposição) | alta | `DataSource` | conjuntos pequenos ou PgBouncer. F5 |
| F5-6 | todos os `pg_advisory_xact_lock` (p. ex. `faturacao/Documentos.java:77`, `inventario/ArmazensNaBase.java:117`) | base; a tranca é da base e da transacção: correcto com uma base por cliente, e compatível com PgBouncer em modo transacção. Não há `LISTEN/NOTIFY` nem trancas de sessão | nenhuma | — | nada |
| F5-7 | tabelas de uma linha: `empresa` (V5), `relogio` (V2), `chave_das_copias`, `copia_config` (V18), `origem` (V23); sequência `cliente_codigo` | base; cada cliente tem as suas | nenhuma | — | nada |
| F5-8 | `copias/Copiador.java:181,186` | esquema `public` escrito no SQL; o resto do jOOQ não qualifica (`DefaultSchema`) | baixa | não | nada (só cópias) |
| F5-9 | `copias/Restauro.java:113,254,302-303` | base; `CREATE/ALTER DATABASE` com o administrador do PostgreSQL | nenhuma | ferramenta à parte | nada. Nas migrações não encontrei extensões, `GRANT` nem `SECURITY DEFINER` |

## Uma só instância

| Id | Onde | Assume → no SaaS | Grav. | Atrás de interface? | Fazer / quando |
| --- | --- | --- | --- | --- | --- |
| F5-10 | `faturacao/Verificacoes.java:69-70`, `copias/Vigia.java:88`, `copias/CopiadorDoRegisto.java` (`start`) | instância; fios próprios, sem pedido: com encaminhamento não têm base (ou apanham a de omissão); com N instâncias correm em dobro. Não há `@Scheduled` | alta | não | «uma passagem sobre a base corrente», chamada por cliente, com tranca na base; cópias desligadas no SaaS. F5 |
| F5-11 | `nucleo/series/RegistoDeSeries.java:150,206,326,339,424` | instância; `synchronized` protege ler-comparar-gravar do registo. Duas instâncias: a mais atrasada grava por cima e surge `REGISTO_DIVERGENTE` falso (suposição). Num processo, um cliente faz esperar a emissão de todos, com o armazenamento lá dentro | **muito alta** | `RegistoExterno` | escrita condicional (`If-Match`) ou tabela noutra base, com tranca por cliente. F5 |
| F5-12 | `nucleo/series/DecisaoDasSeries.java:73` | instância; `ReentrantLock` até o registo estar gravado. A base já tranca `serie_documento` até ao COMMIT (`:157`), não depois | baixa | — | cai com F5-11. F5 |
| F5-13 | `faturacao/PdfsDasFaturas.java:41`, `identidade/PalavrasPasse.java:22` | instância; 2 PDF e 4 resumos Argon2 de cada vez para **todos** os clientes | média | não | limites configuráveis; Argon2 quase desaparece com Keycloak. F5 |
| F5-14 | `arranque/RegistosRecentes.java:37,49` + `api/OperacoesDeDiagnostico` | instância; os registos em memória são de todos: o diagnóstico que o administrador de um cliente descarrega leva os dos outros (já sem mensagens de excepções nem texto livre) | média (fuga) | `SeccaoDoDiagnostico` | diagnóstico só para nós, no SaaS. F5 |
| F5-15 | `identidade/CodigoDeArranque.java:15,28`; operações públicas de primeiro administrador e recuperação | instância+pasta; um código por processo, escrito no disco do servidor | média | `Ficheiros` | desligar no perfil SaaS. F5 |
| F5-16 | `identidade/Postos.java:58,221`; `licenciamento/LicencaDaInstalacao.java:47-48` | memória do processo: contador só para avisos; cache da Licença com chave no conteúdo e no id | baixa | — | nada |

Bloqueios por tentativas (`Falhas`, `Pins`), sessões e códigos de Emparelhamento estão **na base**. A análise previa «limitador em memória»; o código fez melhor.

## Pasta local e identidade da Instalação

| Id | Onde | Assume → no SaaS | Grav. | Atrás de interface? | Fazer / quando |
| --- | --- | --- | --- | --- | --- |
| F5-17 | `contratos/Ficheiros.java:7-19`; caminhos fixos `series/registo.json`, `series/mostrado.json`, `licenca/licenca.lic`, `integridade/ultima.json`, `copias/chave-local.pem` | pasta de um só cliente. Uma implementação S3 sem prefixo por cliente mistura e apaga entre clientes | **muito alta** | sim | prefixo dado pelo contexto; **agora**: escrevê-lo no Javadoc. Falta ainda escrita condicional (F5-11) |
| F5-18 | `arranque/ChaveDaInstalacao.java:22`; `nucleo/series/RegistoDeSeries.java:500`; `licenciamento/VerificadorDeFicheiros.java:78` | pasta; a identidade nasce de um ficheiro. Num contentor sem disco persistente nasce outra a cada instalação, o registo «é de outra Instalação» e obriga a encerrar séries (suposição) | **muito alta** | `IdentidadeDaInstalacao` | identidade por cliente, guardada fora do contentor. F5 |
| F5-19 | `arranque/FicheirosNaPasta.java:39-81` | gravação por rename e `synchronized` global | baixa | sim | nada: fica escondido; um `PUT` do S3 já substitui por inteiro (suposição). O que falta é F5-11 |
| F5-20 | `faturacao/PdfsDasFaturas.java:70,99` | o PDF grava-se dentro da transacção: com S3 prende ligação e linha durante o envio | baixa | sim | nada agora; medir na F5 |
| F5-21 | pacote `copias/` (`Destino`, `pg_dump`, `ProgramasDoPostgres.java:79,123`, `DestinoDasCopias.java:40-42`) | pasta+base local; no SaaS as cópias são da plataforma (suposição). Não se pode só remover: o núcleo depende de `CopiaDoRegisto` e `RegistoParaCopiar`, a identidade de `AoMudarCodigoDeRecuperacao` | média | sim (3 interfaces) | implementações vazias no perfil SaaS. F5. Uma reposição da plataforma (PITR) **continua** a exigir decidir as séries |
| F5-22 | `arranque/Instalacao.java:35-48`, `arranque/DiagnosticoDoServidor.java:43-60` | `GESTPRO_DADOS` obrigatório; chave, certificado e disco lidos directamente | baixa | em parte | perfil. F5 |
| F5-23 | hash dos documentos (`faturacao/HashDaFatura`) | hoje sem chave. A assinatura prevista «com a chave da instalação» prenderia cada documento a uma chave do processo | alta se mal feita | — | **agora** (na decisão): chave por cliente, atrás de uma interface |
| F5-24 | `contratos/TitularDaInstalacao`, `nucleo/cadastros/EmpresasNaBase.java:50` | titular vem de fora da base | nenhuma | sim | implementar com a subscrição. F5 |

## Rede, Posto e utilizadores

| Id | Onde | Assume → no SaaS | Grav. | Atrás de interface? | Fazer / quando |
| --- | --- | --- | --- | --- | --- |
| F5-25 | `api/PontoUnico.java:63-66`; `V15__postos.sql:33,39` | instalação; quase tudo exige o segredo de um Posto guardado na base; uma sessão por Posto; Terminal POS ligado a Posto | alta | não | decidir se o Posto existe no SaaS (dúvida 1). F5 |
| F5-26 | `api/PontoUnico.java:63-71` | o Posto e a sessão lêem a base **antes** de haver utilizador: o cliente tem de se saber antes (domínio ou testemunho) | alta | não | filtro anterior ao ponto único. F5 |
| F5-27 | `V3__identidade.sql:38,46,65,66`, `V15__postos.sql:8,11,20,25` | contas e papéis na base local; com Keycloak é preciso uma linha espelho por utilizador (o autor é um UUID). As FK a `utilizador` estão só nestas migrações da identidade e dos Postos | média | `Autenticacao` | **agora**: não criar FK nem `JOIN` a `utilizador` fora da identidade |
| F5-28 | `arranque/Instalacao.java:46-53`, `arranque/CertificadoHttps.java` | HTTPS próprio, que nenhuma propriedade desliga; o Posto fixa o certificado (`docs/contratos/ligacao-nativa.md:38`) | média | não | perfil atrás do balanceador; cliente com CA pública. F5 |
| F5-29 | `arranque/MoradaNaRede.java:16` | endereços IPv4 da rede local no convite de Emparelhamento: no SaaS dá IP internos | média | `MoradaDoServidor` | implementação com o endereço público. F5 |

Não há descoberta na rede local nem chamadas de saída do servidor; o talão ESC/POS compõe-se no servidor e é o Posto que o imprime, o que serve o SaaS.

## Contratos e testes que fixam isto (mudariam por escrito)

- `docs/contratos/servidor.md`: «Chaves e certificado», «Ficheiro da licença», «Registo externo de séries» (ficheiro e monitor do Java), «Verificação de integridade» (ficheiro e `oid`), «Primeiro administrador», «Período provisório».
- `docs/contratos/instalacao.md:14-15`, `ligacao-nativa.md:38`, `licenca-v1.md`; ADR 0002 e 0003 são só do desktop; ADR 0001 (sem venda sem servidor) passa a querer dizer «sem internet não se vende».
- Testes: `arranque/BaseDeDadosLocalTest`, `ServidorHttpsTest`, `CertificadoHttpsTest`, `FicheirosNaPastaTest`, `ChaveDaInstalacaoTest`. `BaseDadosTeste` já cria uma base por contexto, mas nunca duas bases no mesmo processo: é o teste que falta na F5.

## 1. O que está bem isolado

- SQL pelo `DSLContext` e pelo gestor de transacções injectados. Ligações próprias só em `nucleo/Origem.java:31,35` e `copias/Ligacao.java:40`.
- Sem `tenantId`, `@Scheduled`, `@Cacheable` ou mapas estáticos mutáveis (pesquisa no código todo).
- Estado dos módulos, limites e preferências relê-se da base em cada chamada (`licenciamento/ModulosDaInstalacao.java`).
- Trancas de dados todas na base e presas à transacção (F5-6); sessões, tentativas e PIN na base (`Sessoes`, `Falhas`, `Pins`).
- Relógio injectado (`arranque/Relogio.java`) e caminhos de `Ficheiros` relativos e validados.
- O ponto único já é um só sítio onde entrar a escolha do cliente (`api/PontoUnico`, `api/Transaccoes`).

## 2. Regras para as fases 3 e 4

1. Nada em memória sobre o conteúdo da base (bandeiras, caches, «já iniciado»). (F5-3, F5-4)
2. Tarefa de fundo nova: um método que faz uma passagem sobre a base corrente, separado de quem a agenda. (F5-10)
3. O que protege dados tranca-se na base e na transacção; nunca `synchronized`, `ReentrantLock`, tranca de sessão ou `LISTEN`. (F5-11, F5-6)
4. Ficheiros do cliente só por `Ficheiros`; `Path`/`Files` só em `arranque` e `copias`. (F5-17)
5. Nenhuma ligação nova fora do `DataSource`; nenhum nome de base ou de esquema no SQL. (F5-1, F5-8)
6. Autor é um UUID: sem FK nem `JOIN` a `utilizador` fora da identidade. (F5-27)
7. Os módulos dependem de `DireitoAosModulos`, `Autenticacao` e `TitularDaInstalacao`, nunca das classes concretas. (quadro das interfaces)
8. O Posto serve para dinheiro e impressão; regras novas (Compras, Tesouraria) não o exigem para mais nada. (F5-25)

## 3. Barato fazer já

- `contratos/package-info.java:8`: trocar «já é essa interface» pelo que falta (encaminhamento, migrações, fios de fundo, `BaseDeDadosLocal`).
- `contratos/Ficheiros.java`: uma linha no Javadoc — os caminhos são relativos ao cliente corrente e a implementação isola-os.
- `docs/contratos/servidor.md`: uma lista «o que é do processo» (F5-3, 4, 10, 11), para quem planeia não a aumentar.
- `servidor/src/test/java/mz/gestpro/FronteirasEntreModulosTest.java`: um teste que recuse `java.nio.file`, `synchronized` e `ReentrantLock` novos fora de uma lista das excepções de hoje.
- Registar em ADR, quando se decidir a assinatura dos documentos, que a chave é por cliente (F5-23).

Não recomendo criar já o encaminhamento de bases nem o S3: sem segundo cliente, não há como os provar.

## 4. Estimativa da fase 5 no núcleo (Compras = 1,0) (suposição)

| Tema | Peso |
| --- | --- |
| Escolha da base por pedido, provisionamento, migrações, ligações | 0,5 |
| Estado por cliente e tarefas de fundo | 0,3 |
| Registo externo de séries com várias instâncias e reposição da plataforma | 0,4 |
| `Ficheiros` em S3 | 0,15 |
| Keycloak, utilizadores espelho, Posto e PIN | 0,8 |
| Subscrição (direito e titular) | 0,25 |
| Desligar o que é do desktop (cópias, licença, HTTPS, morada, diagnóstico, arranque) | 0,35 |
| Perfil SaaS nos testes e na CI, com dois clientes no mesmo processo | 0,4 |
| **Total** | **≈ 3,2 (entre 2,5 e 4)** |

Fora da conta: facturação da assinatura, cliente web, infra-estrutura e operação.

## 5. Dúvidas

| Dúvida | Recomendação | Custo de desfazer |
| --- | --- | --- |
| 1. O SaaS é no navegador ou na janela Tauri? E há Posto? | Manter o Posto só para o POS; dispensá-lo na gestão | Alto depois de haver clientes |
| 2. Um processo para todos ou um processo por cliente? | Confirmar a decisão antes da F5: um processo por cliente elimina quase F5-3, 4, 10, 13, 14 e 26 e custa memória. A análise diz «escolhida no início do pedido» | Baixo hoje, alto depois de escrito o encaminhamento |
| 3. Registo de séries no SaaS: S3 condicional ou tabela numa base da plataforma? | Base da plataforma, com reposição independente da do cliente | Médio (há interface) |
| 4. Identidade da Instalação no SaaS | Uma por cliente, criada no provisionamento e guardada fora do contentor | Alto: entra no registo e, no futuro, na assinatura |
| 5. Desktop → SaaS do mesmo cliente (levar a base) | Não prometer; se for preciso, planear utilizadores, PDF e séries | Médio |

## 6. O que foi lido

- **Por inteiro:** `application.yaml`; em `arranque`: `BaseDeDadosLocal`, `PastaDeDados`, `ChaveDaInstalacao`, `Instalacao`, `CertificadoHttps`, `FicheirosNaPasta`, `OrigemDosDados`, `MoradaNaRede`, `RegistosRecentes`, `Relogio`; `nucleo.Origem`; `api/PontoUnico`, `api/Transaccoes`, `OperacoesDeDiagnostico`; `Sessoes`, `CodigoDeArranque`, `Falhas`; `Verificacoes`, `PdfsDasFaturas`; `RelogioDaInstalacao`, `ModulosDaInstalacao`; `Vigia`, `CopiadorDoRegisto`, `Ligacao`; ADR, `GLOSSARY.md`.
- **Em parte:** `servidor.md`, análise, `RegistoDeSeries`, `DecisaoDasSeries`, `LicencaDaInstalacao`, `Acesso`, `Postos`, `Pins`, `PalavrasPasse`, `Copiador`, `Restauro`, `Ferramenta`, `ChavesDasCopias`, `DestinoDasCopias`, `ProgramasDoPostgres`, `OperacoesDeCopias`.
- **Só pesquisado:** migrações, testes, código jOOQ gerado, `instalacao.md`, `ligacao-nativa.md`.
- **Não aberto:** `api-v1.yaml`, `paridade.md`, `importacao.md`, `licenca-v1.md`, `taxas-v1.md`, o corpo de `PeriodoProvisorio`, `Destino`, `DiscoDoDestino`, a maior parte de faturação, inventário, caixa, POS e cadastros, o cliente (React e Rust).

## 7. Conferido pelo orquestrador
Lido no código: F5-1, F5-2 (estratégia do Flyway), F5-3, F5-11, F5-17, F5-18 (`vale` compara o id da Instalação), F5-27 (as chaves estrangeiras para `utilizador` só existem na V3 e na V15), a lista de `synchronized` e a falta de `@Scheduled`. F5-3 confirma-se: `iniciar()` sai logo se `iniciado`, e sem registo `motivo()` devolve `REGISTO_EM_FALTA`. Os efeitos com várias instâncias são dedução: não há como os correr hoje.
As correcções de «Barato fazer já» tocam em `contratos` e em `docs/contratos/`, que são zonas em série: são pedidos ao coordenador.
