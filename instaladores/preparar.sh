#!/usr/bin/env bash
# Junta em instaladores/pacote tudo o que o pacote do Servidor leva: Java reduzido, PostgreSQL, servidor e scripts.
# Corre no sistema a que o pacote se destina, depois de `servidor/gradlew bootJar`. Precisa de JAVA_HOME (JDK 25).
set -euo pipefail
cd "$(dirname "$0")"

pacote=pacote
rm -rf "$pacote"
mkdir -p "$pacote/instalacao"

jar=$(find ../servidor/build/libs -name '*.jar' ! -name '*-plain.jar')
[ "$(wc -l <<<"$jar")" -eq 1 ] || { echo "Há mais do que um servidor compilado." >&2; exit 1; }
cp "$jar" "$pacote/servidor.jar"
versao=$(sed -n 's/^version = "\(.*\)"/\1/p' ../servidor/build.gradle.kts)
grep -q "\"version\": \"$versao\"" ../cliente/src-tauri/tauri.conf.json || { echo "O servidor e a janela têm versões diferentes." >&2; exit 1; }
printf %s "$versao" >"$pacote/versao.txt"
cp -R licencas "$pacote/licencas"

# java.se e não a lista exacta: o Spring e o jOOQ carregam classes por reflexão, que o jdeps não vê.
"$JAVA_HOME/bin/jlink" --add-modules java.se,jdk.unsupported,jdk.crypto.ec,jdk.localedata,jdk.charsets,jdk.zipfs,jdk.management,jdk.jfr \
  --include-locales=en,pt --strip-debug --no-header-files --no-man-pages --compress=zip-6 --output "$pacote/java"

case "$(uname -s)" in
  MINGW* | MSYS*)
    ./obter-postgres.sh "${PG_DIR:-pg}"
    cp -R "${PG_DIR:-pg}/pgsql" "$pacote/pgsql"
    (cd "$pacote/pgsql" && rm -rf bin/stackbuilder* bin/wx* bin/pgAdmin* lib/pgxs lib/*.lib lib/bitcode share/locale share/doc)
    # Um Windows acabado de instalar não tem o runtime do Visual C++, de que o PostgreSQL precisa: o do Java serve.
    cp "$pacote"/java/bin/{vcruntime140,vcruntime140_1,msvcp140}.dll "$pacote/pgsql/bin/"
    curl -fsSL --retry 3 https://github.com/winsw/winsw/releases/download/v2.15.0/WinSW-x64.exe -o "$pacote/WinSW.exe" # a soma confere-a o gestpro-servico.ps1
    cp ../servidor/servico/windows/* windows/*.ps1 "$pacote/instalacao/"
    ;;
  Linux)
    linux/compilar-postgres.sh "${PG_DIR:-pg}"
    cp -R "${PG_DIR:-pg}/pgsql" "$pacote/pgsql"
    cp ../servidor/servico/linux/* linux/gestpro-instalacao.sh linux/gestpro-base-dados.service "$pacote/instalacao/"
    sed "s/@VERSAO@/$versao/g" linux/preinst >"$pacote/preinst"
    ;;
  Darwin)
    macos/obter-postgres.sh "${PG_DIR:-pg}" "$PWD/$pacote/pgsql"
    cp ../servidor/servico/macos/* macos/gestpro-instalacao.sh macos/base-de-dados.sh macos/mz.gestpro.base-dados.plist "$pacote/instalacao/"
    ;;
  *) echo "Ainda não há pacote do Servidor para este sistema." >&2; exit 1 ;;
esac
du -sh "$pacote"/*
