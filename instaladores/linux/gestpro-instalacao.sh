#!/usr/bin/env bash
# O que o pacote do Servidor faz depois de copiar os ficheiros. Corre como root.
#   gestpro-instalacao.sh instalar | parar | remover | acesso
# Repetir «instalar» completa uma instalação interrompida e nunca toca nos dados que já existem.
set -euo pipefail

PACOTE=$(cd "$(dirname "$0")/.." && pwd)
BIN=$PACOTE/pgsql/bin
SERVICO=$PACOTE/instalacao/gestpro-servico.sh
NOME=gestpro-servidor
SERVICO_BD=gestpro-base-dados
CONTA_BD=gestpro-bd
# A conta da base só entra em «dados»; as palavras-passe e as cópias são de root.
PASTA_BD=/var/lib/gestpro-bd
DADOS_BD=$PASTA_BD/dados
CONFIG=$PASTA_BD/servidor.properties
SENHA_ADMIN=$PASTA_BD/administrador-da-base.txt
VERSAO_INSTALADA=$PASTA_BD/versao.txt
PORTO=8443

falhar() { echo "$*" >&2; exit 1; }

# Escreve ao lado e troca: com o disco cheio, fica o ficheiro antigo inteiro.
escrever() {
  (umask 077; cat >"$1.novo")
  sync "$1.novo"
  mv -f "$1.novo" "$1"
}
nova_senha() { od -An -N24 -tx1 /dev/urandom | tr -d ' \n'; }
da_config() { sed -n "s/^$1=//p" "$CONFIG"; }
porto_da_base() { da_config GESTPRO_BD_URL | sed -E 's|.*:([0-9]+)/.*|\1|'; }
porto_ocupado() { [ -n "$(ss -ltnH "sport = :$1")" ]; }
porto_livre() {
  local p
  for p in $(seq 28432 28452); do porto_ocupado "$p" || { echo "$p"; return; }; done
  falhar 'Não há nenhum porto livre para a base de dados.'
}
existe() { systemctl cat "$1" >/dev/null 2>&1; }

parar_tudo() {
  if existe $NOME; then systemctl stop $NOME; fi
  if existe $SERVICO_BD; then systemctl stop $SERVICO_BD; fi
}

# Corre um programa do PostgreSQL como administrador da base. A palavra-passe não aparece na linha de comandos.
na_base() {
  local programa=$1
  shift
  PGPASSWORD=$(cat "$SENHA_ADMIN") "$BIN/$programa" -h 127.0.0.1 -p "$(porto_da_base)" -U postgres "$@"
}

# Tudo se faz ao lado e a pasta «dados» só aparece no fim: ou está completa, ou não existe.
criar_base() {
  local novo=$PASTA_BD/novo porto senha
  porto=$(porto_livre)
  senha=$(nova_senha)
  nova_senha | escrever "$SENHA_ADMIN"
  printf '%s\n' "GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:$porto/gestpro" GESTPRO_BD_UTILIZADOR=gestpro \
    "GESTPRO_BD_PALAVRA_PASSE=$senha" "GESTPRO_PORTO=$PORTO" | escrever "$CONFIG"
  install -d -m 700 -o $CONTA_BD -g $CONTA_BD "$novo"
  install -m 600 -o $CONTA_BD -g $CONTA_BD "$SENHA_ADMIN" "$novo/senha"
  (cd / && runuser -u $CONTA_BD -- "$BIN/initdb" -D "$novo/dados" -U postgres -A scram-sha-256 --pwfile="$novo/senha" \
    --encoding=UTF8 --locale-provider=builtin --builtin-locale=C.UTF-8 --locale=C --data-checksums >/dev/null)
  # Sem instruções nem pormenores nos registos: trazem valores das linhas.
  cat >>"$novo/dados/postgresql.conf" <<'CONF'

listen_addresses = '127.0.0.1'
unix_socket_directories = ''
logging_collector = on
log_filename = 'postgresql-%a.log'
log_truncate_on_rotation = on
log_rotation_age = 1d
log_min_error_statement = panic
log_error_verbosity = terse
CONF
  sync -f "$novo/dados"
  mv "$novo/dados" "$DADOS_BD"
}

registar_base() {
  if porto_ocupado "$(porto_da_base)"; then
    sed -E "/^GESTPRO_BD_URL=/s|:[0-9]+/|:$(porto_livre)/|" "$CONFIG" | escrever "$CONFIG"
  fi
  # O porto vai no serviço, por isso regista-se sempre de novo.
  sed -e "s|@BIN@|$BIN|g" -e "s|@PORTO@|$(porto_da_base)|" "$PACOTE/instalacao/$SERVICO_BD.service" >/etc/systemd/system/$SERVICO_BD.service
  install -d -m 755 /etc/systemd/system/$NOME.service.d
  # Wants e não Requires: se a base falhar à primeira e voltar, o servidor continua a tentar em vez de desistir.
  printf '[Unit]\nWants=%s.service\nAfter=%s.service\n' $SERVICO_BD $SERVICO_BD >/etc/systemd/system/$NOME.service.d/base-de-dados.conf
  systemctl daemon-reload
  systemctl enable --quiet $SERVICO_BD
  systemctl start $SERVICO_BD
}

