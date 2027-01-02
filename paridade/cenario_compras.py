# Escreve o cenário fixo de Compras. Correr só quando se quer mudar os casos: python3 paridade/cenario_compras.py
# «esperado» são as contas feitas à mão a partir das regras: compras.test.ts confirma-as contra o gespro antes de gravar a referência.
# «diferenca» marca um passo em que o Java se afasta de propósito: o teste Java trata-o à parte.
# «diferencasFim» diz os valores finais que por isso também diferem, aqui e no gespro.
# «rasto» é o que uma operação recusada deixa para trás, quando deixa; sem ele, uma recusa não pode mudar nada.
import datetime, json, pathlib

DESCRICAO = {"A": "Cimento 50 kg", "B": "Livro escolar", "S": "Transporte"}
TAXA = {"A": 0.16, "B": 0, "S": 0.16}
TRF, MPE, DIN, CHQ = "TRANSFERENCIA_BANCARIA", "M-PESA", "NUMERARIO", "CHEQUE"

cenario = {
    "inicio": "2026-05-04T06:00:00Z",
    "empresa": {"nome": "Construções Índico, Lda", "nuit": "400123456", "endereco": "Av. 24 de Julho, 100", "cidade": "Maputo", "provincia": "Maputo", "telefone": "840000000", "email": "geral@indico.example", "regimeIva": "NORMAL"},
    "utilizadores": ["Comprador", "Chefe A", "Chefe B", "Director", "Financeiro"],
    "permissoes": {"Financeiro": ["caixa:operar"]},
    "terminais": {"T1": {"nome": "Balcão 1"}},
    "categorias": {"Geral": None},
    "produtos": {k: {"nome": DESCRICAO[k], "categoria": "Geral", "precoVenda": "120.00", "taxaIva": str(TAXA[k])} for k in ("A", "B")},
    "armazens": {"L1": {"nome": "Depósito"}, "L2": {"nome": "Loja"}, "LX": {"nome": "Encerrado", "ativa": False}},
    "clientes": {},
    "fornecedores": {k: {"nome": n, "nuit": nuit, "email": f"{k.lower()}@fornecedor.example", "diasPagamento": dias}
                     for k, n, nuit, dias in (("F1", "Cimentos do Sul, Lda", "400000101", 45), ("F2", "Materiais & Filhos", "400000102", 30), ("F3", "Não convidado, Lda", "400000103", 30))},
    "contasBancarias": {"BANCO": {"banco": "BCI", "agencia": "Sede", "numeroConta": "0001", "tipoConta": "CORRENTE", "conta": "121"},
                        "CARTEIRA": {"banco": "Vodacom", "agencia": "M-Pesa", "numeroConta": "840000000", "tipoConta": "CARTEIRA_MOVEL", "conta": "122"}},
    "passos": [],
}
agora = datetime.datetime.fromisoformat("2026-05-04T06:00:00+00:00")
def em(hora):
    global agora
    agora = datetime.datetime.fromisoformat(hora + "+00:00") - datetime.timedelta(minutes=5)
def c(nome, op, **k):
    global agora
    agora += datetime.timedelta(minutes=5)
    cenario["passos"].append({"nome": nome, "op": op, "hora": agora.strftime("%Y-%m-%dT%H:%M:%S.000Z"), **k})
def recusa(codigo): return {"recusa": codigo}

def item(k, quantidade, preco=None):
    """Linha de requisição (com preço estimado) ou de cotação (sem preço)."""
    return {**({"produto": k} if k != "S" else {}), "descricao": DESCRICAO[k], "quantidade": quantidade, **({} if preco is None else {"precoEstimado": preco})}
def linha(k, quantidade, preco, desconto=0):
    return {**({"produto": k} if k != "S" else {}), "descricao": DESCRICAO[k], "quantidade": quantidade, "precoUnitario": preco, "desconto": desconto, "taxaIva": TAXA[k]}
def rec(k, aceite, rejeitada=0, armazem="L1", **m):
    return {"descricao": DESCRICAO[k], "armazem": armazem, "recebida": aceite + rejeitada, "aceite": aceite, "rejeitada": rejeitada, **({"motivo": "Embalagem rasgada"} if rejeitada else {}), **m}
def pr(k, preco, **m): return {"descricao": DESCRICAO[k], "precoUnitario": preco, **m}
def nivel(n, minimo, maximo, quorum, *aprovadores): return {"nivel": n, "nome": f"Nível {n}", "valorMinimo": minimo, "valorMaximo": maximo, "tipoAprovacao": quorum, "aprovadores": aprovadores}

# ── As contas à mão ──────────────────────────────────────────────────────────
def pt(conta, tipo, valor): return {"conta": conta, "tipo": tipo, "valor": valor}
def D(conta, valor): return pt(conta, "DEBITO", valor)
def C(conta, valor): return pt(conta, "CREDITO", valor)
def divida(numero, base, iva, total, taxa, vencimento, **k):
    """Uma recepção com dívida: a conta a pagar e D 211 base, D 44311 IVA (se houver), C 421 total, por esta ordem."""
    return {"contasPagar": [{"numero": f"CP/2026/{numero:06}", "estado": "ABERTA", "valorOriginal": total, "valorPago": "0.00", "valorRestante": total, "baseIva": base, "valorIva": iva, "taxaIva": taxa, "dataVencimento": vencimento,
                             "tipoAquisicao": None, "numeroDocumento": None, "contaGasto": None}],
            "lancamentos": [{"diario": "CP", "origem": "COMPRA", "valorTotal": total, "partidas": [D("211", base), *([] if iva == "0.00" else [D("44311", iva)]), C("421", total)]}], **k}
def totais(subtotal, desconto, iva, total, **k): return {"pedidos": [{"subtotal": subtotal, "desconto": desconto, "iva": iva, "total": total, **k}]}
def movido(k, quantidade, para="L1"): return {"produto": k, "quantidade": quantidade, "de": None, "para": para, "documentoTipo": "RecebimentoCompra"}

VENCIMENTO = "vencimento: o gespro soma o prazo de entrega do pedido; aqui os dias de pagamento do fornecedor. E a conta debitada, 211, fica gravada na dívida; no gespro fica vazia"
MOTIVO = "aqui o motivo tem campo próprio e as observações não mudam"
PRECO = "o pedido leva as linhas e os preços da cotação adjudicada; o gespro usa os da requisição"
JUSTIFICACAO = "Material para a obra da Matola"

