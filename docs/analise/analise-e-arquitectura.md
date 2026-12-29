# GestPro Desktop: análise e arquitectura

Dec 29, 2026 · @Pede Aqui

## Decisão

A versão desktop é viável, e o licenciamento por módulo é a parte mais fácil: o GestPro já tem um catálogo de 15 módulos com dependências e uma função pura que calcula o estado de cada um. Recomendo Java 25 com Spring Boot 4.1 e PostgreSQL 18 a correr como serviço local, e Tauri 2 como cliente fino, em Windows, Linux e macOS.

O risco está no tamanho. Apesar do nome, `gespro-frontend` é o ERP completo, com o backend incluído. Passar a Java é reescrever cerca de 57 mil linhas de regras de negócio e adaptar 442 páginas.

Três decisões condicionam o resto:

- **Um só núcleo.** O núcleo Java substitui o do SaaS. O backend TypeScript não recebe módulos novos e serve de especificação. Se o SaaS actual aceitar clientes entretanto, não há obrigação de os migrar, mas as correcções fiscais têm de se fazer nos dois lados até o último sair.
- **Uma só aplicação para todos os clientes.** O instalador traz todos os módulos e a licença decide quais ficam activos. Não há compilações por cliente.
- **Primeira versão curta.** Núcleo, Facturação, Inventário, Caixa e POS. Os outros dez módulos entram depois, um a um.

## O sistema actual

É um monólito modular maduro e bem documentado, em Next.js 16, React 19, Prisma 7 e PostgreSQL. Os números foram contados no `main`, commit `4362766`, sem testes nas linhas de código.

| Dimensão | Valor | Consequência para o desktop |
| --- | --- | --- |
| Serviços de domínio | 57 114 linhas | É o que se reescreve em Java |
| Dos quais finanças | 17 616 linhas | O domínio maior e o de maior risco |
| Modelos de dados | 200 modelos, 190 enums | 193 têm `tenantId`, que deixa de existir |
| Páginas | 442, das quais 286 são Server Components | Chamam os serviços directamente e precisam de passar a usar uma API |
| Server Actions | 471 | Passam a endpoints REST |
| Permissões | 316 em 5 papéis de sistema | Mantêm-se tal como estão |
| Ficheiros de teste | 777, dos quais 105 E2E | Servem de especificação executável da reescrita |
| Decisões registadas | 58 ADRs numerados | Poupam a redescoberta das regras |

Há quatro qualidades a preservar:

- **Transacção única.** Uma venda no POS grava stock, documento fiscal, lançamento e caixa na mesma transacção.
- **Contratos entre domínios.** Os módulos chamam funções publicadas, como `baixarStock` ou `registarLancamentoContabilistico`.
- **Documentos fiscais imutáveis.** Triggers na base recusam alterações e uma cadeia de hash detecta-as.
- **Numeração sem lacunas.** A série fica trancada até ao fim da transacção.

A base depende mesmo do PostgreSQL: usa `FOR UPDATE`, `advisory locks`, triggers, `jsonb` e pesquisa por trigramas. SQLite obrigaria a redesenhar a concorrência e a integridade fiscal.

## Reescrever em Java ou empacotar o que existe

A opção escolhida é a A: o núcleo Java substitui o do SaaS. A opção B chegaria ao mercado com muito menos trabalho, mas não cumpre o requisito de Java e deixa o código legível no computador do cliente.

| Critério | A. Núcleo Java único, desktop primeiro | B. Empacotar o Next.js actual | C. Java só para desktop, SaaS em TypeScript |
| --- | --- | --- | --- |
| Esforço inicial | Alto | Baixo | Alto |
| Manutenção a prazo | Uma base de regras | Uma base de regras | Duas bases de regras fiscais |
| Exposição do código | Bytecode, ofuscável | JavaScript legível no disco do cliente | Bytecode, ofuscável |
| Consumo na máquina | JVM e PostgreSQL | Node e PostgreSQL | JVM e PostgreSQL |
| Reescrita da interface | Leituras e navegação | Quase nenhuma | Leituras e navegação |
| Risco principal | Regressões na reescrita | Código de SaaS e Keycloak dentro do instalador | Divergência fiscal entre produtos |

A opção C é a única que rejeito sem reservas. Uma alteração de IVA, de IRPS ou do formato da AT teria de ser feita, testada e publicada duas vezes, por uma só pessoa.

