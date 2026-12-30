/agentic-engineering Implementar a fase 0 (Fundação) do GestPro Desktop, com executores em paralelo, até ficar pronta para eu fazer merge.

Se esta skill não tiver sido carregada pelo comando, lê `~/.claude/skills/agentic-engineering/SKILL.md` e segue-o: estou a invocá-la eu. Se o ficheiro não existir, pára e mostra `~/preparacao.log`.

# Objectivo

Uma instalação que arranca como serviço do sistema, com PostgreSQL 18, abre numa janela Tauri, autentica contas locais e decide por licença assinada que módulos cada cliente vê. Ainda sem regras de negócio.

Classificação: grafo feature, tamanho L. Uma execução, uma fase. Não comeces a fase 1.

## Critérios de aceitação

1. O servidor e o cliente compilam e passam os testes em Windows, Ubuntu, macOS Apple Silicon e macOS Intel, no GitHub Actions.
2. O servidor corre como serviço (Windows Service, systemd, launchd) e continua a responder depois de a janela fechar.
3. Quatro licenças diferentes mostram quatro conjuntos de módulos diferentes, sem reiniciar o servidor.
4. Uma licença expira: 15 dias de Tolerância com tudo activo, depois Leitura em toda a Instalação. Importar uma Revisão superior repõe a escrita sem reiniciar.
5. Sem licença válida só se consulta e exporta. Apagar o ficheiro da licença nunca desbloqueia nada.
6. Um pedido directo à API de um módulo sem direito é recusado no servidor, mesmo que a interface o esconda.
7. São recusadas licenças alteradas, sem assinatura, de `kid` desconhecido, de outra Instalação, sem `validaAte` ou com Revisão inferior.
8. Com o relógio atrás do último instante visto, a emissão fica bloqueada e a leitura continua.
9. O login local usa Argon2id e bloqueia após tentativas falhadas.
10. O cliente recusa um servidor cujo certificado não seja o fixado.

## Fora do âmbito

Instaladores e assinatura de binários, emparelhamento de Postos, PIN de operador, periféricos, cópias de segurança, renovação online, pacote de taxas, qualquer regra de Faturação, Inventário, Caixa ou POS. O Licenciador é feito noutra sessão e noutro repositório: aqui só se define o contrato da licença.

# Fontes, por ordem de autoridade

1. `docs/adr/`, `GLOSSARY.md`, `CLAUDE.md`
2. `docs/analise/analise-e-arquitectura.md`, que tem código Java já testado para o estado dos módulos e a verificação da assinatura
3. `~/ref/gespro-frontend`, no commit `4362766`: só leitura. Interessam `apps/erp/src/server/modulos/` e o ADR-0051

`GLOSSARY.md` faz o papel de `CONTEXT.md` em todas as skills e em todos os handoffs. Não cries `CONTEXT.md`.

# Decisões minhas para esta execução

Têm precedência sobre as skills, ao abrigo do ponto 1 da precedência.

**Autorizado sem voltar a perguntar**
- Commits, e push para ramos `fase-0/*` deste repositório.
- Criar issues e comentá-las, criar as cinco etiquetas de `docs/agents/triage-labels.md` se faltarem, e abrir um PR em rascunho de `fase-0/integracao` para `main`.
- Versionar o registo em `.scratch/sdlc/fase-0-fundacao/RUN.md`, só no ramo `fase-0/integracao`. A máquina pode ser reciclada e o que não tiver push perde-se.
- Actualizar em `CLAUDE.md` a secção Status com os comandos reais de build, lint e teste.

**Nunca**
- Merge ou push para `main`, force push, fechar issues, mudar definições do repositório.
- Escrever em `gespro-frontend`.
- Gerar, pedir ou guardar chaves de produção. Os testes geram pares efémeros em tempo de execução; nenhuma chave privada entra no repositório, nem de teste.
- Desactivar testes, ou alterar um ADR para fazer passar o código.

**Um só ponto de aprovação no início.** Junta G1, G2, G3 e a lista de nós numa única mensagem: critérios, contratos propostos, fatias, grafo, dúvidas reais com a tua recomendação. Não me interrogues sobre o que já está decidido nas fontes. Depois do meu «aprovado», segue até ao G7 sem parar, excepto se:
- um critério de aceitação não puder ser cumprido;
- for preciso contradizer um ADR ou alterar um contrato aprovado de forma incompatível;
- um nó esgotar o orçamento de iterações.
Num destes casos, pára só esse nó e os que dependem dele, e continua os outros.