# ── 1. Requisições e circuito ────────────────────────────────────────────────
def requisitar(nome, id, *itens, **k): c(nome, "criarRequisicao", id=id, justificativa=JUSTIFICACAO, itens=itens, **k)
requisitar("requisição sem circuito", "R1", item("A", 5, 90), esperado={"requisicoes": [{"numero": "REQ/2026/000001", "estado": "RASCUNHO", "total": "450.00"}], "series": {"REQ/2026": 2}})
c("justificação curta de mais", "criarRequisicao", id="NADA", justificativa="Obra", itens=[item("A", 1, 90)], esperado=recusa("VALIDACAO"))
c("submeter sem circuito aprova logo", "submeterRequisicao", requisicao="R1", esperado={"requisicoes": [{"estado": "APROVADA"}]})
c("submeter outra vez", "submeterRequisicao", requisicao="R1", esperado=recusa("TRANSICAO_INVALIDA"))
c("cancelar uma aprovada", "cancelarRequisicao", requisicao="R1", motivo="Obra adiada", diferenca=MOTIVO, esperado={"requisicoes": [{"estado": "CANCELADA", "observacoes": "Obra adiada"}]})
# Até 1000,00 decide o nível 1; acima, o nível 1 e depois o 2.
NIVEIS = [nivel(1, 0, 100000, "QUALQUER_UM", "Chefe A", "Chefe B"), nivel(2, 1000.01, 100000, "TODOS", "Director", "Financeiro")]
c("criar o circuito de requisições", "criarCircuito", id="CIRCUITO", nomeCircuito="Compras", tipo="REQUISICAO_COMPRA", niveis=NIVEIS)
c("segundo circuito activo do mesmo tipo", "criarCircuito", id="NADA", nomeCircuito="Outro", tipo="REQUISICAO_COMPRA", niveis=NIVEIS, esperado=recusa("WORKFLOW_ACTIVO_DUPLICADO"))
c("circuito com o mesmo nome", "criarCircuito", id="NADA", nomeCircuito="Compras", tipo="PEDIDO_COMPRA", niveis=NIVEIS, esperado=recusa("WORKFLOW_DUPLICADO"))
# 10 × 95,00 + 50,00 = 1000,00
requisitar("requisição no limite do nível 1", "R2", item("A", 10, 95), item("S", 1, 50), esperado={"requisicoes": [{"total": "1000.00"}]})
c("submeter: só o nível 1", "submeterRequisicao", requisicao="R2", esperado={"requisicoes": [{"estado": "EM_APROVACAO", "aprovacoes": [{"nivel": 1, "aprovador": "Chefe A", "estado": "PENDENTE"}, {"nivel": 1, "aprovador": "Chefe B", "estado": "PENDENTE"}]}]})
c("decide quem não é aprovador", "decidir", utilizador="Comprador", requisicao="R2", nivel=1, decisao="APROVADO", esperado=recusa("NAO_ENCONTRADO"))
c("basta um: aprovada", "decidir", utilizador="Chefe A", requisicao="R2", nivel=1, decisao="APROVADO", esperado={"requisicoes": [{"estado": "APROVADA"}]})
c("o segundo aprovador chega tarde", "decidir", utilizador="Chefe B", requisicao="R2", nivel=1, decisao="APROVADO", esperado=recusa("APROVACAO_ENCERRADA"))
requisitar("requisição acima do nível 1", "R3", item("A", 20, 95), esperado={"requisicoes": [{"total": "1900.00"}]})
c("submeter: começa no nível 1", "submeterRequisicao", requisicao="R3")
c("o nível 1 passa ao nível 2", "decidir", utilizador="Chefe B", requisicao="R3", nivel=1, decisao="APROVADO")
c("o primeiro dos dois não chega", "decidir", utilizador="Director", requisicao="R3", nivel=2, decisao="APROVADO")
c("o mesmo aprovador outra vez", "decidir", utilizador="Director", requisicao="R3", nivel=2, decisao="APROVADO", esperado=recusa("NAO_ENCONTRADO"))
c("com os dois, aprovada", "decidir", utilizador="Financeiro", requisicao="R3", nivel=2, decisao="APROVADO", esperado={"requisicoes": [{"estado": "APROVADA"}]})
requisitar("requisição para rejeitar", "R4", item("A", 1, 95))
c("submeter a que vai ser rejeitada", "submeterRequisicao", requisicao="R4")
c("rejeitar sem motivo", "decidir", utilizador="Chefe A", requisicao="R4", nivel=1, decisao="REJEITADO", esperado=recusa("MOTIVO_OBRIGATORIO"))
c("rejeitar", "decidir", utilizador="Chefe A", requisicao="R4", nivel=1, decisao="REJEITADO", observacoes="Há em armazém", esperado={"requisicoes": [{"estado": "REJEITADA"}]})
c("cancelar uma rejeitada", "cancelarRequisicao", requisicao="R4", motivo="Tarde de mais", esperado=recusa("TRANSICAO_INVALIDA"))
requisitar("requisição acima de todas as bandas", "R5", item("A", 2000, 95), esperado={"requisicoes": [{"total": "190000.00"}]})
c("fora das bandas decide o nível mais alto", "submeterRequisicao", requisicao="R5", esperado={"requisicoes": [{"aprovacoes": [{"nivel": 2, "aprovador": "Director"}, {"nivel": 2, "aprovador": "Financeiro"}]}]})
c("uma rejeição basta, mesmo com TODOS", "decidir", utilizador="Financeiro", requisicao="R5", nivel=2, decisao="REJEITADO", observacoes="Sem verba", esperado={"requisicoes": [{"estado": "REJEITADA"}]})

