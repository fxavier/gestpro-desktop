#!/usr/bin/env bash
# Prova dos pacotes de Ubuntu em máquinas limpas, com systemd e sem rede: contentores Docker, por isso não toca neste sistema.
#   CI=true RUNNER_TEMP=<pasta com a chave de provar.mjs> provar.sh <24.04|26.04> <pasta do Servidor> <pasta do Posto> [servidor|posto]
# Sem a última palavra, corre as duas partes ao mesmo tempo.
set -euo pipefail
versao=$1 servidor=$(cd "$2" && pwd) posto=$(cd "$3" && pwd)
aqui=$(cd "$(dirname "$0")/.." && pwd)
parte=${4:-}
if [ -z "$parte" ]; then
  "$0" "$1" "$2" "$3" servidor & a=$!
  "$0" "$1" "$2" "$3" posto & b=$!
  codigo=0
  wait $a || codigo=1
  wait $b || codigo=1
  exit $codigo
fi
maquina=gestpro-prova-$parte-$versao ecra=gestpro-ecra-$parte-$versao
imagem=gestpro-limpo:$versao
BASE=/var/lib/gestpro-bd
SCRIPT=/usr/lib/gestpro-servidor/pacote/instalacao/gestpro-instalacao.sh
estado=$RUNNER_TEMP/estado-$versao.json

passo() { echo "✓ $1 ($SECONDS s)"; }
em() { docker exec -i "$maquina" "$@"; }
sh_em() { docker exec -i "$maquina" bash -euo pipefail -c "$1"; }
# Na rede da máquina, que só tem o localhost.
api() {
  docker run --rm --network "container:$maquina" -e CI=true -e RUNNER_TEMP=/temp -v "$RUNNER_TEMP:/temp" -v "$aqui:/instaladores:ro" \
    node:24-slim node /instaladores/provar.mjs "$@"
}
depois() { api depois "$impressao" "/temp/estado-$versao.json"; }
acesso() { em $SCRIPT acesso | sed -n "s/^  $1: *//p"; }
ligar() {
  docker run -d --name "$maquina" --privileged --stop-signal SIGRTMIN+3 --cgroupns=private --network none --tmpfs /run --tmpfs /run/lock \
    -v "$servidor:/media/GestPro Servidor:ro" -v "$posto:/media/GestPro Posto:ro" -v "$ecra:/ecra" "$imagem" /sbin/init >/dev/null
  arrancado
}
arrancado() {
  for _ in $(seq 60); do case "$(em systemctl is-system-running 2>/dev/null || true)" in running | degraded) return ;; esac; sleep 1; done
  echo 'O sistema não arrancou.' >&2
  return 1
}
ocupar_porto() {
  docker run -d --rm --name "$maquina-ocupa" --network "container:$maquina" node:24-slim \
    node -e 'require("net").createServer().listen(28432, "127.0.0.1"); setTimeout(() => process.exit(), 120000)' >/dev/null
  sleep 2
}
limpar() { docker rm -f "$maquina" "$ecra" "$maquina-ocupa" >/dev/null 2>&1 || true; docker volume rm "$ecra" >/dev/null 2>&1 || true; }
fim() {
  codigo=$?
  [ "$codigo" = 0 ] || sh_em "journalctl -u gestpro-servidor -u gestpro-base-dados --no-pager | tail -60; tail -40 $BASE/dados/log/* || true" || true
  limpar
  exit "$codigo"
}
trap fim EXIT
limpar
rm -f "$estado"

