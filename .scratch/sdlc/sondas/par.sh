cd /obra/cliente; python3 /tmp/rep.py; rm -rf /tmp/p; mkdir /tmp/p
for i in $(seq $1); do timeout 110 pnpm vitest run src/rep.test.tsx > /tmp/p/$i.log 2>&1 & done
for i in $(seq $2); do timeout 110 sh -c 'while :; do :; done' & done; wait
cut -c1-6 /tmp/p/resultados | sort | uniq -c; sed 's/.* \([0-9]*\)ms.*/\1/' /tmp/p/resultados | sort -n | tail -1
grep -v ^pass /tmp/p/resultados | sed 's/\x1b\[[0-9;]*m//g' | cut -c1-700 | head -8; tail -5 /tmp/p/1.log