A reescrita controla-se com testes de paridade. Os mesmos dados de teste entram nos dois sistemas e comparam-se os lançamentos, os saldos, os números de documento e os hashes. Um módulo só fica pronto com zero diferenças por explicar.

## Do SaaS ao desktop

Sai tudo o que existe para servir muitos clientes na mesma instalação. As regras de negócio ficam intactas.

| Peça actual | No desktop | Porquê |
| --- | --- | --- |
| `tenantId` e `tenant-extension` | Removidos; uma linha única em `empresa` | Uma instalação serve uma empresa |
| Keycloak | Contas locais com Argon2id no Spring Security | Um servidor de identidade é peso a mais para uma PME |
| Assinatura e Stripe | Ficheiro de licença assinado | O direito tem de funcionar sem internet |
| Administração de plataforma | Licenciador interno, fora do produto | O cliente nunca recebe a ferramenta de emissão |
| Valkey e limitador distribuído | Limitador em memória | Há um só processo |
| Armazenamento S3 | Pasta local com SHA-256 na base | Mantém-se a prova de integridade |
| Rotas de cron | Agendador interno, com recuperação das execuções perdidas | O computador pode estar desligado à hora marcada |
| Recuperação de palavra-passe por e-mail | Código de recuperação entregue na instalação | Pode não haver e-mail |
| Server Components e Server Actions | SPA React com API REST | O Tauri serve ficheiros estáticos |
| RBAC, auditoria, trancas e triggers | Mantêm-se | São regras de negócio e prova fiscal |

Da interface aproveitam-se os 423 ficheiros `use client`, cerca de 68 mil linhas, mais os componentes, os tokens da marca e cerca de 10 mil linhas de validação Zod. As páginas de servidor passam a ler por TanStack Query.

O mesmo núcleo serve o SaaS, com uma base de dados por cliente em vez da coluna `tenantId`. Para isso, quatro peças ficam atrás de interfaces desde o primeiro dia:

| Peça | Desktop | SaaS |
| --- | --- | --- |
| Identidade | Contas locais | Keycloak |
| Direito aos módulos | Ficheiro de licença | Assinatura |
| Ficheiros | Pasta local | S3 |
| Base de dados | Uma, local | Uma por cliente, escolhida no início do pedido |

## Arquitectura alvo

O backend corre como serviço do sistema operativo e o Tauri é só o cliente. A mesma instalação serve um computador isolado ou uma loja com vários postos em rede.

![Diagram: O servidor local decide tudo; os postos só mostram (Arquitectura alvo: servidor local, postos e fornecedor)](images/chart-6247ea1ede95f6bc.png)

*The text below describes the image above and may be incomplete or inexact.*

+ Posto de gestão · Tauri 2 + React · na mesma máquina
+ Posto de venda · Tauri 2 + React · impressora e gaveta
+ Outros postos · Tauri 2 + React · na rede local
+ Servidor GestPro, serviço do sistema
  + API REST (highlighted) · sessão, módulo licenciado, permissão, transacção
  + Núcleo e 14 módulos · Java 25, Spring Boot 4.1, Spring Modulith todos instalados; a licença activa-os
  + PostgreSQL 18 · só aceita ligações locais
  + Pasta de dados · licença, documentos, certificado
+ Cópias cifradas · segundo disco, pen ou nuvem
+ Do vosso lado
  + Licenciador · assina licenças
  + Actualizações · pacotes assinados
+ por internet ou pen USB
+ Posto de gestão → Servidor GestPro, serviço do sistema
+ Posto de venda → Servidor GestPro, serviço do sistema
+ Outros postos → Servidor GestPro, serviço do sistema: HTTPS, certificado fixado
+ API REST → Núcleo e 14 módulos
+ Núcleo e 14 módulos → PostgreSQL 18
+ Núcleo e 14 módulos → Pasta de dados
+ PostgreSQL 18 → Cópias cifradas
+ Do vosso lado (in line with Licenciador) → Servidor GestPro, serviço do sistema (in line with API REST)
+ Do vosso lado (in line with Actualizações) → Servidor GestPro, serviço do sistema (in line with Núcleo e 14 módulos)

A alternativa habitual é lançar o Java como `sidecar` do Tauri. Rejeito-a: ao fechar a janela, o processo termina, os outros postos param e as cópias nocturnas não correm.

