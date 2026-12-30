#!/usr/bin/env bash
# Prova dos instaladores de macOS numa máquina descartável do CI, com a rede cortada a tudo o que não é o agente.
#   provar.sh posto <GestPro.dmg>
#   provar.sh servidor <GestPro Servidor.pkg> <GestPro Servidor.app>     (a janela serve para montar outra versão)
set -euo pipefail
# O bash 3.2 do macOS não pára num [[ ]] falso, nem nenhum bash num «a && b» em que falha o a: aqui não se confia neles.
[ "${CI:-}" = true ] || { echo "Instala serviços e contas no sistema: só corre no CI." >&2; exit 1; }
aqui=$(cd "$(dirname "$0")" && pwd)
parte=$1 pacote=$(cd "$(dirname "$2")" && pwd)/$(basename "$2") app=${3:-}
temp=$RUNNER_TEMP
SISTEMA='/Library/Application Support'
BASE="$SISTEMA/GestPro Base de Dados"
PROGRAMA="$SISTEMA/GestPro Servidor/pacote"
SERVIDOR=mz.gestpro.servidor BD=mz.gestpro.base-dados
DAEMONS=/Library/LaunchDaemons
estado=$temp/estado.json
ocupa=

passo() { echo "✓ $1 ($SECONDS s)"; }
falhar() { echo "$*" >&2; exit 1; }

fim() {
  codigo=$?
  if [ -n "$ocupa" ]; then kill "$ocupa" 2>/dev/null || true; fi
  if [ "$codigo" != 0 ]; then
    echo "Parou aqui: ${parou:-sem comando falhado}" >&2
    tail -n 60 /var/log/install.log || true
    if [ "$parte" = servidor ]; then
      sudo bash -c "tail -n 40 /Library/Logs/GestPro/*.log /Library/Logs/GestPro/servidor/*.log '$BASE'/dados/log/*.log" | cut -c1-300 || true
      for s in $SERVIDOR $BD; do sudo launchctl print "system/$s" | grep -E 'state|pid|runs|exit' || true; done
    fi
  fi
  sudo pfctl -q -f /etc/pf.conf 2>/dev/null || true
  sudo pfctl -q -d 2>/dev/null || true
  exit "$codigo"
}
trap fim EXIT
# Uma verificação falsa pára a prova sem dizer nada: guarda-se qual foi.
parou=
set -E
trap 'parou="linha $LINENO: $BASH_COMMAND"' ERR

# O agente do CI corre com esta conta e continua a falar com o exterior; o DNS é de outra. O resto não abre ligações.
cortar_rede() {
  sudo curl -fsS --max-time 20 -o /dev/null https://github.com || falhar 'O root já não tinha rede: a prova não vale.'
  cat >"$temp/pf.conf" <<PF
set skip on lo0
pass out quick proto udp from any to any user { $(id -un), _mdnsresponder } no state
pass out quick proto udp from any to any port 67 no state
block return out quick proto udp from any to any
block return out quick proto tcp from any to any flags S/SA user != $(id -un)
pass all no state
PF
  sudo pfctl -q -E -f "$temp/pf.conf"
  if sudo curl -fsS --max-time 5 -o /dev/null https://github.com 2>/dev/null; then falhar 'A rede não ficou cortada.'; fi
}

# abre <aplicação>: tem de mostrar a janela e continuar viva.
abre() {
  local pid visivel=
  "$1/Contents/MacOS/gestpro-cliente" & pid=$!
  for _ in $(seq 40); do
    kill -0 $pid 2>/dev/null || falhar "A janela de «$1» fechou-se."
    if "$temp/janela" $pid; then visivel=1; break; fi
    sleep 1
  done
  [ -n "$visivel" ] || falhar "A janela de «$1» não abriu."
  kill $pid
  wait $pid 2>/dev/null || true
}
swiftc -o "$temp/janela" "$aqui/janela.swift"
if "$temp/janela" $$; then falhar 'Vê uma janela que não existe: a prova não vale.'; fi

posto() {
  local montado=$temp/posto
  mkdir -p "$montado"
  hdiutil attach -quiet -nobrowse -readonly -mountpoint "$montado" "$pacote"
  [ -L "$montado/Applications" ]
  cp -R "$montado/GestPro.app" /Applications/
  hdiutil detach -quiet "$montado"
  [ "$(lipo -archs /Applications/GestPro.app/Contents/MacOS/gestpro-cliente)" = "$(uname -m)" ]
  codesign --verify --strict /Applications/GestPro.app
  abre /Applications/GestPro.app
  passo 'Posto copiado do .dmg, e a janela abre'
}

