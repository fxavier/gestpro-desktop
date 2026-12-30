#!/usr/bin/env bash
# Faz a pasta que o cliente recebe: o .deb, tudo de que depende e o instalar.sh. Precisa de Docker e de rede.
#   juntar.sh <24.04|26.04> <pacote.deb> <pasta de saída>
set -euo pipefail
aqui=$(cd "$(dirname "$0")" && pwd)
versao=$1 deb=$2 saida=$3
rm -rf "$saida"
mkdir -p "$saida/pacotes"
cp "$aqui/instalar.sh" "$saida/"
cp "$deb" "$saida/pacotes/"
# Tudo, mesmo o que esta imagem já tem: há pacotes que exigem a versão exacta de outros, e um computador sem
# actualizações tem versões mais antigas do que as daqui. O apt só instala o que lá faltar.
docker run --rm -v "$(cd "$saida" && pwd):/saida" "ubuntu:$versao" bash -ec '
  export DEBIAN_FRONTEND=noninteractive
  apt-get -qq update
  : >/tmp/vazio
  apt-get -qq -o Dir::State::status=/tmp/vazio install -y --download-only --no-install-recommends /saida/pacotes/*.deb >/dev/null
  # O Kubuntu e o Lubuntu trazem estes dois, que exigem a versão exacta do gcc-14-base: sobem com ele ou o apt tirava-os.
  if grep -q "VERSION_ID=\"24.04\"" /etc/os-release; then
    apt-get -qq -o Dir::State::status=/tmp/vazio install -y --download-only --no-install-recommends libgomp1 libgfortran5 >/dev/null
  fi
  cp /var/cache/apt/archives/*.deb /saida/pacotes/
  apt-get -qq install -y --no-install-recommends dpkg-dev >/dev/null 2>&1
  cd /saida/pacotes && dpkg-scanpackages -m . 2>/dev/null >Packages
  gzip -kf Packages # sem ele, o apt do 26.04 enche o ecrã de avisos
  dpkg-deb -f "$(ls gest-pro*.deb GestPro*.deb 2>/dev/null | head -1)" Package >/saida/pacote.txt
  . /etc/os-release && echo "$VERSION_ID $(dpkg --print-architecture)" >/saida/sistema.txt
  chmod -R a+rX /saida'
du -sh "$saida"
