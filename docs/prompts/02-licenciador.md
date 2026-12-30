/agentic-engineering Implementar o Licenciador: a ferramenta interna de linha de comandos que emite as licenças do GestPro Desktop.

Se esta skill não tiver sido carregada pelo comando, lê `~/.claude/skills/agentic-engineering/SKILL.md` e segue-o: estou a invocá-la eu. Se o ficheiro não existir, pára e mostra `~/preparacao.log`.

# Repositórios

- Escreve só em `fxavier/gestpro-licenciador`. Confirma primeiro que é privado; se não for, pára.
- Lê de `fxavier/gestpro-desktop`, no ramo `fase-0/integracao`: `docs/contratos/licenca-v1.md`, `GLOSSARY.md`, `CLAUDE.md` e `docs/analise/analise-e-arquitectura.md`. Se o contrato ainda não existir, pára e diz-me. Não o inventes nem o alteres: propõe-me a mudança.

`GLOSSARY.md` faz o papel de `CONTEXT.md`.

# Objectivo

Grafo feature, tamanho M. Aplicação de linha de comandos em Java 25 com Gradle e uma pequena base de dados local de clientes, instalações, Revisões emitidas e datas de fim. SQLite serve aqui: há um só utilizador e a exclusão do SQLite aplica-se só ao servidor do GestPro.

## Critérios de aceitação

1. Regista clientes e instalações a partir do pedido gerado pela Instalação.
2. Emite uma licença com módulos exactos, limites, periodicidade semestral ou anual e `validaAte` obrigatório.
3. Recusa combinações de módulos com dependências em falta e diz quais faltam.
4. Uma renovação incrementa a Revisão. Se for antecipada, o novo período começa no fim do anterior e não perde dias.
5. A licença emitida passa a verificação descrita no contrato, e as alteradas são recusadas.
6. Lista as licenças que terminam nos próximos N dias.
7. Emite o ficheiro assinado que repõe o último instante visto, se o contrato já o definir.
8. A chave de assinatura fica atrás de uma interface, para mais tarde usar um token físico ou um KMS. Nunca vai para o repositório, para os registos, para a base de dados nem para a linha de comandos.

# Decisões minhas para esta execução

- Autorizado: commits, push para `licenciador/*`, issues e um PR em rascunho, só no repositório do Licenciador.
- Proibido: merge, push para `main`, force push, gerar ou pedir a chave de produção. Os testes geram pares efémeros em tempo de execução. O comando que gera a chave real existe, mas quem o corre sou eu, fora daqui.
- Este repositório pode não ter `docs/agents/`. Cria-o com as mesmas convenções do `gestpro-desktop`.
- Um só ponto de aprovação no início, com critérios, fatias e grafo. Depois segue até ao G7.
- `gh issue` e `gh pr` falham na nuvem porque usam GraphQL: usa as ferramentas de GitHub da sessão ou `gh api`.

# Paralelismo

Primeiro, em série: esqueleto, modelo de dados e tipos partilhados. Depois, até 3 executores com áreas de escrita disjuntas:
- **Emissão:** dependências entre módulos, conteúdo da licença, assinatura.
- **Registo:** clientes, instalações, Revisões, datas de fim.
- **Comandos:** interface de linha de comandos sobre interfaces já fechadas.

Cada worktree parte do commit do esqueleto e não de `origin/main`. Integra uma pista de cada vez, com a suite completa depois de cada uma e revisão por um agente de contexto limpo.

Versiona o registo em `.scratch/sdlc/licenciador/RUN.md` no ramo de integração e faz push a cada mudança de estado.

# Entrega

No G7: critérios com a prova de cada um, URL do PR, como se guarda a chave de produção, e uma licença de exemplo assinada com uma chave efémera, com a chave pública, para testar no `gestpro-desktop`.