| Camada | Escolha | Justificação | Alternativa rejeitada |
| --- | --- | --- | --- |
| Linguagem | Java 25 LTS, runtime reduzido com `jlink` | Cache AOT reduz o arranque; não exige Java instalado | Imagem nativa GraalVM: compilação lenta e mais fricção com reflexão |
| Framework | Spring Boot 4.1 | Transacções, segurança e agendamento maduros | Quarkus: arranca mais depressa, mas um serviço permanente ganha pouco com isso |
| Modularidade | Spring Modulith 2.1 | Um teste falha se um módulo entrar nos internos de outro | Microserviços: partiriam a transacção única da venda |
| Acesso a dados | jOOQ com código gerado do schema | 200 tabelas tipadas; trancas e relatórios em SQL explícito | JPA: esconde a ordem das trancas, que aqui é crítica |
| Migrações | Flyway | Corre no arranque do serviço, depois de uma cópia de segurança | Prisma: obrigaria a distribuir Node |
| Base de dados | PostgreSQL 18.7 | Mantém trancas, triggers e SQL actuais | PostgreSQL 19: saiu em Novembro de 2026; espero pelas primeiras correcções |
| Interface | React 19, Vite, TanStack Router e Query | Reaproveita os componentes actuais | Next.js: exige um servidor Node |
| Cliente | Tauri 2 | Impressão, gaveta, balança, actualização assinada | Electron: maior e com Chromium próprio |

O código Rust fica reduzido a três tarefas: periféricos, ligação ao servidor com certificado fixado e actualização do cliente. Nenhuma regra de negócio vive em Rust.

### Sistemas operativos

O código Java e React é o mesmo nos três sistemas. O que se multiplica é a instalação, a assinatura, os periféricos e os testes.

| Aspecto | Windows 10 e 11 | Linux | macOS |
| --- | --- | --- | --- |
| Serviço | Windows Service | systemd | launchd |
| Pacotes | Instalador `.exe` assinado | `.deb` | `.dmg` e `.pkg` notarizados |
| Motor da interface | WebView2, incluído no instalador | WebKitGTK 4.1, do sistema | WebKit, do sistema |
| Protecção da chave da instalação | DPAPI ou TPM | Ficheiro só do serviço, TPM se existir | Keychain |
| Base mínima | Windows 10 22H2 | Ubuntu 24.04 e 26.04 LTS, 64 bits | Apple Silicon e Intel; versão mínima a definir na fase 0 |

