#!/usr/bin/env bash
# Serviço systemd do servidor GestPro. Corre como root.
#   gestpro-servico.sh instalar <servidor.jar> <java> <servidor.properties>
#   gestpro-servico.sh arrancar | parar | estado | impressao | codigo | remover
# O <java> indicado é de confiança: o serviço passa a executá-lo. Deve ser uma instalação que só root altera.
# A palavra-passe da base de dados vai no ficheiro de configuração, nunca na linha de comandos.
set -euo pipefail

NOME=gestpro-servidor
AQUI=$(cd "$(dirname "$0")" && pwd)
# /usr/lib e não /opt: há sistemas (os runners do CI, por exemplo) onde /opt é de um utilizador.
PROGRAMA=/usr/lib/gestpro
DADOS=/var/lib/gestpro/dados

# O que o serviço executa ou lê como configuração não pode estar numa pasta que outra conta altere.
exigir_de_root() {
  local caminho=$1
  while :; do
    if [ -e "$caminho" ] && { [ "$(stat -c %u "$caminho")" != 0 ] || [ -n "$(find "$caminho" -maxdepth 0 -perm -0002)" ]; }; then
      echo "«$caminho» tem de ser de root e não pode ser escrito por todos: não se instala aqui." >&2
      exit 1
    fi
    [ "$caminho" = / ] && return
    caminho=$(dirname "$caminho")
  done
}

# Só está arrancado quando o servidor o diz nos registos; um arranque recusado não passa por sucesso.
esperar_arranque() {
  local desde=$1
  for _ in $(seq 120); do
    registos=$(journalctl -u "$NOME" --since "@$desde" --no-pager 2>/dev/null || true)
    case $registos in
      *"Application run failed"*) break ;;
      *"Started GestProServidor in"*) return 0 ;;
    esac
    sleep 1
  done
  echo "O servidor não arrancou. Últimas linhas dos registos:" >&2
  journalctl -u "$NOME" -n 30 --no-pager >&2 || true
  return 1
}

case "${1:-}" in
  instalar)
    jar=$2 java=$3 config=$4
    id gestpro >/dev/null 2>&1 ||
      useradd --system --user-group --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin gestpro
    exigir_de_root "$PROGRAMA"
    exigir_de_root /etc/gestpro
    # Reinstalar por cima de um serviço a correr: pára-se antes de lhe trocar o programa.
    if systemctl is-active --quiet "$NOME"; then systemctl stop "$NOME"; fi
    install -d -m 755 -o root -g root "$PROGRAMA" /etc/gestpro
    install -m 644 "$jar" "$PROGRAMA/servidor.jar"
    install -m 640 -o root -g gestpro "$config" /etc/gestpro/servidor.properties
    sed "s|@JAVA@|$java|" "$AQUI/$NOME.service" >"/etc/systemd/system/$NOME.service"
    systemctl daemon-reload
    systemctl enable "$NOME"
    ;;
  arrancar)
    # Desde agora, ou desde o arranque em curso se o serviço já estiver a correr.
    desde=$(date +%s)
    if systemctl is-active --quiet "$NOME"; then exit 0; fi
    systemctl start "$NOME"
    esperar_arranque "$desde"
    ;;
  parar) systemctl stop "$NOME" ;;
  estado) systemctl status "$NOME" --no-pager -n 20 || true ;;
  impressao) cat "$DADOS/impressao-digital.txt" ;;
  codigo)
    if [ ! -f "$DADOS/arranque/codigo-administrador.txt" ]; then
      echo "Não há código de arranque: o primeiro administrador já foi criado, ou o servidor nunca arrancou." >&2
      exit 1
    fi
    cat "$DADOS/arranque/codigo-administrador.txt"
    ;;
  remover)
    # Os dados (/var/lib/gestpro) e a configuração (/etc/gestpro) ficam: nunca se apagam sozinhos.
    systemctl disable --now "$NOME" || true
    rm -f "/etc/systemd/system/$NOME.service"
    rm -rf "$PROGRAMA"
    systemctl daemon-reload
    ;;
  *) echo "Uso: $0 instalar <jar> <java> <configuração> | arrancar | parar | estado | impressao | codigo | remover" >&2; exit 2 ;;
esac
