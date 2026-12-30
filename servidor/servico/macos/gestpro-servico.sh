#!/usr/bin/env bash
# Daemon launchd do servidor GestPro. Corre como root.
#   gestpro-servico.sh instalar <servidor.jar> <java> <servidor.properties>
#   gestpro-servico.sh arrancar | parar | estado | impressao | codigo | remover
# O serviço executa o <java> indicado: depois de resolvidas as ligações, ele e as pastas acima têm de ser de root.
# A palavra-passe da base de dados vai no ficheiro de configuração, nunca na linha de comandos nem no plist.
set -euo pipefail

NOME=mz.gestpro.servidor
CONTA=_gestpro
BASE="/Library/Application Support/GestPro"
# Não em /usr/local: com o Homebrew num Mac Intel, é do utilizador.
PROGRAMA="$BASE/programa"
# O servidor escreve e roda o servidor.log. No arranque.log, que o launchd abre a cada arranque, fica só o que a JVM
# diz antes disso; roda-o o newsyslog.
REGISTO=/Library/Logs/GestPro/servidor.log
ARRANQUE=/Library/Logs/GestPro/arranque.log
RODAR=/etc/newsyslog.d/$NOME.conf
PLIST=/Library/LaunchDaemons/$NOME.plist
AQUI=$(cd "$(dirname "$0")" && pwd)
# shellcheck source=servidor/servico/macos/comum.sh
. "$AQUI/comum.sh"

# O porto só abre no fim do arranque: ter o processo do serviço à escuta é a prova de que o servidor arrancou,
# mesmo num serviço que já corria há muito.
escuta() {
  local pid
  pid=$(launchctl print "system/$NOME" 2>/dev/null | awk '$1 == "pid" {print $3}' || true)
  [ -n "$pid" ] && lsof -nP -a -p "$pid" -iTCP -sTCP:LISTEN >/dev/null 2>&1
}

tamanho() { stat -f %z "$1" 2>/dev/null || echo 0; }

# O que se escreveu num ficheiro desde que tinha <n> octetos. Mais pequeno do que isso, rodou entretanto.
desde() {
  local n=$2
  [ "$(tamanho "$1")" -ge "$n" ] || n=0
  tail -c "+$((n + 1))" "$1" 2>/dev/null || true
}

# Um arranque recusado não passa por sucesso, nem quando o serviço já está a tentar outra vez.
esperar_arranque() {
  for _ in $(seq 120); do
    if escuta; then return 0; fi
    case $(desde "$REGISTO" "$1"; desde "$ARRANQUE" "$2") in
      *"Application run failed"* | *"APPLICATION FAILED TO START"*) break ;;
    esac
    sleep 1
  done
  echo "O servidor não arrancou. Últimas linhas dos registos:" >&2
  tail -n 30 "$ARRANQUE" "$REGISTO" >&2 || true
  return 1
}

parar() { parar_daemon $NOME 45; }

case "${1:-}" in
  instalar)
    jar=$2 java=$(readlink -f "$3") config=$4
    exigir_de_root "$java"
    exigir_de_root "$PROGRAMA"
    # Reinstalar por cima de um serviço a correr: pára-se antes de lhe trocar o programa.
    parar
    criar_conta $CONTA
    install -d -m 755 -o root -g wheel "$BASE" "$PROGRAMA"
    install -d -m 700 -o "$CONTA" -g "$CONTA" "$BASE/dados"
    install -d -m 750 -o "$CONTA" -g "$CONTA" /Library/Logs/GestPro
    install -m 644 -o root -g wheel "$jar" "$PROGRAMA/servidor.jar"
    install -m 640 -o root -g "$CONTA" "$config" "$BASE/servidor.properties"
    sed "s|@JAVA@|$java|" "$AQUI/$NOME.plist" >"$PLIST"
    chown root:wheel "$PLIST"
    chmod 644 "$PLIST"
    install -m 644 -o root -g wheel "$AQUI/$NOME.newsyslog.conf" "$RODAR"
    ;;
  arrancar)
    launchctl enable "system/$NOME"
    antes=$(tamanho "$REGISTO") antes_arranque=$(tamanho "$ARRANQUE")
    carregado $NOME || launchctl bootstrap system "$PLIST"
    esperar_arranque "$antes" "$antes_arranque"
    ;;
  parar) parar ;;
  estado)
    if carregado $NOME; then
      launchctl print "system/$NOME" | grep -E '^\s*(state|pid|runs|last exit code) =' || true
    else
      echo "O serviço está parado."
    fi
    tail -n 20 "$ARRANQUE" "$REGISTO" 2>/dev/null || true
    ;;
  impressao) cat "$BASE/dados/impressao-digital.txt" ;;
  codigo)
    if [ ! -f "$BASE/dados/arranque/codigo-administrador.txt" ]; then
      echo "Não há código de arranque: o primeiro administrador já foi criado, ou o servidor nunca arrancou." >&2
      exit 1
    fi
    cat "$BASE/dados/arranque/codigo-administrador.txt"
    ;;
  remover)
    # Os dados e a configuração ficam em "$BASE": nunca se apagam sozinhos.
    parar
    rm -f "$PLIST" "$RODAR"
    rm -rf "$PROGRAMA"
    ;;
  *) echo "Uso: $0 instalar <jar> <java> <configuração> | arrancar | parar | estado | impressao | codigo | remover" >&2; exit 2 ;;
esac