instalar() {
  local nova anterior='' copia
  nova=$(cat "$PACOTE/versao.txt")
  [ -d /run/systemd/system ] || falhar 'O servidor GestPro precisa do systemd a correr.'
  id $CONTA_BD >/dev/null 2>&1 ||
    useradd --system --user-group --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin $CONTA_BD
  install -d -m 711 -o root -g root "$PASTA_BD"
  # Só falta numa primeira instalação que não chegou ao fim. Ilegível, não se adivinha.
  if [ -e "$VERSAO_INSTALADA" ]; then
    anterior=$(cat "$VERSAO_INSTALADA")
    [[ $anterior =~ ^[0-9]+(\.[0-9]+)+$ ]] ||
      falhar "O ficheiro «$VERSAO_INSTALADA» está estragado e não se sabe de que versão são os dados. Nada foi alterado. Contacte o suporte do GestPro."
    # As migrações só andam para a frente: um servidor antigo não conhece a base que um novo deixou.
    if dpkg --compare-versions "$nova" lt "$anterior"; then
      falhar "Os dados são da versão $anterior e este pacote é da $nova. Use a versão $anterior ou outra mais recente."
    fi
    [ -d "$DADOS_BD" ] ||
      falhar "Faltam os dados do GestPro em «$DADOS_BD». Se estão noutro disco, ligue-o e repita. Não se cria uma base vazia por cima."
  fi
  parar_tudo
  # O que ficou de uma instalação interrompida, com a palavra-passe da base dentro.
  rm -rf "$PASTA_BD/novo"
  [ -d "$DADOS_BD" ] || criar_base
  rm -rf "$PASTA_BD/novo"
  registar_base

  if [ -n "$anterior" ] && [ "$anterior" != "$nova" ]; then
    install -d -m 700 "$PASTA_BD/copias-de-actualizacao"
    rm -f "$PASTA_BD"/copias-de-actualizacao/*.parte
    copia=$PASTA_BD/copias-de-actualizacao/$anterior-$(date +%Y%m%d-%H%M%S).dump
    (umask 077; na_base pg_dump -Fc -f "$copia.parte" gestpro)
    sync "$copia.parte"
    mv "$copia.parte" "$copia"
  fi

  na_base psql -X -q -v ON_ERROR_STOP=1 -d postgres >/dev/null <<SQL
SELECT 'CREATE ROLE gestpro LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'gestpro')\gexec
ALTER ROLE gestpro PASSWORD '$(da_config GESTPRO_BD_PALAVRA_PASSE)';
SELECT 'CREATE DATABASE gestpro OWNER gestpro' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'gestpro')\gexec
REVOKE ALL ON DATABASE gestpro FROM PUBLIC;
SQL
  echo "$nova" | escrever "$VERSAO_INSTALADA"

  bash "$SERVICO" instalar "$PACOTE/servidor.jar" "$PACOTE/java/bin/java" "$CONFIG"
  bash "$SERVICO" arrancar
  echo 'O servidor GestPro está instalado e a responder.'
}

[ "$(id -u)" = 0 ] || falhar 'Execute com sudo.'
case "${1:-}" in
  instalar) instalar ;;
  parar) parar_tudo ;;
  remover)
    # Os dados ficam em /var/lib e /etc/gestpro: nunca se apagam sozinhos.
    parar_tudo
    bash "$SERVICO" remover
    systemctl disable --quiet $SERVICO_BD 2>/dev/null || true
    rm -rf /etc/systemd/system/$SERVICO_BD.service /etc/systemd/system/$NOME.service.d
    systemctl daemon-reload
    ;;
  acesso)
    echo
    echo 'Para ligar um Posto a este servidor:'
    echo "  Endereço:           https://$(hostname):$PORTO"
    echo "  Impressão digital:  $(bash "$SERVICO" impressao)"
    echo
    if codigo=$(bash "$SERVICO" codigo 2>/dev/null); then
      echo 'Para criar o primeiro administrador:'
      echo "  Código de arranque: $codigo"
    else
      echo 'O primeiro administrador já foi criado.'
    fi
    if command -v ufw >/dev/null && ufw status | grep '^Status: active' >/dev/null; then
      echo
      echo "A firewall deste computador está ligada. Para outros Postos entrarem: sudo ufw allow $PORTO/tcp"
    fi
    echo
    ;;
  *) echo "Uso: $0 instalar | parar | remover | acesso" >&2; exit 2 ;;
esac
