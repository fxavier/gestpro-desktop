#!/usr/bin/env bash
# Junta em instaladores/pacote tudo o que o pacote do Servidor leva: Java reduzido, PostgreSQL, servidor e scripts.
# Corre no sistema a que o pacote se destina, depois de `servidor/gradlew bootJar`. Precisa de JAVA_HOME (JDK 25).
# GESTPRO_CHAVES_PUBLICAS=<ficheiro> faz um pacote de teste: ver «Pacotes de teste» em docs/contratos/instalacao.md.
set -euo pipefail
chaves=${GESTPRO_CHAVES_PUBLICAS:+$(realpath "$GESTPRO_CHAVES_PUBLICAS")}
cd "$(dirname "$0")"
if [ -n "$chaves" ]; then node pacote-de-teste.mjs conferir "$chaves"; fi

pacote=pacote
rm -rf "$pacote"
mkdir -p "$pacote/instalacao"

jar=$(find ../servidor/build/libs -name '*.jar' ! -name '*-plain.jar')
[ "$(wc -l <<<"$jar")" -eq 1 ] || { echo "Há mais do que um servidor compilado." >&2; exit 1; }
cp "$jar" "$pacote/servidor.jar"
if [ -n "$chaves" ]; then
  node pacote-de-teste.mjs marcar "$chaves" "$pacote/servidor.jar"
  echo "Pacote de teste do GestPro. O que com ele se emite não tem valor fiscal." >"$pacote/PACOTE-DE-TESTE.txt"
fi
versao=$(sed -n 's/^version = "\(.*\)"/\1/p' ../servidor/build.gradle.kts)
grep -q "\"version\": \"$versao\"" ../cliente/src-tauri/tauri.conf.json || { echo "O servidor e a janela têm versões diferentes." >&2; exit 1; }
printf %s "$versao" >"$pacote/versao.txt"

# java.se e não a lista exacta: o Spring e o jOOQ carregam classes por reflexão, que o jdeps não vê.
"$JAVA_HOME/bin/jlink" --add-modules java.se,jdk.unsupported,jdk.crypto.ec,jdk.localedata,jdk.charsets,jdk.zipfs,jdk.management,jdk.jfr \
  --include-locales=en,pt --strip-debug --no-header-files --no-man-pages --compress=zip-6 --output "$pacote/java"

case "$(uname -s)" in
  MINGW* | MSYS*)
    ./obter-postgres.sh "${PG_DIR:-pg}"
    cp -R "${PG_DIR:-pg}/pgsql" "$pacote/pgsql"
    (cd "$pacote/pgsql" && rm -rf bin/stackbuilder* bin/wx* bin/pgAdmin* lib/pgxs lib/*.lib lib/bitcode share/locale share/doc
      # Nada do que fica precisa destes, e cada biblioteca a mais é mais uma licença.
      rm -f bin/{ecpg,test_cloexec}.exe bin/{testplug,libcurl,libecpg,libecpg_compat,libpgtypes,libxslt,icuio77,icutu77}.dll lib/pgxml.dll share/extension/xml2*)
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

# As licenças do que o pacote leva, e só essas. Uma biblioteca que aqui não esteja prevista pára tudo.
# As do Java vêm com ele, em java/legal; o runtime do Visual C++ também é o dele.
mkdir "$pacote/licencas"
cp licencas/PostgreSQL.txt "$pacote/licencas/"
if [ -e "$pacote/WinSW.exe" ]; then cp licencas/WinSW.txt "$pacote/licencas/"; fi
while IFS= read -r b; do
  case $(basename "$b") in
    libpq* | libecpg* | libpgtypes*) continue ;; # do PostgreSQL
    vcruntime* | msvcp*) continue ;;
    libcrypto* | libssl*) l=OpenSSL ;;
    libicu* | icu*) l=ICU ;;
    libcom_err* | libgssapi_krb5* | libk5crypto* | libkrb5*) l=krb5 ;;
    libiconv*) l=libiconv ;;
    libintl*) l=gettext ;;
    libedit*) l=libedit ;;
    libxml2*) l=libxml2 ;;
    liblz4*) l=lz4 ;;
    libzstd*) l=zstd ;;
    libz.* | zlib1*) l=zlib ;;
    *) echo "Falta a licença de $b." >&2; exit 1 ;;
  esac
  cp "licencas/$l.txt" "$pacote/licencas/"
done < <(find "$pacote/pgsql/bin" -name '*.dll'; find "$pacote/pgsql/lib" -maxdepth 1 \( -name '*.dylib' -o -name 'lib*.so*' \))
ls "$pacote/licencas"
du -sh "$pacote"/*
if [ -n "$chaves" ]; then echo "PACOTE DE TESTE: aceita as Licenças assinadas pelas chaves de $chaves. Não o entregue a clientes."; fi
