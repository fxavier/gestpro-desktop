#!/usr/bin/env bash
# ENSAIO. Constrói e assina as versões, com chaves que só existem enquanto isto corre.
#   construir.sh <nsis|deb> <pasta de saída> <versão>...
set -euo pipefail
tipo=$1 saida=$2; shift 2
cd "$(dirname "$0")/../cliente"
chave=$(mktemp -d); trap 'rm -rf "$chave"' EXIT
mkdir -p "$saida"
pnpm tauri signer generate --ci -p '' -w "$chave/k" >/dev/null 2>&1
publica=$(cat "$chave/k.pub")
alvo=src-tauri/target/release
binario=$alvo/gestpro-cliente ext=deb; [ "$tipo" = nsis ] && binario+=.exe ext=exe
tamanho() { wc -c <"$1" | tr -d ' '; }

pnpm tauri build --no-bundle
echo "RESULTADO binario sem plugin: $(tamanho "$binario")"
for v in "$@"; do
  # A 0.1.0 instala a seguinte em modo passivo (o de origem); a 0.2.0, em silêncio.
  modo=passive; [ "$v" = 0.2.0 ] && modo=quiet
  # Quem actualiza já tem o WebView2: só a primeira instalação o leva.
  webview=skip; [ "$v" = 0.1.0 ] && webview=offlineInstaller
  printf '{"version":"%s","plugins":{"updater":{"pubkey":"%s","windows":{"installMode":"%s"}}},"bundle":{"windows":{"webviewInstallMode":{"type":"%s"}}}}' \
    "$v" "$publica" "$modo" "$webview" >"$chave/c.json"
  pnpm tauri build --features actualizador --bundles "$tipo" --config "$chave/c.json"
  mkdir -p "$saida/$v"
  f=$(ls $alvo/bundle/"$tipo"/GestPro_"$v"_*."$ext")
  cp "$f" "$saida/$v/pacote.$ext"
  pnpm tauri signer sign -f "$chave/k" -p '' --app-version "$v" "$saida/$v/pacote.$ext" >/dev/null
  echo "RESULTADO $v: binario com plugin $(tamanho "$binario"), pacote $(tamanho "$f"), $(basename "$f")"
  echo "RESULTADO $v: comentário assinado: $(base64 -d <"$saida/$v/pacote.$ext.sig" | sed -n 3p)"
done

if [ "$tipo" = deb ]; then
  printf '{"bundle":{"createUpdaterArtifacts":true}}' >"$chave/a.json"
  tentar() { # <nome> <argumentos...>
    local nome=$1 s=0; shift
    rm -f $alvo/bundle/deb/*.sig
    pnpm tauri bundle --bundles deb --config "$chave/c.json" --config "$chave/a.json" "$@" >"$chave/dito" 2>&1 || s=$?
    echo "RESULTADO createUpdaterArtifacts $nome: saída $s, assinaturas $(ls $alvo/bundle/deb/*.sig 2>/dev/null | wc -l), deb $(ls $alvo/bundle/deb/*.deb | wc -l)"
    grep -i -E 'sign|key|error' "$chave/dito" | tail -4 || true
  }
  tentar 'sem chave'
  tentar 'sem chave, --no-sign' --no-sign
  TAURI_SIGNING_PRIVATE_KEY=$(cat "$chave/k") TAURI_SIGNING_PRIVATE_KEY_PASSWORD='' tentar 'com chave'
fi
