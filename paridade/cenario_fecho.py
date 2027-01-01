# Escreve os dois cenários fixos do fecho do mês. Correr só quando se quer mudar os casos: python3 paridade/cenario_fecho.py
# Um passo com «diferenca» é um em que o Java se afasta de propósito, ou que depende de um desses: o teste Java trata-o à parte.
# Um balancete com um terceiro valor herda um desses passos, e o terceiro valor diz qual.
import datetime, json, pathlib

EMPRESA = {"nome": "Construções Índico, Lda", "nuit": "400123456", "endereco": "Av. 24 de Julho, 100", "cidade": "Maputo", "provincia": "Maputo", "telefone": "840000000", "email": "geral@indico.example", "regimeIva": "NORMAL"}
BASE = dict(
    utilizadores=["Operador", "Contabilista"], terminais={"T1": {"nome": "Balcão 1"}}, categorias={"Geral": None}, armazens={"L1": {"nome": "Loja"}},
    produtos={"P1": {"nome": "Cimento 50 kg", "categoria": "Geral", "precoVenda": "100.00", "taxaIva": "0.16"},
              "P2": {"nome": "Parafuso", "categoria": "Geral", "precoVenda": "0.03", "taxaIva": "0.16"},
              "P3": {"nome": "Livro escolar", "categoria": "Geral", "precoVenda": "250.00", "taxaIva": "0"}},
    clientes={"K": {"nome": "José & Filhos", "tipo": "JURIDICA", "nuit": "400000011", "email": "k@cliente.example", "telefone": "840000001", "diasPagamento": 30}})
QUEM = {"utilizador": "Contabilista"}

class Cenario:
    def __init__(self, inicio):
        self.c = {"inicio": inicio, "empresa": EMPRESA, **BASE, "passos": []}
        self.em(inicio)
    def em(self, hora): self.agora = datetime.datetime.fromisoformat(hora.replace("Z", "+00:00"))
    def __call__(self, nome, op, **k):
        self.agora += datetime.timedelta(minutes=5)
        self.c["passos"].append({"nome": nome, "op": op, "hora": self.agora.strftime("%Y-%m-%dT%H:%M:%S.000Z"), **k})
    def gravar(self, nome, *balancetes, diferenca):
        self.c["balancetes"] = balancetes
        self.c["diferencaNoFim"] = diferenca
        p = pathlib.Path(__file__).parent.parent / f"servidor/src/test/resources/paridade/{nome}-cenario.json"
        p.write_text(json.dumps(self.c, ensure_ascii=False, indent=1) + "\n")

def l(produto, quantidade, **k): return {"produto": produto, "quantidade": quantidade, **k}
def dia(d): return f"{d}T05:00:00.000Z"  # antes da hora do passo: uma data futura seria recusada aqui
def fat(d, *linhas, **k): return {"cliente": "K", "data": dia(d), "vencimento": dia("2027-12-31"), "linhas": list(linhas), **k}
def nc(d, fatura, *linhas, **k): return {"fatura": fatura, "motivo": "Artigo com defeito", "data": dia(d), "linhas": list(linhas), **k}
def nd(d, fatura, *linhas, **k): return {"cliente": "K", "fatura": fatura, "motivo": "Acerto de preço", "data": dia(d), "linhas": list(linhas), **k}
def din(valor): return [{"tipo": "DINHEIRO", "valor": valor}]
def meses(*ms, diferenca=None): return [[f"{m}-01", f"{m}-{31 if m[5:] in ('01', '03', '05', '07', '08', '12') else 28 if m[5:] == '02' else 30}", *([diferenca] if diferenca else [])] for m in ms]

INV = "o stock não impede o fecho: não há custo das vendas"
CUSTO = {"P1": "0"}  # a zero, a regularização não lança nada: o diário OP e os balancetes ficam só com o IVA

