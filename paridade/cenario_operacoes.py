# Escreve os cenários fixos de stock e de caixa/POS. Correr só quando se quer mudar os casos: python3 paridade/cenario_operacoes.py
# Um passo com «diferenca» é um em que o Java se afasta de propósito: o teste Java trata-o à parte.
import datetime, json, pathlib

EMPRESA = {"nome": "Construções Índico, Lda", "nuit": "400123456", "endereco": "Av. 24 de Julho, 100", "cidade": "Maputo", "provincia": "Maputo", "telefone": "840000000", "email": "geral@indico.example", "regimeIva": "NORMAL"}
TERMINAIS = {"T1": {"nome": "Balcão 1"}, "T2": {"nome": "Balcão 2"}, "TX": {"nome": "Avariado", "ativo": False}}
DIN, CAR, MPE, EMO, TRF, CRE = "DINHEIRO", "CARTAO", "MPESA", "EMOLA", "TRANSFERENCIA", "CREDITO"

class Cenario:
    def __init__(self, inicio, **base):
        self.c = {"inicio": inicio, "empresa": EMPRESA, "terminais": TERMINAIS, **base, "passos": []}
        self.agora = datetime.datetime.fromisoformat(inicio.replace("Z", "+00:00"))
    def em(self, hora): self.agora = datetime.datetime.fromisoformat(hora.replace("Z", "+00:00")) - datetime.timedelta(minutes=5)
    def __call__(self, nome, op, **k):
        self.agora += datetime.timedelta(minutes=5)
        self.c["passos"].append({"nome": nome, "op": op, "hora": self.agora.strftime("%Y-%m-%dT%H:%M:%S.000Z"), **k})
    def gravar(self, nome, *balancetes):
        self.c["balancetes"] = balancetes
        p = pathlib.Path(__file__).parent.parent / f"servidor/src/test/resources/paridade/{nome}-cenario.json"
        p.write_text(json.dumps(self.c, ensure_ascii=False, indent=1) + "\n")

def l(produto, quantidade, desconto=None, **k): return {"produto": produto, "quantidade": quantidade, **({"desconto": desconto} if desconto else {}), **k}
def pg(tipo, valor, **k): return {"tipo": tipo, "valor": valor, **k}

# ── Stock ────────────────────────────────────────────────────────────────────
s = Cenario("2026-03-02T06:00:00Z", utilizadores=["Operador", "Supervisor"],
    categorias={"Construção": "712", "Geral": None},
    produtos={"A": {"nome": "Cimento 50 kg", "categoria": "Construção", "precoVenda": "100.00", "taxaIva": "0.16"},
              "B": {"nome": "Tinta branca", "categoria": "Geral", "precoVenda": "37.25", "taxaIva": "0.16"},
              "C": {"nome": "Livro escolar", "categoria": "Geral", "precoVenda": "12.50", "taxaIva": "0"},
              "E": {"nome": "Pregos", "categoria": "Geral", "precoVenda": "9.99", "taxaIva": "0.16"},
              "F": {"nome": "Nunca se moveu", "categoria": "Geral", "precoVenda": "5.00", "taxaIva": "0.16"},
              "G": {"nome": "Carne", "categoria": "Geral", "precoVenda": "10.00", "taxaIva": "0.16"}},
    armazens={"L1": {"nome": "Loja"}, "L2": {"nome": "Depósito"}}, clientes={})
