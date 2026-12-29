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
REGISTO=/Library/Logs/GestPro/servidor.log
PLIST=/Library/LaunchDaemons/$NOME.plist
AQUI=$(cd "$(dirname "$0")" && pwd)

# O que o serviço executa ou lê como configuração não pode estar numa pasta que outra conta altere.
# Os grupos 0 (wheel) e 80 (admin) podem escrever: quem lá está já pode ser root.
exigir_de_root() {
  local caminho=$1 dono grupo modo
  while :; do
    if [ -e "$caminho" ]; then
      read -r dono grupo modo <<<"$(stat -f '%u %g %Lp' "$caminho")"
      if [ "$dono" != 0 ] || (( 8#$modo & 2 )) || { (( 8#$modo & 16 )) && [ "$grupo" != 0 ] && [ "$grupo" != 80 ]; }; then
        echo "«$caminho» tem de ser de root e não pode ser alterado por outras contas: não se instala aqui." >&2
        exit 1
      fi
    fi
    [ "$caminho" = / ] && return
    caminho=$(dirname "$caminho")
  done
}

atributo() { dscl . -read "$1" "$2" 2>/dev/null | awk '{print $2}' || true; }

# Cada passo pode repetir-se: uma criação interrompida completa-se, mantendo os números já atribuídos.
criar_conta() {
  local gid uid ocupados
  gid=$(atributo "/Groups/$CONTA" PrimaryGroupID)
  uid=$(atributo "/Users/$CONTA" UniqueID)
  if [ -z "$gid" ]; then
    gid=$uid
    if [ -z "$gid" ]; then
      ocupados=$( (dscl . -list /Users UniqueID; dscl . -list /Groups PrimaryGroupID) | awk '{print $2}')
      gid=400
      while grep -qx "$gid" <<<"$ocupados"; do gid=$((gid + 1)); done
    fi
    dscl . -create "/Groups/$CONTA"
    dscl . -create "/Groups/$CONTA" PrimaryGroupID "$gid"
  fi
  dscl . -create "/Users/$CONTA"
  dscl . -create "/Users/$CONTA" UniqueID "${uid:-$gid}"
  dscl . -create "/Users/$CONTA" PrimaryGroupID "$gid"
  dscl . -create "/Users/$CONTA" UserShell /usr/bin/false
  dscl . -create "/Users/$CONTA" NFSHomeDirectory /var/empty
  dscl . -create "/Users/$CONTA" IsHidden 1
}

# O porto só abre no fim do arranque: ter o processo do serviço à escuta é a prova de que o servidor arrancou,
# mesmo num serviço que já corria há muito.
escuta() {
  local pid
  pid=$(launchctl print "system/$NOME" 2>/dev/null | awk '$1 == "pid" {print $3}' || true)
  [ -n "$pid" ] && lsof -nP -a -p "$pid" -iTCP -sTCP:LISTEN >/dev/null 2>&1
}

# Um arranque recusado não passa por sucesso, nem quando o serviço já está a tentar outra vez.
esperar_arranque() {
  local desde=$1
  for _ in $(seq 120); do
    if escuta; then return 0; fi
    registos=$(tail -c "+$((desde + 1))" "$REGISTO" 2>/dev/null || true)
    case $registos in
      *"Application run failed"* | *"APPLICATION FAILED TO START"*) break ;;
    esac
    sleep 1
  done
  echo "O servidor não arrancou. Últimas linhas dos registos:" >&2
  tail -30 "$REGISTO" >&2 || true
  return 1
}

carregado() { launchctl print "system/$NOME" >/dev/null 2>&1; }

parar() {
  if ! carregado; then return; fi
  launchctl bootout "system/$NOME"
  for _ in $(seq 30); do carregado || return 0; sleep 1; done
  echo "O serviço não parou." >&2
  return 1
}

case "${1:-}" in
  instalar)
    jar=$2 java=$(readlink -f "$3") config=$4
    exigir_de_root "$java"
    exigir_de_root "$PROGRAMA"
    # Reinstalar por cima de um serviço a correr: pára-se antes de lhe trocar o programa.
    parar
    criar_conta
    install -d -m 755 -o root -g wheel "$BASE" "$PROGRAMA"
    install -d -m 700 -o "$CONTA" -g "$CONTA" "$BASE/dados"
    install -d -m 750 -o "$CONTA" -g "$CONTA" /Library/Logs/GestPro
    install -m 644 -o root -g wheel "$jar" "$PROGRAMA/servidor.jar"
    install -m 640 -o root -g "$CONTA" "$config" "$BASE/servidor.properties"
    sed "s|@JAVA@|$java|" "$AQUI/$NOME.plist" >"$PLIST"
    chown root:wheel "$PLIST"
    chmod 644 "$PLIST"
    ;;
  arrancar)
    launchctl enable "system/$NOME"
    desde=$(stat -f %z "$REGISTO" 2>/dev/null || echo 0)
    carregado || launchctl bootstrap system "$PLIST"
    esperar_arranque "$desde"
    ;;
  parar) parar ;;
  estado)
    if carregado; then
      launchctl print "system/$NOME" | grep -E '^\s*(state|pid|runs|last exit code) =' || true
    else
      echo "O serviço está parado."
    fi
    tail -20 "$REGISTO" 2>/dev/null || true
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
    rm -f "$PLIST"
    rm -rf "$PROGRAMA"
    ;;
  *) echo "Uso: $0 instalar <jar> <java> <configuração> | arrancar | parar | estado | impressao | codigo | remover" >&2; exit 2 ;;
esac
