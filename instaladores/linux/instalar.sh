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
# Cada passo do pacote volta a pedi-lo. Aqui é para recusar antes de o apt começar. Se não existe, ninguém o tem: não se cria.
trinco=/run/gestpro-instalacao.lock
if [ "$pacote" = gest-pro-servidor ] && [ -e $trinco ] && ! { chmod 600 $trinco && flock -n $trinco true; }; then
  echo 'Já há outra instalação, mudança de destino ou reposição a decorrer neste computador. Espere que acabe e repita. Nada foi alterado.' >&2
  exit 1
fi
nova=$(dpkg-deb -f "$aqui"/pacotes/GestPro*.deb Version)
# Uma instalação cortada a meio, por exemplo por falta de luz, deixa o dpkg à espera disto.
dpkg --configure -a || true
instalada=$(dpkg-query -W -f '${db:Status-Status} ${Version}' "$pacote" 2>/dev/null | sed -n 's/^installed //p') || true # ainda não existe
if [ -n "$instalada" ] && dpkg --compare-versions "$nova" lt "$instalada"; then
  echo "Este computador já tem a versão $instalada, mais recente do que a desta pasta ($nova). Nada foi alterado." >&2
  exit 1
fi
accao=()
if [ -n "$instalada" ]; then accao=(--reinstall); fi
# --no-remove: se algo no sistema não combinar, pára em vez de desinstalar programas do utilizador.
# O Posto é a excepção: o Servidor já traz a janela dele.
if [ "$pacote" = gest-pro-servidor ] && dpkg-query -W -f '${Status}' gest-pro 2>/dev/null | grep -q 'ok installed'; then dpkg --remove gest-pro; fi
apt-get "${opcoes[@]}" install -y --no-remove --no-install-recommends "${accao[@]}" "$pacote" || {
  echo >&2
  echo 'A instalação não ficou completa; a razão está acima. Se são programas deste computador que não combinam com' >&2
  echo "os desta pasta, ligue-o à internet e corra: sudo apt install '$aqui'/pacotes/GestPro*.deb" >&2
  exit 1
}
if [ "$pacote" = gest-pro-servidor ]; then /usr/lib/gestpro-servidor/pacote/instalacao/gestpro-instalacao.sh acesso; fi