# ── 2. Cotações e conversão ──────────────────────────────────────────────────
em("2026-05-04T12:00:00")
VALIDADE = "2026-05-20T00:00:00.000Z"
c("cotação sem convidados", "criarCotacao", id="Q0", validade=VALIDADE, itens=[item("A", 1)], fornecedores=[])
c("enviar sem convidados", "enviarCotacao", cotacao="Q0", esperado=recusa("COTACAO_SEM_FORNECEDORES"))
c("cancelar a cotação", "cancelarCotacao", cotacao="Q0", motivo="Aberta por engano", diferenca=MOTIVO)
c("cotação a dois fornecedores", "criarCotacao", id="Q1", requisicao="R2", validade=VALIDADE, itens=[item("A", 10), item("S", 1)], fornecedores=["F1", "F2"])
F1_IGUAL = dict(cotacao="Q1", fornecedor="F1", prazo=7, condicoes="45 dias", respostas=[pr("A", 95), pr("S", 50)])
c("responder antes de enviar", "responderCotacao", **F1_IGUAL, esperado=recusa("ESTADO_INVALIDO"))
c("enviar", "enviarCotacao", cotacao="Q1")
c("adjudicar sem nenhuma resposta", "adjudicar", cotacao="Q1", fornecedor="F1", esperado=recusa("TRANSICAO_INVALIDA"))
c("responde quem não foi convidado", "responderCotacao", cotacao="Q1", fornecedor="F3", prazo=5, respostas=[pr("A", 80)], esperado=recusa("FORNECEDOR_NAO_CONVIDADO"))
c("resposta com o mesmo item duas vezes", "responderCotacao", cotacao="Q1", fornecedor="F1", prazo=5, respostas=[pr("A", 80), pr("A", 81)], esperado=recusa("ITEM_FORA_DA_COTACAO"))
c("primeira resposta, aos preços estimados", "responderCotacao", **F1_IGUAL, esperado={"cotacoes": [{"estado": "RESPONDIDA", "fornecedores": [{"fornecedor": "F1", "valorTotal": "1000.00"}, {"fornecedor": "F2", "valorTotal": None}]}]})
c("adjudicar a quem não respondeu", "adjudicar", cotacao="Q1", fornecedor="F2", esperado=recusa("VENCEDOR_SEM_RESPOSTA"))
# 10 × 94,00 + 70,00 = 1010,00
c("segunda resposta", "responderCotacao", cotacao="Q1", fornecedor="F2", prazo=3, respostas=[pr("A", 94, marca="Dugongo"), pr("S", 70)], esperado={"cotacoes": [{"fornecedores": [{"valorTotal": "1000.00"}, {"valorTotal": "1010.00"}]}]})
c("converter antes de adjudicar", "converter", id="NADA", requisicao="R2", cotacao="Q1", esperado=recusa("ESTADO_INVALIDO"))
c("adjudicar", "adjudicar", cotacao="Q1", fornecedor="F1", esperado={"cotacoes": [{"estado": "ADJUDICADA", "vencedor": "F1"}]})
c("converter com a cotação de outra requisição", "converter", id="NADA", requisicao="R3", cotacao="Q1", esperado=recusa("COTACAO_DE_OUTRA_REQUISICAO"))
# 1000,00 a 16%: IVA 160,00
c("converter, com preços cotados iguais aos estimados", "converter", id="P1", requisicao="R2", cotacao="Q1", esperado={**totais("1000.00", "0.00", "160.00", "1160.00", numero="PC/2026/000001", fornecedor="F1", condicoesPagamento="45 dias", prazoEntregaDias=7), "requisicoes": [{"estado": "CONVERTIDA"}]})
c("converter outra vez", "converter", id="NADA", requisicao="R2", cotacao="Q1", esperado=recusa("ESTADO_INVALIDO"))
c("segunda cotação", "criarCotacao", id="Q2", requisicao="R3", validade=VALIDADE, itens=[item("A", 20)], fornecedores=["F1", "F2"])
c("enviar a segunda", "enviarCotacao", cotacao="Q2")
c("resposta mais cara", "responderCotacao", cotacao="Q2", fornecedor="F1", prazo=7, respostas=[pr("A", 97.5)], esperado={"cotacoes": [{"fornecedores": [{"valorTotal": "1950.00"}, {"valorTotal": None}]}]})
c("resposta mais barata do que o estimado", "responderCotacao", cotacao="Q2", fornecedor="F2", prazo=12, respostas=[pr("A", 92)], esperado={"cotacoes": [{"fornecedores": [{"valorTotal": "1950.00"}, {"valorTotal": "1840.00"}]}]})
c("a nova resposta substitui a anterior", "responderCotacao", cotacao="Q2", fornecedor="F2", prazo=14, respostas=[pr("A", 90)], esperado={"cotacoes": [{"fornecedores": [{"valorTotal": "1950.00"}, {"valorTotal": "1800.00"}]}]})
c("adjudicar à mais barata", "adjudicar", cotacao="Q2", fornecedor="F2")
# O gespro: 20 × 95,00 = 1900,00, IVA 304,00. Aos preços adjudicados seriam 1800,00 + 288,00 = 2088,00.
c("converter, com preços cotados diferentes dos estimados", "converter", id="P2", requisicao="R3", cotacao="Q2", diferenca=PRECO, esperado=totais("1900.00", "0.00", "304.00", "2204.00", numero="PC/2026/000002", fornecedor="F2", condicoesPagamento="30 dias", prazoEntregaDias=14))
c("confirmar um rascunho", "confirmarPedido", pedido="P1", esperado=recusa("TRANSICAO_INVALIDA"))
c("enviar o pedido convertido", "enviarPedido", pedido="P1")
c("cancelar o pedido: a requisição fica convertida", "cancelarPedido", pedido="P1", motivo="Obra suspensa", diferenca=MOTIVO, esperado={"pedidos": [{"estado": "CANCELADO"}]})

# ── 3. Pedido em três recepções ──────────────────────────────────────────────
def pedir(nome, id, *linhas, prazo=10, fornecedor="F1", **k): c(nome, "criarPedido", id=id, fornecedor=fornecedor, condicoes="30 dias", prazo=prazo, linhas=linhas, **k)
def expedir(id):
    for nome, op in (("enviar", "enviarPedido"), ("confirmar", "confirmarPedido"), ("em trânsito", "pedidoEmTransito")): c(f"{id}: {nome}", op, pedido=id)
def receber(nome, pedido, *linhas, **k): c(nome, "receber", pedido=pedido, linhas=linhas, **k)
# A 10 × 100,00 − 50,00 = 950,00, IVA 152,00; B 3 × 33,33 = 99,99, isento; S 500,00, IVA 80,00. 1599,99 − 50,00 + 232,00 = 1781,99
pedir("pedido com desconto, isento e serviço", "P3", linha("A", 10, 100, 50), linha("B", 3, 33.33), linha("S", 1, 500),
      esperado=totais("1599.99", "50.00", "232.00", "1781.99", numero="PC/2026/000003", linhas=[{"subtotal": "1102.00"}, {"subtotal": "99.99"}, {"subtotal": "580.00"}]))
