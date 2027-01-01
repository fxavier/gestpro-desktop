#!/usr/bin/env python3
"""Aplica as mutações de lista.toml a uma cópia de trabalho do GestPro, uma a uma, e diz se os testes as apanham.

    git worktree add --detach <cópia> <commit>      # uma cópia só para isto: o ficheiro mutado repõe-se, mas é lá que se escreve
    export JAVA_HOME=… GESTPRO_BD_URL=… GESTPRO_BD_UTILIZADOR=… GESTPRO_BD_PALAVRA_PASSE=… GESTPRO_POSTGRES_BIN=…
    correr.py <cópia> [id…]                          # sem ids: todas. Dá para fazer por partes: a tabela junta-as

Primeiro corre, sem mutação nenhuma, as classes de que precisa e que ainda não viu verdes neste commit; se falharem, pára.
«Apanhada» é só quando compila e falha pelo menos um teste. Precisa de Python 3.11. Escreve resultado.md ao lado deste ficheiro.
"""
import json
import os
import pathlib
import shutil
import signal
import subprocess
import sys
import time
import tomllib
import xml.etree.ElementTree as ET

AQUI = pathlib.Path(__file__).resolve().parent
PRAZO = 300  # segundos por mutação: uma tranca a menos pode deixar um teste à espera para sempre


def git(copia, *args):
    return subprocess.run(["git", "-C", copia, *args], check=True, capture_output=True, text=True).stdout.strip()


def gradle(servidor, *args):
    p = subprocess.Popen(["./gradlew", "--console=plain", "--no-build-cache", *args], cwd=servidor, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                         text=True, start_new_session=True)
    try:
        return p.communicate(timeout=PRAZO)[0], p.returncode
    except BaseException as e:
        os.killpg(p.pid, signal.SIGTERM)
        p.wait()
        if isinstance(e, subprocess.TimeoutExpired):
            return f"Passou de {PRAZO} s", None
        raise


def testar(servidor, classes):
    """Devolve (estado, quantos correram, testes que falharam, saída)."""
    saida, codigo = gradle(servidor, "testClasses")
    if codigo != 0:
        return ("não compila" if "compileJava FAILED" in saida else "erro"), 0, [], saida
    resultados = servidor / "build/test-results/test"
    shutil.rmtree(resultados, ignore_errors=True)
    saida, codigo = gradle(servidor, "test", *(a for c in classes for a in ("--tests", "mz.gestpro." + c)))
    total, falhas, vistas = 0, [], set()
    for x in sorted(resultados.glob("*.xml")):
        for caso in ET.parse(x).getroot().iter("testcase"):
            total += 1
            vistas.add(caso.get("classname").removeprefix("mz.gestpro."))
            falha = caso.find("failure")
            if falha is not None:
                falhas.append([caso.get("classname").split(".")[-1] + "." + caso.get("name").removesuffix("()"), (falha.get("message") or falha.text or "").strip()[:300]])
    if codigo is None:
        return "passou do prazo", total, falhas, saida
    if codigo == 0:
        return ("sobreviveu" if set(classes) <= vistas else "erro"), total, falhas, saida
    return ("apanhada" if falhas else "erro"), total, falhas, saida


def tabela(commit, lista, estado):
    verdes, feitas = estado["verdes"], estado["mutacoes"]
    conta = {}
    for m in lista:
        r = feitas.get(m["id"], {}).get("estado", "por correr")
        conta[r] = conta.get(r, 0) + 1
    linhas = ["# Resultado das mutações", "", "Escrito por `correr.py`; não se edita à mão.", "",
              f"Commit `{commit}`. " + ", ".join(f"{n} {r}" for r, n in conta.items()) + ".", "",
              "Sem mutação: " + (", ".join(f"`{c}`" for c in sorted(verdes)) or "nada") + " — tudo verde.", "",
              "| | Regra | Resultado | Falharam / correram | Testes que a apanharam |", "| --- | --- | --- | --- | --- |"]
    for m in lista:
        r = feitas.get(m["id"])
        if not r:
            linhas.append(f"| {m['id']} | {m['regra']} | por correr | | |")
            continue
        nomes = [f"`{n}`" for n, _ in r["falhas"]]
        mais = f" e mais {len(nomes) - 3}" if len(nomes) > 3 else ""
        linhas.append(f"| {m['id']} | {m['regra']} | {r['estado']} | {len(nomes)} / {r['total']} | {', '.join(nomes[:3])}{mais} |")
    (AQUI / "resultado.md").write_text("\n".join(linhas) + "\n")


def main():
    signal.signal(signal.SIGTERM, lambda *_: sys.exit("Terminado a meio."))
    copia = pathlib.Path(sys.argv[1]).resolve()
    servidor = copia / "servidor"
    lista = tomllib.loads((AQUI / "lista.toml").read_text())["mutacao"]
    if git(copia, "status", "--porcelain", "--untracked-files=no"):
        sys.exit("A cópia tem ficheiros mudados.")
    for m in lista:
        m["caminho"] = servidor / "src/main/java/mz/gestpro" / m["ficheiro"]
        n = m["caminho"].read_text().count(m["original"])
        if n != 1 or m["original"] == m["trocado"]:
            sys.exit(f"{m['id']}: o texto original existe {n} vezes.")
    pedidas = sys.argv[2:] or [m["id"] for m in lista]
    if desconhecidas := set(pedidas) - {m["id"] for m in lista}:
        sys.exit(f"Não há: {desconhecidas}")

    commit = git(copia, "rev-parse", "HEAD")
    memoria = servidor / "build/mutacoes.json"  # com as mensagens das falhas
    estado = json.loads(memoria.read_text()) if memoria.exists() else {}
    if estado.get("commit") != commit:
        estado = {"commit": commit, "verdes": {}, "mutacoes": {}}

    def guardar():
        memoria.parent.mkdir(exist_ok=True)
        memoria.write_text(json.dumps(estado, ensure_ascii=False, indent=1))
        tabela(commit, lista, estado)

    escolhidas = [m for m in lista if m["id"] in pedidas]
    if classes := sorted({c for m in escolhidas for c in m["testes"]} - set(estado["verdes"])):
        t = time.time()
        r, total, falhas, saida = testar(servidor, classes)
        print(f"sem mutação: {r}, {total} testes, {time.time() - t:.0f} s: {' '.join(classes)}", flush=True)
        if r != "sobreviveu":
            sys.exit(f"Sem mutação não está verde: {falhas}\n{saida[-3000:]}")
        estado["verdes"].update(dict.fromkeys(classes, True))
        guardar()
    for m in escolhidas:
        antes = m["caminho"].read_bytes()
        t = time.time()
        try:
            m["caminho"].write_bytes(antes.decode().replace(m["original"], m["trocado"]).encode())
            r, total, falhas, saida = testar(servidor, m["testes"])
        finally:
            m["caminho"].write_bytes(antes)
        estado["mutacoes"][m["id"]] = {"estado": r, "total": total, "falhas": falhas}
        guardar()
        print(f"{m['id']}: {r}, {len(falhas)} de {total}, {time.time() - t:.0f} s", flush=True)
        for nome, mensagem in falhas[:6]:
            print(f"    {nome}: {mensagem[:200]!r}", flush=True)
        if r in ("não compila", "erro"):
            print(saida[-2500:], flush=True)


main()
