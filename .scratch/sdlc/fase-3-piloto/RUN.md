# RUN da F3 (só o orq-fase3 escreve)

Plano: `plano.md`, secção 5.4. Briefing: `../orquestrador.md`. Início: 2027-01-01.
Base de todas as pistas: a645dd4 (= c103b99 + CI leve). Só ficheiros novos. Nada se integra na fase 2. Migrações da fase 3: a partir da V24. Quota: 2 executores e 1 revisor.
Decisões 4.1 a 4.4: aceites pelo utilizador (`../ORQUESTRACAO.md`). O contabilista ainda não validou R20 a R24.

Integração: `fase-3/integracao` (de cb4db7a; worktree fase3-integracao é do coordenador). Cada pista entra por PR, uma de cada vez, com o CI leve verde; a matriz que o PR de uma pista lança cancela-se ao juntar. PR em rascunho para `main` só com as quatro lá e depois da matriz de main (53217704335).

| Pista | Estado |
| --- | --- |
| 1 Contratos | tudo em `fase-3/integracao` d43f640 (#71, #72) |
| B | `pista/fase3/periodos`, worktree `fase3-periodos`. APROVADA em 50c219f (servidor até b80a5e5 por ac70ee4c601a64a9f, o resto por a6b7ca8e9d639a21b). Ponta 25bffee: só dois testes e textos a mais; CI leve 53281743482 |
| B, integração | CI leve 53281743482 verde em 25bffee. PR #73 em rascunho para `fase-3/integracao`; matriz completa 53285534836 lançada: `../ci.sh 53285534836`. **Quem integra é o coordenador** |
| F1 séries e marca de ensaio | `pista/fase3/ensaio`, worktree `fase3-ensaio`, BD `gestpro_f3_ensaio`, 46c751d, CI leve 53288321466 verde. DEVOLVIDA na 2.ª volta por um ponto: depois de `ENCERRAR`, a série nova herda a data mínima das séries da outra natureza. Executor (ad0d199f91c9555d7) a corrigir, com dois testes e textos (em `licenca-v1.md` só duas frases autorizadas). **Com o aviso de que a B está integrada:** juntá-la, marca no mapa do IVA com teste, e a tabela do apuramento a 800 px. Só depois a 3.ª e última volta, uma só para tudo, com o mesmo revisor (afdb3636baeffcd87, worktree `fase3-revisao-f1`). O coordenador sobe então a versão para 0.2.0, antes da matriz |
| A, C, D, E | libertadas, pela ordem do plano e quando houver lugar |
| Decisões do coordenador | B: `declararIva` leva o `id` do apuramento, senão `PERIODO_NAO_APURADO`; guias no mesmo ramo. F1: natureza no nível 5, com dois testes obrigatórios (venda no POS contra factura-recibo, papel contra venda); se falharem, fixa-se antes de qualquer série; textos dos contratos autorizados. F1 só se integra depois da B e com a marca no mapa do IVA. O coordenador sobe a versão para 0.2.0 depois da revisão da F1 |
| 2 Apuramento | integrada: PR #66, 089dcae; 84221b1, CI 53218802329 |
| 6 Guias | integrada: PR #67, a68007c; 786a751, CI 53219169602 |
| 3 Paridade do fecho | integrada: PR #68, ab7fe81; bcf5cb5, CI 53219264919 |
| 5 Carga | integrada: PR #69, 1de098e; 5e89d06, CI 53219862995 |
| 4 Ensaio do actualizador | fechado; nunca se integra. Segundo pacote de Windows aceite: pista D |

`fase-3/integracao` = 1de098e, só com ficheiros novos sobre cb4db7a. As matrizes que os PR das pistas lançaram foram canceladas ao juntar. A matriz completa corre no PR em rascunho para `main`.

PR #70 em rascunho para `main`; matriz completa 53225272824 verde. A de main (53217704335) ficou verde.

Pedidos para as zonas em série, quando a fase 2 fechar:
- `docs/contratos/paridade.md`: sai a linha do período fechado; muda a do custo das vendas; entram as tabelas do fecho (abaixo). Com isso, o passo que `FaturaParidadeTest` salta passa a correr e `SemFechoDePeriodosTest` sai, no commit que cria os períodos.
- `paridade/gerar-fecho.sh` fica à parte de `gerar.sh`; ligá-lo ao CI.
- CI: correr `node --test carga/*.test.mjs`.
- `cliente/src-tauri/Cargo.toml`: `rust-version` 1.92 e `tauri-plugin-updater` `=2.14.1` sem funcionalidades por omissão, na pista D.
- Compras: `periodos:passados` antes de `periodo:`, e `exigirPeriodoAberto(data, fiscal)` em vez de `contas` (`contratos/periodos.md`).

## Achados que mudam o plano
- **R21 e R22 contradizem-se.** No gespro um mês só de devoluções apura zero e o IVA a favor fica esquecido na 44331 (96,00 na bancada). A função salda todas as contas seja qual for o sinal: Fevereiro −96,00, Março 80,00 em vez de 176,00. Diferença deliberada, a validar pelo contabilista.
- R15: por omissão o gespro recusa com `SISTEMA_INVENTARIO_POR_ESCOLHER`; `INVENTARIO_NAO_REGULARIZADO` só depois de escolher `PERIODICO`.
- Servidor novo: o certificado não vai na cópia, e todos os Postos se emparelham outra vez. A única entrada é «Repor o acesso do administrador» (lido no código, não ensaiado).
- Compras (fase 4): IVA na 44311 até chegar a fatura do fornecedor; a função recusa 4431x com saldo. Decidir então.

## Linhas para docs/contratos/paridade.md

Linha do custo das vendas: `| Custo das vendas | Acerto mensal do inventário | Não há: faltam as compras. O fecho grava sem_custo_das_vendas |`

| Diferença | gespro | Aqui |
| --- | --- | --- |
| Stock movimentado no mês | Impede o fecho: `SISTEMA_INVENTARIO_POR_ESCOLHER` ou `INVENTARIO_NAO_REGULARIZADO` | Não impede |
| Mês com operações isentas ou a 5% | `PRORATA_NAO_SUPORTADO` | Apura-se. Só se recusa se uma conta 4432x tiver saldo |
| Conta do IVA com o saldo do lado contrário (devoluções acima das vendas) | Fica por saldar e o crédito perde-se | Salda-se, passa a 4438 e entra no mês seguinte |
| Histórico das partidas do apuramento | Nulo | «Apuramento do IVA» |
| Saldo na 4432 ou 4433 sem subconta | Ignora | Salda |
| Saldo do mês na 443, 4434, 44343, 4435 ou 4438 | Ignora | Recusa |
| Mês por acabar | Apura-se e fecha-se | `PERIODO_POR_TERMINAR` |
| Mês anterior por fechar | Só conta dentro do mesmo ano | Conta também de um ano para o outro |
| Apurar e estornar fora de ordem | Aceita | Recusa |
| Reabrir | Qualquer mês fechado | Só o último |
| Impedimentos do fecho | Uma lista, sem código | `PERIODO_COM_IMPEDIMENTOS`, com a lista |
| Estornar ou declarar fora de estado | `TRANSICAO_INVALIDA` | `IVA_JA_DECLARADO` ou `PERIODO_NAO_APURADO` |
| Exercício e período 13 | Criam-se | Não existem |
| Lançamentos à mão | Há | Não há |
| Devolução no POS | Número próprio (NDV), que entra no motivo da nota e nos históricos | Sem número: o motivo é o do pedido |

Passos que o teste Java trata à parte (numeração de bcf5cb5). Nos que só diferem em textos ou documentos comparam-se na mesma os valores: saltar o passo inteiro perdia-os.
- A: saltar 9 e 57; no 10 e no 58 mandar o motivo `Devolução NDV/2026/000001: DEFEITO` (e `000002`), senão o hash do 56 não bate; no 27 não comparar documentos nem históricos das partidas; no 18, 29, 33, 47 e 49 não comparar históricos das partidas; inventário 11, 13-16, 66, 67, 76, 80, 83, 87, 90; crédito das devoluções 68, 69, 71, 72; reabrir só o último 73, 74; lançamento à mão 75, 77, 78, 81, 82, 84, 85, 88, 89, 91, 92.
- B: saltar 1; no 20 e no 23 não comparar históricos das partidas; pro rata 6, 7, 9, 11, 17, 18; ano anterior 24; mês por acabar 26-28.
- Não comparar `periodosCriados`, `regularizacoesInventario` nem `devolucoes`. Balancetes com valores próprios: em A todos menos Janeiro; em B todos.
- O histórico do próprio lançamento é «Apuramento IVA 2026-01» no gespro: usar o mesmo evita mais uma diferença.

## Acertos pequenos por fazer (não bloqueiam)
- Apuramento: juntar «4421» a `recusaOSaldoQueNaoSabeTratar` (uma mutação da expressão sobrevive).

## Saídas com valores que a B cria (marca de ensaio)
- `GET /contabilidade/periodos/{mes}/iva/mapa`: CSV `gestpro-iva-AAAA-MM.csv`. Falta-lhe a marca; trata dela a F1, depois de a B se integrar.
- Ecrã do mês (`Periodos.tsx`): apuramento e balancete gravado. Basta a faixa. Não há papel nem impressão própria.

## B integrada e pista seguinte (2027-01-02)
- B: `fase-3/integracao` em 179348b (PR #73, matriz 53285534836, 13 em 13). Árvore igual a 25bffee, conferida.
- F1: enviadas ao executor, para depois das correcções da 2.ª volta: merge de 179348b, coluna `marca` no mapa do IVA, tabela do apuramento a 800 px. Segue-se a 3.ª e última revisão, sobre `git diff 46c751d..` sem o que veio da B.
- Proposta ao coordenador: a seguinte é a C, pela ordem 0 → B → F → C → A → D → E. Entregas: C1 avisos, C2 renovação, C3 diagnóstico com o servidor parado. Nenhuma pede migração. Não se escreve código antes da resposta dele e de o executor da F1 estar só à espera da revisão.
- C parte do commit entregue da F1, e não de 179348b: as duas mexem em `licenciamento/`, `nucleo/series` e `servidor.md`.
- Fica para a A: a fonte `ACTUALIZACAO_REPOSTA` (sem a A não há código de produção que a provoque), o comando `gestpro-instalacao diagnostico` e o `%e` em `log_line_prefix`, nos três `gestpro-instalacao`.

### C aceite pelo coordenador (2027-01-02)
- C1, C2 e C3 uma de cada vez, cada uma com revisão e CI leve verde; integram-se juntas com uma só matriz, salvo se a C1 ficar pronta muito antes. O executor edita as linhas em série autorizadas, no commit do código. Briefing: `briefing-c.md`. Lança-se do commit que a F1 entregar.
- Achado ao preparar: `Area.tsx` (Início) já mostra avisos da numeração, das cópias e da integridade, que a C1 traz do servidor e apareciam duas vezes. Decidido: a C1 mexe no Início; quem tem `configurar` vê os do servidor, e quem não tem continua a ver lá os que hoje vê. Prova-se por papel, e também que o ADMIN os recebe em Leitura, sem Licença e com o relógio recuado.

### Não perder: fica para a A
- [ ] Fonte `ARRANQUE` com `ACTUALIZACAO_REPOSTA`, com o teste que a provoca e o que a tira.
- [ ] Comando `gestpro-instalacao diagnostico` nos três sistemas, com o conteúdo que a C3 define.
- [ ] `%e` em `log_line_prefix` nas instalações novas, e a actualização a mudá-lo no `postgresql.conf` das que já existem.

## F1 entregue, 3.ª e última revisão; C1 lançada (2027-01-02)
- F1: 5961dd8, CI leve 53298733731 verde nesse commit. Merge da B em 648da16 sem mudanças próprias (`--remerge-diff` vazio).
- Revisão sobre `46c751d..36c00db` e `648da16..5961dd8`, em `fase3-revisao-f1`. Devolvida, decide o coordenador. Aprovada, ele sobe a versão para 0.2.0; não se abre o PR antes.
- de1e823 não passa o lint sozinho; corrigido em 5961dd8. Não se reescreve a história.
- C1: `fase3-operacao`, ramo `pista/fase3/operacao`, base 5961dd8, BD `gestpro_f3_operacao`.
- Regra para todos: nunca `rm -rf` com um caminho feito de variável sem ver primeiro o que lá está. O executor da F1 apagou assim `.claude/worktrees/v` e `/c`; nenhum worktree registado falta, e não se sabe se `v` existia fora do git.
- Por provar: a tabela do apuramento a 800 px só se mediu no Chromium em macOS, com servidor simulado.
