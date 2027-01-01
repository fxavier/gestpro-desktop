#!/usr/bin/env bash
# Põe em <destino> os binários do PostgreSQL da EDB só com o que o pacote usa, para o processador deste Mac.
#   obter-postgres.sh <pasta dos binários da EDB> <destino>
set -euo pipefail
"$(dirname "$0")/../obter-postgres.sh" "$1"
cp -R "$1/pgsql" "$2"
cd "$2"
rm -rf lib/*.a lib/pkgconfig lib/postgresql/pgxs share/man share/doc
# As linguagens externas precisam de um Perl, Python ou Tcl que a EDB instala à parte.
rm -f lib/postgresql/*{plperl,plpython3,pltcl}.dylib share/postgresql/extension/*{plperl,plpython3,pltcl}*
# Nem ecpg, xml2 e entrada por OAuth: não os usamos, e traziam mais bibliotecas.
rm -f bin/ecpg lib/libpq-oauth* lib/postgresql/pgxml.dylib share/postgresql/extension/xml2*
# O zip repete cada biblioteca com três nomes: fica uma, e os outros são ligações.
for b in lib/*.dylib; do
  nome=$(basename "$(otool -D "$b" | tail -1)")
  if [ "$nome" != "$(basename "$b")" ] && cmp -s "$b" "lib/$nome"; then ln -sf "$nome" "$b"; fi
done
# Só ficam as bibliotecas de que os programas e os módulos precisam, directa ou indirectamente.
usadas=' '
usar() {
  local dep
  while read -r dep; do
    case $usadas in *" $dep "*) continue ;; esac
    [ -e "lib/$dep" ] || continue
    usadas="$usadas$dep $(basename "$(readlink "lib/$dep" || echo "$dep")") "
    usar "lib/$dep"
  done < <(otool -L "$1" | sed -nE 's,^[[:space:]]+@(rpath|loader_path)/([^ ]*/)?([^ /]+) .*,\3,p' | sort -u)
}
for f in bin/* lib/postgresql/*.dylib; do usar "$f"; done
for b in lib/*.dylib; do
  case $usadas in *" $(basename "$b") "*) ;; *) rm "$b" ;; esac
done
# Uma só arquitectura. A assinatura da EDB é de cada uma, por isso continua válida.
arq=$(uname -m)
while IFS= read -r f; do
  lipo -archs "$f" >/dev/null 2>&1 || continue
  [ "$(lipo -archs "$f")" = "$arq" ] || { lipo -thin "$arq" "$f" -output "$f.fino" && chmod 755 "$f.fino" && mv "$f.fino" "$f"; }
  codesign --verify "$f"
  # Tudo o que carrega vem no pacote ou no próprio macOS.
  while read -r lib; do
    case $lib in
      /usr/lib/* | /System/*) ;;
      @rpath/* | @loader_path/*) [ -f "lib/$(basename "$lib")" ] || [ -f "lib/postgresql/$(basename "$lib")" ] || { echo "Falta $lib, de $f" >&2; exit 1; } ;;
      *) echo "«${f}» precisa de $lib, que não vem no pacote." >&2; exit 1 ;;
    esac
  done < <(otool -L "$f" | awk 'NR > 1 {print $1}')
done < <(find bin lib -type f)
bin/initdb --version >/dev/null && bin/psql --version >/dev/null
