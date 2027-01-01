#!/bin/bash
# Um lugar para builds pesados, partilhado pelas pistas, por ordem de chegada. mkdir é atómico.
d=/private/tmp/claude-502/s/512890145197/scratchpad/pistas
l=$d/lugar1; s=$d/fila/$(date +%s)-$$; : >"$s"
trap 'rm -f "$s"' EXIT; trap 'exit 130' INT TERM
while :; do
  for f in "$d"/fila/*; do
    kill -0 "${f##*-}" 2>/dev/null && break
    rm -f "$f" # quem pediu já morreu
  done
  if [ "$f" = "$s" ] && mkdir "$l" 2>/dev/null; then
    echo $$ >"$l/pid"; rm -f "$s"; trap 'rm -f "$l/pid"; rmdir "$l"' EXIT
    caffeinate -is timeout -k 30 60m "$@" </dev/null; r=$?; [ $r = 124 ] && echo "FILA: passou de 60 minutos e foi terminado: $*" >&2; exit $r
  fi
  p=$(cat "$l/pid" 2>/dev/null); if [ -n "$p" ] && ! kill -0 "$p" 2>/dev/null; then rm -f "$l/pid"; rmdir "$l" 2>/dev/null; fi
  sleep 3
done