# Só o que qualquer Ubuntu instalado tem.
docker build -q -t "$imagem" - >/dev/null <<D
FROM ubuntu:$versao
RUN apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -yqq --no-install-recommends systemd systemd-sysv sudo >/dev/null && rm -rf /var/lib/apt/lists/*
D
docker build -q -t gestpro-ecra - >/dev/null <<'D'
FROM ubuntu:24.04
RUN apt-get update -qq && apt-get install -yqq --no-install-recommends xvfb xdotool >/dev/null
CMD ["Xvfb", ":9", "-ac", "-screen", "0", "1280x800x24"]
D
docker volume create "$ecra" >/dev/null
ligar
if em bash -c 'exec 3<>/dev/tcp/1.1.1.1/443' 2>/dev/null; then echo 'A máquina tem rede.' >&2; exit 1; fi

servidor() {
  # Como se uma instalação anterior tivesse parado a meio de criar a base.
  sh_em "mkdir -p $BASE/novo/dados && echo x >$BASE/novo/senha"
  # Um corte de energia com os ficheiros a meio de se copiarem. Repetir chega.
  docker exec -d "$maquina" '/media/GestPro Servidor/instalar.sh'
  for _ in $(seq 400); do em sh -c 'ls /usr/lib/gestpro-servidor/pacote/java/lib' >/dev/null 2>&1 && break; sleep 0.2; done
  em test -d /usr/lib/gestpro-servidor/pacote/java/lib
  docker kill "$maquina" >/dev/null
  docker start "$maquina" >/dev/null
  arrancado
  if sh_em 'dpkg-query -W -f "\${db:Status-Status}" gest-pro-servidor' 2>/dev/null | grep -qx installed; then echo 'O corte chegou tarde.' >&2; exit 1; fi
  sh_em "test -e $BASE/novo/senha"
  em '/media/GestPro Servidor/instalar.sh' | tee "$RUNNER_TEMP/primeira-$versao.txt"
  grep -Eq 'Código de arranque: [2-9A-HJ-NP-Z]{4}(-[2-9A-HJ-NP-Z]{4}){3}$' "$RUNNER_TEMP/primeira-$versao.txt"
  sh_em "if test -e $BASE/novo; then exit 1; fi"
  passo "Ubuntu $versao: Servidor instalado sem rede, depois de um corte de energia a meio da primeira tentativa"

  sh_em '
    for s in gestpro-servidor gestpro-base-dados; do [ "$(systemctl is-active $s) $(systemctl is-enabled $s)" = "active enabled" ]; done
    [ "$(stat -c %U /proc/$(systemctl show -p MainPID --value gestpro-base-dados))" = gestpro-bd ]
    [ "$(ss -ltnH "sport = :28432" | awk "{print \$4}")" = 127.0.0.1:28432 ]'
  passo 'Dois serviços com conta própria e arranque automático, base só local'

  # A mesma conta lê e escreve onde pode: o que falha a seguir é por permissões.
  sh_em "
    useradd outra; como() { runuser -u outra -- \"\$@\"; }
    como cat /usr/lib/gestpro-servidor/pacote/versao.txt >/dev/null; como touch /tmp/prova
    for f in $BASE/administrador-da-base.txt $BASE/servidor.properties $BASE/dados/PG_VERSION /etc/gestpro/servidor.properties; do
      test -f \$f
      for conta in outra gestpro-bd; do
        [ \"\$conta \$f\" != 'gestpro-bd $BASE/dados/PG_VERSION' ] || continue
        if runuser -u \$conta -- cat \$f >/dev/null 2>&1; then echo \"A conta \$conta lê \$f\" >&2; exit 1; fi
      done
    done
    if runuser -u gestpro-servidor -- cat $BASE/dados/PG_VERSION >/dev/null 2>&1; then echo 'O servidor lê os ficheiros da base.' >&2; exit 1; fi
    if como touch /usr/lib/gestpro-servidor/pacote/java/bin/x 2>/dev/null; then echo 'Outra conta altera o programa.' >&2; exit 1; fi
    [ -z \"\$(find /usr/lib/gestpro-servidor \\( ! -user root -o -perm /022 \\) ! -type l | head -1)\" ]"
  passo 'Outra conta não lê as palavras-passe nem os dados, nem altera o programa'

  impressao=$(acesso 'Impressão digital')
  [[ $impressao =~ ^[0-9a-f]{64}$ ]]
  api primeira "$impressao" "$(acesso 'Código de arranque')" "/temp/estado-$versao.json"

  docker restart -t 90 "$maquina" >/dev/null
  arrancado
  em bash /usr/lib/gestpro-servidor/pacote/instalacao/gestpro-servico.sh arrancar
  depois
  passo 'Depois de reiniciar o computador'

  docker kill "$maquina" >/dev/null
  docker start "$maquina" >/dev/null
  arrancado
  em bash /usr/lib/gestpro-servidor/pacote/instalacao/gestpro-servico.sh arrancar
  depois
  passo 'Depois de um corte de energia'

  antes=$(em systemctl show -p MainPID --value gestpro-base-dados)
  em kill -9 "$antes"
  sleep 8
  em bash /usr/lib/gestpro-servidor/pacote/instalacao/gestpro-servico.sh arrancar
  depois
  [ "$(em systemctl show -p MainPID --value gestpro-base-dados)" != "$antes" ]
  passo 'A base volta sozinha depois de o processo ser morto'

  # O porto da base ocupado durante o arranque: os dois serviços têm de voltar sozinhos.
  em systemctl stop gestpro-servidor gestpro-base-dados
  ocupar_porto
  em systemctl start gestpro-servidor || true
  sleep 12
  docker rm -f "$maquina-ocupa" >/dev/null
  sh_em 'for _ in $(seq 90); do [ -z "$(ss -ltnH "sport = :8443")" ] || exit 0; sleep 1; done; exit 1'
  depois
  passo 'Voltam sozinhos quando o porto da base fica livre'

  em '/media/GestPro Servidor/instalar.sh' >/dev/null
  [ "$(acesso 'Impressão digital')" = "$impressao" ]
  depois
  passo 'Reinstalado por cima, com os serviços a correr'

  sh_em "echo 0.0.1 >$BASE/versao.txt"
  em '/media/GestPro Servidor/instalar.sh' >/dev/null
  # Sem o -q, que fechava o tubo a meio da lista: o pg_restore morria e contava como falha.
  sh_em "set -- $BASE/copias-de-actualizacao/0.0.1-*.dump; [ \$# = 1 ]
    /usr/lib/gestpro-servidor/pacote/pgsql/bin/pg_restore --list \$1 | grep 'TABLE DATA public fatura ' >/dev/null"
  depois
  passo 'Actualização com cópia dos dados'

  for mau in 99.0.0 ''; do
    sh_em "echo '$mau' >$BASE/versao.txt"
    if recusa=$(em $SCRIPT instalar 2>&1); then echo "Aceitou dados da versão «$mau»." >&2; exit 1; fi
    grep -Eq '99\.0\.0|Contacte' <<<"$recusa"
    depois
  done
  sh_em "cp /usr/lib/gestpro-servidor/pacote/versao.txt $BASE/versao.txt"
  passo 'Dados de uma versão mais recente ou ilegível recusados'

  sh_em "systemctl stop gestpro-servidor gestpro-base-dados; mv $BASE/dados $BASE/fora"
  if recusa=$(em $SCRIPT instalar 2>&1); then echo 'Criou uma base vazia no lugar dos dados.' >&2; exit 1; fi
  grep -q 'Faltam os dados' <<<"$recusa"
  sh_em "if test -e $BASE/dados; then exit 1; fi; mv $BASE/fora $BASE/dados"
  em $SCRIPT instalar
  depois
  passo 'Dados em falta: não cria uma base vazia'

  sh_em "systemctl stop gestpro-servidor gestpro-base-dados; rm $BASE/versao.txt; mkdir $BASE/novo"
  ocupar_porto
  em $SCRIPT instalar
  docker rm -f "$maquina-ocupa" >/dev/null
  sh_em "if test -e $BASE/novo || grep -q ':28432/' $BASE/servidor.properties; then exit 1; fi"
  depois
  passo 'Instalação interrompida completada, noutro porto, com os mesmos dados'

  em apt-get purge -y gest-pro-servidor >/dev/null
  sh_em "for s in gestpro-servidor gestpro-base-dados; do if systemctl cat \$s >/dev/null 2>&1; then echo \"Ficou \$s\" >&2; exit 1; fi; done
    if test -e /usr/lib/gestpro-servidor/pacote/servidor.jar || test -e /usr/lib/gestpro; then exit 1; fi
    test -f $BASE/dados/PG_VERSION"
  passo 'Removido, mesmo com purge, com os dados no sítio'

  em '/media/GestPro Servidor/instalar.sh' >/dev/null
  depois
  passo 'Voltou a instalar-se, com os mesmos dados'

  # Uma actualização verdadeira: o mesmo pacote com outra versão. Depois, o antigo por cima dela.
  sh_em 'cp /media/GestPro\ Servidor/pacotes/GestPro*.deb /var/tmp/antigo.deb; cd /var/tmp; dpkg-deb -R antigo.deb novo
    sed -i "s/^Version:.*/Version: 99.1.0/" novo/DEBIAN/control; printf 99.1.0 >novo/usr/lib/gestpro-servidor/pacote/versao.txt
    sed -i "s/$(dpkg-deb -f antigo.deb Version)/99.1.0/g" novo/DEBIAN/preinst; dpkg-deb -Znone -b novo novo.deb >/dev/null; dpkg -i novo.deb'
  depois
  if em '/media/GestPro Servidor/instalar.sh' >"$RUNNER_TEMP/recusa-$versao.txt" 2>&1; then echo 'A pasta antiga instalou-se.' >&2; exit 1; fi
  grep -q 'já tem a versão 99.1.0' "$RUNNER_TEMP/recusa-$versao.txt"
  if em dpkg -i /var/tmp/antigo.deb >"$RUNNER_TEMP/recusa-$versao.txt" 2>&1; then echo 'O pacote antigo instalou-se.' >&2; exit 1; fi
  grep -q 'Os dados são da versão 99.1.0' "$RUNNER_TEMP/recusa-$versao.txt"
  sh_em '[ "$(dpkg-query -W -f "\${db:Status-Status} \${Version}" gest-pro-servidor)" = "installed 99.1.0" ]; systemctl is-active gestpro-servidor gestpro-base-dados >/dev/null'
  depois
  passo 'Actualização pelo pacote, e o antigo recusado sem parar o que corre'

}

