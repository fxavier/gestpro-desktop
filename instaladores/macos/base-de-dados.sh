#!/bin/bash
# O que o launchd executa para a base de dados, com a conta dela.   base-de-dados.sh <pasta dos dados> <porto>
# O launchd só sabe mandar SIGTERM, com que o PostgreSQL espera que todos os clientes saiam: aqui passa a SIGINT,
# que fecha as ligações e pára com os dados em ordem.
PATH=/usr/bin:/bin:/usr/sbin:/sbin
pg=$(cd "$(dirname "$0")/../pgsql" && pwd)
# O que se diz antes de haver registos, por exemplo com o porto ocupado. Recomeça em cada arranque.
mkdir -p "$1/log"
exec >"$1/log/arranque.log" 2>&1
# Sem língua definida, o macOS cria um fio ao procurá-la, e o PostgreSQL recusa-se a arrancar.
export LC_ALL=C
"$pg/bin/postgres" -D "$1" -p "$2" &
pid=$!
trap 'kill -INT $pid' TERM
codigo=0
# O sinal interrompe o wait: volta-se a esperar até o processo acabar.
while kill -0 $pid 2>/dev/null; do wait $pid; codigo=$?; done
exit $codigo