s("abrir o caixa", "abrirCaixa", id="CX1", terminal="T1", fundo=500)
s("abrir a sessão POS", "abrirPos", id="POS1", caixa="CX1")
s("entrada de A", "entrada", produto="A", armazem="L1", quantidade=100, motivo="Stock inicial")
s("entrada de B", "entrada", produto="B", armazem="L1", quantidade=10.5, motivo="Stock inicial")
s("entrada de C", "entrada", produto="C", armazem="L1", quantidade=10, motivo="Stock inicial")
s("entrada de zero", "entrada", produto="A", armazem="L1", quantidade=0)
s("entrada negativa", "entrada", produto="A", armazem="L1", quantidade=-1)
s("entrada de um produto que não existe", "entrada", produto="Z", armazem="L1", quantidade=1)
s("entrada num armazém que não existe", "entrada", produto="A", armazem="L9", quantidade=1)
s("baixa por perda", "baixa", produto="A", armazem="L1", quantidade=30, documento="Perda", motivo="Sacos molhados")
s("baixa acima do disponível", "baixa", produto="B", armazem="L1", quantidade=10.51, documento="Perda")
s("baixa de um produto que nunca se moveu", "baixa", produto="F", armazem="L1", quantidade=1)
s("transferência", "transferencia", produto="A", de="L1", para="L2", quantidade=25.25, motivo="Repor o depósito")
s("transferência para o mesmo armazém", "transferencia", produto="A", de="L1", para="L1", quantidade=1, motivo="Engano")
s("transferência sem motivo", "transferencia", produto="A", de="L1", para="L2", quantidade=1, motivo="")
s("transferência acima do disponível", "transferencia", produto="B", de="L1", para="L2", quantidade=11, motivo="Repor o depósito")
s("venda com o mesmo produto em duas linhas e duas contas de vendas", "vender", id="V1", pos="POS1", linhas=[l("A", 2), l("B", 0.5), l("A", 1)], recebido=[pg(DIN, 400)])
s("venda sem stock na segunda linha", "vender", pos="POS1", linhas=[l("A", 1), l("C", 11)], recebido=[pg(CAR, 253.5)])
s("anular a venda: tudo volta ao armazém", "anular", venda="V1", motivo="Cliente desistiu")
s("abrir a contagem", "abrirContagem", id="CTG1", armazem="L1", cega=False)
s("segunda contagem no mesmo armazém", "abrirContagem", id="NADA", armazem="L1", cega=False)
s("reconciliar com itens por contar", "reconciliar", contagem="CTG1", aprovar=True)
s("contar A: 4,80% a menos", "contar", contagem="CTG1", produto="A", quantidade="42.60")
s("contar B, engano", "contar", contagem="CTG1", produto="B", quantidade="10")
s("recontar B: 5,05% a menos", "contar", contagem="CTG1", produto="B", quantidade="9.97")
s("contar C: 2% a menos", "contar", contagem="CTG1", produto="C", quantidade="9.8")
s("contar uma quantidade negativa", "contar", contagem="CTG1", produto="A", quantidade="-1")
s("contar um produto fora da contagem", "contar", contagem="CTG1", produto="F", quantidade="1")
s("justificação curta de mais", "justificar", contagem="CTG1", produto="C", texto="sim")
s("justificar C: não se ajusta", "justificar", contagem="CTG1", produto="C", texto="Exemplar emprestado")
s("vender depois de contar", "vender", id="V2", pos="POS1", linhas=[l("C", 1)], recebido=[pg(DIN, 20)])
s("reconciliar sem poder aprovar", "reconciliar", contagem="CTG1", aprovar=False)
s("reconciliar com aprovação", "reconciliar", contagem="CTG1", aprovar=True, utilizador="Supervisor")
s("reconciliar outra vez", "reconciliar", contagem="CTG1", aprovar=True)
s("contar depois de reconciliar", "contar", contagem="CTG1", produto="A", quantidade="42.60")
s("concluir", "concluirContagem", contagem="CTG1")
s("cancelar uma contagem concluída", "cancelarContagem", contagem="CTG1", motivo="Tarde de mais")
s("entrada de C para 20", "entrada", produto="C", armazem="L1", quantidade=11)
s("segunda contagem", "abrirContagem", id="CTG2", armazem="L1", cega=True)
s("A sem diferença", "contar", contagem="CTG2", produto="A", quantidade="42.6")
s("B sem diferença", "contar", contagem="CTG2", produto="B", quantidade="9.97")
s("C: exactamente 5%", "contar", contagem="CTG2", produto="C", quantidade="21")
s("exactamente 5% passa sem aprovação", "reconciliar", contagem="CTG2", aprovar=False)
s("concluir a segunda", "concluirContagem", contagem="CTG2")
s("entrada de E", "entrada", produto="E", armazem="L1", quantidade=3)
s("baixa de E até zero", "baixa", produto="E", armazem="L1", quantidade=3)
s("terceira contagem, da família Geral", "abrirContagem", id="CTG3", armazem="L1", categoria="Geral", cega=False)
s("contar B até zero", "contar", contagem="CTG3", produto="B", quantidade="0")
s("C sem diferença na terceira", "contar", contagem="CTG3", produto="C", quantidade="21")
s("E: sistema a zero, contado 1", "contar", contagem="CTG3", produto="E", quantidade="1")
s("reconciliar um total em falta sem poder aprovar", "reconciliar", contagem="CTG3", aprovar=False)
s("recontar B sem diferença", "contar", contagem="CTG3", produto="B", quantidade="9.97")
s("saldo zero está sempre acima do limiar", "reconciliar", contagem="CTG3", aprovar=False)
s("saldo zero com aprovação", "reconciliar", contagem="CTG3", aprovar=True, utilizador="Supervisor")
s("contagem para cancelar", "abrirContagem", id="CTG4", armazem="L2", cega=False)
s("cancelar sem motivo que chegue", "cancelarContagem", contagem="CTG4", motivo="não")
s("cancelar", "cancelarContagem", contagem="CTG4", motivo="Aberta por engano")
s("a contagem seguinte recebe o número seguinte", "abrirContagem", id="CTG5", armazem="L2", cega=False)
s("A no depósito sem diferença", "contar", contagem="CTG5", produto="A", quantidade="25.25")
s("reconciliar sem ajustes", "reconciliar", contagem="CTG5", aprovar=False)
s("venda com a família na conta 712", "vender", id="V3", pos="POS1", linhas=[l("A", 1)], recebido=[pg(CAR, 116)])
s("conta de vendas fora do grupo 71", "definirContaVendas", categoria="Construção", conta="111")
s("a família volta à conta 711", "definirContaVendas", categoria="Construção", conta=None)
s("a nota de crédito estorna na conta da factura, 712", "anular", venda="V3", motivo="Preço errado")
s("venda depois da mudança: 711", "vender", id="V4", pos="POS1", linhas=[l("A", 1)], recebido=[pg(CAR, 116)])
s("venda tirada do depósito", "vender", id="V5", pos="POS1", armazem="L2", linhas=[l("A", 0.25)], recebido=[pg(DIN, 29)])
s("a anulação devolve ao depósito", "anular", venda="V5", motivo="Cliente desistiu")
s("entrada de G", "entrada", produto="G", armazem="L1", quantidade=10, motivo="Stock inicial")
CASAS = "quantidade com mais de 2 casas: o gespro arredonda o stock"
s("venda com três casas", "vender", id="V6", pos="POS1", linhas=[l("G", 0.335)], recebido=[pg(DIN, 5)], diferenca=CASAS)
s("venda com quatro casas", "vender", id="V7", pos="POS1", linhas=[l("G", 1.2345)], recebido=[pg(DIN, 20)], diferenca=CASAS)
s("anular a venda com três casas", "anular", venda="V6", motivo="Peso errado", diferenca=CASAS)
s("fechar o caixa certo", "fecharCaixa", caixa="CX1", contado=526.83)
s.gravar("stock", ["2026-03-01", "2026-03-31"], ["2026-01-01", "2026-12-31"])

