#!/usr/bin/env bash
# Faz o .pkg do Servidor, depois de preparar.sh e de a janela estar compilada. Só escreve no ficheiro de saída.
#   montar.sh <GestPro Servidor.app> <saída.pkg> [versão]      a versão só se muda para provar uma actualização
# Sem assinatura: só para testes. Para assinar, por esta ordem: os executáveis e bibliotecas de pacote/java (com
# allow-jit e allow-unsigned-executable-memory) e de pacote/pgsql e a janela, com «Developer ID Application»; o .pkg final,
# com «Developer ID Installer» (productbuild --sign); depois notarytool e stapler. Os scripts não se assinam.
set -euo pipefail
aqui=$(cd "$(dirname "$0")" && pwd)
app=$1 saida=$2
pacote=$aqui/../pacote
versao=${3:-$(cat "$pacote/versao.txt")}
obra=$(mktemp -d)
trap 'rm -rf "$obra"' EXIT

programa=$obra/raiz/pacote
mkdir -p "$obra/raiz" "$obra/scripts/pacote"
cp -R "$pacote" "$programa"
printf %s "$versao" >"$programa/versao.txt"
# O que vai para a pasta Aplicações copia-o a instalação: um pacote que a incluísse mudava-lhe o grupo.
cp -R "$aqui/aplicacoes" "$programa/aplicacoes"
cp -R "$app" "$programa/aplicacoes/GestPro Servidor.app"
chmod -R u+rwX,go+rX,go-w "$obra/raiz"
chmod 755 "$programa"/aplicacoes/*.command "$programa/instalacao/gestpro-instalacao.sh"

# O instalador verifica antes de copiar: leva também os scripts e a versão.
cp "$aqui/preinstall" "$aqui/postinstall" "$obra/scripts/"
cp -R "$programa/instalacao" "$programa/versao.txt" "$obra/scripts/pacote/"
chmod 755 "$obra/scripts/"p*install

# A janela vai sempre para a mesma pasta e é sempre a deste pacote: as versões antigas já foram recusadas.
pkgbuild --quiet --analyze --root "$obra/raiz" "$obra/partes.plist"
plutil -replace 0.BundleIsRelocatable -bool NO "$obra/partes.plist"
plutil -replace 0.BundleIsVersionChecked -bool NO "$obra/partes.plist"

pkgbuild --quiet --root "$obra/raiz" --install-location '/Library/Application Support/GestPro Servidor' --component-plist "$obra/partes.plist" \
  --scripts "$obra/scripts" --identifier mz.gestpro.servidor --version "$versao" --ownership recommended \
  --min-os-version 13.0 --compression latest "$obra/servidor.pkg"
# O pkgbuild dá 10 minutos aos scripts, e a cópia antes de actualizar uma base grande pode demorar mais: 4 horas.
pkgutil --expand "$obra/servidor.pkg" "$obra/aberto"
sed -i '' 's/timeout="600"/timeout="14400"/' "$obra/aberto/PackageInfo"
rm "$obra/servidor.pkg"
pkgutil --flatten "$obra/aberto" "$obra/servidor.pkg"
sed -e "s/@VERSAO@/$versao/" -e "s/@ARQ@/$(uname -m)/" "$aqui/distribuicao.xml" >"$obra/distribuicao.xml"
mkdir -p "$(dirname "$saida")"
productbuild --quiet --distribution "$obra/distribuicao.xml" --resources "$aqui/recursos" --package-path "$obra" "$saida"
pkgutil --expand "$saida" "$obra/feito"
for script in preinstall postinstall; do
  grep -q "<$script [^>]*timeout=\"14400\"" "$obra/feito/servidor.pkg/PackageInfo" || { echo "O $script ficou sem o prazo de 4 horas." >&2; rm "$saida"; exit 1; }
done
du -h "$saida"
