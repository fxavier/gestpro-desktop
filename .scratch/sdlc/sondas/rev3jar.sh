#!/bin/bash
S=/private/tmp/claude-502/s/512890145197/scratchpad; X=$S/rev3x; cd $X; source $S/pistas/servico.env; J=$JAVA_HOME/bin/java
node -e 'const c=require("crypto").generateKeyPairSync("ed25519");require("fs").writeFileSync("ch.json",JSON.stringify({"teste-1":c.publicKey.export({type:"spki",format:"der"}).toString("base64")}))'
cp $S/rev3/servidor/build/libs/gestpro-servidor-0.1.0.jar N.jar; cp N.jar T.jar; cp $S/rev3v/servidor/build/libs/gestpro-servidor-0.1.0.jar O.jar
node $S/rev3/instaladores/pacote-de-teste.mjs marcar ch.json T.jar
export GESTPRO_PORTO=18977
sql() { docker exec gestpro-fase0-pg psql -U gestpro -d rev3_$1 -Atc "$2" 2>&1 | tr '\n' ' '; }
nova() { docker exec gestpro-fase0-pg createdb -U gestpro rev3_$1; }
c() { jar=$1; b=$2; admin=$3; export GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:54318/rev3_$b GESTPRO_DADOS=$X/d$b; l=$b-$jar-$RANDOM.log; v=
  $J -jar $jar.jar >$l 2>&1 & p=$!
  for i in $(seq 90); do v=$(curl -sk --max-time 2 https://127.0.0.1:18977/api/v1/saude) && [ -n "$v" ] && break; kill -0 $p 2>/dev/null || break; sleep 1; done
  a=; if [ -n "$admin" ]; then seg=$(openssl rand 32 | base64 | tr '+/' '-_' | tr -d '=\n'); cod=$(cat $GESTPRO_DADOS/arranque/codigo-administrador.txt)
   a=$(curl -sk -o $X/r.json -w '%{http_code}' -H "X-GestPro-Posto: $seg" -H 'Content-Type: application/json' -d "{\"codigoArranque\":\"$cod\",\"nomeUtilizador\":\"admin\",\"nome\":\"Ana\",\"palavraPasse\":\"palavra-passe boa\"}" https://127.0.0.1:18977/api/v1/arranque/administrador); [ $a = 201 ] || cat r.json; fi
  kill $p 2>/dev/null; wait $p 2>/dev/null
  echo "$b $jar arranca=$([ -n "$v" ] && echo SIM $v || echo NAO) admin=$a | utilizadores=$(sql $b 'select count(*) from utilizador') origem=$(sql $b 'select teste from origem') esquema=$(sql $b 'select max(version::int) from flyway_schema_history') | $(grep -A3 '^Description:' $l | tail -2 | tr '\n' ' ' | cut -c1-170)"; }
nova 1; c N 1 a; c T 1; c N 1
nova 2; c T 2 a; c N 2; SPRING_INFO_BUILD_LOCATION=file:/dev/null c T 2
nova 3; c O 3 a; c N 3; c T 3
nova 4; c O 4 a; c T 4; c O 4; c N 4
nova 5; c O 5; c N 5; c T 5
nova 6; c O 6; c T 6; c N 6
nova 7; c N 7; c T 7; c N 7
for i in 1 2 3 4 5 6 7; do docker exec gestpro-fase0-pg dropdb -U gestpro rev3_$i; done; echo FIM
