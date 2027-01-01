#!/bin/bash
# Uma só tranca para builds, suites, Cargo, Tauri e provas, de todas as frentes.
# É a tranca do sistema (lockf): se o dono morrer, liberta-se sozinha. Não garante ordem de chegada.
# Ao fim de 40 minutos mostra os processos, termina o comando e liberta a vez.
d=${GESTPRO_FILA:-/Users/xavier/dev/code/workspace/2026/gestpro-desktop/.claude/worktrees/.ferramentas}; prazo=${PRAZO:-2400}
if [ "$1" != --dentro ]; then mkdir -p "$d"; T0=$(date +%s) exec lockf -k "$d/tranca" "$0" --dentro "$@"; fi
shift; t1=$(date +%s)
( trap 'kill $!; exit' TERM; sleep $((prazo-5)) & wait $!; echo "FILA: prazo a acabar; processos:" >&2
  /bin/ps -axo pid,ppid,etime,pcpu,command | grep -E 'java|cargo|node|docker|prova' | cut -c1-200 >&2 ) & g=$!
caffeinate -is timeout -k 30 "$prazo" "$@" </dev/null; r=$?
kill $g 2>/dev/null
[ $r = 124 ] && echo "FILA: passou de ${prazo}s e foi terminado: $*" >&2
echo "$(date +%FT%T) espera=$((t1-T0))s uso=$(($(date +%s)-t1))s saida=$r $PWD: $*" >>"$d/medidas.log"
exit $r
