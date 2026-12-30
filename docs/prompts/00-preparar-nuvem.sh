#!/bin/bash
# Script de preparação do ambiente na nuvem para o GestPro Desktop.
# Colar em: ambiente na nuvem > Setup script. Corre como root em Ubuntu 24.04.
# Termina sempre com 0: um erro aqui impediria a sessão de arrancar. O que falhar
# fica em ~/preparacao.log e o prompt da fase 0 verifica-o antes de começar.
exec > >(tee "$HOME/preparacao.log") 2>&1

SK="$HOME/.claude/skills"
SRC="$HOME/.local/share/agentic-src"
UB="$HOME/.local/share/ub-tools"
mkdir -p "$SK" "$SRC" "$UB"

# Clona e fixa num commit revisto, para que uma alteração a montante não mude a execução.
fixar() { # <dono/repo> <destino> <sha>
  [ -d "$2/.git" ] || git clone -q "https://github.com/$1.git" "$2" || { echo "FALHOU clone $1"; return 1; }
  git -C "$2" checkout -q "$3" && echo "ok $1@${3:0:7}" || echo "FALHOU checkout $1@$3"
}

skills() {
  fixar fxavier/agentic-engineering "$SK/agentic-engineering" ab7b2d77637febcb8bc5549c29d1a4632dd5a8ec
  fixar fxavier/agentic-sdlc        "$SK/agentic-sdlc"        d030c2e10311424f46ac349bcfdfbe038cbe42e5
  fixar unclebob/ub-mode            "$SK/ub-mode"             3da62bf3fcfd2034de41f30d920d2739e566171f
  fixar mattpocock/skills           "$SRC/mattpocock"         558baad362af1352fb24c7998d758ba15ed8d581
  fixar shadcn/improve              "$SRC/improve"            cac56e1ebd3c279aa9153616cfeac7b174ab90f9
  for t in "crapper fdd0c01387e4211c74b23c2cdd11c06d90883838" "dryer ad371d460854b937039410d2c3889a4da94a753a" "mutator 264dc965fa79b60942018143e7e323b517635a69"; do
    set -- $t; fixar "unclebob/$1" "$UB/$1" "$2"
  done

  for s in grilling domain-modeling codebase-design prototype triage tdd diagnosing-bugs \
           improve-codebase-architecture handoff setup-matt-pocock-skills to-spec to-tickets; do
    d="$(find "$SRC/mattpocock/skills" -path "*/$s/SKILL.md" -print -quit)"
    [ -n "$d" ] && ln -sfn "$(dirname "$d")" "$SK/$s" || echo "FALHOU skill $s"
  done
  # A agentic-sdlc ainda usa os nomes antigos: to-prd e to-issues chamam-se agora to-spec e to-tickets.
  ln -sfn "$SK/to-spec"    "$SK/to-prd"
  ln -sfn "$SK/to-tickets" "$SK/to-issues"
  ln -sfn "$SRC/improve/skills/improve" "$SK/improve"

  bash "$SK/agentic-engineering/scripts/preflight.sh" "$PWD" | grep -E '^(missing_|ub_tools_present)'
}

referencia() { # Especificação executável: o backend TypeScript, congelado no commit da análise.
  fixar fxavier/gespro-frontend "$HOME/ref/gespro-frontend" 4362766
}

pacotes() {
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -q
  apt-get install -yq openjdk-25-jdk-headless || echo "FALHOU openjdk-25"
  # Dependências do Tauri 2 em Ubuntu, mais xvfb e o WebDriver para testar a janela.
  apt-get install -yq libwebkit2gtk-4.1-dev build-essential file libxdo-dev libssl-dev \
    libayatana-appindicator3-dev librsvg2-dev xvfb webkit2gtk-driver || echo "FALHOU dependências do Tauri"
}

postgres18() { # A imagem fica na cache do ambiente; o contentor arranca em cada sessão.
  docker info >/dev/null 2>&1 || { nohup dockerd >/tmp/dockerd.log 2>&1 & }
  for _ in $(seq 20); do docker info >/dev/null 2>&1 && break; sleep 1; done
  docker pull -q postgres:18 || echo "FALHOU postgres:18"
}

mkdir -p "$HOME/ref"
skills & referencia & pacotes & postgres18 &
wait %1 %2 %3 %4
grep -q FALHOU "$HOME/preparacao.log" && echo "RESULTADO: incompleto" || echo "RESULTADO: completo"
exit 0