# O ecrã é de outro contentor: a janela só tem as bibliotecas que o pacote traz.
posto() {
  docker run -d --name "$ecra" -v "$ecra:/tmp/.X11-unix" gestpro-ecra >/dev/null
  em '/media/GestPro Posto/instalar.sh' >/dev/null
  sh_em 'mkdir -p /tmp/.X11-unix; ln -s /ecra/X9 /tmp/.X11-unix/X9; useradd -m caixa; if ldd /usr/bin/gestpro-cliente | grep "not found"; then exit 1; fi
    systemd-run -q --unit janela -p User=caixa -E DISPLAY=:9 -E HOME=/home/caixa /usr/bin/gestpro-cliente'
  for _ in $(seq 40); do titulo=$(docker exec -e DISPLAY=:9 "$ecra" xdotool search --onlyvisible --name '^GestPro$' 2>/dev/null || true); [ -z "$titulo" ] || break; sleep 1; done
  [ -n "$titulo" ] || { sh_em 'journalctl -u janela --no-pager | tail -20'; echo 'A janela não abriu.' >&2; exit 1; }
  passo 'Posto instalado sem rede, e a janela abre'

  # O Servidor traz a mesma janela: substitui o Posto.
  em '/media/GestPro Servidor/instalar.sh' >/dev/null
  sh_em 'if dpkg -s gest-pro 2>/dev/null | grep -q "ok installed"; then exit 1; fi; test -x /usr/bin/gestpro-cliente; systemctl is-active gestpro-servidor'
  passo 'Servidor por cima de um Posto'
}

"$parte"
