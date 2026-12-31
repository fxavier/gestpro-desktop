#!/bin/bash
# O que o pacote do Servidor faz antes e depois de copiar os ficheiros. Corre como root.
#   gestpro-instalacao.sh verificar | instalar | parar | remover | acesso
# Repetir «instalar» completa uma instalação interrompida e nunca toca nos dados que já existem.
set -euo pipefail
# Só as ferramentas do sistema: o PATH de quem faz sudo pode ter pastas que outros alteram.
PATH=/usr/bin:/bin:/usr/sbin:/sbin

# «verificar» e «parar» também correm dentro do instalador, antes de o programa estar no sítio.
PACOTE=$(cd "$(dirname "$0")/.." && pwd)
# shellcheck source=servidor/servico/macos/comum.sh
. "$PACOTE/instalacao/comum.sh"
export LC_ALL=C

PROGRAMA="/Library/Application Support/GestPro Servidor"
APLICACOES="/Applications/GestPro Servidor"
BIN=$PACOTE/pgsql/bin
SERVICO=$PACOTE/instalacao/gestpro-servico.sh
NOME=mz.gestpro.servidor
SERVICO_BD=mz.gestpro.base-dados
PLIST_BD=/Library/LaunchDaemons/$SERVICO_BD.plist
CONTA_BD=_gestprobd
# A conta da base só entra em «dados»; as palavras-passe e as cópias são de root.
PASTA_BD="/Library/Application Support/GestPro Base de Dados"
DADOS_BD=$PASTA_BD/dados
CONFIG=$PASTA_BD/servidor.properties
SENHA_ADMIN=$PASTA_BD/administrador-da-base.txt
VERSAO_INSTALADA=$PASTA_BD/versao.txt
PORTO=8443

falhar() { echo "$*" >&2; exit 1; }

# Escreve ao lado e troca: com o disco cheio, fica o ficheiro antigo inteiro.
escrever() {
  (umask 077; cat >"$1.novo")
  sync
  mv -f "$1.novo" "$1"
}
nova_senha() { od -An -N24 -tx1 /dev/urandom | tr -d ' \n'; }
da_config() { sed -n "s/^$1=//p" "$CONFIG"; }
porto_da_base() { da_config GESTPRO_BD_URL | sed -E 's|.*:([0-9]+)/.*|\1|'; }
porto_ocupado() { [ -n "$(lsof -nP -t -iTCP:"$1" -sTCP:LISTEN 2>/dev/null)" ]; }
porto_livre() {
  local p
  for p in $(seq 28432 28452); do porto_ocupado "$p" || { echo "$p"; return; }; done
  falhar 'Não há nenhum porto livre para a base de dados.'
}
anterior_a() { [ "$1" != "$2" ] && [ "$(printf '%s\n' "$1" "$2" | sort -V | head -n 1)" = "$1" ]; }

parar_tudo() {
  parar_daemon $NOME 45
  parar_daemon $SERVICO_BD 135
}

# Corre um programa do PostgreSQL como administrador da base. A palavra-passe não aparece na linha de comandos.
na_base() {
  local programa=$1
  shift
  PGPASSWORD=$(cat "$SENHA_ADMIN") "$BIN/$programa" -h 127.0.0.1 -p "$(porto_da_base)" -U postgres "$@"
}

