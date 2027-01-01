# Que módulo a seguir a Compras

**Proposta: Tesouraria. Depois RH.** É a ordem do plano (análise, «Plano de execução», fase 4) e o reconhecimento confirma-a.

| Módulo | Esforço (Compras = 1,0) | Mexe em dinheiro | O que o trava |
| --- | --- | --- | --- |
| **Tesouraria** | 0,8 | Lê; só o lançamento manual escreve no razão | Subcontas de 121; extractos bancários reais |
| **RH**, essencial | 1,0 (tudo: 1,85) | Salários, IRPS, INSS | Contabilista; formato de `irps`/`inss` no pacote de taxas e no Licenciador |
| Transporte | 0,65 | Não | Saber se a guia de transporte é exigida |
| Activos | 0,6 | Nada no gespro; no desktop devia lançar | Todo o tratamento contabilístico e as taxas fiscais estão por definir |
| Produção | 0,5 a 0,65 | Stock | Reservas no Inventário, que mexem no caminho do POS; custo do acabado |
| Projectos | 0,45 a 0,55 | Não | De quem são as horas, sem RH |
| Serviços | 0,3 | Não | Serviço próprio ou Produto |
| Tickets | 0,25 | Não | Nada; sem canal de entrada vale pouco |
| Analytics, fontes da 1.ª versão | 0,2 | Só lê | Uma só definição de receita |

Os factores são juízo sobre linhas, tabelas, operações e ecrãs, não medida. Acertam-se quando Compras tiver tempo real.

**Porquê Tesouraria.** Aproveita logo Compras: a projecção precisa das contas a pagar, que nascem com ele. A reconciliação não depende de RH nem de mais nenhum módulo. Tem referência no gespro, com testes, e não numera, não toca em stock e não lança sozinha: um erro corrige-se sem estragar documentos. O lançamento manual que obriga a fazer no Núcleo serve também para pagar INSS e IRPS, que o RH não faz.

**Porque não RH primeiro.** Tem provavelmente mais procura (suposição), mas portá-lo fielmente não chega para pagar salários: não há 13.º, rescisão nem salário proporcional, e quem está em período experimental fica fora da folha. As respostas são do contabilista. Pedem-se já, para o RH estar pronto a seguir.

**O que mudaria a proposta.** Se o piloto pedir salários e o contabilista responder antes de Compras acabar, troca-se. Se não houver extractos reais, faz-se primeiro a projecção (cerca de 0,25) e a reconciliação espera. O Analytics com as fontes da primeira versão é o mais barato e cabe num intervalo, mas só depois de o módulo em curso fechar.

## Para decidir antes do piloto, seja qual for o módulo

Cada uma fica cara depois de haver dados reais.

1. **Uma conta do razão por banco ou carteira.** O plano só tem 121 a 123 e não há forma de criar subcontas; a Faturação lança em 121 por omissão. Duas contas na mesma 121 não se reconciliam, e os lançamentos não se reescrevem (`tesouraria.md`, dúvida 1).
2. **Custo nos movimentos de stock.** Gravá-lo nas recepções e, mais tarde, na entrada do acabado. Sem isso não há margem nem valor de stock, e o passado não se recupera (`producao.md` dúvida 3, `analytics.md` Q3, `compras.md` C-36).
3. **Linhas de `irps` e `inss` no pacote de taxas**, antes de saírem pacotes de produção (`rh.md`, dúvida 1).
4. **Quem vê salários.** A V4 já dá `rh:payroll:read` a OPERADOR e LEITURA (`rh.md`, dúvida 3). Barato agora.
5. **Serviços prestados em 711 ou em 72** (`servicos.md`, Q6): pergunta ao contabilista, porque afecta facturas já na primeira versão.
