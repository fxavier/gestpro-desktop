#!/usr/bin/env bash
# Serviço systemd do servidor GestPro. Corre como root.
#   gestpro-servico.sh instalar <servidor.jar> <java> <servidor.properties>
#   gestpro-servico.sh configurar <servidor.properties>
#   gestpro-servico.sh arrancar | parar | estado | impressao | codigo | remover
# O serviço executa o <java> indicado: depois de resolvidas as ligações, ele e as pastas acima têm de ser de root.
# A palavra-passe da base de dados vai no ficheiro de configuração, nunca na linha de comandos.
set -euo pipefail

NOME=gestpro-servidor
AQUI=$(cd "$(dirname "$0")" && pwd)
# /usr/lib e não /opt: há sistemas (os runners do CI, por exemplo) onde /opt é de um utilizador.
PROGRAMA=/usr/lib/gestpro
# «gestpro» é um nome que uma pessoa pode ter escolhido para entrar no computador.
CONTA=gestpro-servidor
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

# O porto só abre no fim do arranque: ter o processo do serviço à escuta é a prova de que o servidor arrancou,
# mesmo num serviço que já corria há muito (e cujos registos antigos podem já não existir).
escuta() {
  local pid
  pid=$(systemctl show -p MainPID --value "$NOME")
  [ "$pid" != 0 ] && [[ $(ss -ltnpH) == *"pid=$pid,"* ]]
}

# Um arranque recusado não passa por sucesso, nem quando o serviço já está a tentar outra vez.
esperar_arranque() {
  local cursor=$1
  for _ in $(seq 120); do
    if escuta; then return 0; fi
    registos=$(journalctl -u "$NOME" --after-cursor="$cursor" --no-pager 2>/dev/null || true)
    case $registos in
      *"Application run failed"* | *"APPLICATION FAILED TO START"*) break ;;
    esac
    sleep 1
  done
  echo "O servidor não arrancou. Últimas linhas dos registos:" >&2
  journalctl -u "$NOME" -n 30 --no-pager >&2 || true
  return 1
}

configurar() { install -m 640 -o root -g $CONTA "$1" /etc/gestpro/servidor.properties; }

case "${1:-}" in
  instalar)
    jar=$2 java=$(readlink -f "$3") config=$4
    exigir_de_root "$java"
    if ! id $CONTA >/dev/null 2>&1; then
      useradd --system --user-group --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin $CONTA
    elif [ "$(id -u $CONTA)" -ge 1000 ]; then
      echo "A conta «$CONTA» é de uma pessoa: mude-lhe o nome para instalar o servidor." >&2
      exit 1
    fi
    exigir_de_root "$PROGRAMA"
    exigir_de_root /etc/gestpro
    # Pára-se antes de lhe trocar o programa, também à espera de um reinício: aí o serviço não conta como activo.
    if systemctl cat "$NOME" >/dev/null 2>&1; then systemctl stop "$NOME"; fi
    install -d -m 755 -o root -g root "$PROGRAMA" /etc/gestpro
    install -m 644 "$jar" "$PROGRAMA/servidor.jar"
    configurar "$config"
    sed "s|@JAVA@|$java|" "$AQUI/$NOME.service" >"/etc/systemd/system/$NOME.service"
    systemctl daemon-reload
    systemctl enable "$NOME"
    ;;
  configurar) configurar "$2" ;; # vale no arranque seguinte
  arrancar)
    # O cursor e não a hora: no mesmo segundo pode estar a falha do arranque anterior.
    journalctl --sync
    cursor=$(journalctl -n 1 --show-cursor --no-pager | sed -n 's/^-- cursor: //p')
    systemctl start "$NOME" # sem efeito se já estiver a correr
    esperar_arranque "$cursor"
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
  *) echo "Uso: $0 instalar <jar> <java> <configuração> | configurar <configuração> | arrancar | parar | estado | impressao | codigo | remover" >&2; exit 2 ;;
esac