# ── A. Só a 16% ──────────────────────────────────────────────────────────────
s = Cenario("2026-01-05T07:00:00Z")
JAN, FEV, MAR = ({"mes": f"2026-0{m}", **QUEM} for m in (1, 2, 3))
s("stock de P1", "entrada", produto="P1", armazem="L1", quantidade=10, motivo="Stock inicial")
s("abrir o caixa", "abrirCaixa", id="CX1", terminal="T1", fundo=500)
s("abrir a sessão POS", "abrirPos", id="POS1", caixa="CX1")
s("fatura", "fatura", id="F1", **fat("2026-01-05", l("P1", 20)))
s("fatura com IVA perdido no arredondamento das linhas", "fatura", id="F2", **fat("2026-01-05", *[l("P2", 1)] * 10))
s("venda POS", "vender", id="V1", pos="POS1", linhas=[l("P1", 3)], recebido=din(348))
s.em("2026-01-12T07:00:00Z")
s("nota de crédito", "notaCredito", id="NC1", **nc("2026-01-12", "F1", l("P1", 2)))
s("nota de débito", "notaDebito", id="ND1", **nd("2026-01-12", "F1", l("P1", 1, preco=50)))
DEV = "aqui a devolução é um só pedido: este passo não existe"
DEV2 = "mudam os históricos e a descrição da devolução do dinheiro, o documento do caixa e do stock e o motivo do movimento de stock (no gespro vazio); com o motivo desta nota no pedido, número, valores e hash são iguais"
REC = "mudam o documento do lançamento e do caixa (aqui é o recebimento) e os históricos das partidas (no gespro vazios); número e valores são iguais"
TEXTO = "mudam os históricos das partidas (no gespro vazios); número e valores são iguais"
s("pedir e aprovar a devolução", "pedirDevolucao", id="D1", venda="V1", linhas=[l("P1", 1)], diferenca=DEV)
s("devolução com reembolso", "processarDevolucao", devolucao="D1", caixa="CX1", armazem="L1", diferenca=DEV2)
s.em("2026-02-02T07:00:00Z")
s("fechar com o caixa aberto, sem IVA e sem sistema de inventário", "fechar", **JAN, diferenca=INV)
s("fechar o caixa", "fecharCaixa", caixa="CX1", contado=732)
s("escolher o inventário periódico", "definirInventario", sistema="PERIODICO", **QUEM, diferenca=INV)
s("fechar sem IVA e com o inventário por regularizar", "fechar", **JAN, diferenca=INV)
s("regularizar o inventário sem dizer o custo", "regularizarInventario", **JAN, diferenca=INV)
s("regularizar o inventário de Janeiro", "regularizarInventario", custos=CUSTO, **JAN, diferenca=INV)
s("fechar sem apurar o IVA", "fechar", **JAN)
s("apurar o IVA", "apurar", **JAN, diferenca=TEXTO)
s("segundo apuramento", "apurar", **JAN)
s("abrir o caixa de Fevereiro", "abrirCaixa", id="CX2", terminal="T1", fundo=500)
s("fatura com o IVA apurado", "fatura", **fat("2026-01-31", l("P1", 1)))
s("fatura isenta com o IVA apurado", "fatura", **fat("2026-01-31", l("P3", 1)))
s("nota de crédito com o IVA apurado", "notaCredito", **nc("2026-01-31", "F1", l("P1", 1)))
s("nota de débito com o IVA apurado", "notaDebito", **nd("2026-01-31", "F1", l("P1", 1)))
s("cancelar uma nota de crédito com o IVA apurado", "cancelarNotaCredito", nota="NC1", motivo="Emitida por engano")
s("cancelar uma nota de débito com o IVA apurado", "cancelarNotaDebito", nota="ND1", motivo="Emitida por engano")
s("receber com o IVA apurado: passa, não toca no IVA", "receber", fatura="F1", valor=100, data=dia("2026-01-31"), diferenca=REC)
s("estornar o apuramento com motivo curto", "estornarApuramento", motivo="Engano", **JAN)
s("estornar o apuramento", "estornarApuramento", motivo="Faltava uma fatura de Janeiro", **JAN, diferenca=TEXTO)
s("estornar outra vez", "estornarApuramento", motivo="Faltava uma fatura de Janeiro", **JAN)
s("fechar com o apuramento estornado", "fechar", **JAN)
s("a fatura que faltava", "fatura", id="F3", **fat("2026-01-31", l("P1", 1)))
s("voltar a apurar", "apurar", **JAN, diferenca=TEXTO)
s("fechar Janeiro", "fechar", **JAN)
s("fechar outra vez", "fechar", **JAN)
s("fatura no mês fechado", "fatura", **fat("2026-01-31", l("P1", 1)))
s("nota de crédito no mês fechado", "notaCredito", **nc("2026-01-31", "F1", l("P1", 1)))
s("nota de débito no mês fechado", "notaDebito", **nd("2026-01-31", "F1", l("P1", 1)))
s("receber no mês fechado", "receber", fatura="F1", valor=100, data=dia("2026-01-31"))
s("cancelar uma nota de crédito do mês fechado", "cancelarNotaCredito", nota="NC1", motivo="Emitida por engano")
s("apurar o mês fechado", "apurar", **JAN)
s("estornar o apuramento do mês fechado", "estornarApuramento", motivo="Faltava uma fatura de Janeiro", **JAN)
s("reabrir com motivo curto", "reabrir", motivo="Engano", **JAN)
s("reabrir Janeiro", "reabrir", motivo="Apareceu outra fatura de Janeiro", **JAN)
s("reabrir um mês aberto", "reabrir", motivo="Apareceu outra fatura de Janeiro", **JAN)
s("reabrir não desfaz o apuramento", "fatura", **fat("2026-01-31", l("P1", 1)))
s("estornar o segundo apuramento", "estornarApuramento", motivo="Apareceu outra fatura de Janeiro", **JAN, diferenca=TEXTO)
s("fatura no mês reaberto", "fatura", id="F4", **fat("2026-01-31", l("P1", 1)))
s("terceiro apuramento", "apurar", **JAN, diferenca=TEXTO)
s("fechar Janeiro de novo", "fechar", **JAN)
s("declarar o IVA", "declarar", data="2026-02-02T00:00:00.000Z", referencia="AT-2026-01", **JAN)
s("declarar outra vez", "declarar", data="2026-02-02T00:00:00.000Z", referencia="AT-2026-01", **JAN)
s("estornar um apuramento declarado", "estornarApuramento", motivo="Apareceu outra fatura de Janeiro", **JAN)
s("reabrir com o IVA declarado", "reabrir", motivo="Apareceu outra fatura de Janeiro", **JAN)
# Fevereiro: só devoluções.
s.em("2026-02-10T07:00:00Z")
s("abrir a sessão POS de Fevereiro", "abrirPos", id="POS2", caixa="CX2")
s("nota de crédito de uma fatura de Janeiro", "notaCredito", id="NC2", **nc("2026-02-10", "F1", l("P1", 5)))
s("pedir e aprovar a devolução de uma venda de Janeiro", "pedirDevolucao", id="D2", venda="V1", linhas=[l("P1", 1)], diferenca=DEV)
s("devolução de uma venda de Janeiro", "processarDevolucao", devolucao="D2", caixa="CX2", armazem="L1", diferenca=DEV2)
s("fechar o caixa de Fevereiro", "fecharCaixa", caixa="CX2", contado=484)
# Março: um mês normal, com a venda que passa a meia-noite de Maputo.
s.em("2026-03-10T07:00:00Z")
s("fatura de Março", "fatura", id="F5", **fat("2026-03-10", l("P1", 10)))
s.em("2026-03-31T21:44:00Z")
s("caixa do último dia de Março", "abrirCaixa", id="CX3", terminal="T1", fundo=100)
s("sessão POS do último dia de Março", "abrirPos", id="POS3", caixa="CX3")
s("23:59 em Maputo ainda é Março", "vender", id="V2", pos="POS3", linhas=[l("P1", 1)], recebido=din(116))
s.em("2026-03-31T22:00:00Z")
s("00:05 em Maputo já é Abril", "vender", id="V3", pos="POS3", linhas=[l("P1", 1)], recebido=din(116))
s("fechar o caixa já em Abril", "fecharCaixa", caixa="CX3", contado=332)
s.em("2026-04-03T07:00:00Z")
SO_NC = "no gespro o IVA de um mês só de devoluções perde-se; aqui entra como crédito"
s("regularizar o inventário de Fevereiro", "regularizarInventario", custos=CUSTO, **FEV, diferenca=INV)
s("regularizar o inventário de Março", "regularizarInventario", custos=CUSTO, **MAR, diferenca=INV)
s("apurar um mês só de devoluções", "apurar", **FEV, diferenca=SO_NC)
s("apurar Março: o crédito das devoluções não entra", "apurar", **MAR, diferenca=SO_NC)
s("fechar Março com Fevereiro por fechar", "fechar", **MAR)
s("fechar Fevereiro", "fechar", **FEV, diferenca=SO_NC)
s("fechar Março", "fechar", **MAR, diferenca=SO_NC)
BURACO = "aqui só se reabre o último mês fechado"
s("reabrir Fevereiro com Março fechado", "reabrir", motivo="Rever as devoluções", **FEV, diferenca=BURACO)
s("fechar Fevereiro de novo", "fechar", **FEV, diferenca=BURACO)
# Daqui para a frente: crédito em 4438. Sem compras, só um lançamento à mão o faz nascer, e aqui não há lançamentos à mão.
MAO = "o crédito nasce de um lançamento à mão, que aqui não existe"
def acabar(mes, nome):
    for o, t in (("regularizarInventario", "regularizar o inventário"), ("apurar", "apurar"), ("fechar", "fechar")):
        s(f"{t}: {nome}", o, mes=mes, **QUEM, **({"custos": CUSTO} if o == "regularizarInventario" else {}), diferenca=INV if o == "regularizarInventario" else MAO)