# Ambiente na nuvem

Verifica antes do grafo e regista no RUN.md:
- `~/preparacao.log` termina em `RESULTADO: completo`. Se não, resolve o que falhou ou diz-me o que falta.
- JDK 25 instalado ao lado do 21 da imagem: usa a toolchain do Gradle, sem depender do `java` por omissão.
- Arranca `dockerd` se preciso e um contentor `postgres:18`. O PostgreSQL 16 da imagem não serve.
- `gh issue` e `gh pr` falham aqui porque usam GraphQL. Usa as ferramentas de GitHub da sessão ou `gh api repos/fxavier/gestpro-desktop/...`. Isto substitui os comandos de `docs/agents/issue-tracker.md`.
- Um domínio bloqueado pela rede não se contorna: diz-me qual é.
- A máquina tem cerca de 4 vCPU, 16 GB de RAM e 30 GB de disco. Confirma com `nproc`, `free` e `df`.

Windows e macOS não se testam nesta máquina. A prova é a execução do GitHub Actions do commit em causa, com o URL no registo. Nunca declares um sistema verde sem essa execução.

# Grafo

Parte deste plano e corrige-o se o código o contrariar, dizendo-me porquê. O paralelismo só começa quando os contratos estiverem fechados.

## Onda 0, em série, na thread principal: `fase-0/integracao`

**N0 Esqueleto.** `servidor/` (Gradle, Java 25, Spring Boot 4.1, Spring Modulith 2.1, jOOQ, Flyway) e `cliente/` (pnpm, Vite, React 19, TanStack Router e Query, Tauri 2). Confirma na documentação oficial as versões estáveis e compatíveis entre si, e fixa-as. Já com todas as dependências de que as pistas vão precisar. Um pacote por módulo vendido, com teste do Modulith que falha se um módulo entrar nos internos de outro.

**N1 CI.** Matriz com os quatro alvos, a correr em push para `fase-*/**` e em PR. Os testes recebem o PostgreSQL por variáveis de ambiente e não por Testcontainers, porque os runners Windows e macOS não correm contentores Linux. O N1 fica verde nos quatro alvos antes de haver paralelismo.

**N2 Contratos.** Tudo o que duas pistas partilham:
- `docs/contratos/licenca-v1.md`: cabeçalho e conteúdo exactos do JWS, regras de validação e vectores de teste públicos (JWS e chave pública, sem a privada). O Licenciador vai depender deste ficheiro.
- OpenAPI dos endpoints da fase 0 e formato único de erro.
- Interfaces Java das quatro peças que diferem no SaaS: identidade, direito aos módulos, ficheiros, base de dados. E a interface com que cada módulo responde se já foi usado.
- Todas as migrações Flyway da fase 0 e o código jOOQ gerado.
- `.gitignore` com `.metrics/`, `build/`, `target/`, `node_modules/` e `.claude/worktrees/`.

G4, G5 e G6 sobre N0 a N2, e push. O commit resultante é o **commit-base** das pistas.

## Onda 1, em paralelo, um executor por pista

| Pista | Ramo | Escreve só em | Entrega | Modelo |
| --- | --- | --- | --- | --- |
| A Licenciamento | `fase-0/licenciamento` | pacote de licenciamento e os seus testes | Verificação JWS, estado dos módulos, Tolerância, Leitura, Revisões, relógio recuado, importação sem reinício | opus |
| B Identidade | `fase-0/identidade` | pacote de identidade e os seus testes | Contas locais, Argon2id, sessões, bloqueio, papéis e permissões base | opus |
| C Interface | `fase-0/interface` | `cliente/src/` | Login, menu conforme o estado dos módulos, ecrã de licença, avisos de Tolerância e Leitura, contra um servidor simulado a partir do OpenAPI | sonnet |
| D Ligação nativa | `fase-0/ligacao` | `cliente/src-tauri/` | Janela, HTTPS com certificado fixado, configuração do servidor. Sem regras de negócio em Rust | opus |
| E Serviço | `fase-0/servico` | `servidor/servico/` e pacote de arranque | Definições de serviço para os três sistemas, ligação ao PostgreSQL só local, certificado da Instalação, pasta de dados com permissões mínimas, verificação de saúde | sonnet |

