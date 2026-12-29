#!/usr/bin/env bash
# Serviço systemd do servidor GestPro. Corre como root.
#   gestpro-servico.sh instalar <servidor.jar> <java> <servidor.properties>
#   gestpro-servico.sh arrancar | parar | impressao | remover
# A palavra-passe da base de dados vai no ficheiro de configuração, nunca na linha de comandos.
set -euo pipefail

NOME=gestpro-servidor
AQUI=$(cd "$(dirname "$0")" && pwd)

case "${1:-}" in
  instalar)
    jar=$2 java=$3 config=$4
    id gestpro >/dev/null 2>&1 ||
      useradd --system --user-group --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin gestpro
    install -d -m 755 /opt/gestpro /etc/gestpro
    install -m 644 "$jar" /opt/gestpro/servidor.jar
    install -m 640 -o root -g gestpro "$config" /etc/gestpro/servidor.properties
    sed "s|@JAVA@|$java|" "$AQUI/$NOME.service" >"/etc/systemd/system/$NOME.service"
    systemctl daemon-reload
    systemctl enable "$NOME"
    ;;
  arrancar) systemctl start "$NOME" ;;
  parar) systemctl stop "$NOME" ;;
  impressao) cat /var/lib/gestpro/dados/impressao-digital.txt ;;
  remover)
    # Os dados (/var/lib/gestpro) e a configuração (/etc/gestpro) ficam: nunca se apagam sozinhos.
    systemctl disable --now "$NOME" || true
    rm -f "/etc/systemd/system/$NOME.service"
    rm -rf /opt/gestpro
    systemctl daemon-reload
    ;;
  *) echo "Uso: $0 instalar <jar> <java> <configuração> | arrancar | parar | impressao | remover" >&2; exit 2 ;;
esac