# Recusa sem alterar nada: o que está instalado continua a funcionar.
verificar() {
  local nova anterior
  nova=$(cat "$PACOTE/versao.txt")
  exigir_conta_de_servico _gestpro
  exigir_conta_de_servico $CONTA_BD
  # Só falta numa primeira instalação que não chegou ao fim. Ilegível, não se adivinha.
  [ -e "$VERSAO_INSTALADA" ] || return 0
  anterior=$(cat "$VERSAO_INSTALADA")
  [[ $anterior =~ ^[0-9]+(\.[0-9]+)+$ ]] ||
    falhar "O ficheiro «$VERSAO_INSTALADA» está estragado e não se sabe de que versão são os dados. Nada foi alterado. Contacte o suporte do GestPro."
  # As migrações só andam para a frente: um servidor antigo não conhece a base que um novo deixou.
  if anterior_a "$nova" "$anterior"; then
    falhar "Os dados são da versão $anterior e este pacote é da $nova. Nada foi alterado. Use a versão $anterior ou outra mais recente."
  fi
  [ -d "$DADOS_BD" ] ||
    falhar "Faltam os dados do GestPro em «$DADOS_BD». Se estão noutro disco, ligue-o e repita. Não se cria uma base vazia por cima."
}

# O que está nas pastas da base faz-se com a conta dela: root seguiria uma ligação para qualquer ficheiro.
como_base() { sudo -u $CONTA_BD /usr/bin/env LC_ALL=C "$@"; }

# Tudo se faz ao lado e a pasta «dados» só aparece no fim: ou está completa, ou não existe.
criar_base() {
  local novo=$PASTA_BD/novo porto senha
  porto=$(porto_livre)
  senha=$(nova_senha)
  nova_senha | escrever "$SENHA_ADMIN"
  printf '%s\n' "GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:$porto/gestpro" GESTPRO_BD_UTILIZADOR=gestpro \
    "GESTPRO_BD_PALAVRA_PASSE=$senha" "GESTPRO_PORTO=$PORTO" | escrever "$CONFIG"
  install -d -m 700 -o $CONTA_BD -g $CONTA_BD "$novo"
  # shellcheck disable=SC2016 # quem o expande é a outra conta
  como_base /bin/sh -c 'umask 077; cat >"$1"' - "$novo/senha" <"$SENHA_ADMIN"
  (cd / && como_base "$BIN/initdb" -D "$novo/dados" -U postgres -A scram-sha-256 --pwfile="$novo/senha" \
    --encoding=UTF8 --locale-provider=builtin --builtin-locale=C.UTF-8 --locale=C --data-checksums >/dev/null)
  # Sem instruções nem pormenores nos registos: trazem valores das linhas.
  como_base tee -a "$novo/dados/postgresql.conf" >/dev/null <<'CONF'

listen_addresses = '127.0.0.1'
unix_socket_directories = ''
logging_collector = on
log_filename = 'postgresql-%a.log'
log_truncate_on_rotation = on
log_rotation_age = 1d
log_min_error_statement = panic
log_error_verbosity = terse
CONF
  sync
  mv "$novo/dados" "$DADOS_BD"
}

registar_base() {
  local porto
  if porto_ocupado "$(porto_da_base)"; then
    porto=$(porto_livre)
    sed -E "/^GESTPRO_BD_URL=/s|:[0-9]+/|:$porto/|" "$CONFIG" | escrever "$CONFIG"
  fi
  # O porto vai no serviço, por isso regista-se sempre de novo.
  sed "s|@PORTO@|$(porto_da_base)|" "$PACOTE/instalacao/$SERVICO_BD.plist" >"$PLIST_BD"
  chown root:wheel "$PLIST_BD"
  chmod 644 "$PLIST_BD"
  launchctl enable system/$SERVICO_BD
  launchctl bootstrap system "$PLIST_BD"
  # Depois de um corte de energia, a base pode ter de recuperar antes de responder.
  for _ in $(seq 300); do
    if "$BIN/pg_isready" -q -h 127.0.0.1 -p "$(porto_da_base)"; then return; fi
    sleep 1
  done
  # shellcheck disable=SC2016 # quem o expande é a outra conta
  como_base /bin/sh -c 'tail -n 20 "$1"/log/*.log' - "$DADOS_BD" >&2 || true
  falhar 'A base de dados não arrancou. Os dados não se perderam: pode repetir a instalação.'
}

