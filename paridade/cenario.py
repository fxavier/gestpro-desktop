# Escreve o cenário fixo da fatura. Correr só quando se quer mudar os casos: python3 paridade/cenario.py
import json, pathlib
MOT = "Isento nos termos do Código do IVA"
def l(d, q, p, t=0.16, desc=0, **k):
    x = {"descricao": d, "quantidade": q, "precoUnitario": p, "desconto": desc, "taxaIva": t}
    if t == 0 and "motivoIsencao" not in k: x["motivoIsencao"] = MOT
    x.update({a: b for a, b in k.items() if b is not None}); return x
def f(nome, data, linhas, cliente="A", venc="2027-12-31T10:00:00.000Z", **k):
    return {"nome": nome, "fatura": {"cliente": cliente, "dataEmissao": data, "dataVencimento": venc, "linhas": linhas, **k}}
um = [l("Serviço", 1, 100)]
passos = [
 f("núcleo: uma linha a 16% e uma isenta", "2026-03-10T10:00:00.000Z", [l("Cimento 50 kg", 10, 485.5, produto="CIM-50"), l("Livro escolar", 3, 250, 0, produto="LIV-01")], observacoes="Entrega na obra"),
 f("arredondamento por linha", "2026-03-11T08:15:30.123Z", [l("meio cêntimo", 0.5, 22.59, desc=11.29), l("três casas", 1.005, 33.35), l("quatro casas", 1.2345, 99.99), l("mínimo", 0.0001, 49.99), l("terços", 0.3333, 10.01, desc=0.33), l("sobe", 1.5, 10.01), l("dízima", 0.1, 0.35), l("isenta", 1.5, 10.01, 0)]),
 f("caracteres que o JSON escapa", "2026-03-12T10:00:00.000Z", [l("Ção \"aspas\" \\barra\\ /oblíqua/ <b>&amp;</b>", 1, 10), l("tab\tlinha\nretorno\rback\bform\f nulo\u0001 del\u007f", 1, 10), l("emoji 🧾 e separadores \u2028\u2029 fim", 1, 10), l("NFD c\u0327a\u0303o", 1, 10, 0, motivoIsencao="  Artigo 9.º, n.º 1 — «saúde»  ")]),
 f("mesmo dia de Maputo, hora anterior", "2026-03-11T22:30:00.000Z", um),
 f("data anterior ao último documento", "2026-03-10T10:00:00.000Z", um),
 f("linha a 0% sem motivo", "2026-03-13T10:00:00.000Z", [l("Sem motivo", 1, 10, 0, motivoIsencao=None)]),
 f("motivo só com espaços", "2026-03-13T10:00:00.000Z", [l("Sem motivo", 1, 10, 0, motivoIsencao="   ")]),
 f("motivo só com espaço não separável", "2026-03-13T10:00:00.000Z", [l("Sem motivo", 1, 10, 0, motivoIsencao="\u00a0\u202f\ufeff")]),
 f("moeda estrangeira", "2026-03-13T10:00:00.000Z", um, moeda="USD"),
 f("cliente inactivo", "2026-03-13T10:00:00.000Z", um, cliente="INACTIVO"),
 f("desconto maior do que a linha", "2026-03-13T10:00:00.000Z", [l("Artigo", 0.5, 22.59, desc=11.3)]),
 f("taxa que não existe", "2026-03-13T10:00:00.000Z", [l("Artigo", 1, 10, 0.17)]),
 f("vencimento antes da emissão", "2026-03-13T10:00:00.000Z", um, venc="2026-03-12T10:00:00.000Z"),
 f("depois das recusas, o número seguinte", "2026-03-13T10:00:00.000Z", um, cliente="B"),
 f("só linhas isentas", "2026-03-14T10:00:00.000Z", [l("Consulta", 1, 1500, 0), l("Análise", 2, 350.25, 0)]),
 f("valores grandes", "2026-03-15T10:00:00.000Z", [l("Obra", 12345.6789, 98765.43), l("Obra isenta", 1, 9999999999.99, 0)]),
 f("linha toda descontada", "2026-03-16T10:00:00.000Z", [l("Oferta", 2, 50, desc=100), l("Paga", 1, 0.01)]),
 f("documento a zero", "2026-03-16T10:00:00.000Z", [l("Oferta", 1, 100, desc=100)]),
 f("doze linhas", "2026-03-17T10:00:00.000Z", [l(f"Artigo {i}", i, 1.11 * i if i % 2 else 7, 0.16 if i % 3 else 0) for i in range(1, 13)]),
 f("o que se apara no motivo e o IVA sobre a base arredondada", "2026-03-18T10:00:00.000Z", [l("colado do Word", 1, 10, 0, motivoIsencao="\u00a0\ufeffArtigo 9\u202f\u3000"), l("separador de unidades", 1, 10, 0, motivoIsencao="\u001fArtigo 9\u0085"), l("cêntimo", 0.34, 0.10)]),
 {"nome": "fecha Abril", "fecharPeriodo": "2026-04"},
 f("período fechado", "2026-04-10T10:00:00.000Z", um),
 f("fim do dia UTC já é o mês seguinte em Maputo", "2026-06-30T22:30:00.000Z", um),
 f("fim do ano UTC já é 2027 em Maputo", "2026-12-31T22:30:00.000Z", um),
 f("ano sem série", "2028-01-10T10:00:00.000Z", um, venc="2028-12-31T10:00:00.000Z"),
]
# Correm depois de tudo o resto, para não mudarem os números nem os balancetes das faturas. As datas seguem a da última.
def nd(nome, data, linhas, cliente="A", motivo="Preço acordado em falta", **k):
    return {"nome": nome, "notaDebito": {"cliente": cliente, "motivo": motivo, "dataEmissao": data, "linhas": linhas, **k}}
