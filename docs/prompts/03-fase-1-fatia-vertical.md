/agentic-engineering Implementar a fase 1 (Fatia vertical) do GestPro Desktop: uma factura a crédito com paridade total com o backend TypeScript.

Usar só depois de a fase 0 estar em `main`. Se não estiver, pára e diz-me.

Se esta skill não tiver sido carregada pelo comando, lê `~/.claude/skills/agentic-engineering/SKILL.md` e segue-o: estou a invocá-la eu.

# Objectivo

Uma factura a crédito, com produto, cliente, série, uma linha a 16% e uma linha isenta, lançamento contabilístico, hash e PDF. Os mesmos dados de entrada dão os mesmos lançamentos, saldos, números e hashes nos dois sistemas, sem diferenças por explicar.

Serve também para medir a velocidade real e decidir se o projecto continua neste caminho.

Grafo feature, tamanho L. Fora do âmbito: stock, pagamentos, notas de crédito e de débito, POS, instaladores, ficheiro mensal da AT, conteúdo do QR e assinatura dos documentos com a chave da Instalação, que depende da AT.

# Fontes

As mesmas da fase 0, pela mesma ordem: `docs/adr/`, `GLOSSARY.md`, `CLAUDE.md`, a análise, e `~/ref/gespro-frontend` no commit `4362766`, só para leitura. `GLOSSARY.md` faz o papel de `CONTEXT.md`.

Lê o serviço e o ADR correspondentes antes de portar cada regra. Cita-os como `gespro ADR-00NN` e `ficheiro:linha`. Os defeitos listados em `CLAUDE.md`, na secção Parity testing, são diferenças esperadas: registam-se, não se copiam.

# Decisões minhas para esta execução

Valem as autorizações, proibições, regras de ambiente, de paralelismo, de continuidade e de qualidade de `docs/prompts/01-fase-0-fundacao.md`, com `fase-1/*` em vez de `fase-0/*` e o registo em `.scratch/sdlc/fase-1-fatia/RUN.md`. Se esse ficheiro não estiver no repositório, pára e pede-mo.

Um só ponto de aprovação no início. Depois do «aprovado», segue até ao G7.

# Grafo

## Onda 0

**Exploração,** até 4 agentes só de leitura em `~/ref/gespro-frontend`: numeração e séries; cálculo de IVA e arredondamentos; lançamento contabilístico; hash e PDF. Cada um devolve regras com `ficheiro:linha`, testes existentes e casos-limite.

**Banco de paridade,** em série e antes de qualquer regra em Java. Corre o backend TypeScript no commit congelado sobre uma base descartável, com dados de teste fixos, e grava como referência os lançamentos, saldos, números e hashes. Inclui valores que forçam arredondamentos. Tem de falhar quando se altera um valor de propósito.

**Contratos,** em série: migrações, triggers de imutabilidade, código jOOQ, OpenAPI e as interfaces entre Núcleo e Faturação.

## Onda 1, em paralelo depois dos contratos

| Pista | Escreve só em | Entrega | Modelo |
| --- | --- | --- | --- |
| A Cadastros | pacote de produtos e clientes do Núcleo | Produto e Cliente com validação e permissões | sonnet |
| B Séries | pacote de séries do Núcleo | Numeração sem lacunas, recusa de datas anteriores, série do ano seguinte | opus |
| C Contabilidade | pacote de contabilidade do Núcleo | Lançamento equilibrado, saldos, IVA com data de vigência | opus |
| D Interface | `cliente/src/` | Emissão e consulta da factura, contra o OpenAPI | sonnet |

## Onda 2, em série

1. **Emissão.** Documento, número, lançamento e hash numa só transacção. A série fica trancada até ao fim.
2. **PDF** feito no servidor e guardado uma vez, com o seu SHA-256.
3. **Paridade** completa, ponta a ponta e G6 sobre o diff inteiro.

# Provas obrigatórias

- 50 emissões concorrentes na mesma série, sem lacunas nem repetições. Uma emissão que falha a meio não consome número nem deixa registos.
- `UPDATE` e `DELETE` directos num documento emitido são recusados pela base de dados.
- Alterar um documento com os triggers desligados é detectado pela cadeia de hash.
- Valores monetários em `BigDecimal`, com a mesma escala e o mesmo arredondamento da referência.
- Relatório de paridade com zero diferenças por explicar. Cada diferença esperada tem o seu teste.

# Entrega e ponto de paragem

No G7, além do que a fase 0 pede:
- linhas de TypeScript portadas, linhas de Java produzidas, tempo decorrido, iterações e bloqueios por regra;
- estimativa da fase 2, com intervalo e pressupostos. Separa o tempo dos agentes do meu tempo de revisão, que é provavelmente o limite;
- recomendação: continuar, ou parar e voltar à opção B da análise se a primeira versão passar de 12 meses. A decisão é minha. Não comeces a fase 2.