instalar() {
  local nova anterior='' copia
  verificar
  nova=$(cat "$PACOTE/versao.txt")
  if [ -e "$VERSAO_INSTALADA" ]; then anterior=$(cat "$VERSAO_INSTALADA"); fi
  exigir_de_root "$BIN/postgres"
  parar_tudo
  criar_conta $CONTA_BD
  install -d -m 711 -o root -g wheel "$PASTA_BD"
  # O que ficou de uma instalação interrompida, com a palavra-passe da base dentro.
  rm -rf "$PASTA_BD/novo"
  [ -d "$DADOS_BD" ] || criar_base
  rm -rf "$PASTA_BD/novo"
  registar_base

  if [ -n "$anterior" ] && [ "$anterior" != "$nova" ]; then
    install -d -m 700 -o root -g wheel "$PASTA_BD/copias-de-actualizacao"
    rm -f "$PASTA_BD"/copias-de-actualizacao/*.parte
    copia=$PASTA_BD/copias-de-actualizacao/$anterior-$(date +%Y%m%d-%H%M%S).dump
    (umask 077; na_base pg_dump -Fc -f "$copia.parte" gestpro)
    sync
    mv "$copia.parte" "$copia"
  fi

  na_base psql -X -q -v ON_ERROR_STOP=1 -d postgres >/dev/null <<SQL
SELECT 'CREATE ROLE gestpro LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'gestpro')\gexec
ALTER ROLE gestpro PASSWORD '$(da_config GESTPRO_BD_PALAVRA_PASSE)';
SELECT 'CREATE DATABASE gestpro OWNER gestpro' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'gestpro')\gexec
REVOKE ALL ON DATABASE gestpro FROM PUBLIC;
SQL
  echo "$nova" | escrever "$VERSAO_INSTALADA"

  rm -rf "$APLICACOES"
  cp -Rp "$PACOTE/aplicacoes" "$APLICACOES"

  # Sem ordem entre os dois: o servidor tenta sozinho até a base responder.
  bash "$SERVICO" instalar "$PACOTE/servidor.jar" "$PACOTE/java/bin/java" "$CONFIG"
  bash "$SERVICO" arrancar
  echo 'O servidor GestPro está instalado e a responder.'
}

[ "$(id -u)" = 0 ] || falhar 'Execute com sudo.'
case "${1:-}" in
  verificar) verificar ;;
  instalar) instalar ;;
  parar) parar_tudo ;;
  remover)
    # Os dados ficam em «GestPro» e «GestPro Base de Dados»: nunca se apagam sozinhos.
    parar_tudo
    bash "$SERVICO" remover
    rm -f "$PLIST_BD"
    rm -rf "$APLICACOES" "$PROGRAMA"
    pkgutil --forget $NOME >/dev/null 2>&1 || true # não existe se a instalação não chegou ao fim
    echo 'O servidor GestPro foi removido. Os dados ficaram em «/Library/Application Support».'
    ;;
  acesso)
    echo
    echo 'Para ligar um Posto a este servidor:'
    echo "  Endereço:           https://$(scutil --get LocalHostName).local:$PORTO"
    echo "  Impressão digital:  $(bash "$SERVICO" impressao)"
    echo
    if codigo=$(bash "$SERVICO" codigo 2>/dev/null); then
      echo 'Para criar o primeiro administrador:'
      echo "  Código de arranque: $codigo"
    else
      echo 'O primeiro administrador já foi criado.'
    fi
    if /usr/libexec/ApplicationFirewall/socketfilterfw --getglobalstate 2>/dev/null | grep -q enabled; then
      echo
      echo 'A firewall deste Mac está ligada. Para outros Postos entrarem, corra no Terminal:'
      echo "  sudo /usr/libexec/ApplicationFirewall/socketfilterfw --add '$PACOTE/java/bin/java' --unblockapp '$PACOTE/java/bin/java'"
    fi
    echo
    ;;
  *) echo "Uso: $0 verificar | instalar | parar | remover | acesso" >&2; exit 2 ;;
esac
exit 0
