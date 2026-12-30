#!/usr/bin/env bash
# Descarrega os binários do PostgreSQL 18 (EDB) para <pasta>/pgsql, com a soma conferida. Windows e macOS.
#   obter-postgres.sh <pasta>
set -euo pipefail
PACOTE=18.7-3
dir=$1
[ ! -d "$dir/pgsql" ] || exit 0
case "$(uname -s)" in
  Darwin) alvo=osx-binaries soma=10380d88f6dfbf39da089ef9984489fcdf7be74395c5e0c73f8347d5115fc2dc tar=tar ;;
  # O runner Windows não tem unzip; o tar do sistema (bsdtar) abre zips.
  *) alvo=windows-x64-binaries soma=94467cc84fef454fd38706fe22596065bf3deab6e45e3514e8aeae5111db6523 tar=/c/Windows/System32/tar.exe ;;
esac
mkdir -p "$dir"
curl -fsSL --retry 3 "https://get.enterprisedb.com/postgresql/postgresql-$PACOTE-$alvo.zip" -o "$dir/pg.zip"
obtida=$( (sha256sum "$dir/pg.zip" 2>/dev/null || shasum -a 256 "$dir/pg.zip") | cut -d' ' -f1 | tr -d '\\')
[ "$obtida" = "$soma" ] || { echo "SHA-256 inesperado: $obtida" >&2; exit 1; }
"$tar" -xf "$dir/pg.zip" -C "$dir" pgsql/bin pgsql/lib pgsql/share
rm "$dir/pg.zip"