c("pedido sem linhas", "criarPedido", id="NADA", fornecedor="F1", condicoes="30 dias", prazo=10, linhas=[], esperado=recusa("VALIDACAO"))
c("P3: enviar", "enviarPedido", pedido="P3")
c("P3: confirmar", "confirmarPedido", pedido="P3")
receber("receber antes de estar em trânsito", "P3", rec("A", 1), esperado=recusa("ESTADO_INVALIDO"))
c("P3: em trânsito", "pedidoEmTransito", pedido="P3")
c("cancelar um pedido em trânsito", "cancelarPedido", pedido="P3", motivo="Tarde de mais", esperado=recusa("TRANSICAO_INVALIDA"))
em("2026-05-05T08:00:00")
# 3/10 de 950,00 = 285,00 e 33,33: base 318,33; IVA 285,00 × 16% = 45,60. Taxas misturadas: sem taxa.
receber("primeira recepção: uma rejeitada", "P3", rec("A", 3, 1), rec("B", 1), guia="GR-101", observacoes="Chegou com chuva", diferenca=VENCIMENTO,
        esperado=divida(1, "318.33", "45.60", "363.93", None, "2026-05-15T08:00:00.000Z", recepcoes=[{"estado": "COM_DIVERGENCIA"}], saldos={"A em L1": "3.00", "B em L1": "1.00"}, movimentosStock=[movido("A", "3.00"), movido("B", "1.00")],
                        pedidos=[{"estado": "RECEBIDO_PARCIAL", "linhas": [{"recebida": "3.0000"}, {"recebida": "1.0000"}, {"recebida": "0.0000"}]}]))
receber("mais do que falta", "P3", rec("A", 7, 1), esperado=recusa("QUANTIDADE_EXCEDIDA"))
receber("mais do que falta, em duas linhas do mesmo item", "P3", rec("A", 4), rec("A", 4), esperado=recusa("QUANTIDADE_EXCEDIDA"))
receber("aceite e rejeitada não somam a recebida", "P3", rec("A", 2, recebida=3), esperado=recusa("VALIDACAO"))
receber("num armazém inactivo", "P3", rec("A", 1, armazem="LX"), esperado=recusa("LOCALIZACAO_INATIVA"))
receber("num armazém que não existe", "P3", rec("A", 1, armazem="L9"), esperado=recusa("NAO_ENCONTRADO"))
em("2026-05-06T08:00:00")
receber("segunda recepção", "P3", rec("A", 3), diferenca=VENCIMENTO,
        esperado=divida(2, "285.00", "45.60", "330.60", "0.160000", "2026-05-16T08:00:00.000Z", recepcoes=[{"estado": "COMPLETO"}], saldos={"A em L1": "6.00"}))
em("2026-05-07T08:00:00")
# O que falta: 1549,99 − 603,33 = 946,66; 232,00 − 91,20 = 140,80. As três somam 363,93 + 330,60 + 1087,46 = 1781,99.
# O cimento vem em duas linhas do mesmo item, 2 + 2: dois movimentos, uma só dívida.
receber("terceira recepção: fecha no total do pedido", "P3", rec("A", 2), rec("A", 2), rec("B", 2), rec("S", 1), diferenca=VENCIMENTO,
        esperado=divida(3, "946.66", "140.80", "1087.46", None, "2026-05-17T08:00:00.000Z", saldos={"A em L1": "10.00", "B em L1": "3.00"}, movimentosStock=[movido("A", "2.00"), movido("A", "2.00"), movido("B", "2.00")],
                        pedidos=[{"estado": "RECEBIDO_TOTAL", "linhas": [{"recebida": "10.0000"}, {"recebida": "3.0000"}, {"recebida": "1.0000"}]}]))
receber("receber um pedido completo", "P3", rec("A", 1), esperado=recusa("ESTADO_INVALIDO"))

# ── 4. Arredondamento ────────────────────────────────────────────────────────
# 99,99 − 1,00 = 98,99; IVA 15,8384; total 114,8284.
pedir("pedido que não se divide por três", "P4", linha("A", 3, 33.33, 1), esperado=totais("99.99", "1.00", "15.84", "114.83"))
expedir("P4")
# Acumulados: base 32,9967 → 33,00; 65,9933 → 65,99; 98,99. IVA 5,2795 → 5,28; 10,5589 → 10,56; 15,84.
em("2026-05-08T08:00:00")
receber("um de três", "P4", rec("A", 1), diferenca=VENCIMENTO, esperado=divida(4, "33.00", "5.28", "38.28", "0.160000", "2026-05-18T08:00:00.000Z"))
receber("dois de três: menos um cêntimo", "P4", rec("A", 1), diferenca=VENCIMENTO, esperado=divida(5, "32.99", "5.28", "38.27", "0.160000", "2026-05-18T08:05:00.000Z"))
receber("três de três", "P4", rec("A", 1), diferenca=VENCIMENTO, esperado=divida(6, "33.00", "5.28", "38.28", "0.160000", "2026-05-18T08:10:00.000Z", pedidos=[{"estado": "RECEBIDO_TOTAL"}]))
# 1,25 × 10,17 = 12,7125; IVA 2,034; total 14,7465 → 14,75. As dívidas arredondam base e IVA à parte: 12,71 + 2,03 = 14,74.
pedir("pedido com quantidade fraccionária", "P5", linha("A", 1.25, 10.17), esperado=totais("12.71", "0.00", "2.03", "14.75"))
expedir("P5")
# 0,5: 5,085 → 5,09; IVA 0,8136 → 0,81.
receber("meia unidade", "P5", rec("A", 0.5), diferenca=VENCIMENTO, esperado=divida(7, "5.09", "0.81", "5.90", "0.160000", "2026-05-18T08:35:00.000Z"))
receber("o resto: as dívidas somam menos 0,01 do que o pedido", "P5", rec("A", 0.75), diferenca=VENCIMENTO, esperado=divida(8, "7.62", "1.22", "8.84", "0.160000", "2026-05-18T08:40:00.000Z", pedidos=[{"estado": "RECEBIDO_TOTAL"}]))

# ── 5. Rejeitados, falta e desconto total ────────────────────────────────────
pedir("pedido que fica em falta", "P6", linha("A", 5, 20), esperado=totais("100.00", "0.00", "16.00", "116.00"))
expedir("P6")
receber("só rejeitados: nem stock nem dívida", "P6", rec("A", 0, 2), esperado={"recepcoes": [{"estado": "COM_DIVERGENCIA"}]})
c("fechar sem ter recebido nada", "fecharEmFalta", pedido="P6", motivo="Não entrega", esperado=recusa("TRANSICAO_INVALIDA"))
receber("duas de cinco", "P6", rec("A", 2), diferenca=VENCIMENTO, esperado=divida(9, "40.00", "6.40", "46.40", "0.160000", "2026-05-18T09:15:00.000Z"))
c("fechar sem motivo", "fecharEmFalta", pedido="P6", motivo=" ", esperado=recusa("VALIDACAO"))
c("fechar em falta: não lança nada", "fecharEmFalta", pedido="P6", motivo="O fornecedor deixou de produzir", esperado={"pedidos": [{"estado": "FECHADO_EM_FALTA"}]})
receber("receber depois de fechado", "P6", rec("A", 1), esperado=recusa("ESTADO_INVALIDO"))
pedir("linha com desconto de 100%", "P7", linha("A", 4, 25, 100), esperado=totais("100.00", "100.00", "0.00", "0.00"))
expedir("P7")
receber("oferta: entra stock, não há dívida nem número", "P7", rec("A", 4), esperado={"saldos": {"A em L1": "20.25"}, "pedidos": [{"estado": "RECEBIDO_TOTAL"}]})