instalacao() { sudo bash "$PROGRAMA/instalacao/gestpro-instalacao.sh" "$1"; }
servico() { sudo bash "$PROGRAMA/instalacao/gestpro-servico.sh" "$@"; }
# shellcheck disable=SC2024 # o ficheiro é de quem corre a prova
instalar() { sudo installer -dumplog -pkg "${1:-$pacote}" -target / >"$temp/instalador.txt" 2>&1; }
api() { node "$aqui/../provar.mjs" "$@"; }
acesso() { instalacao acesso | sed -n "s/^  $1: *//p"; }
porto_da_base() { sudo sed -nE 's|^GESTPRO_BD_URL=.*:([0-9]+)/.*|\1|p' "$BASE/servidor.properties"; }
corre() { sudo launchctl print "system/$1" 2>/dev/null | awk '$1 == "pid" {print $3}'; }
postmaster() { sudo head -n 1 "$BASE/dados/postmaster.pid"; }
a_responder() { [ -n "$(sudo lsof -nP -t -iTCP:8443 -sTCP:LISTEN)" ] && "$PROGRAMA/pgsql/bin/pg_isready" -q -h 127.0.0.1 -p "$(porto_da_base)"; }
depois() {
  for _ in $(seq 90); do if a_responder; then api depois "$impressao" "$estado"; return; fi; sleep 1; done
  falhar 'O servidor não voltou.'
}
tirar() { # tira o serviço do launchd e espera que desapareça
  sudo launchctl bootout "system/$1" || true
  for _ in $(seq 60); do sudo launchctl print "system/$1" >/dev/null 2>&1 || return 0; sleep 1; done
  falhar "$1 não parou."
}
por() { sudo launchctl bootstrap system "$DAEMONS/$1.plist"; }
ocupar_porto() {
  node -e 'require("net").createServer().listen(+process.argv[1], "127.0.0.1"); setTimeout(() => process.exit(), 180000)' "$1" & ocupa=$!
  for _ in $(seq 20); do if nc -z 127.0.0.1 "$1"; then return; fi; sleep 0.5; done
  falhar 'O porto não ficou ocupado: a prova não vale.'
}
libertar_porto() { kill "$ocupa"; wait "$ocupa" 2>/dev/null || true; ocupa=; }
recusa() { # recusa <mensagem exacta> <comando...>
  local esperado=$1
  shift
  local registo
  registo=$(stat -f %z /var/log/install.log 2>/dev/null || echo 0)
  if "$@" >"$temp/recusa.txt" 2>&1; then falhar "Não recusou: $esperado"; fi
  sleep 2 # o que o instalador diz ao recusar passa pelos registos do sistema
  sudo tail -c "+$((registo + 1))" /var/log/install.log | tee -a "$temp/recusa.txt" >/dev/null
  grep -qF -- "$esperado" "$temp/recusa.txt" || { cat "$temp/recusa.txt" >&2; falhar "Recusou por outra razão, e não por: $esperado"; }
}

