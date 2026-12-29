#!/usr/bin/env bash
# Prova do serviço num runner do CI: instalar, arrancar, saúde por HTTPS, sobreviver a quem o lançou e a uma
# falha, reiniciar com a mesma impressão digital, parar e remover. Só em máquinas descartáveis.
# Precisa de `./gradlew build` feito e das variáveis GESTPRO_BD_*.
set -euo pipefail

[ "${CI:-}" = true ] || { echo "Este script instala um serviço no sistema: só corre no CI." >&2; exit 1; }
cd "$(dirname "$0")/.."

PORTO=${GESTPRO_PORTO:-8443}
jar=$(find build/libs -name '*.jar' ! -name '*-plain.jar')
tmp=$(mktemp -d)
(umask 077; printf 'GESTPRO_BD_URL=%s\nGESTPRO_BD_UTILIZADOR=%s\nGESTPRO_BD_PALAVRA_PASSE=%s\nGESTPRO_PORTO=%s\n' \
  "$GESTPRO_BD_URL" "$GESTPRO_BD_UTILIZADOR" "$GESTPRO_BD_PALAVRA_PASSE" "$PORTO" >"$tmp/servidor.properties")

case "$RUNNER_OS" in
  Linux | macOS)
    # A conta do serviço não atravessa as pastas do utilizador do runner: o JDK vai para um sítio do sistema.
    jdk=/usr/local/gestpro-jdk
    sudo rm -rf "$jdk" && sudo cp -RL "$JAVA_HOME" "$jdk"
    so=linux; [ "$RUNNER_OS" = macOS ] && so=macos
    servico() { sudo bash "servico/$so/gestpro-servico.sh" "$@"; }
    instalar() { servico instalar "$jar" "$jdk/bin/java" "$tmp/servidor.properties"; }
    processo() { pgrep -f 'gestpro/servidor\.jar' | head -1; }
    matar() { sudo kill -9 "$(processo)"; }
    ;;
  Windows)
    servico() { pwsh -NoProfile -File servico/windows/gestpro-servico.ps1 "$@" | tr -d '\r'; }
    instalar() { servico instalar -Jar "$(cygpath -w "$jar")" -Java "$(cygpath -w "$JAVA_HOME/bin/java.exe")" -Config "$(cygpath -w "$tmp/servidor.properties")"; }
    processo() { pwsh -NoProfile -Command "(Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object CommandLine -like '*GestPro*servidor.jar*' | Select-Object -First 1).ProcessId" | tr -d '\r'; }
    matar() { pwsh -NoProfile -Command "Stop-Process -Force -Id $(processo)"; }
    ;;
esac

diagnostico() {
  case "$RUNNER_OS" in
    Linux) sudo journalctl -u gestpro-servidor --no-pager | tail -80 ;;
    macOS) sudo tail -80 /Library/Logs/GestPro/servidor.log ;;
    Windows) tail -n 80 "$(cygpath "$PROGRAMDATA")"/GestPro/logs/* ;;
  esac
}
fim() {
  estado=$?
  [ "$estado" = 0 ] || diagnostico || true
  servico remover >/dev/null 2>&1 || true
  rm -rf "$tmp"
  exit "$estado"
}
trap fim EXIT

saude() { "$JAVA_HOME/bin/java" servico/Saude.java "$PORTO" "$1"; }

# Espera pela saúde; deixa em $impressao o que está no ficheiro do servidor.
esperar() {
  for _ in $(seq 60); do
    impressao=$(servico impressao 2>/dev/null) && saude "$impressao" 2>/dev/null && return 0
    sleep 2
  done
  echo "O servidor não respondeu." >&2
  return 1
}

instalar
# O processo que o lança termina logo; o serviço continua.
(servico arrancar)
esperar
primeira=$impressao
[[ $primeira =~ ^[0-9a-f]{64}$ ]]
saude "$primeira"
if saude "$(printf '0%.0s' $(seq 64))" 2>/dev/null; then echo "Aceitou uma impressão digital errada." >&2; exit 1; fi
if [ "$RUNNER_OS" != Windows ]; then
  [ "$(ps -o ppid= -p "$(processo)" | tr -d ' ')" = 1 ] # filho do gestor de serviços
fi

antes=$(processo)
matar
for _ in $(seq 30); do agora=$(processo || true); [ -n "$agora" ] && [ "$agora" != "$antes" ] && break; sleep 2; done
esperar
[ "$(processo)" != "$antes" ]

servico parar
if saude "$primeira" 2>/dev/null; then echo "Continua a responder depois de parado." >&2; exit 1; fi
servico arrancar
esperar
[ "$impressao" = "$primeira" ]

servico parar
servico remover
if saude "$primeira" 2>/dev/null; then echo "Continua a responder depois de removido." >&2; exit 1; fi
echo "Serviço provado em $RUNNER_OS."