# ── 6. Contas a pagar manuais ────────────────────────────────────────────────
em("2026-05-11T08:00:00")
def manual(nome, id, **k): c(nome, "criarContaPagar", **{"id": id, "fornecedor": "F2", "descricao": "Manutenção da grua", "vencimento": "2026-06-10T00:00:00.000Z", "conta": "63221", **k})
FACTURA = dict(valor=1160, base=1000, taxa=0.16, iva=160, tipoAquisicao="OUTROS_BENS_SERVICOS")
manual("conta a pagar com IVA dedutível, na data do documento", "C1", **FACTURA, documento="FT 2026/77", dataDocumento="2026-05-08T00:00:00.000Z",
       esperado={"contasPagar": [{"numero": "CP/2026/000010", "valorOriginal": "1160.00", "baseIva": "1000.00", "valorIva": "160.00", "tipoAquisicao": "OUTROS_BENS_SERVICOS", "nuitFornecedor": "400000102", "contaGasto": "63221"}],
                 "lancamentos": [{"data": "2026-05-08T00:00:00.000Z", "valorTotal": "1160.00", "partidas": [D("63221", "1000.00"), D("44323", "160.00"), C("421", "1160.00")]}]})
manual("conta a pagar sem IVA", "C2", valor=300, descricao="Táxi", observacoes="Recibo entregue em mão", conta="63223",
       esperado={"contasPagar": [{"numero": "CP/2026/000011", "valorOriginal": "300.00", "baseIva": None, "valorIva": None, "taxaIva": None}], "lancamentos": [{"partidas": [D("63223", "300.00"), C("421", "300.00")]}]})
manual("IVA dedutível sem o número do documento", "NADA", **FACTURA, esperado=recusa("DOCUMENTO_FORNECEDOR_INCOMPLETO"))
manual("sem conta de gasto", "NADA", valor=10, conta=None, esperado=recusa("CONTA_CONTABIL_OBRIGATORIA"))
manual("ligada a um pedido", "NADA", valor=10, pedido="P3", esperado=recusa("CONTA_PAGAR_PEDIDO_E_DA_RECEPCAO"))
manual("vencimento antes da emissão", "NADA", valor=10, vencimento="2026-05-01T00:00:00.000Z", esperado=recusa("VALIDACAO"))
manual("valor com três casas", "NADA", valor=10.005, esperado=recusa("VALIDACAO"))
c("cancelar a dívida de uma recepção", "cancelarContaPagar", contaPagar="CP/2026/000001", motivo="Engano", esperado=recusa("CONTA_PAGAR_DE_RECEPCAO"))
c("cancelar: o lançamento contrário", "cancelarContaPagar", contaPagar="C1", motivo="Factura trocada",
  esperado={"contasPagar": [{"estado": "CANCELADA"}], "lancamentos": [{"estado": "ESTORNADO"}, {"tipo": "ESTORNO", "data": "2026-05-11T08:40:00.000Z", "valorTotal": "1160.00", "partidas": [C("63221", "1000.00"), C("44323", "160.00"), D("421", "1160.00")]}]})
c("cancelar outra vez", "cancelarContaPagar", contaPagar="C1", motivo="Factura trocada", esperado=recusa("TRANSICAO_INVALIDA"))
manual("base e IVA que não somam o total, com tipo", "NADA", **{**FACTURA, "iva": 150}, documento="FT 2026/78", dataDocumento="2026-05-11T00:00:00.000Z", esperado=recusa("PARTIDAS_DESEQUILIBRADAS"))
manual("mercadoria com documento: IVA dedutível de inventários", "C3", fornecedor="F1", descricao="Cimento comprado ao balcão", conta="211", valor=580, base=500, taxa=0.16, iva=80, tipoAquisicao="INVENTARIOS", documento="FT 2026/12", dataDocumento="2026-05-11T00:00:00.000Z",
       esperado={"contasPagar": [{"numero": "CP/2026/000012", "tipoAquisicao": "INVENTARIOS"}], "lancamentos": [{"partidas": [D("211", "500.00"), D("44321", "80.00"), C("421", "580.00")]}]})
manual("documento isento: uma partida a zero", "C4", descricao="Transporte de pessoal", conta="63223", valor=200, base=200, taxa=0, iva=0, tipoAquisicao="OUTROS_BENS_SERVICOS", documento="FT 2026/13", dataDocumento="2026-05-11T00:00:00.000Z",
       diferenca="aqui um documento isento regista-se pelo valor inteiro: a base e o IVA da conta ficam vazios e não há partida a zero. O bloco do IVA aceita-se, e a linha a 0% guarda-se por taxa",
       esperado={"contasPagar": [{"numero": "CP/2026/000013", "valorIva": "0.00"}], "lancamentos": [{"partidas": [D("63223", "200.00"), D("44323", "0.00"), C("421", "200.00")]}]})
manual("conta que vence a 31 de Maio", "C5", descricao="Renda do estaleiro", conta="63232", valor=400, vencimento="2026-05-31T00:00:00.000Z",
       esperado={"contasPagar": [{"numero": "CP/2026/000014", "dataVencimento": "2026-05-31T00:00:00.000Z"}], "lancamentos": [{"partidas": [D("63232", "400.00"), C("421", "400.00")]}]})
manual("conta que se cancela no mês seguinte", "C6", valor=232, base=200, taxa=0.16, iva=32, tipoAquisicao="OUTROS_BENS_SERVICOS", documento="FT 2026/79", dataDocumento="2026-05-11T00:00:00.000Z",
       esperado={"contasPagar": [{"numero": "CP/2026/000015"}], "lancamentos": [{"periodo": "2026-05", "partidas": [D("63221", "200.00"), D("44323", "32.00"), C("421", "232.00")]}]})

