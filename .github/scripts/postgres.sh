#!/usr/bin/env bash
# Arranca um PostgreSQL 18 descartável para os testes e publica as variáveis GESTPRO_BD_*.
# Linux usa a imagem oficial; Windows e macOS usam os binários da EDB, porque os runners não têm
# o 18 (ou não têm binário para Mac Intel) e não correm contentores Linux.
set -euo pipefail

VERSAO=18.7
PACOTE=$VERSAO-3
PORTO=54318
# O mesmo ICU/locale em todos os sistemas, para que a ordenação não dependa da máquina.
LOCAL=(--encoding=UTF8 --locale-provider=builtin --builtin-locale=C.UTF-8 --locale=C)

case "$RUNNER_OS" in
  Linux)
    docker run -d --name pg -e POSTGRES_USER=gestpro -e POSTGRES_PASSWORD=gestpro \
      -e POSTGRES_INITDB_ARGS="${LOCAL[*]}" -p "127.0.0.1:$PORTO:5432" "postgres:$VERSAO" >/dev/null
    for _ in $(seq 60); do docker exec pg pg_isready -q -h 127.0.0.1 -U gestpro && break; sleep 1; done
    docker exec pg pg_isready -h 127.0.0.1 -U gestpro
    ;;
  Windows | macOS)
    if [ "$RUNNER_OS" = Windows ]; then alvo=windows-x64-binaries; soma=$SHA_WINDOWS; else alvo=osx-binaries; soma=$SHA_MACOS; fi
    dir="$PG_DIR"
    if [ ! -d "$dir/pgsql" ]; then
      mkdir -p "$dir"
      curl -fsSL --retry 3 "https://get.enterprisedb.com/postgresql/postgresql-$PACOTE-$alvo.zip" -o "$dir/pg.zip"
      obtida=$( (sha256sum "$dir/pg.zip" 2>/dev/null || shasum -a 256 "$dir/pg.zip") | cut -d' ' -f1 | tr -d '\\')
      [ "$obtida" = "$soma" ] || { echo "SHA-256 inesperado: $obtida"; exit 1; }
      # O runner Windows não tem unzip; o tar do sistema (bsdtar) abre zips nos dois.
      tar=tar; [ "$RUNNER_OS" = Windows ] && tar=/c/Windows/System32/tar.exe
      "$tar" -xf "$dir/pg.zip" -C "$dir" pgsql/bin pgsql/lib pgsql/share
      rm "$dir/pg.zip"
    fi
    dados="$RUNNER_TEMP/pg-dados"
    printf gestpro > "$RUNNER_TEMP/pg-senha"
    "$dir/pgsql/bin/initdb" -D "$dados" -U gestpro -A scram-sha-256 --pwfile="$RUNNER_TEMP/pg-senha" "${LOCAL[@]}" >/dev/null
    "$dir/pgsql/bin/pg_ctl" -D "$dados" -l "$RUNNER_TEMP/pg.log" -w -o "-p $PORTO -c listen_addresses=127.0.0.1" start \
      || { cat "$RUNNER_TEMP/pg.log"; exit 1; }
    PGPASSWORD=gestpro "$dir/pgsql/bin/createdb" -h 127.0.0.1 -p "$PORTO" -U gestpro gestpro
    ;;
esac

{
  echo "GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:$PORTO/gestpro"
  echo "GESTPRO_BD_UTILIZADOR=gestpro"
  echo "GESTPRO_BD_PALAVRA_PASSE=gestpro"
} >> "$GITHUB_ENV"
