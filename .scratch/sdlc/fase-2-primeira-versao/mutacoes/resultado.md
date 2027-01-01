# Resultado das mutações

Escrito por `correr.py`; não se edita à mão.

Commit `03cfb312c3ee649b09de12f6f91788ac90bf53bd`. 19 apanhada, 1 sobreviveu.

Sem mutação: `caixa.CaixaConcorrenciaTest`, `caixa.CaixaParidadeTest`, `caixa.SessoesDeCaixaTest`, `faturacao.FaturaParidadeTest`, `faturacao.FaturasTest`, `faturacao.MudancaDeTaxaTest`, `faturacao.NotasTest`, `faturacao.RecebimentosTest`, `faturacao.VendasTest`, `inventario.ContagensTest`, `inventario.StockDaVendaTest`, `inventario.StockTest`, `nucleo.contabilidade.LancamentosTest`, `nucleo.series.RestauroDasSeriesTest`, `nucleo.series.SeriesTest`, `vendaspos.DevolverTest`, `vendaspos.ImpressoesTest`, `vendaspos.PosComFaturacaoTest`, `vendaspos.PosConcorrenciaTest`, `vendaspos.PosParidadeTest`, `vendaspos.TaloesDeReferenciaTest`, `vendaspos.VenderTest` — tudo verde.