- **Compilação.** Cada sistema compila na sua própria máquina de CI. O `jlink`, o PostgreSQL e a cache AOT também são específicos de cada um.
- **Assinatura Apple.** Exige conta paga (99 USD por ano), um Mac e notarização ([Tauri](https://v2.tauri.app/distribute/sign/macos/)). O Java e o PostgreSQL incluídos no pacote também têm de ser assinados.
- **Windows 10.** O suporte normal acabou a 14 de Outubro de 2025. As actualizações gratuitas até Outubro de 2027 são só para dispositivos pessoais ([BleepingComputer](https://www.bleepingcomputer.com/news/microsoft/microsoft-quietly-extends-free-windows-10-esu-support-to-october-2027/)). Aceita-se como posto; para servidor recomenda-se Windows 11 ou Linux.
- **Periféricos.** Impressoras de talões em rede com ESC/POS funcionam da mesma forma nos três. USB e gaveta testam-se por sistema.

* **Ubuntu.** O 22.04 fica de fora porque a manutenção gratuita acaba em Maio de 2027; o 24.04 vai até Maio de 2029 e o 26.04 até Maio de 2031 ([Ubuntu](https://ubuntu.com/about/release-cycle)). Compila-se no 24.04 para correr nos dois.
* **Mac Intel.** O Java 25 é a última versão LTS com que se pode contar: o Temurin deixou de publicar o JDK 27 para esta arquitectura ([Adoptium](https://adoptium.net/news/2026/09/jdk27-macos-x64-removal)). Como posto não há problema, porque o cliente Tauri não usa Java. Como servidor, funciona enquanto o produto ficar no Java 25, por isso não se recomenda para instalações novas.
* **Dois pacotes para macOS.** Apple Silicon e Intel têm Java, PostgreSQL e cache AOT próprios, e precisam de testes separados.

Os três sistemas compilam e passam os testes desde a fase 0. O piloto começa em Windows, e cada sistema só se vende depois de passar a mesma lista de aceitação.

## Módulos e fronteiras

O catálogo actual serve tal como está, mas os pacotes Java devem seguir os módulos que se vendem e não as pastas do código actual.

![Diagram: O POS exige três módulos; sete só exigem o Núcleo (Dependências entre os 15 módulos do catálogo)](images/chart-40c4192aca976aea.png)

+ Núcleo, incluído em todas as licenças · contabilidade, IVA, contas a pagar, clientes, fornecedores, produtos, utilizadores (blue)
+ Só exigem o Núcleo
  + Serviços
  + Tesouraria
  + Recursos Humanos
  + Projectos
  + Transporte
  + Tickets
  + Analytics
+ Faturação (blue)
+ Caixa (blue)
+ Inventário (blue)
+ Vendas e POS (blue)
+ Activos
+ Compras
+ Produção
+ A seta aponta para o módulo exigido.
+ A azul, os módulos da primeira versão.
+ Só exigem o Núcleo → Núcleo, incluído em todas as licenças
+ Faturação → Núcleo, incluído em todas as licenças
+ Caixa → Núcleo, incluído em todas as licenças
+ Inventário → Núcleo, incluído em todas as licenças
+ Vendas e POS → Faturação
+ Vendas e POS → Caixa
+ Vendas e POS → Inventário
+ Inventário ← Activos; Compras; Produção

Várias entidades vivem hoje na pasta de um módulo e pertencem a outro. Copiar a estrutura de pastas criaria dependências que o cliente não comprou.

| Entidade ou função | Pasta actual | Módulo certo |
| --- | --- | --- |
| `Produto`, `CategoriaProduto` | inventário | Núcleo |
| `ContaPagar`, `Pagamento`, `Fornecedor` | compras | Núcleo |
| `Cliente` | comercial | Núcleo |
| `proximoNumeroSerie` | facturação | Núcleo |
| `SessaoCaixa`, `MovimentoCaixa` | finanças | Caixa |
| `Fatura`, `NotaCredito`, `NotaDebito` | finanças | Faturação |
| `Payroll`, `Projeto`, `OrdemProducao` | pessoas-projetos | RH, Projectos e Produção |
| `Viatura`, `Ticket` | operações | Transporte e Tickets |
| `Servico`, `ContratoServico` | compras | Serviços |

Há ainda leituras directas entre domínios. Só a pasta `plataforma`, onde vivem os dashboards, consulta tabelas de outros domínios em 43 pontos. Em Java, cada módulo publica as suas consultas e o Analytics usa só essas.

Quando um módulo opcional reage a outro, como o POS ao fecho da caixa, a Caixa define uma interface e o POS implementa-a. O repositório já faz isto em `ganchos.interface.ts`. A chamada fica na mesma transacção; eventos assíncronos servem só para notificações.

## Licenciamento por módulo

Cada cliente recebe um ficheiro `.lic` assinado, semestral ou anual, com a lista exacta dos seus módulos. A aplicação lê a lista de módulos e nunca o nome da edição, por isso criar uma edição nova não exige uma versão nova.

| Exemplo de licença | Módulos além do Núcleo | Limites |
| --- | --- | --- |
| Básico | Faturação, Inventário, Caixa, POS | 3 utilizadores, 1 armazém |
| Profissional | Básico, Compras, Serviços, Tesouraria, RH, Activos, Analytics | 15 utilizadores, 5 armazéns |
| Empresarial | Os 14 módulos | Sem limite |
| À medida: escritório de serviços | Faturação, Serviços, Projectos | Definidos na venda |
| À medida: transportadora | Faturação, Transporte, RH | Definidos na venda |

As três primeiras repetem os planos do seed actual. Das 16 384 combinações possíveis de módulos, só 5 632 respeitam as dependências; o Licenciador recusa emitir as restantes.

### Conteúdo da licença

```json
{
  "licencaId": "0193f2c4-7a10-7c3e-9b1d-5f0a2e8c4d11",
  "revisao": 3,
  "tipo": "PRODUCAO",
  "edicao": "A_MEDIDA",
  "periodicidade": "SEMESTRAL",
  "cliente": { "nome": "Exemplo, Lda.", "nuit": "400000000" },
  "instalacao": { "id": "GP-7F3K-92QX", "chavePublica": "MCowBQYDK2Vw..." },
  "modulos": ["FATURACAO", "INVENTARIO", "CAIXA", "VENDAS_POS"],
  "limites": { "utilizadores": 5, "postos": 3, "armazens": 1 },
  "emitidaEm": "2027-01-15T09:00:00Z",
  "validaAte": "2027-07-15T21:59:59Z"
}
```

- **Uma licença activa por instalação.** Comprar um módulo gera uma licença completa com `revisao` superior, que substitui a anterior. Somar várias licenças complicaria limites e datas sem benefício.
- **`validaAte` é obrigatório.** Não há licenças perpétuas: uma licença sem data é recusada. A `periodicidade` serve para a renovação e para os relatórios; quem manda é a data. As actualizações estão incluídas enquanto a licença for válida.
- **Uma empresa e um NUIT por instalação.** É esse NUIT que sai nos documentos fiscais. Um cliente com duas empresas tem duas instalações e duas licenças; o mesmo posto pode ligar-se a ambos os servidores e escolher a empresa à entrada.

### Activação sem internet

1. O instalador gera um par de chaves e um código de instalação.
2. O cliente envia o pedido por e-mail, WhatsApp ou pen.
3. O Licenciador escolhe a edição ou os módulos, valida as dependências e assina.
4. O cliente importa o ficheiro. A aplicação verifica a assinatura, a instalação e a revisão, e aplica-o sem reiniciar.

### Renovação semestral ou anual

Com licenças de seis meses, a renovação é a operação mais frequente do vosso suporte, por isso não pode depender de uma visita.

- **Com internet,** o servidor pergunta ao Licenciador se há uma revisão nova e aplica-a sozinho. A falta de resposta nunca bloqueia nada.
- **Sem internet,** o cliente importa o ficheiro recebido por e-mail, WhatsApp ou pen. Não precisa de novo pedido, porque a chave da instalação é a mesma.
- **Renovar cedo não perde dias.** O novo período começa no fim do anterior.
- **Avisos** aos administradores 30, 15 e 7 dias antes do fim, e todos os dias durante a tolerância.
- **Tolerância** de 15 dias com tudo activo. Depois, a instalação passa a leitura até renovar.

O Licenciador precisa, desde o início, de um registo de clientes, instalações, revisões emitidas e datas de fim.

### Estado de cada módulo

Mantém-se a regra do ADR-0051: o estado calcula-se sempre e nunca se grava.

| Estado | Quando | O que o utilizador vê |
| --- | --- | --- |
| Activo | Licenciado, ligado e com as dependências activas | Tudo, conforme o papel |
| Desligado | Licenciado, mas o administrador não o quer usar | Nada no menu; volta a ligar-se nas definições |
| Leitura | Sem licença ou dependência, mas já foi usado | Consulta e exporta; não grava |
| Indisponível | Sem licença ou dependência, e nunca foi usado | Só aparece na lista de módulos |

Há uma regra actual que tem de ser invertida. Hoje, um tenant sem assinatura tem direito a **todos** os módulos (`server/modulos/estado.ts`). No desktop, bastaria apagar o ficheiro para desbloquear tudo. Sem licença válida, a aplicação abre só em consulta e exportação.

Pela mesma razão fiscal, uma licença expirada passa a instalação inteira a leitura, depois dos avisos e da tolerância. Nunca bloqueia o acesso aos documentos do cliente.

### Código de referência

Compilei e testei este núcleo em Java 25. Deu o mesmo resultado que a função TypeScript actual em 196 608 casos e recusou licenças alteradas, assinadas com outra chave ou sem assinatura.

```java
enum Modulo {
    NUCLEO, FATURACAO(NUCLEO), INVENTARIO(NUCLEO), ATIVOS(INVENTARIO), CAIXA(NUCLEO),
    VENDAS_POS(CAIXA, FATURACAO, INVENTARIO), COMPRAS(INVENTARIO), SERVICOS(NUCLEO),
    TESOURARIA(NUCLEO), RH(NUCLEO), PROJETOS(NUCLEO), PRODUCAO(INVENTARIO),
    TRANSPORTE(NUCLEO), TICKETS(NUCLEO), ANALYTICS(NUCLEO);

    private final List<Modulo> dependeDe;
    // Uma constante só pode referir as anteriores: não há ciclos e a ordem é topológica.
    Modulo(Modulo... d) { dependeDe = List.of(d); }
    List<Modulo> dependeDe() { return dependeDe; }

    /** Dependências em falta. Vazio = licença que se pode emitir. */
    static Set<Modulo> emFalta(Set<Modulo> modulos) {
        var falta = EnumSet.noneOf(Modulo.class);
        for (var m : modulos) for (var d : m.dependeDe)
            if (d != NUCLEO && !modulos.contains(d)) falta.add(d);
        return falta;
    }
}

static Map<Modulo, Estado> calcular(Set<Modulo> licenciados, Set<Modulo> desligados, Set<Modulo> jaUsados) {
    var r = new EnumMap<Modulo, Estado>(Modulo.class);
    for (var m : Modulo.values()) {
        boolean direito = licenciados.contains(m);
        r.put(m,
            m == Modulo.NUCLEO ? Estado.ACTIVO
            : direito && desligados.contains(m) ? Estado.DESLIGADO
            : direito && m.dependeDe().stream().allMatch(d -> r.get(d) == Estado.ACTIVO) ? Estado.ACTIVO
            : jaUsados.contains(m) ? Estado.LEITURA : Estado.INDISPONIVEL);
    }
    return r;
}
```

A assinatura usa Ed25519 no formato JWS, com a biblioteca do próprio JDK. O cabeçalho tem de ser exactamente o esperado, o que fecha a troca de algoritmo:

```java
byte[] verificar(String jws) throws LicencaInvalida {
    if (jws == null || jws.length() > 16_384) throw new LicencaInvalida("LICENCA_ILEGIVEL");
    var p = jws.strip().split("\\.", -1);
    if (p.length != 3) throw new LicencaInvalida("LICENCA_ILEGIVEL");
    try {
        var b64 = Base64.getUrlDecoder();
        var cabecalho = new String(b64.decode(p[0]), StandardCharsets.UTF_8);
        var kid = chaves.keySet().stream().filter(k -> cabecalho.equals(cabecalho(k))).findFirst()
            .orElseThrow(() -> new LicencaInvalida("CHAVE_DESCONHECIDA"));
        var s = Signature.getInstance("Ed25519");
        s.initVerify(chaves.get(kid));
        s.update((p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII));
        if (!s.verify(b64.decode(p[2]))) throw new LicencaInvalida("ASSINATURA_INVALIDA");
        return b64.decode(p[1]);
    } catch (IllegalArgumentException | SignatureException e) {
        throw new LicencaInvalida("LICENCA_ILEGIVEL");
    } catch (GeneralSecurityException e) {
        throw new IllegalStateException("Ed25519 indisponível no runtime", e);
    }
}
```

### Onde se aplica

O bloqueio faz-se no servidor, num único ponto antes de cada operação: sessão, estado do módulo, permissão e só depois a transacção. Esconder menus é apresentação, não é segurança.

Os módulos não licenciados ficam carregados. Usar `@ConditionalOnProperty` para os retirar parece mais limpo, mas impediria o modo de leitura e obrigaria a reiniciar a cada mudança de licença. As migrações da base também correm sempre para todos os módulos, para que activar um módulo mais tarde não exija migrar dados.

### Limites da protecção

Nenhuma licença local resiste a quem altere o programa no seu próprio computador. A assinatura impede falsificar licenças; não impede remover a verificação. O que compensa fazer:

- Guardar a chave de assinatura num HSM, num token físico ou num KMS, fora do repositório e do produto.
- Embeber duas chaves públicas identificadas por `kid`, para poder substituir uma sem reinstalar os clientes.
- Provar a posse da chave da instalação no arranque, para que copiar a pasta para outra máquina não chegue.
- Guardar o último instante visto e recusar relógios recuados.
- Assinar o instalador e as actualizações.

## Dados, cópias e actualizações

No SaaS a operação é vossa; no desktop, cada cliente passa a ter um servidor que ninguém administra. É a maior mudança depois da reescrita.

- **Restauro e numeração fiscal.** Repor uma cópia antiga faz a série recuar, e a aplicação voltaria a emitir números já entregues a clientes. Depois de um restauro, a emissão fica bloqueada até se confirmar o último número ou abrir uma série nova. Um registo externo à base guarda o último número e o hash de cada série.
- **Cópias automáticas.** `pg_dump` cifrado, várias vezes por dia, para um segundo destino. O painel mostra a idade da última cópia e o sistema testa o restauro periodicamente numa base temporária.
- **Cortes de energia.** `fsync` fica sempre ligado. A perda máxima é o intervalo entre cópias se o disco falhar, por isso recomenda-se UPS e segundo disco.
- **Actualizações.** O actualizador do Tauri trata só do cliente, exige assinatura e, em Linux, a documentação só prevê AppImage. O servidor precisa de instalador próprio em cada sistema, que faz cópia, migra, verifica e repõe a versão anterior se falhar.
- **Versões diferentes na rede.** O posto e o servidor comparam versões na ligação; um posto antigo é obrigado a actualizar.
- **Instalação sem internet.** Em Windows, o WebView2 vai incluído no instalador (`offlineInstaller`, mais 127 MB). Em Linux, o WebKitGTK vem dos repositórios da distribuição, por isso é preciso um pacote com as dependências.
- **Suporte.** Um botão gera um pacote de diagnóstico com registos sem dados pessoais. Não há telemetria sem consentimento.

A cache AOT do Java só serve para a mesma JVM e o mesmo classpath. Cria-se na própria instalação e volta a criar-se em cada actualização.

## Fiscalidade e certificação

O pedido de autorização à Autoridade Tributária deve começar já, porque pode ditar o formato da assinatura dos documentos. Isto não é aconselhamento jurídico; precisa de confirmação de um fiscalista e da AT.

| Tema | Situação encontrada | Efeito no desktop |
| --- | --- | --- |
| Facturação por computador | Exige autorização da Direcção de Área Fiscal, com modelo de factura e memória descritiva ([Owoode](https://owoode.com/mz/guide/como-emitir-uma-fatura)) | Preparar um dossier por versão do programa |
| Certificação de software | Lista provisória publicada a 1 de Fevereiro de 2026, sem certificados atribuídos ([Owoode](https://owoode.com/mz/guide/como-emitir-uma-fatura)) | Pedir a inclusão e o caderno técnico |
| Ficheiro mensal de facturas | Obrigatório desde Maio de 2025 para quem factura por computador ([OCAM](https://ocam.org.mz/2025/06/27/perguntas-frequentes-sobre-a-facturacao-electronica/)) | Entra na primeira versão |
| SAF-T moçambicano | Diplomas por aprovar em Junho de 2025 ([OCAM](https://ocam.org.mz/2025/06/27/perguntas-frequentes-sobre-a-facturacao-electronica/)); não encontrei publicação posterior | Isolar o formato num serializador com versão |
| Conservação | 10 anos civis ([Owoode](https://owoode.com/mz/guide/como-emitir-uma-fatura)) | Exportação integral e leitura sem licença activa |

O desktop cria um problema que a especificação 25 do repositório não prevê. Ela guarda a chave privada do produtor num cofre central, mas um posto sem internet não chega ao cofre, e uma chave embebida no programa pode ser extraída.

Proponho uma chave por instalação, gerada localmente e certificada por vós dentro da licença. Cada documento fica ligado ao produtor e à máquina que o emitiu. É preciso confirmar com a AT que este modelo é aceite antes de o construir.

As taxas também mudam de sítio. O IVA está hoje fixo no código (`[0, 0.16]`); no desktop, uma alteração legal obrigaria a reinstalar todos os clientes. IVA, IRPS e INSS devem vir em tabelas com data de vigência, distribuídas num pacote assinado.

## Defeitos actuais a não copiar

Confirmei estes pontos no código. Os testes de paridade obrigariam a repeti-los em Java, por isso têm de ficar registados como diferenças esperadas.

| Defeito | Onde | O que fazer |
| --- | --- | --- |
| Horas extra não descontam o almoço: 8 h de trabalho com 1 h de pausa geram 1 h extra paga | `rh.service.ts:649` | Descontar a pausa no núcleo Java |
| Facturas só passam a vencidas por botão | `faturacao.service.ts:1512` | Calcular o vencimento na leitura |
| Código QR gravado sempre vazio | `faturacao.service.ts:1205` | Definir com a AT |
| Não existe ficheiro mensal para a AT | Sem código | Construir na primeira versão |
| Hash dos documentos sem chave: quem escreve na base pode recalcular a cadeia | ADR-0054 | Assinar com a chave da instalação |

O último é aceitável num SaaS, onde o cliente não chega à base. No desktop, o administrador do computador tem acesso total ao PostgreSQL, e os triggers podem ser desligados.

## Plano de execução

Cada fase só termina quando cumpre o critério de saída. Não dou prazos: a fase 1 mede a velocidade real, e a estimativa das restantes faz-se com esse valor.

| Fase | Entrega | Critério de saída |
| --- | --- | --- |
| 0. Fundação | Serviço, PostgreSQL, Tauri, instalador, sessão local, licença e Licenciador | Instala sem internet em Windows, Linux e macOS limpos; quatro licenças mostram módulos diferentes; uma licença expira e renova-se |
| 1. Fatia vertical | Produto, cliente, série, factura, lançamento e PDF | Paridade total com o backend TypeScript; esforço medido por linha portada |
| 2. Primeira versão | Núcleo, Faturação, Inventário, Caixa, POS, periféricos e ficheiro mensal da AT | Venda completa com vários postos de sistemas diferentes; restauro sem números repetidos |
| 3. Piloto | Cópias, actualizações e diagnóstico em clientes reais, primeiro em Windows | Um fecho de mês e uma actualização sem intervenção vossa |
| 4. Módulos seguintes | Compras, Tesouraria, RH, depois os restantes por procura | Paridade por módulo antes de o vender |
| 5. SaaS | Perfil SaaS do núcleo Java: Keycloak, assinatura, S3 e uma base por cliente | Primeiro cliente SaaS a correr em Java; backend TypeScript arquivado quando não tiver clientes |

Os testes não podem cobrir 5 632 licenças. Bastam quatro grupos: todas as combinações na função de estado, cada módulo com as suas dependências mínimas, pares de módulos com integração opcional e as edições comerciais completas de ponta a ponta.

## Decisões tomadas

| Tema | Decisão |
| --- | --- |
| Núcleo | O Java substitui o do SaaS |
| Rede | Vários postos desde a primeira versão |
| Licença | Semestral ou anual, com 15 dias de tolerância |
| Sistemas | Windows 10 e 11 de 64 bits, Ubuntu, macOS em Apple Silicon e Intel |
| Empresas | Uma empresa e um NUIT por instalação |
| Migração do SaaS | Não é obrigatória, nem para clientes que entrem no SaaS actual |

## Decisões em aberto

Falta uma resposta, que depende da Autoridade Tributária.

- [ ] A AT aceita documentos assinados com uma chave por instalação?

## Fontes

- [Repositório gespro-frontend](https://github.com/fxavier/gespro-frontend), commit `4362766`: código, ADR-0051, ADR-0054 e especificação 25
- [Tauri: instalador Windows](https://v2.tauri.app/distribute/windows-installer/)
- [Tauri: actualizador](https://v2.tauri.app/plugin/updater/)
- [Tauri: assinatura macOS](https://v2.tauri.app/distribute/sign/macos/)
- [Tauri: pacotes Debian](https://v2.tauri.app/distribute/debian/)
- [BleepingComputer: Windows 10 ESU](https://www.bleepingcomputer.com/news/microsoft/microsoft-quietly-extends-free-windows-10-esu-support-to-october-2027/)
- [Spring Framework: cache AOT](https://docs.spring.io/spring-framework/reference/integration/aot-cache.html)
- [Spring Boot 4.1.3](https://spring.io/blog/2026/11/20/spring-boot-4-1-3-available-now/)
- [Spring Modulith](https://spring.io/projects/spring-modulith)
- [PostgreSQL: versões suportadas](https://www.postgresql.org/support/versioning)
- [OCAM: perguntas sobre facturação electrónica](https://ocam.org.mz/2025/06/27/perguntas-frequentes-sobre-a-facturacao-electronica/)
- [Owoode: como emitir uma factura](https://owoode.com/mz/guide/como-emitir-uma-fatura), fonte secundária

* [Ubuntu: ciclo de vida](https://ubuntu.com/about/release-cycle)
* [Adoptium: fim do JDK para Mac Intel](https://adoptium.net/news/2026/09/jdk27-macos-x64-removal)