Os testes da pista A cobrem todas as combinações de módulos na função de estado, por propriedades ou exaustivamente, e usam um relógio injectado.

## Onda 2, em série, depois de A e B integradas

**N3 Ponto único de aplicação.** Sessão, estado do módulo, permissão, transacção, por esta ordem. Um teste de arquitectura falha se um endpoint lhe escapar. Inclui o limite de utilizadores da licença e os endpoints reais que ligam A e B à API.

## Onda 3, em série

**N4 Ponta a ponta.** Os critérios 2 a 10 contra o servidor real com PostgreSQL 18, incluindo quatro licenças assinadas por uma chave efémera. A janela Tauri testa-se com `xvfb` em Linux.
**N5 Fecho.** Suite completa, matriz verde, G6 sobre o diff inteiro, PR em rascunho, G7.

# Regras do paralelismo

- **No máximo 4 executores ao mesmo tempo** e no máximo 2 builds pesados (Gradle ou Cargo) em simultâneo. A quinta pista entra quando a primeira sair.
- **Commit-base.** Por omissão, o worktree de um subagente parte de `origin/main`, que não tem o esqueleto. Cria tu cada worktree com `git worktree add .claude/worktrees/<pista> -b <ramo> <commit-base>`, ou manda o executor confirmar no primeiro passo que `git merge-base --is-ancestor <commit-base> HEAD` passa. Se falhar, devolve BLOCKED.
- **Isolamento.** Cada pista tem a sua base de dados no mesmo contentor, o seu porto e a sua pasta de dados.
- **Zonas em série.** Migrações, ficheiros de build e de dependências, OpenAPI, `docs/contratos/`, `GLOSSARY.md`, ADRs, workflows de CI e código gerado só mudam na thread principal. Um executor que precise de os alterar devolve BLOCKED com a proposta. Tu decides, alteras em `fase-0/integracao` e actualizas as pistas afectadas.
- **Push por pista** a cada commit verde, para nada se perder se a máquina for reciclada.
- **Revisão em contínuo.** Cada pista passa G4 e vai logo a G5 com um revisor de contexto limpo, que não a escreveu. Não esperes pelas outras.
- **Integração uma a uma** em `fase-0/integracao`, com a suite completa depois de cada uma.
- Os executores não criam subagentes e não lêem `agentic-sdlc` nem `agentic-engineering`.

Usa o modelo A de `references/handoffs.md` com todos os campos preenchidos. Em cada handoff, copia também os invariantes de `CLAUDE.md` que tocam nessa pista.

# Qualidade

- TDD: a linha vermelha e a sua causa ficam na evidência, não só o verde.
- `ub-tools` deverá ficar em `advisory`, porque o projecto usa Gradle. Não mudes para Maven por isso.
- Domínio, mensagens e interface em português, com os termos do glossário e sem os que ele manda evitar.
- O código verifica a lista de módulos e nunca o nome da edição. O estado do módulo calcula-se e nunca se grava. Sem `@ConditionalOnProperty` para retirar módulos.
- Toda a coluna lida por uma decisão tem quem a escreva em produção e um teste dessa transição. Os testes não fabricam esse estado com `INSERT` ou `UPDATE`.
- Os registos não levam dados pessoais, palavras-passe nem o conteúdo da licença.

# Continuidade

Actualiza e faz push do `RUN.md` a cada mudança de estado de um nó. Uma sessão nova tem de conseguir retomar só com esse ficheiro: nós, ramos, commits, evidência, próximo passo.

# Entrega

No G7, por esta ordem:
1. Tabela dos 10 critérios com a prova de cada um (teste ou URL da execução). O que não foi provado aparece como não provado.
2. URL do PR em rascunho e resumo de cada pista.
3. Desvios ao plano, riscos de segurança e de dados, o que ficou por fazer.
4. O que depende de mim.
5. Medidas para estimar a fase 1: linhas produzidas, iterações por nó e causas de bloqueio.
