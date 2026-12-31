#!/usr/bin/env bash
# Arranca um PostgreSQL 18 descartável para os testes e publica as variáveis GESTPRO_BD_* e GESTPRO_POSTGRES_BIN.
# Linux usa a imagem oficial; Windows e macOS usam os binários da EDB, porque os runners não têm
# o 18 (ou não têm binário para Mac Intel) e não correm contentores Linux.
set -euo pipefail

VERSAO=18.7
PORTO=54318
# O mesmo ICU/locale em todos os sistemas, para que a ordenação não dependa da máquina.
LOCAL=(--encoding=UTF8 --locale-provider=builtin --builtin-locale=C.UTF-8 --locale=C)

case "$RUNNER_OS" in
  Linux)
    docker run -d --name pg -e POSTGRES_USER=gestpro -e POSTGRES_PASSWORD=gestpro \
      -e POSTGRES_INITDB_ARGS="${LOCAL[*]}" -p "127.0.0.1:$PORTO:5432" "postgres:$VERSAO" >/dev/null
    for _ in $(seq 60); do docker exec pg pg_isready -q -h 127.0.0.1 -U gestpro && break; sleep 1; done
    docker exec pg pg_isready -h 127.0.0.1 -U gestpro
    # As cópias usam o pg_dump, que tem de ser da versão do servidor. O repositório é o do projecto PostgreSQL.
    sudo /usr/share/postgresql-common/pgdg/apt.postgresql.org.sh -y >/dev/null
    sudo apt-get install -yq postgresql-client-18 >/dev/null
    bin=/usr/lib/postgresql/18/bin
    ;;
  Windows | macOS)
    dir="$PG_DIR"
    instaladores/obter-postgres.sh "$dir"
    dados="$RUNNER_TEMP/pg-dados"
    printf gestpro > "$RUNNER_TEMP/pg-senha"
    "$dir/pgsql/bin/initdb" -D "$dados" -U gestpro -A scram-sha-256 --pwfile="$RUNNER_TEMP/pg-senha" "${LOCAL[@]}" >/dev/null
    "$dir/pgsql/bin/pg_ctl" -D "$dados" -l "$RUNNER_TEMP/pg.log" -w -o "-p $PORTO -c listen_addresses=127.0.0.1" start \
      || { cat "$RUNNER_TEMP/pg.log"; exit 1; }
    bin="$dir/pgsql/bin"
    # O openssl do macOS é o LibreSSL, que não abre as cópias de segurança. O runner já traz este.
    [ "$RUNNER_OS" != macOS ] || echo "$(brew --prefix openssl@3)/bin" >> "$GITHUB_PATH"
    PGPASSWORD=gestpro "$bin/createdb" -h 127.0.0.1 -p "$PORTO" -U gestpro gestpro
    ;;
esac

{
  echo "GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:$PORTO/gestpro"
  echo "GESTPRO_BD_UTILIZADOR=gestpro"
  echo "GESTPRO_BD_PALAVRA_PASSE=gestpro"
  echo "GESTPRO_POSTGRES_BIN=$bin"
} >> "$GITHUB_ENV"
