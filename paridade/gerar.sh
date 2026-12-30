#!/usr/bin/env bash
# Corre o gespro congelado sobre o cenário e compara com a referência guardada no repositório.
#   GESPRO=../gespro paridade/gerar.sh [pasta-de-trabalho]            compara; sai com erro se houver diferença
#   GESPRO=../gespro paridade/gerar.sh --gravar [pasta-de-trabalho]   substitui a referência
# Nunca escreve no gespro: trabalha numa cópia do commit. Precisa de Docker, pnpm e Node 24.
set -euo pipefail
COMMIT=4362766
RAIZ=$(cd "$(dirname "$0")/.." && pwd)
DADOS=$RAIZ/servidor/src/test/resources/paridade
GRAVAR=; [ "${1:-}" = --gravar ] && { GRAVAR=1; shift; }
COPIA=${1:-$(mktemp -d)}
if [ ! -f "$COPIA/.pronto" ]; then
  mkdir -p "$COPIA"
  git -C "${GESPRO:?caminho do clone do gespro}" archive "$COMMIT" -- . ':!.scratch' | tar -xf - -C "$COPIA"
  # O lockfile do commit repete quatro blocos de @radix-ui e o pnpm recusa-o: tira só as repetições.
  awk '/^[a-z]/{s=$0;r=0} /^  [^ ].*:$/{k=s $0;r=(s!="importers:"&&/radix/&&(k in v));v[k]=1} !r' \
    "$COPIA/pnpm-lock.yaml" > "$COPIA/lock.novo"
  mv "$COPIA/lock.novo" "$COPIA/pnpm-lock.yaml"
  (cd "$COPIA" && CI=1 pnpm install --frozen-lockfile && cd apps/erp && pnpm exec prisma generate)
  touch "$COPIA/.pronto"
fi
cp "$RAIZ/paridade/fatura.test.ts" "$COPIA/apps/erp/test/integration/paridade-fatura.test.ts"
SAIDA=$COPIA/fatura.json; rm -f "$SAIDA"
# TZ=UTC: é o fuso do contentor de produção do gespro, que não define nenhum.
(cd "$COPIA/apps/erp" && CI=1 TZ=UTC PARIDADE_CENARIO=$DADOS/fatura-cenario.json PARIDADE_SAIDA=$SAIDA \
  pnpm exec vitest run --config vitest.integration.config.ts test/integration/paridade-fatura.test.ts)
if [ -n "$GRAVAR" ]; then cp "$SAIDA" "$DADOS/fatura-$COMMIT.json"
else diff -u "$DADOS/fatura-$COMMIT.json" "$SAIDA" && echo "Referência confirmada."; fi
