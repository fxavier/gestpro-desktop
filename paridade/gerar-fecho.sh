#!/usr/bin/env bash
# Corre o gespro congelado sobre os cenários do fecho do mês e compara com as referências guardadas no repositório.
#   GESPRO=../gespro paridade/gerar-fecho.sh [pasta-de-trabalho]             compara; sai com erro se houver diferença
#   GESPRO=../gespro paridade/gerar-fecho.sh --gravar [pasta-de-trabalho]    substitui as referências
# Nunca escreve no gespro: trabalha numa cópia do commit. Precisa de Docker, pnpm e Node 24.
# A pasta de trabalho pode ser a mesma de gerar.sh.
set -euo pipefail
COMMIT=4362766
RAIZ=$(cd "$(dirname "$0")/.." && pwd)
DADOS=$RAIZ/servidor/src/test/resources/paridade
MODO=comparar
if [ "${1:-}" = --gravar ]; then MODO=gravar; shift; fi
PG=gestpro-par-fecho-$$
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
TESTES=$APP/test/integration
cp "$RAIZ/paridade/fecho.test.ts" "$TESTES/paridade-fecho.test.ts"
# A bancada é a dos outros cenários. Na cópia mostra também as operações e os nomes, para o fecho acrescentar os seus.
sed 's/^  return { db, executar,/  return { op, registar, nomes, db, executar,/' "$RAIZ/paridade/bancada.ts" > "$TESTES/paridade-bancada-fecho.ts"
grep -q '^  return { op, registar, nomes, db, executar,' "$TESTES/paridade-bancada-fecho.ts" ||
  { echo "O fim de bancada.ts mudou: acertar o sed deste ficheiro." >&2; exit 1; }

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

FALHOU=0
for c in fecho-so-16 fecho-com-isenta; do
  SAIDA=$COPIA/$c.json; rm -f "$SAIDA"
  docker exec "$PG" createdb -U postgres -T modelo "$c"
  # TZ=UTC e SKIP_INTEGRATION: pelas razões de gerar.sh.
  (cd "$APP" && CI=1 TZ=UTC SKIP_INTEGRATION=true DATABASE_URL=$URL/$c DIRECT_URL=$URL/$c \
    PARIDADE_CENARIO=$DADOS/$c-cenario.json PARIDADE_SAIDA=$SAIDA \
    pnpm exec vitest run --config vitest.integration.config.ts test/integration/paridade-fecho.test.ts)
  if [ "$MODO" = gravar ]; then continue
  elif diff -u "$DADOS/$c-$COMMIT.json" "$SAIDA"; then echo "Referência confirmada: $c."
  else echo "A referência de $c não bate com o gespro." >&2; FALHOU=1; fi
done
# Só depois de todos correrem: uma falha a meio não deixa referências misturadas.
if [ "$MODO" = gravar ]; then for c in fecho-so-16 fecho-com-isenta; do cp "$COPIA/$c.json" "$DADOS/$c-$COMMIT.json"; done; fi
exit $FALHOU