s.em("2026-04-20T07:00:00Z")
s("regularização de IVA a favor da empresa", "lancarAMao", diario="OP", data=dia("2026-04-20"), historico="Regularização de IVA a favor da empresa",
  partidas=[{"conta": "44341", "tipo": "DEBITO", "valor": 300}, {"conta": "411", "tipo": "CREDITO", "valor": 300}], **QUEM, diferenca=MAO)
s.em("2026-05-04T07:00:00Z")
acabar("2026-04", "Abril fica a recuperar")
s.em("2026-05-20T07:00:00Z")
s("fatura de Maio", "fatura", id="F6", **fat("2026-05-20", l("P1", 10)))
s.em("2026-06-04T07:00:00Z")
acabar("2026-05", "em Maio entra o crédito de Abril e ainda sobra")
s.em("2026-07-03T07:00:00Z")
acabar("2026-06", "Junho sem movimento, com crédito")
s.em("2026-07-20T07:00:00Z")
s("fatura de Julho", "fatura", id="F7", **fat("2026-07-20", l("P1", 10)))
s.em("2026-08-04T07:00:00Z")
acabar("2026-07", "em Julho o crédito acaba e há imposto a pagar")
s.em("2026-09-03T07:00:00Z")
acabar("2026-08", "Agosto sem movimento nem crédito")
s.gravar("fecho-so-16", *meses("2026-01"), *meses("2026-02", "2026-03", diferenca=SO_NC), *meses("2026-04", "2026-05", "2026-06", "2026-07", "2026-08", diferenca=f"{SO_NC}; {MAO}"),
         ["2026-01-01", "2026-12-31", f"{SO_NC}; {MAO}"], diferenca="só nos balancetes que o dizem")