# ── 7. Pagamentos ────────────────────────────────────────────────────────────
em("2026-05-12T08:00:00")
def pagar(nome, conta, valor, forma, **k): c(nome, "pagar", contaPagar=conta, valor=valor, forma=forma, **{"utilizador": "Financeiro", **k})
def pago(numero, valor, diario, credito, estado, soma, resta, **k):
    return {"pagamentos": [{"numero": f"PAG/2026/{numero:06}", "valor": valor, "estado": "CONCLUIDO"}], "contasPagar": [{"estado": estado, "valorPago": soma, "valorRestante": resta}],
            "lancamentos": [{"diario": diario, "origem": "PAGAMENTO", "valorTotal": valor, "partidas": [D("421", valor), C(credito, valor)]}], **k}
CP1 = "CP/2026/000001"
pagar("parte por transferência", CP1, 163.93, TRF, contaBancaria="BANCO", referencia="TRF-1", observacoes="Primeira prestação", esperado=pago(1, "163.93", "BN", "121", "PARCIALMENTE_PAGA", "163.93", "200.00"))
pagar("um cêntimo a mais do que falta", CP1, 200.01, TRF, contaBancaria="BANCO", esperado=recusa("PAGAMENTO_EXCEDIDO"))
pagar("M-Pesa por uma conta à ordem", CP1, 200, MPE, contaBancaria="BANCO", esperado=recusa("CONTA_BANCARIA_INCOMPATIVEL"))
pagar("cheque sem conta bancária", CP1, 200, CHQ, esperado=recusa("VALIDACAO"))
pagar("o resto por M-Pesa", CP1, 200, MPE, contaBancaria="CARTEIRA", esperado=pago(2, "200.00", "BN", "122", "PAGA", "363.93", "0.00"))
pagar("pagar o que já está pago", CP1, 0.01, TRF, contaBancaria="BANCO", esperado=recusa("ESTADO_INVALIDO"))
pagar("numerário sem permissão", "C2", 300, DIN, utilizador="Comprador", esperado=recusa("MEIO_PAGAMENTO_SEM_PERMISSAO"))
pagar("numerário sem caixa aberto", "C2", 300, DIN, esperado=recusa("SESSAO_CAIXA_NECESSARIA"))
c("abrir o caixa", "abrirCaixa", utilizador="Financeiro", id="CX1", terminal="T1", fundo=500)
pagar("numerário com o caixa aberto", "C2", 300, DIN, esperado=pago(3, "300.00", "CX", "111", "PAGA", "300.00", "0.00", movimentosCaixa=[{"caixa": "CXS/2026/000001", "tipo": "PAGAMENTO", "valor": "300.00", "documento": "PAG/2026/000003"}]))
c("cancelar uma conta com pagamentos", "cancelarContaPagar", contaPagar="C2", motivo="Engano", esperado=recusa("CONTA_COM_PAGAMENTOS"))
c("pagar uma conta cancelada", "pagar", utilizador="Financeiro", contaPagar="C1", valor=10, forma=DIN, esperado=recusa("ESTADO_INVALIDO"))
c("fechar o caixa certo: 500,00 − 300,00", "fecharCaixa", utilizador="Financeiro", caixa="CX1", contado=200, esperado={"caixas": [{"estado": "FECHADA", "diferenca": "0.00"}]})

# ── 8. Onde o Java se afasta ─────────────────────────────────────────────────
# Aqui o Java também grava, com os mesmos números de documento: nada muda no razão nem no stock.
em("2026-05-13T08:00:00")
c("cotação cuja validade vai passar", "criarCotacao", id="Q3", validade=VALIDADE, itens=[item("A", 1)], fornecedores=["F1"])
c("enviar a que vai expirar", "enviarCotacao", cotacao="Q3")
c("resposta dentro do prazo", "responderCotacao", cotacao="Q3", fornecedor="F1", prazo=7, respostas=[pr("A", 95)])
REPETIDA = "depois de o nível passar, o outro aprovador ainda decide e o nível seguinte nasce em duplicado"
requisitar("requisição em que o nível 1 decide duas vezes", "R6", item("A", 20, 95))
c("submeter a dos dois níveis", "submeterRequisicao", requisicao="R6")
c("o nível 1 decide", "decidir", utilizador="Chefe A", requisicao="R6", nivel=1, decisao="APROVADO")
c("o nível 1 decide outra vez", "decidir", utilizador="Chefe B", requisicao="R6", nivel=1, decisao="APROVADO", diferenca=REPETIDA)
c("o Director aprova", "decidir", utilizador="Director", requisicao="R6", nivel=2, decisao="APROVADO", diferenca=REPETIDA)
c("o Financeiro aprova e não chega", "decidir", utilizador="Financeiro", requisicao="R6", nivel=2, decisao="APROVADO", diferenca=REPETIDA, esperado={"requisicoes": [{"numero": "REQ/2026/000006"}]})
def submeter_e_aprovar(id):
    c(f"{id}: submeter", "submeterRequisicao", requisicao=id)
    c(f"{id}: aprovar", "decidir", utilizador="Chefe A", requisicao=id, nivel=1, decisao="APROVADO", esperado={"requisicoes": [{"estado": "APROVADA"}]})
def cotar(id, requisicao, itens, fornecedor, respostas):
    """Uma cotação a um só fornecedor, até à adjudicação."""
    c(f"{id}: cotação", "criarCotacao", id=id, requisicao=requisicao, validade="2026-07-31T00:00:00.000Z", itens=itens, fornecedores=[fornecedor])
    c(f"{id}: enviar", "enviarCotacao", cotacao=id)
    c(f"{id}: resposta", "responderCotacao", cotacao=id, fornecedor=fornecedor, prazo=7, respostas=respostas)
    c(f"{id}: adjudicar", "adjudicar", cotacao=id, fornecedor=fornecedor)