NUCLEO = passos[0]["nome"]
notas = [
 nd("nota do fim do ano UTC já é 2027 em Maputo", "2026-12-31T22:30:00.000Z", um, natureza="ACERTO_PRECO"),
 nd("sobre uma fatura, a 16% e isenta", "2027-01-03T10:00:00.000Z", [l("Diferença de preço", 10, 14.5), l("Livro escolar", 3, 12.25, 0)], natureza="ACERTO_PRECO", fatura=NUCLEO),
 nd("juros sem fatura", "2027-01-04T08:15:30.123Z", [l("Juros de mora", 1, 333.33)], cliente="B", motivo="Juros de Dezembro", natureza="JUROS_MORA"),
 nd("só isenta, com a conta escolhida", "2027-01-05T10:00:00.000Z", [l("Portes", 1, 750, 0)], motivo="Transporte pago por nossa conta", natureza="DESPESAS_REPERCUTIDAS", conta="632"),
 nd("caracteres que o JSON escapa no motivo", "2027-01-06T10:00:00.000Z", [l("Penalização", 1, 100)], motivo="Ção \"aspas\" \\barra\\ <b>&amp;</b>\tlinha\nnova 🧾 \u2028 c\u0327", natureza="PENALIZACAO", fatura=NUCLEO),
 nd("arredondamento por linha", "2027-01-07T10:00:00.000Z", [l("meio cêntimo", 0.5, 22.59, desc=11.29), l("três casas", 1.005, 33.35), l("quatro casas", 1.2345, 99.99), l("isenta", 1.5, 10.01, 0)], natureza="ACERTO_PRECO"),
 nd("sem conta", "2027-01-08T10:00:00.000Z", um, natureza="OUTRO"),
 nd("conta da classe errada", "2027-01-08T10:00:00.000Z", um, natureza="OUTRO", conta="632"),
 nd("fatura de outro cliente", "2027-01-08T10:00:00.000Z", um, cliente="B", natureza="ACERTO_PRECO", fatura=NUCLEO),
 nd("nota isenta sem motivo", "2027-01-08T10:00:00.000Z", [l("Sem motivo", 1, 10, 0, motivoIsencao=None)], natureza="ACERTO_PRECO"),
 nd("nota anterior à última", "2027-01-06T10:00:00.000Z", um, natureza="ACERTO_PRECO"),
 nd("depois das recusas, a nota seguinte", "2027-01-08T10:00:00.000Z", um, cliente="B", natureza="OUTRO", conta="711"),
]
for p in passos + notas:
    for x in (p.get("fatura") or p.get("notaDebito") or {}).get("linhas", []): x["precoUnitario"] = round(x["precoUnitario"], 2)
end = lambda rua, n, c: {"rua": rua, "numero": n, "bairro": "Centro", "cidade": c, "provincia": c}
c = {
 "empresa": {"nome": "Construções Índico, Lda", "nuit": "400123456", "endereco": "Av. 24 de Julho, 100", "cidade": "Maputo", "provincia": "Maputo", "telefone": "840000000", "email": "geral@indico.example", "regimeIva": "NORMAL"},
 "clientes": {
  "A": {"nome": "José & Filhos «Obras»", "tipo": "JURIDICA", "nuit": "400000011", "email": "a@cliente.example", "telefone": "840000001", "endereco": end("Rua da Sé", "12", "Beira")},
  "B": {"nome": "Ana Macuácua", "tipo": "FISICA", "nuit": "100000022", "email": "b@cliente.example", "telefone": "840000002"},
  "INACTIVO": {"nome": "Antigo", "tipo": "JURIDICA", "nuit": "400000033", "email": "c@cliente.example", "telefone": "840000003", "inactivo": True}},
 "produtos": {"CIM-50": {"nome": "Cimento 50 kg", "precoVenda": "485.50", "taxaIva": "0.16"}, "LIV-01": {"nome": "Livro escolar", "precoVenda": "250.00", "taxaIva": "0"}},
 "passos": passos, "notasDebito": notas}
p = pathlib.Path(__file__).parent.parent / "servidor/src/test/resources/paridade/fatura-cenario.json"
p.write_text(json.dumps(c, ensure_ascii=False, indent=1) + "\n")