| | Regra | Resultado | Falharam / correram | Testes que a apanharam |
| --- | --- | --- | --- | --- |
| D1 | O subtotal da linha arredonda meio cêntimo para cima | apanhada | 1 / 23 | `FaturaParidadeTest.aFaturaTemParidadeTotalComOGespro` |
| D2 | No POS, o IVA incide sobre o subtotal já arredondado | sobreviveu | 0 / 60 |  |
| D3 | Só o numerário dá troco: noutro meio não se aceita valor recebido | apanhada | 1 / 16 | `VenderTest.oTrocoSoSaiDoDinheiroENuncaENegativo` |
| D4 | Dever exactamente o limite de crédito não avisa; só acima | apanhada | 1 / 57 | `PosComFaturacaoTest.aVendaACreditoAcimaDoLimiteAvisaENaoBloqueia` |
| D5 | A nota de crédito abate primeiro à dívida e só devolve o resto | apanhada | 10 / 43 | `RecebimentosTest.liquidarAbatePrimeiroADividaEDevolveSoOQueSeRecebeuAMais`, `RecebimentosTest.umChequeDevolvidoAnulaSeMesmoDepoisDeUmaNotaDevolvidaEmDinheiro`, `RecebimentosTest.deUmaFacturaPorPagarNaoSaiDinheiro` e mais 7 |
| D6 | A nota que esgota a quantidade leva o que sobra do valor, ao cêntimo | apanhada | 1 / 21 | `NotasTest.linhaALinhaAteNaoSobrarNadaEAUltimaLevaOResto` |
| D7 | O esperado em caixa conta os recebimentos | apanhada | 1 / 23 | `SessoesDeCaixaTest.cadaTipoDeMovimentoContaParaOSeuLado` |
| D8 | Quem tira dinheiro tranca o caixa antes de ver se chega | apanhada | 3 / 9 | `CaixaConcorrenciaTest.sangriasSimultaneasNuncaPassamDoSaldo`, `CaixaConcorrenciaTest.oFechoNoMeioDeMuitosMovimentosContaTodosOsQuePassaram`, `CaixaConcorrenciaTest.oMovimentoEsperaPeloFechoQueEstaAMeio` |
| D9 | Num lançamento, os débitos são iguais aos créditos | apanhada | 1 / 12 | `LancamentosTest.osDefeitosDeQuemChamaSaoRecusadosENaoGastamNumero` |
| S1 | A venda baixa a quantidade com as quatro casas, sem a arredondar | apanhada | 3 / 29 | `StockDaVendaTest.umaQuintaCasaNuncaSeArredonda`, `StockDaVendaTest.umMovimentoPorLinhaPelaOrdemRecebidaEOsServicosNaoContam`, `VenderTest.oQueNaoSePodeVenderRecusaSeSemDeixarRasto` |
| S2 | Sem stock que chegue, a saída recusa-se | apanhada | 26 / 40 | `StockDaVendaTest.umaLinhaRecusadaDesfazTodas`, `StockDaVendaTest.duasReposicoesAoMesmoTempoNaoPassamDoVendido`, `StockDaVendaTest.reporVoltaAoArmazemDaVendaENuncaMaisDoQueSaiu` e mais 23 |
| S3 | Anular uma venda repõe o stock | apanhada | 4 / 13 | `DevolverTest.repetirDaOMesmoMesmoDepoisDeOCaixaFechar`, `DevolverTest.anularDevolveTudoDoCaixaDeQuemAnulaNoDiaSeguinte`, `DevolverTest.devolvemSePartesEDepoisOResto` e mais 1 |
| S4 | Nunca se repõe mais do que a venda baixou | apanhada | 2 / 12 | `StockDaVendaTest.duasReposicoesAoMesmoTempoNaoPassamDoVendido`, `StockDaVendaTest.reporVoltaAoArmazemDaVendaENuncaMaisDoQueSaiu` |
| S5 | Contar tranca o saldo: espera pela venda que está a meio | apanhada | 2 / 16 | `ContagensTest.oAmbitoEOQueJaTeveStockNesseArmazemEContarAcrescentaOResto`, `ContagensTest.contarEsperaPelaVendaQueEstaAMeio` |
| N1 | Um número que já saiu na série não se volta a dar | apanhada | 1 / 41 | `RestauroDasSeriesTest.comABaseEORegistoRecuadosJuntosNaoSeEmitePorCimaDeUmDocumento` |
| N2 | A série fica trancada até ao fim da transacção | apanhada | 2 / 20 | `FaturasTest.cinquentaAoMesmoTempoSemBuracosNemRepetidosMesmoComAvariasPeloMeio`, `SeriesTest.cinquentaAoMesmoTempoSemFalhasNemRepetidosMesmoComUmaEmCadaCincoDesfeita` |
| N3 | A série recusa datas anteriores à do último documento, nem que seja um dia | apanhada | 2 / 20 | `FaturasTest.cadaRecusaTemOSeuCodigoENaoDeixaRasto`, `SeriesTest.oAnoEODiaSaoOsDeMaputo` |
| N4 | Depois de uma reposição, sem prova do registo a série não continua: só se encerra | apanhada | 14 / 30 | `RestauroDasSeriesTest.duasHistoriasDiferentesSoSeResolvemEncerrando`, `RestauroDasSeriesTest.umRegistoAntigoPostoAMaoNaoProva`, `RestauroDasSeriesTest.umRegistoIlegivelOuDeOutraInstalacaoBloqueia` e mais 11 |
| N5 | O mesmo pedido de venda ao mesmo tempo dá uma só venda, e os dois recebem-na | apanhada | 1 / 16 | `VenderTest.oMesmoPedidoAoMesmoTempoDaUmaSoVenda` |
| N6 | Na dúvida sobre a primeira impressão, a seguinte é 2.ª via | apanhada | 6 / 23 | `ImpressoesTest.umPdfEntregueContaSempre`, `ImpressoesTest.aPrimeiraSaiSemMarcaEAsSeguintesComEla`, `ImpressoesTest.aGavetaSoAbreNaPrimeiraViaDeUmaVendaComNumerario` e mais 3 |

## Depois, no commit 9b8dea8

A D2 repetiu-se com o caso novo de `VendasTest` (0,5 × 0,31 a 16%): **apanhada**, 1 falha em 60, `VendasTest.arredondaComoOGespro`. Sem mutação, as mesmas classes ficam verdes. De 03cfb31 para 9b8dea8 só mudaram testes, por isso as outras 19 não se repetiram.