requisitar("requisição só submetida", "R10", item("A", 1, 95))
c("submeter a que se quer cancelar", "submeterRequisicao", requisicao="R10", esperado={"requisicoes": [{"estado": "EM_APROVACAO"}]})
c("cancelar em aprovação", "cancelarRequisicao", requisicao="R10", motivo="Obra suspensa", diferenca="aqui uma requisição em aprovação pode cancelar-se", esperado=recusa("TRANSICAO_INVALIDA"))
# Requisição: 5 × 95,00 + 5 × 30,00 = 625,00; IVA só do cimento, 76,00; 701,00.
# Cotação: 6 × 90,00 + 6 × 33,33 = 540,00 + 199,98 = 739,98; aqui o pedido seria 739,98 + 86,40 = 826,38.
requisitar("requisição com um isento", "R11", item("A", 5, 95), item("B", 5, 30), esperado={"requisicoes": [{"total": "625.00"}]})
submeter_e_aprovar("R11")
cotar("Q4", "R11", [item("A", 6), item("B", 6)], "F2", [pr("A", 90), pr("B", 33.33)])
# 2 × 95,00 = 190,00, ao preço e na quantidade da requisição.
requisitar("requisição para uma cotação solta", "R12", item("A", 2, 95))
submeter_e_aprovar("R12")
cotar("Q5", None, [item("A", 2)], "F1", [pr("A", 95)])
requisitar("segunda requisição para a mesma cotação", "R13", item("A", 3, 95))
submeter_e_aprovar("R13")
requisitar("requisição cotada só em parte", "R14", item("A", 5, 95), item("S", 1, 50), esperado={"requisicoes": [{"total": "525.00"}]})
submeter_e_aprovar("R14")
cotar("Q6", "R14", [item("A", 5), item("S", 1)], "F2", [pr("A", 90)])
# 1,5 × 10,01 = 15,015 → 15,02 em cada linha, mas o total soma antes de arredondar: 30,03.
requisitar("o total não é a soma das linhas", "R7", item("A", 1.5, 10.01), item("S", 1.5, 10.01), observacoes="Entregar na obra", diferenca="aqui o total é a soma das linhas arredondadas",
           esperado={"requisicoes": [{"total": "30.03", "itens": [{"subtotal": "15.02"}, {"subtotal": "15.02"}]}]})
c("cancelar apaga as observações", "cancelarRequisicao", requisicao="R7", motivo="Já não é preciso", diferenca=MOTIVO, esperado={"requisicoes": [{"estado": "CANCELADA", "observacoes": "Já não é preciso"}]})
c("editar o circuito: os níveis 1 e 3 cobrem o mesmo valor", "editarCircuito", circuito="CIRCUITO", nomeCircuito="Compras", tipo="REQUISICAO_COMPRA",
  niveis=[nivel(1, 0, 5000, "QUALQUER_UM", "Chefe A"), nivel(2, 5000.01, 10000, "QUALQUER_UM", "Director"), nivel(3, 0, 100000, "MAIORIA", "Director", "Financeiro")])
requisitar("requisição para os níveis 1 e 3", "R8", item("A", 10, 95))
c("submeter a dos níveis 1 e 3", "submeterRequisicao", requisicao="R8")
c("o nível 3 é saltado", "decidir", utilizador="Chefe A", requisicao="R8", nivel=1, decisao="APROVADO", diferenca="aqui segue-se o nível seguinte que cobre o valor", esperado={"requisicoes": [{"estado": "APROVADA"}]})
requisitar("requisição só do nível 3", "R9", item("A", 200, 95))
c("submeter a do nível 3", "submeterRequisicao", requisicao="R9")
c("maioria de dois: basta um", "decidir", utilizador="Director", requisicao="R9", nivel=3, decisao="APROVADO", esperado={"requisicoes": [{"estado": "APROVADA"}]})
c("circuito de pedidos", "criarCircuito", id="CPEDIDOS", nomeCircuito="Pedidos", tipo="PEDIDO_COMPRA", niveis=[nivel(1, 0, 100000, "QUALQUER_UM", "Director")])
pedir("pedido com circuito activo", "P8", linha("A", 1, 100))
SEM_CIRCUITO = "aqui enviar o pedido abre a aprovação, e sem ela não se confirma"
c("enviar não pede aprovação", "enviarPedido", pedido="P8", diferenca=SEM_CIRCUITO, esperado={"pedidos": [{"numero": "PC/2026/000008", "estado": "ENVIADO"}]})
c("confirmar sem aprovação", "confirmarPedido", pedido="P8", diferenca=SEM_CIRCUITO, esperado={"pedidos": [{"estado": "CONFIRMADO"}]})
c("desactivar o circuito de pedidos", "desactivarCircuito", circuito="CPEDIDOS", esperado={"circuitos": [{"nome": "Pedidos", "activo": False}]})
c("converter, com quantidades cotadas diferentes das pedidas", "converter", id="P9", requisicao="R11", cotacao="Q4", diferenca=PRECO, esperado=totais("625.00", "0.00", "76.00", "701.00", numero="PC/2026/000009", linhas=[{"quantidade": "5.0000", "taxaIva": "0.160000"}, {"quantidade": "5.0000", "taxaIva": "0.000000"}]))
c("converter com uma cotação sem requisição", "converter", id="P10", requisicao="R12", cotacao="Q5", esperado=totais("190.00", "0.00", "30.40", "220.40", numero="PC/2026/000010"))
em("2026-05-25T08:00:00")
c("adjudicar cinco dias depois da validade", "adjudicar", cotacao="Q3", fornecedor="F1", diferenca="aqui uma cotação fora de prazo está vencida e recusa-se", esperado={"cotacoes": [{"estado": "ADJUDICADA"}]})
em("2026-06-15T08:00:00")
# Ninguém no gespro marca as contas como vencidas: passados 15 dias, continua ABERTA e o pagamento deixa-a PARCIALMENTE_PAGA.
pagar("parte de uma conta já vencida", "C5", 150, TRF, contaBancaria="BANCO", diferenca="aqui a situação calcula-se: continua vencida", esperado=pago(4, "150.00", "BN", "121", "PARCIALMENTE_PAGA", "150.00", "250.00"))
c("cancelar no mês seguinte: o lançamento contrário é de hoje", "cancelarContaPagar", contaPagar="C6", motivo="Factura trocada",
  esperado={"contasPagar": [{"estado": "CANCELADA"}], "lancamentos": [{"estado": "ESTORNADO"}, {"tipo": "ESTORNO", "periodo": "2026-06", "data": "2026-06-15T08:05:00.000Z", "partidas": [C("63221", "200.00"), C("44323", "32.00"), D("421", "232.00")]}]})

# ── 9. O que o Java recusa ───────────────────────────────────────────────────
# No fim, para não mudar os números dos outros passos, e em Julho, depois dos balancetes. O que isto muda nos valores finais está em «diferencasFim».
em("2026-07-01T08:00:00")
pedir("pedido para dois armazéns", "P11", linha("A", 2, 10), esperado=totais("20.00", "0.00", "3.20", "23.20", numero="PC/2026/000011"))
expedir("P11")
# A dívida é a do pedido inteiro: 20,00 + 3,20.
DOIS = divida(17, "20.00", "3.20", "23.20", "0.160000", "2026-07-12T08:00:00.000Z", saldos={"A em L1": "21.25", "A em L2": "1.00"}, movimentosStock=[movido("A", "1.00"), movido("A", "1.00", "L2")])
# Sem tipo de aquisição, base 1000,00 + IVA 150,00 ≠ 1160,00 grava-se, e tudo vai para o gasto.
manual("base e IVA que não somam o total, sem tipo", "C7", valor=1160, base=1000, taxa=0.16, iva=150, vencimento="2026-07-31T00:00:00.000Z", diferenca="aqui não há base e IVA sem tipo de aquisição e documento: recusa-se",
       esperado={"contasPagar": [{"numero": "CP/2026/000016", "valorOriginal": "1160.00", "baseIva": "1000.00", "valorIva": "150.00"}], "lancamentos": [{"partidas": [D("63221", "1160.00"), C("421", "1160.00")]}]})