# ── Caixa e POS ──────────────────────────────────────────────────────────────
def p(nome, preco, iva="0.16"): return {"nome": nome, "categoria": "Geral", "precoVenda": preco, "taxaIva": iva}
c = Cenario("2026-04-01T06:00:00Z", utilizadores=["Operador", "Outro"], categorias={"Geral": None},
    produtos={"P1": p("Pão", "10.01"), "P2": p("Queijo", "33.33"), "P3": p("Presunto", "500.00"), "P4": p("Garrafão", "1000.00"),
              "P5": p("Rebuçado", "0.03"), "P6": p("Livro «escolar»", "250.00", "0"), "P7": p("Bem à taxa reduzida", "100.00", "0.05")},
    armazens={"L1": {"nome": "Loja"}},
    clientes={"K": {"nome": "José & Filhos", "tipo": "JURIDICA", "nuit": "400000011", "email": "k@cliente.example", "telefone": "840000001", "diasPagamento": 30, "limiteCreditoMT": 1500},
              "INACTIVO": {"nome": "Antigo", "tipo": "JURIDICA", "nuit": "400000033", "email": "i@cliente.example", "telefone": "840000003", "inactivo": True}})
for k in ("P1", "P2", "P3", "P4", "P5", "P6", "P7"): c(f"stock de {k}", "entrada", produto=k, armazem="L1", quantidade=100, motivo="Stock inicial")
c("abrir num terminal inactivo", "abrirCaixa", id="NADA", terminal="TX", fundo=1000)
c("abrir num terminal que não existe", "abrirCaixa", id="NADA", terminal="T9", fundo=1000)
c("fundo com três casas", "abrirCaixa", id="NADA", terminal="T1", fundo=1000.005)
c("abrir o caixa", "abrirCaixa", id="CX1", terminal="T1", fundo=1000)
c("abrir no terminal já ocupado", "abrirCaixa", id="NADA", terminal="T1", fundo=0, utilizador="Outro")
c("sessão POS sobre o caixa de outro", "abrirPos", id="NADA", caixa="CX1", utilizador="Outro", diferenca="o caixa é do terminal: outro operador também vende nele")
c("abrir a sessão POS", "abrirPos", id="POS1", caixa="CX1")
c("segunda sessão POS no mesmo terminal", "abrirPos", id="NADA", caixa="CX1")
c("dinheiro com troco; meio cêntimo para cima", "vender", id="V1", pos="POS1", linhas=[l("P1", 1.5)], recebido=[pg(DIN, 20)])
c("desconto, linha isenta e pagamento misto", "vender", id="V2", pos="POS1", linhas=[l("P2", 3, 10), l("P6", 1)], recebido=[pg(CAR, 200), pg(DIN, 160)])
c("parte a crédito", "vender", id="V3", pos="POS1", cliente="K", linhas=[l("P3", 2)], recebido=[pg(DIN, 160), pg(CRE, 1000)])
c("dinheiro e M-Pesa", "vender", id="V4", pos="POS1", linhas=[l("P4", 1)], recebido=[pg(DIN, 300), pg(MPE, 860)])
SEIS = [l("P1", 3), l("P5", 3), l("P5", 1)]
c("IVA somado das linhas arredondadas", "vender", id="V5", pos="POS1", chave="posto-1-0005", linhas=SEIS, recebido=[pg(DIN, 34.96)])
c("o mesmo pedido outra vez", "vender", pos="POS1", chave="posto-1-0005", linhas=SEIS, recebido=[pg(DIN, 50)])
c("a mesma chave com outro conteúdo", "vender", pos="POS1", chave="posto-1-0005", linhas=[l("P1", 2)], recebido=[pg(DIN, 23.22)])
c("pagamentos um cêntimo abaixo", "vender", pos="POS1", linhas=[l("P4", 1)], pagamentos=[pg(DIN, 1159.99)])
c("pagamentos sem descontar o troco", "vender", pos="POS1", linhas=[l("P4", 1)], pagamentos=[pg(DIN, 1200, troco=40)])
c("o terminal recusa o que falta", "vender", pos="POS1", linhas=[l("P4", 1)], recebido=[pg(DIN, 1000)])
c("o cartão não dá troco", "vender", pos="POS1", linhas=[l("P4", 1)], recebido=[pg(CAR, 1200)])
c("stock insuficiente", "vender", pos="POS1", linhas=[l("P1", 1), l("P4", 100)], pagamentos=[pg(CAR, 116011.61)])
c("crédito sem cliente", "vender", pos="POS1", linhas=[l("P4", 1)], pagamentos=[pg(CRE, 1160)])
c("crédito a cliente inactivo", "vender", pos="POS1", cliente="INACTIVO", linhas=[l("P4", 1)], pagamentos=[pg(CRE, 1160)])
c("venda sem linhas", "vender", pos="POS1", linhas=[], pagamentos=[pg(DIN, 1)])
c("quantidade zero", "vender", pos="POS1", linhas=[l("P1", 0)], pagamentos=[pg(DIN, 1)])
c("desconto acima de 100%", "vender", pos="POS1", linhas=[l("P1", 1, 101)], pagamentos=[pg(DIN, 1)])
c("taxa reduzida de 5%", "vender", pos="POS1", linhas=[l("P7", 1)], recebido=[pg(DIN, 105)], diferenca="o gespro só conhece 0% e 16%")
c("sangria", "sangria", caixa="CX1", valor=500, motivo="Depósito no banco")
c("reforço", "reforco", caixa="CX1", valor=50, motivo="Trocos")
c("sangria de zero", "sangria", caixa="CX1", valor=0, motivo="Nada")
c("sangria com três casas", "sangria", caixa="CX1", valor=1.005, motivo="Nada")
c("sangria sem motivo", "sangria", caixa="CX1", valor=1, motivo="")
c("anular a venda a dinheiro e M-Pesa", "anular", venda="V4", motivo="Artigo com defeito")
c("anular outra vez", "anular", venda="V4", motivo="Artigo com defeito")
c("anular sem motivo", "anular", venda="V5", motivo="   ")
c("cancelar um caixa com movimentos", "cancelarCaixa", caixa="CX1", motivo="Engano")
c("fechar o caixa de outro", "fecharCaixa", caixa="CX1", contado=916.70, utilizador="Outro")
c("fechar com 0,07 a menos", "fecharCaixa", caixa="CX1", contado=916.70)
c("fechar outra vez", "fecharCaixa", caixa="CX1", contado=916.70)
c("sangria num caixa fechado", "sangria", caixa="CX1", valor=1, motivo="Tarde de mais")
c("vender com o caixa fechado", "vender", pos="POS1", linhas=[l("P1", 1)], recebido=[pg(DIN, 11.61)])
c("anular a dinheiro sem caixa aberto", "anular", venda="V3", motivo="Devolvido no dia seguinte")
c.em("2026-04-02T06:00:00Z")
c("abrir no dia seguinte", "abrirCaixa", id="CX2", terminal="T1", fundo=200)
c("anular a venda mista da véspera", "anular", venda="V3", motivo="Devolvido no dia seguinte")
c("fechar certo", "fecharCaixa", caixa="CX2", contado=40)
c("abrir um caixa por engano, com fundo zero", "abrirCaixa", id="CX3", terminal="T2", fundo=0)
c("cancelar sem motivo", "cancelarCaixa", caixa="CX3", motivo=" ")
c("cancelar o caixa vazio", "cancelarCaixa", caixa="CX3", motivo="Terminal errado")
c.em("2026-04-03T06:00:00Z")
c("terceiro dia", "abrirCaixa", id="CX4", terminal="T1", fundo=100)
c("sessão POS do terceiro dia", "abrirPos", id="POS4", caixa="CX4")
c("linha toda descontada em meio cêntimo", "vender", id="V6", pos="POS4", linhas=[l("P1", 1.5, 100), l("P2", 0.33, 33.33)], recebido=[pg(DIN, 5.01), pg(DIN, 5.01)])
c("cliente identificado a pronto: Factura-Recibo com o NUIT", "vender", id="V7", pos="POS4", cliente="K", linhas=[l("P2", 7, 12.5)], recebido=[pg(TRF, 100), pg(EMO, 136.81)])
c("dois meios na mesma conta", "vender", id="V8", pos="POS4", linhas=[l("P3", 1, 0.01)], recebido=[pg(CAR, 300), pg(MPE, 279.94)])
c("só isentos", "vender", id="V9", pos="POS4", linhas=[l("P6", 0.01), l("P6", 2, 5)], recebido=[pg(DIN, 500)])
c("tudo a crédito, dentro do limite", "vender", id="V10", pos="POS4", cliente="K", linhas=[l("P3", 1)], recebido=[pg(CRE, 580)])
c("tudo a crédito, acima do limite: só avisa", "vender", id="V11", pos="POS4", cliente="K", linhas=[l("P4", 1)], recebido=[pg(CRE, 1160)])
c("anular a venda toda a crédito: sem liquidação no diário", "anular", venda="V11", motivo="Encomenda errada")
c("anular a cartão e M-Pesa: um só crédito na 121", "anular", venda="V8", motivo="Artigo com defeito")
c("anular uma venda com desconto e isentos", "anular", venda="V2", motivo="Artigo com defeito")
c("fechar com 1 a mais", "fecharCaixa", caixa="CX4", contado=432.61)
c.em("2026-12-31T21:49:00Z")
c("último dia do ano", "abrirCaixa", id="CX5", terminal="T1", fundo=10)
c("sessão POS do último dia", "abrirPos", id="POS5", caixa="CX5")
c("23:59 em Maputo ainda é 2026", "vender", id="V12", pos="POS5", linhas=[l("P1", 1)], recebido=[pg(DIN, 20)])
c.em("2026-12-31T22:05:00Z")
c("00:05 em Maputo já é 2027", "vender", id="V13", pos="POS5", linhas=[l("P1", 1)], recebido=[pg(DIN, 20)])
c("a nota de crédito é do ano em que se anula", "anular", venda="V12", motivo="Artigo com defeito")
c("fechar já em 2027", "fecharCaixa", caixa="CX5", contado=21.61)
c.gravar("pos", ["2026-04-01", "2026-04-30"], ["2026-01-01", "2027-12-31"])
