#!/usr/bin/env bash
# Compila o PostgreSQL 18 para <pasta>/pgsql. O Ubuntu 24.04 só tem o 16, e o do projecto PostgreSQL depende de
# bibliotecas que mudam de versão entre o 24.04 e o 26.04. Este só precisa da glibc e da zlib.
#   compilar-postgres.sh <pasta>
set -euo pipefail
VERSAO=18.7
SOMA=441dfae4280cae3e0425e5f876f80559fb0731c140f1aae22b3e5a54d0411bfd
mkdir -p "$1"
dir=$(cd "$1" && pwd)
[ ! -d "$dir/pgsql" ] || exit 0
obra=$(mktemp -d)
trap 'rm -rf "$obra"' EXIT
curl -fsSL --retry 3 "https://ftp.postgresql.org/pub/source/v$VERSAO/postgresql-$VERSAO.tar.bz2" -o "$obra/pg.tar.bz2"
echo "$SOMA  $obra/pg.tar.bz2" | sha256sum -c --quiet
tar -xf "$obra/pg.tar.bz2" -C "$obra"
cd "$obra/postgresql-$VERSAO"
# Sem ICU: as bases usam a ordenação do próprio PostgreSQL. Sem TLS: só há ligações locais.
CFLAGS='-O2 -fstack-protector-strong -D_FORTIFY_SOURCE=3' ./configure --quiet --prefix=/pgsql --without-icu --without-readline --disable-rpath
# As bibliotecas procuram-se ao lado dos programas, seja qual for a pasta onde fiquem.
export LD_RUN_PATH='$ORIGIN/../lib'
make -s -j"$(nproc)" >/dev/null
make -s -C contrib -j"$(nproc)" >/dev/null
make -s install DESTDIR="$obra/fim" >/dev/null
make -s -C contrib install DESTDIR="$obra/fim" >/dev/null
cd "$obra/fim/pgsql"
rm -rf include lib/pgxs lib/pkgconfig lib/*.a share/doc share/man
find bin lib -type f -exec strip --strip-unneeded {} + 2>/dev/null || true
bin/initdb --version >/dev/null && bin/psql --version >/dev/null
mv "$obra/fim/pgsql" "$dir/pgsql"
