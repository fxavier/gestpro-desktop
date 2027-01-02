#!/usr/bin/env bash
# Corre o gespro congelado sobre os cenários fixos e compara com as referências guardadas no repositório.
#   GESPRO=../gespro paridade/gerar.sh [pasta-de-trabalho]             compara; sai com erro se houver diferença
#   GESPRO=../gespro paridade/gerar.sh --gravar [pasta-de-trabalho]    substitui as referências
#   GESPRO=../gespro paridade/gerar.sh --defeitos [pasta-de-trabalho]  reproduz os defeitos suspeitos; não toca nas referências
# Nunca escreve no gespro: trabalha numa cópia do commit. Precisa de Docker, pnpm e Node 24.
set -euo pipefail
COMMIT=4362766
RAIZ=$(cd "$(dirname "$0")/.." && pwd)
DADOS=$RAIZ/servidor/src/test/resources/paridade
MODO=comparar
case "${1:-}" in --gravar) MODO=gravar; shift ;; --defeitos) MODO=defeitos; shift ;; esac
PG=gestpro-par2-$$
PROPRIA=
COPIA=${1:-}
if [ -z "$COPIA" ]; then COPIA=$(mktemp -d); PROPRIA=$COPIA; fi
# Só apaga o contentor e a pasta que ele próprio criou.
trap 'docker rm -fv "$PG" >/dev/null 2>&1 || true; if [ -n "$PROPRIA" ]; then rm -rf "$PROPRIA"; fi' EXIT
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
APP=$COPIA/apps/erp
for f in fatura operacoes defeitos compras; do cp "$RAIZ/paridade/$f.test.ts" "$APP/test/integration/paridade-$f.test.ts"; done
cp "$RAIZ/paridade/bancada.ts" "$APP/test/integration/paridade-bancada.ts"
cp "$RAIZ/paridade/bancada-compras.ts" "$APP/test/integration/paridade-bancada-compras.ts"

# Um PostgreSQL só deste programa, visível só nesta máquina. Cada cenário corre numa base sua.
docker run -d --name "$PG" -e POSTGRES_PASSWORD=paridade -p 127.0.0.1::5432 postgres:17-alpine >/dev/null
for i in $(seq 60); do
  docker exec "$PG" pg_isready -q -h 127.0.0.1 -U postgres && break
  [ "$i" = 60 ] && { echo "O PostgreSQL não arrancou." >&2; exit 1; }
  sleep 1
done
URL=postgresql://postgres:paridade@$(docker port "$PG" 5432/tcp | head -1)
docker exec "$PG" createdb -U postgres modelo
(cd "$APP" && DATABASE_URL=$URL/modelo DIRECT_URL=$URL/modelo pnpm exec prisma migrate deploy)

# correr <teste> <base> [cenário] [saída]. TZ=UTC: é o fuso do contentor de produção do gespro, que não define nenhum.
# SKIP_INTEGRATION: o arranque do gespro não cria o contentor dele; a base é a daqui.
correr() {
  docker exec "$PG" createdb -U postgres -T modelo "$2"
  (cd "$APP" && CI=1 TZ=UTC SKIP_INTEGRATION=true DATABASE_URL=$URL/$2 DIRECT_URL=$URL/$2 \
    PARIDADE_CENARIO=${3:-} PARIDADE_SAIDA=${4:-} \
    pnpm exec vitest run --config vitest.integration.config.ts "test/integration/paridade-$1.test.ts")
}
if [ "$MODO" = defeitos ]; then correr defeitos defeitos; exit; fi
FALHOU=0
for c in fatura stock pos compras; do
  case $c in stock | pos) TESTE=operacoes ;; *) TESTE=$c ;; esac
  SAIDA=$COPIA/$c.json; rm -f "$SAIDA"
  correr "$TESTE" "$c" "$DADOS/$c-cenario.json" "$SAIDA"
  if [ "$MODO" = gravar ]; then continue
  elif diff -u "$DADOS/$c-$COMMIT.json" "$SAIDA"; then echo "Referência confirmada: $c."
  else echo "A referência de $c não bate com o gespro." >&2; FALHOU=1; fi
done
# Só depois de todos correrem: uma falha a meio não deixa referências misturadas.
if [ "$MODO" = gravar ]; then for c in fatura stock pos compras; do cp "$COPIA/$c.json" "$DADOS/$c-$COMMIT.json"; done; fi
exit $FALHOU