# ── B. Com uma linha isenta ──────────────────────────────────────────────────
b = Cenario("2026-02-03T07:00:00Z")
ISENTA = "sem IVA dedutível o pro rata não muda nada: aqui apura-se"
b("abrir o exercício: no gespro os meses só existem depois disto ou do primeiro lançamento", "abrirExercicio", ano=2026, **QUEM, diferenca="aqui o mês não precisa de ser criado")
b("apurar um mês sem movimento", "apurar", mes="2026-01", **QUEM)
b("fechar um mês sem movimento", "fechar", mes="2026-01", **QUEM)
b.em("2026-02-10T07:00:00Z")
b("fatura com uma linha a 16% e uma isenta", "fatura", id="F1", **fat("2026-02-10", l("P1", 10), l("P3", 2)))
b("creditar uma das isentas no mesmo mês", "notaCredito", id="NC1", **nc("2026-02-10", "F1", l("P3", 1)))
b.em("2026-03-03T07:00:00Z")
b("apurar com uma fatura isenta, mesmo creditada em parte", "apurar", mes="2026-02", **QUEM, diferenca=ISENTA)
b("fechar sem conseguir apurar", "fechar", mes="2026-02", **QUEM, diferenca=ISENTA)
b.em("2026-03-10T07:00:00Z")
b("nota de débito isenta", "notaDebito", id="ND1", **nd("2026-03-10", "F1", l("P3", 1, preco=20)))
b.em("2026-04-03T07:00:00Z")
b("apurar com uma nota de débito isenta", "apurar", mes="2026-03", **QUEM, diferenca=ISENTA)
b.em("2026-04-10T07:00:00Z")
b("só uma nota de crédito isenta", "notaCredito", id="NC2", **nc("2026-04-10", "F1", l("P3", 1)))
b.em("2026-05-04T07:00:00Z")
b("apurar com uma nota de crédito isenta", "apurar", mes="2026-04", **QUEM, diferenca=ISENTA)
b.em("2026-05-10T07:00:00Z")
b("stock de P3", "entrada", produto="P3", armazem="L1", quantidade=1, motivo="Stock inicial")
b("abrir o caixa", "abrirCaixa", id="CX1", terminal="T1", fundo=0)
b("abrir a sessão POS", "abrirPos", id="POS1", caixa="CX1")
b("venda POS isenta", "vender", id="V1", pos="POS1", linhas=[l("P3", 1)], recebido=din(250))
b("fechar o caixa", "fecharCaixa", caixa="CX1", contado=250)
b.em("2026-06-03T07:00:00Z")
b("apurar com uma venda POS isenta", "apurar", mes="2026-05", **QUEM, diferenca=ISENTA)
b("fechar com uma venda POS isenta", "fechar", mes="2026-05", **QUEM, diferenca=ISENTA)
b.em("2026-06-10T07:00:00Z")
b("fatura só a 16%", "fatura", id="F2", **fat("2026-06-10", l("P1", 10)))
b.em("2026-07-03T07:00:00Z")
b("apurar um mês limpo depois dos recusados", "apurar", mes="2026-06", **QUEM, diferenca=TEXTO)
b("o mês limpo também não fecha", "fechar", mes="2026-06", **QUEM)
ANO = "aqui o mês anterior tem de estar fechado também de um ano para o outro"
b.em("2027-01-10T07:00:00Z")
b("fatura de Janeiro de 2027", "fatura", id="F3", **fat("2027-01-10", l("P1", 10)))
b.em("2027-02-03T07:00:00Z")
b("apurar Janeiro de 2027", "apurar", mes="2027-01", **QUEM, diferenca=TEXTO)
b("fechar Janeiro de 2027 com 2026 por fechar", "fechar", mes="2027-01", **QUEM, diferenca=ANO)
CEDO = "aqui um mês por acabar não se apura nem se fecha"
b.em("2027-02-10T07:00:00Z")
b("fatura de Fevereiro de 2027", "fatura", id="F4", **fat("2027-02-10", l("P1", 1)))
b("apurar a meio do mês", "apurar", mes="2027-02", **QUEM, diferenca=CEDO)
b("fechar a meio do mês", "fechar", mes="2027-02", **QUEM, diferenca=CEDO)
b("fatura do próprio dia, com o mês já fechado", "fatura", **fat("2027-02-10", l("P1", 1)), diferenca=CEDO)
APURADO = "aqui Fevereiro de 2026 apura-se, e o saldo anterior traz esse lançamento"
b.gravar("fecho-com-isenta", *meses("2026-02", diferenca=ISENTA), *meses("2026-03", "2026-04", "2026-05", "2026-06", "2027-01", diferenca=APURADO), *meses("2027-02", diferenca=f"{APURADO}; {CEDO}"),
         ["2026-01-01", "2027-12-31", f"{ISENTA}; {CEDO}"], diferenca="a série FAT/2027, os documentos verificados e os períodos fechados: aqui fecham-se outros meses e sai mais uma fatura")