servidor() {
  local versao ilegivel mais_recente
  versao=$(cat "$aqui/../pacote/versao.txt")
  ilegivel="O ficheiro «$BASE/versao.txt» está estragado e não se sabe de que versão são os dados. Nada foi alterado. Contacte o suporte do GestPro."
  mais_recente="Os dados são da versão %s e este pacote é da $versao. Nada foi alterado. Use a versão %s ou outra mais recente."
  "$aqui/montar.sh" "$app" "$temp/novo.pkg" 99.1.0

  # O prazo escrito no pacote é o que o instalador cumpre: com 5 segundos, mata um script que demora 40.
  mkdir "$temp/prazo"
  printf '#!/bin/bash\nsleep 40\n' >"$temp/prazo/postinstall"
  chmod +x "$temp/prazo/postinstall"
  pkgbuild --quiet --nopayload --scripts "$temp/prazo" --identifier mz.gestpro.prazo --version 1 "$temp/longo.pkg"
  pkgutil --expand "$temp/longo.pkg" "$temp/curto"
  sed -i '' 's/timeout="600"/timeout="5"/' "$temp/curto/PackageInfo"
  grep -q 'timeout="5"' "$temp/curto/PackageInfo"
  pkgutil --flatten "$temp/curto" "$temp/curto.pkg"
  instalar "$temp/longo.pkg"
  if instalar "$temp/curto.pkg"; then falhar 'O instalador não liga ao prazo do pacote: os 10 minutos continuam a valer.'; fi
  passo 'O instalador cumpre o prazo escrito no pacote'

  cortar_rede
  cd /

  # Uma pessoa já tem o nome da conta da base: não se lhe toca.
  sudo dscl . -create /Users/_gestprobd UniqueID 650
  recusa 'A conta «_gestprobd» é de uma pessoa: mude-lhe o nome para instalar o servidor GestPro. Nada foi alterado.' instalar
  [ "$(dscl . -read /Users/_gestprobd UniqueID)" = 'UniqueID: 650' ]
  if [ -e "$PROGRAMA" ] || [ -e "$BASE" ] || [ -e "$DAEMONS/$BD.plist" ]; then falhar 'A recusa deixou alguma coisa.'; fi
  sudo dscl . -delete /Users/_gestprobd
  passo 'Recusa usar a conta de uma pessoa, e não deixa nada'

  # A primeira instalação morre a meio de criar a base. Repetir chega.
  instalar & local instalador=$! a_meio=
  for _ in $(seq 3000); do
    if sudo test -d "$BASE/novo/dados"; then a_meio=1; break; fi
    kill -0 $instalador 2>/dev/null || break
    sleep 0.05
  done
  [ -n "$a_meio" ] || falhar 'Não se apanhou a instalação a meio.'
  sudo pkill -9 -f 'gestpro-instalacao.sh instalar' || true
  sudo pkill -9 -U _gestprobd || true
  if wait $instalador; then falhar 'A instalação interrompida passou por boa.'; fi
  sudo test -e "$BASE/novo/senha" || falhar 'O corte chegou tarde.'
  if sudo test -e "$BASE/versao.txt" || sudo test -e "$BASE/dados"; then falhar 'O corte chegou tarde.'; fi
  instalar
  if sudo test -e "$BASE/novo"; then falhar 'Ficaram os restos.'; fi
  passo 'Servidor instalado sem rede, depois de uma primeira tentativa interrompida'

  local conta alvo s
  while read -r s conta <&3; do
    [ -n "$(corre "$s")" ]
    [ "$(ps -o user= -p "$(corre "$s")" | tr -d ' ')" = "$conta" ]
    [ "$(plutil -extract RunAtLoad raw "$DAEMONS/$s.plist")" = true ]
    [ "$(stat -f '%Su:%Sg %Lp' "$DAEMONS/$s.plist")" = 'root:wheel 644' ]
    [ "$(dscl . -read "/Users/$conta" IsHidden | awk '{print $NF}')" = 1 ]
    [ "$(dscl . -read "/Users/$conta" UserShell)" = 'UserShell: /usr/bin/false' ]
    [ "$(id -u "$conta")" -ge 450 ]
    [ "$(id -u "$conta")" -lt 500 ]
  done 3<<L
$SERVIDOR _gestpro
$BD _gestprobd
L
  [ "$(plutil -extract ExitTimeOut raw "$DAEMONS/$SERVIDOR.plist")" = 30 ]
  [ "$(sudo lsof -nP -a -p "$(postmaster)" -iTCP -sTCP:LISTEN -Fn | sed -n 's/^n//p')" = 127.0.0.1:28432 ]
  passo 'Dois serviços com conta própria, escondida e sem shell, e arranque automático; base só local'

  if sudo -u _gestpro curl -fsS --max-time 5 -o /dev/null https://github.com 2>/dev/null; then falhar 'O servidor tem rede.'; fi
  sudo sysadminctl -addUser gestprova -password "Pv1!$RANDOM$RANDOM" 2>/dev/null
  # Cada conta lê o que pode: o que falha a seguir é por permissões.
  for conta in gestprova _gestpro _gestprobd; do sudo -u $conta cat "$PROGRAMA/versao.txt" >/dev/null; done
  sudo -u gestprova touch /Users/Shared/prova
  sudo -u _gestprobd cat "$BASE/dados/PG_VERSION" >/dev/null
  sudo -u _gestpro cat "$SISTEMA/GestPro/servidor.properties" >/dev/null
  while read -r conta alvo <&3; do
    sudo test -f "$SISTEMA/$alvo" || falhar "Não existe: $alvo"
    if sudo -u "$conta" cat "$SISTEMA/$alvo" >/dev/null 2>&1; then falhar "A conta $conta lê $alvo"; fi
  done 3<<'L'
gestprova GestPro Base de Dados/administrador-da-base.txt
gestprova GestPro Base de Dados/servidor.properties
gestprova GestPro Base de Dados/dados/PG_VERSION
gestprova GestPro/servidor.properties
gestprova GestPro/dados/chave-instalacao.pem
_gestpro GestPro Base de Dados/administrador-da-base.txt
_gestpro GestPro Base de Dados/servidor.properties
_gestpro GestPro Base de Dados/dados/PG_VERSION
_gestprobd GestPro Base de Dados/administrador-da-base.txt
_gestprobd GestPro Base de Dados/servidor.properties
_gestprobd GestPro/servidor.properties
_gestprobd GestPro/dados/chave-instalacao.pem
L
  for conta in gestprova _gestpro _gestprobd; do
    if sudo -u $conta touch "$PROGRAMA/java/bin/x" 2>/dev/null; then falhar "A conta $conta altera o programa."; fi
  done
  local alteraveis
  alteraveis=$(sudo find "$SISTEMA/GestPro Servidor" "$SISTEMA/GestPro/programa" '/Applications/GestPro Servidor' ! -type l \( ! -user root -o -perm +022 \))
  [ -z "$alteraveis" ] || falhar "Outras contas alteram: $alteraveis"
  # O newsyslog, de root, muda nomes e donos nesta pasta: o servidor não pode pôr nela uma ligação para outro ficheiro.
  sudo -u _gestpro touch /Library/Logs/GestPro/servidor/prova
  sudo -u _gestpro rm /Library/Logs/GestPro/servidor/prova
  if sudo -u _gestpro ln -s /etc/hosts /Library/Logs/GestPro/arranque.log.0 2>/dev/null; then falhar 'O servidor cria ligações na pasta que o newsyslog roda.'; fi
  if sudo -u _gestpro mv /Library/Logs/GestPro/arranque.log /Library/Logs/GestPro/servidor/ 2>/dev/null; then falhar 'O servidor tira o ficheiro que o newsyslog roda.'; fi
  [ "$(stat -f '%Su:%Sg' /Applications)" = root:admin ]
  passo 'Outras contas não lêem as palavras-passe nem os dados, nem alteram o programa'

  impressao=$(acesso 'Impressão digital')
  [[ $impressao =~ ^[0-9a-f]{64}$ ]] || falhar "Impressão digital inesperada: $impressao"
  api primeira "$impressao" "$(acesso 'Código de arranque')" "$estado"
  abre '/Applications/GestPro Servidor/GestPro Servidor.app'
  passo 'Factura e PDF, e a janela do Servidor abre'

  # Como num arranque do computador em que a base demora: o servidor falha e tem de voltar sozinho.
  tirar $SERVIDOR
  tirar $BD
  por $SERVIDOR
  sleep 15
  if [ -n "$(corre $BD)" ]; then falhar 'A base arrancou com o servidor: a prova não vale.'; fi
  if [ -n "$(sudo lsof -nP -t -iTCP:8443 -sTCP:LISTEN)" ]; then falhar 'O servidor respondeu sem a base.'; fi
  por $BD
  depois
  passo 'Depois de reiniciar os dois serviços, com a base atrasada'

  local antes
  antes=$(postmaster)
  sudo kill -9 "$antes"
  for _ in $(seq 60); do if [ "$(postmaster 2>/dev/null || true)" != "$antes" ]; then break; fi; sleep 1; done
  [ "$(postmaster)" != "$antes" ]
  depois
  antes=$(corre $SERVIDOR)
  sudo kill -9 "$antes"
  for _ in $(seq 60); do if [ -n "$(corre $SERVIDOR)" ] && [ "$(corre $SERVIDOR)" != "$antes" ]; then break; fi; sleep 1; done
  [ "$(corre $SERVIDOR)" != "$antes" ]
  depois
  passo 'A base e o servidor voltam sozinhos depois de mortos'

  tirar $SERVIDOR
  tirar $BD
  ocupar_porto "$(porto_da_base)"
  por $BD
  por $SERVIDOR
  sleep 15
  # Só esta parte da prova ocupa o porto. O PostgreSQL di-lo nos registos do dia, porque os abre antes.
  sudo bash -c "cat '$BASE'/dados/log/postgresql-*.log" | tee "$temp/base.txt" >/dev/null
  grep -q 'could not bind IPv4 address "127.0.0.1": Address already in use' "$temp/base.txt"
  libertar_porto
  depois
  passo 'Voltam sozinhos quando o porto da base fica livre'

  # Um registo cheio: roda ao arrancar, e o launchd não fica agarrado ao antigo.
  tirar $SERVIDOR
  sudo bash -c 'head -c 11000000 /dev/zero | tr "\0" x >>/Library/Logs/GestPro/servidor/servidor.log; echo >>/Library/Logs/GestPro/servidor/servidor.log'
  servico arrancar
  depois
  sudo bash -c 'ls /Library/Logs/GestPro/servidor/servidor.log.*.gz' >/dev/null
  [ "$(sudo stat -f %z /Library/Logs/GestPro/servidor/servidor.log)" -lt 10000000 ]
  # O outro roda-o o newsyslog, com a configuração do sistema.
  local arranque=/Library/Logs/GestPro/arranque.log
  tirar $SERVIDOR
  sudo bash -c "head -c 2000000 /dev/zero | tr '\0' y >>$arranque"
  if sudo test -e $arranque.0; then falhar 'Já tinha rodado: a prova não vale.'; fi
  sudo newsyslog
  [ "$(sudo stat -f %z $arranque.0)" -ge 2000000 ]
  [ "$(sudo stat -f %z $arranque)" -lt 1000 ]
  [ "$(sudo stat -f '%Su:%Sg %Lp' $arranque)" = '_gestpro:_gestpro 640' ]
  servico arrancar
  sudo kill -QUIT "$(corre $SERVIDOR)" # a JVM escreve os fios na saída do processo
  sleep 3
  sudo grep -q 'Full thread dump' $arranque
  depois
  passo 'Os registos rodam'

  instalar
  [ "$(acesso 'Impressão digital')" = "$impressao" ]
  depois
  passo 'Reinstalado por cima, com os serviços a correr'

  # Um programa da pessoa deixa um perfil de Kerberos que manda carregar uma biblioteca dele. Root não a carrega.
  local carregada=$temp/carregada.txt perfil=$HOME/Library/Preferences/edu.mit.Kerberos
  cat >"$temp/intrusa.c" <<'C'
#include <stdio.h>
#include <unistd.h>
__attribute__((constructor)) static void entrou(void) {
  FILE *f = fopen(ONDE, "a");
  if (f) { fprintf(f, "%d\n", (int)geteuid()); fclose(f); }
}
C
  clang -dynamiclib -DONDE="\"$carregada\"" -o "$temp/intrusa.dylib" "$temp/intrusa.c"
  [ ! -e "$perfil" ]
  echo "module $temp/intrusa.dylib:intrusa" >"$perfil"
  "$PROGRAMA/pgsql/bin/pg_isready" -q -h 127.0.0.1 -p "$(porto_da_base)" || true
  [ -s "$carregada" ] || falhar 'A biblioteca não se carrega nem sem defesa: a prova não vale.'
  rm "$carregada"
  # Com a pasta pessoal à vista: é o que o sudo do macOS faz.
  sudo HOME="$HOME" bash "$PROGRAMA/instalacao/gestpro-instalacao.sh" instalar
  instalar
  rm "$perfil"
  if [ -e "$carregada" ]; then falhar "Uma biblioteca da pessoa foi carregada com a conta $(sort -u "$carregada" | tr '\n' ' ')."; fi
  # O PostgreSQL desta prova não pede Kerberos: a pasta pessoal, que é a defesa principal, vê-se à parte.
  [ "$(bash -c '. "$1"; echo "$HOME"' - "$PROGRAMA/instalacao/comum.sh")" = /var/root ]
  passo 'Root não carrega código da pasta pessoal de quem instala'

  # Como se viessem de uma versão mais recente, ou ilegível: recusa-se antes de tocar em nada.
  local mau esperada
  for mau in 99.0.0 ''; do
    echo "$mau" | sudo tee "$BASE/versao.txt" >/dev/null
    antes=$(corre $SERVIDOR)
    esperada=$ilegivel
    if [ -n "$mau" ]; then esperada=${mais_recente//%s/$mau}; fi
    recusa "$esperada" instalar
    recusa "$esperada" instalacao instalar
    [ "$(corre $SERVIDOR)" = "$antes" ]
    depois
  done
  sudo cp "$PROGRAMA/versao.txt" "$BASE/versao.txt"
  passo 'Dados de uma versão mais recente ou ilegível recusados, sem parar o que corre'

  tirar $SERVIDOR
  tirar $BD
  sudo mv "$BASE/dados" "$BASE/fora"
  recusa "Faltam os dados do GestPro em «$BASE/dados». Se estão noutro disco, ligue-o e repita. Não se cria uma base vazia por cima." instalar
  if sudo test -e "$BASE/dados"; then falhar 'Criou uma base vazia no lugar dos dados.'; fi
  sudo mv "$BASE/fora" "$BASE/dados"
  instalar
  depois
  passo 'Dados em falta: não cria uma base vazia'

  # Interrompida antes de registar a versão, com restos, e o porto da base entretanto ocupado.
  tirar $SERVIDOR
  tirar $BD
  sudo rm "$BASE/versao.txt"
  sudo mkdir "$BASE/novo"
  ocupar_porto 28432
  instalar
  libertar_porto
  if sudo test -e "$BASE/novo" || [ "$(porto_da_base)" = 28432 ]; then falhar 'Ficaram os restos, ou não mudou de porto.'; fi
  depois
  passo 'Instalação interrompida completada, noutro porto, com os mesmos dados'

  instalacao remover
  for s in $SERVIDOR $BD; do
    if sudo launchctl print "system/$s" >/dev/null 2>&1 || [ -e "$DAEMONS/$s.plist" ]; then falhar "Ficou $s."; fi
  done
  for s in "$SISTEMA/GestPro Servidor" "$SISTEMA/GestPro/programa" '/Applications/GestPro Servidor' /etc/newsyslog.d/$SERVIDOR.conf; do
    if [ -e "$s" ]; then falhar "Ficou $s."; fi
  done
  if pkgutil --pkg-info $SERVIDOR >/dev/null 2>&1; then falhar 'Ficou o recibo do pacote.'; fi
  sudo test -f "$BASE/dados/PG_VERSION"
  sudo test -f "$SISTEMA/GestPro/dados/chave-instalacao.pem"
  passo 'Removido, com os dados no sítio'

  instalar
  depois
  passo 'Voltou a instalar-se, com os mesmos dados'

  # Uma actualização verdadeira, que morre com os programas novos no sítio e os dados ainda por actualizar.
  instalar "$temp/novo.pkg" & instalador=$!
  a_meio=
  for _ in $(seq 6000); do
    if sudo pkill -9 -f 'gestpro-instalacao.sh instalar'; then a_meio=1; break; fi
    kill -0 $instalador 2>/dev/null || break
    sleep 0.05
  done
  [ -n "$a_meio" ] || falhar 'Não se apanhou a actualização a meio.'
  if wait $instalador; then falhar 'A actualização interrompida passou por boa.'; fi
  [ "$(cat "$PROGRAMA/versao.txt")" = 99.1.0 ]
  [ "$(sudo cat "$BASE/versao.txt")" = "$versao" ]
  passo 'Actualização interrompida depois de trocar os programas'

  instalar "$temp/novo.pkg"
  depois
  [ "$(sudo cat "$BASE/versao.txt")" = 99.1.0 ]
  [ "$(cat "$PROGRAMA/versao.txt")" = 99.1.0 ]
  local copias
  copias=$(sudo find "$BASE/copias-de-actualizacao" -name '*.dump')
  [ "$(wc -l <<<"$copias" | tr -d ' ')" = 1 ]
  sudo "$PROGRAMA/pgsql/bin/pg_restore" --list "$copias" | tee "$temp/copia.txt" >/dev/null
  grep -q 'TABLE DATA public fatura ' "$temp/copia.txt"
  if sudo -u gestprova cat "$copias" >/dev/null 2>&1; then falhar 'Outra conta lê a cópia.'; fi
  antes=$(corre $SERVIDOR)
  recusa "${mais_recente//%s/99.1.0}" instalar
  [ "$(cat "$PROGRAMA/versao.txt")" = 99.1.0 ]
  [ "$(corre $SERVIDOR)" = "$antes" ]
  depois
  passo 'Repetida, actualiza com cópia dos dados, e o pacote antigo recusado sem parar o que corre'
}

"$parte"
