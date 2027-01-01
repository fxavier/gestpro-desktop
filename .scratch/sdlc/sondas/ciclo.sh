# 100 s de ciclos com carga; guarda o registo de cada falha
cd /obra/cliente; mkdir -p /tmp/f
for i in $(seq 12); do timeout 105 sh -c 'while :; do :; done' & done
fim=$(( $(date +%s) + 100 )); n=0
while [ $(date +%s) -lt $fim ]; do n=$((n+1)); timeout 100 pnpm vitest run src/recuperacao.test.tsx -t "com o pedido a caminho, " > /tmp/f/$n.log 2>&1 || mv /tmp/f/$n.log /tmp/f/FALHA-$n.log; done
echo "voltas $n"; ls /tmp/f | grep FALHA; grep -h "Error:\|Unable\|Expected\|Received\|❯ src" /tmp/f/FALHA* | sort | uniq -c | head -20
