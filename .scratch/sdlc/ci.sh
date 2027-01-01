#!/bin/bash
# ci.sh <execução>: espera pelo fim; repete só o que nunca teve máquina (0 passos), até 6 vezes; pára à primeira falha verdadeira.
R=fxavier/gestpro-desktop; r=$1
for n in 1 2 3 4 5 6 7; do
  until s=$(rtk proxy gh run view $r -R $R --json status --jq .status 2>/dev/null) && [ "$s" = completed ]; do sleep 60; done
  J=$(rtk proxy gh run view $r -R $R --json headSha,attempt,jobs --jq '"\(.headSha[0:7]) t\(.attempt) verdes \([.jobs[]|select(.conclusion=="success")]|length)/\(.jobs|length)", (.jobs[]|select(.conclusion!="success" and .conclusion!="skipped")|"\(.name)|\(.conclusion)|\(.steps|length)")' 2>/dev/null)
  echo "$J"; M=$(echo "$J" | tail -n +2)
  [ -z "$M" ] && { echo VERDE; exit 0; }
  echo "$M" | command grep -qv '|cancelled|0$' && { echo FALHA; exit 1; }
  sleep 120; rtk proxy gh run rerun $r -R $R --failed; sleep 30
done
echo "SEM MÁQUINA"; exit 2
