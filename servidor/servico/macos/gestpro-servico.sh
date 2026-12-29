#!/usr/bin/env bash
# Daemon launchd do servidor GestPro. Corre como root.
#   gestpro-servico.sh instalar <servidor.jar> <java> <servidor.properties>
#   gestpro-servico.sh arrancar | parar | impressao | remover
# A palavra-passe da base de dados vai no ficheiro de configuração, nunca na linha de comandos nem no plist.
set -euo pipefail

NOME=mz.gestpro.servidor
CONTA=_gestpro
PROGRAMA=/usr/local/lib/gestpro
BASE="/Library/Application Support/GestPro"
PLIST=/Library/LaunchDaemons/$NOME.plist
AQUI=$(cd "$(dirname "$0")" && pwd)

criar_conta() {
  if dscl . -read "/Users/$CONTA" >/dev/null 2>&1; then return; fi
  ocupados=$( (dscl . -list /Users UniqueID; dscl . -list /Groups PrimaryGroupID) | awk '{print $2}')
  n=400
  while grep -qx "$n" <<<"$ocupados"; do n=$((n + 1)); done
  dscl . -create "/Groups/$CONTA"
  dscl . -create "/Groups/$CONTA" PrimaryGroupID "$n"
  dscl . -create "/Users/$CONTA"
  dscl . -create "/Users/$CONTA" UniqueID "$n"
  dscl . -create "/Users/$CONTA" PrimaryGroupID "$n"
  dscl . -create "/Users/$CONTA" UserShell /usr/bin/false
  dscl . -create "/Users/$CONTA" NFSHomeDirectory /var/empty
  dscl . -create "/Users/$CONTA" IsHidden 1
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
    jar=$2 java=$3 config=$4
    criar_conta
    install -d -m 755 -o root -g wheel "$PROGRAMA" "$BASE"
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
    carregado || launchctl bootstrap system "$PLIST"
    ;;
  parar) parar ;;
  impressao) cat "$BASE/dados/impressao-digital.txt" ;;
  remover)
    # Os dados e a configuração ficam em "$BASE": nunca se apagam sozinhos.
    parar
    rm -f "$PLIST"
    rm -rf "$PROGRAMA"
    ;;
  *) echo "Uso: $0 instalar <jar> <java> <configuração> | arrancar | parar | impressao | remover" >&2; exit 2 ;;
esac