# 5 × 95,00 + 50,00 = 525,00; IVA 84,00. O vencedor só deu preço ao cimento.
c("converter com uma linha sem preço do vencedor", "converter", id="P12", requisicao="R14", cotacao="Q6", diferenca="aqui recusa-se se o vencedor não deu preço a todas as linhas", esperado=totais("525.00", "0.00", "84.00", "609.00", numero="PC/2026/000012"))
c("converter a mesma cotação com outra requisição", "converter", id="P13", requisicao="R13", cotacao="Q5", diferenca="aqui uma cotação só se converte uma vez", esperado=totais("285.00", "0.00", "45.60", "330.60", numero="PC/2026/000013"))
# 100,00 − 150,00 = −50,00; IVA −8,00
pedir("desconto maior do que a linha", "P14", linha("A", 1, 100, 150), diferenca="aqui recusa-se", esperado=totais("100.00", "150.00", "-8.00", "-58.00"))
# 3 × 33,335 = 100,005 → 100,01; IVA 16,0008; total 116,0058. A base guarda o preço a 33,34, que daria 100,02.
pedir("preço com três casas", "P15", linha("A", 3, 33.335), diferenca="aqui recusam-se as casas a mais", esperado=totais("100.01", "0.00", "16.00", "116.01", linhas=[{"precoUnitario": "33.34"}]))
pedir("pedido a um fornecedor que não existe: o número perde-se", "NADA", linha("A", 1, 100), fornecedor="F9", diferenca="aqui a numeração não tem falhas", esperado=recusa("ERRO_INTERNO"), rasto={"series": {"PC/2026": 17}})
em("2026-07-02T08:00:00")
receber("dois armazéns na mesma recepção", "P11", rec("A", 1), rec("A", 1, armazem="L2"), diferenca="aqui há um só armazém por recepção", esperado=DOIS)
# Em 2027, onde a série recomeça: é o mesmo número nos dois. O motivo junta-se às observações que já havia.
em("2027-01-04T08:00:00")
pedir("pedido com observações", "P16", linha("A", 1, 100), observacoes="Entregar de manhã", esperado=totais("100.00", "0.00", "16.00", "116.00", numero="PC/2027/000001", observacoes="Entregar de manhã"))
c("cancelar o pedido junta o motivo às observações", "cancelarPedido", pedido="P16", motivo="Obra suspensa", diferenca=MOTIVO, esperado={"pedidos": [{"estado": "CANCELADO", "observacoes": "Entregar de manhã\nCancelado: Obra suspensa"}]})

# ── O fim, à mão ─────────────────────────────────────────────────────────────
# Maio. 211: 1549,99 + 98,99 + 12,71 + 40,00 + 500,00 = 2201,69. 44311: 232,00 + 15,84 + 2,03 + 6,40 = 256,27. 44323: 160,00 + 32,00 a débito.
# 421 a crédito: 1781,99 + 114,83 + 14,74 + 46,40 + 1160,00 + 300,00 + 580,00 + 200,00 + 400,00 + 232,00 = 4829,96; a débito: 1160,00 + 363,93 + 300,00 = 1823,93.
# Junho: 150,00 pagos e a conta de 232,00 estornada.
MAIO = {"111": ["0.00", "300.00"], "121": ["0.00", "163.93"], "122": ["0.00", "200.00"], "211": ["2201.69", "0.00"], "421": ["1823.93", "4829.96"], "44311": ["256.27", "0.00"], "44321": ["80.00", "0.00"],
        "44323": ["192.00", "160.00"], "63221": ["1200.00", "1000.00"], "63223": ["500.00", "0.00"], "63232": ["400.00", "0.00"]}
JUNHO = {"121": ["0.00", "150.00"], "421": ["382.00", "0.00"], "44323": ["0.00", "32.00"], "63221": ["0.00", "200.00"]}
ATE_JUNHO = {**MAIO, "121": ["0.00", "313.93"], "421": ["2205.93", "4829.96"], "44323": ["192.00", "192.00"], "63221": ["1200.00", "1200.00"]}
# Julho, só no gespro: a conta que não soma, 1160,00 ao gasto, e a recepção em dois armazéns, 20,00 + 3,20.
JULHO = {"211": ["20.00", "0.00"], "421": ["0.00", "1183.20"], "44311": ["3.20", "0.00"], "63221": ["1160.00", "0.00"]}
cenario["balancetes"] = [["2026-05-01", "2026-05-31"], ["2026-06-01", "2026-06-30"], ["2026-01-01", "2026-06-30"], ["2026-07-01", "2026-07-31"]]
# A em L1: 10 + 3 + 1,25 + 2 + 4 + 1 = 21,25; em L2: 1; B: 3.
cenario["esperadoFim"] = {
    "saldos": {"A em L1": "21.25", "A em L2": "1.00", "B em L1": "3.00"},
    "series": {"CP/2026": 18, "PAG/2026": 5, "PC/2026": 17, "PC/2027": 2, "REQ/2026": 15, "RFQ/2026": 8, "CXS/2026": 2},
    "contas": [MAIO, JUNHO, ATE_JUNHO, JULHO],
}
cenario["diferencasFim"] = [
    {"onde": ["series", "PC/2026"], "gespro": 17, "aqui": 12, "razao": "aqui recusam-se os cinco últimos pedidos, e uma recusa não gasta número"},
    {"onde": ["series", "CP/2026"], "gespro": 18, "aqui": 16, "razao": "aqui não se gravam a conta que não soma nem a recepção em dois armazéns"},
    *({"onde": [onde, chave], "gespro": gespro, "aqui": aqui, "razao": "aqui não se grava a recepção em dois armazéns"}
      for onde in ("saldos", "saldosDosMovimentos") for chave, gespro, aqui in (("A em L1", "21.25", "20.25"), ("A em L2", "1.00", None))),
]
destino = pathlib.Path(__file__).parent.parent / "servidor/src/test/resources/paridade/compras-cenario.json"
destino.write_text(json.dumps(cenario, ensure_ascii=False, indent=1) + "\n")
