#!/usr/bin/env bash
# Instala o GestPro a partir desta pasta, sem internet:  sudo ./instalar.sh
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo 'Execute com sudo: sudo ./instalar.sh' >&2; exit 1; }
aqui=$(cd "$(dirname "$0")" && pwd)
. /etc/os-release
esta="$VERSION_ID $(dpkg --print-architecture)"
[ "$esta" = "$(cat "$aqui/sistema.txt")" ] || { echo "Esta pasta é para Ubuntu $(cat "$aqui/sistema.txt") e este computador tem $esta." >&2; exit 1; }

# O apt só vê esta pasta: não precisa de rede nem mexe nas fontes do sistema. Copia-se para onde ele a consiga ler,
# porque uma pen pode não deixar, e para um caminho sem espaços.
tmp=$(mktemp -d -p /var/tmp) # /tmp pode estar em memória
trap 'rm -rf "$tmp"' EXIT
chmod 755 "$tmp"
mkdir -p "$tmp/listas/partial"
cp -r "$aqui/pacotes" "$tmp/pacotes"
echo "deb [trusted=yes] file:$tmp/pacotes ./" >"$tmp/fontes.list"
opcoes=(-o "Dir::Etc::SourceList=$tmp/fontes.list" -o Dir::Etc::SourceParts=- -o "Dir::State::Lists=$tmp/listas" -o DPkg::Lock::Timeout=120)
export DEBIAN_FRONTEND=noninteractive
apt-get "${opcoes[@]}" -qq update
pacote=$(cat "$aqui/pacote.txt")
accao=()
if dpkg-query -W -f '${Status}' "$pacote" 2>/dev/null | grep -q 'ok installed'; then accao=(--reinstall); fi
# --no-remove: se algo no sistema não combinar, pára em vez de desinstalar programas do utilizador.
# O Posto é a excepção: o Servidor já traz a janela dele.
if [ "$pacote" = gest-pro-servidor ] && dpkg-query -W -f '${Status}' gest-pro 2>/dev/null | grep -q 'ok installed'; then dpkg --remove gest-pro; fi
apt-get "${opcoes[@]}" install -y --no-remove --no-install-recommends "${accao[@]}" "$pacote"
if [ "$pacote" = gest-pro-servidor ]; then /usr/lib/gestpro-servidor/pacote/instalacao/gestpro-instalacao.sh acesso; fi
