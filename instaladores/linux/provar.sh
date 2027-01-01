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
TRINCO=/run/gestpro-instalacao.lock
estado=$RUNNER_TEMP/estado-$versao.json

# Nada aqui pergunta nada: uma entrada que ninguém fecha deixava a prova à espera.
exec </dev/null
ultimo='o princípio'
passo() { ultimo=$1; echo "✓ $1 ($SECONDS s)"; }
# limite <segundos> <comando...>
limite() {
  local saida=0
  timeout -k 10 "$@" || saida=$?
  case $saida in 124 | 137) echo "PASSOU O LIMITE de $1 s, no passo a seguir a «$ultimo»: ${*:2}" | cut -c1-400 >&2 ;; esac
  return $saida
}
em() { limite 600 docker exec -i "$maquina" "$@"; }
sh_em() { limite 600 docker exec -i "$maquina" bash -euo pipefail -c "$1"; }
# Na rede da máquina, que só tem o localhost.
api() {
  limite 400 docker run --rm --label "gestpro-prova=$maquina" --network "container:$maquina" -e CI=true -e RUNNER_TEMP=/temp -v "$RUNNER_TEMP:/temp" -v "$aqui:/instaladores:ro" \
    node:24-slim node /instaladores/provar.mjs "$@"
}
sobre_o_estado() { api "$1" "$impressao" "/temp/estado-$versao.json" "${@:2}"; }
# termina_com <saída> <texto esperado> <comando...>
termina_com() {
  local saida=0
  "${@:3}" >"$RUNNER_TEMP/dito-$versao.txt" 2>&1 || saida=$?
  if [ "$saida" != "$1" ] || ! grep -qF -- "$2" "$RUNNER_TEMP/dito-$versao.txt"; then
    cat "$RUNNER_TEMP/dito-$versao.txt" >&2
    echo "Saiu com $saida, e esperava-se $1 e «$2»." >&2
    return 1
  fi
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
# O servidor parado mostra que quem o mandou parar já tem o trinco. Não se pergunta pelo trinco: tirava-se a quem o ia pedir.
sem_servidor() { sh_em 'for _ in $(seq 150); do if [ "$(systemctl is-active gestpro-servidor)" = inactive ]; then exit 0; fi; sleep 0.2; done; echo "O servidor não parou." >&2; exit 1'; }
prender_o_trinco() {
  docker exec -d "$maquina" flock $TRINCO sh -c 'touch /run/preso; sleep 300'
  sh_em 'for _ in $(seq 100); do if [ -e /run/preso ]; then rm /run/preso; exit 0; fi; sleep 0.1; done; exit 1'
}
# Uma pen com o seu próprio disco, montada como o /etc/fstab a montaria.
por_pen() { em mount -o loop /var/tmp/pen.img /mnt/pen; }
ocupar_porto() {
  docker run -d --rm --name "$maquina-ocupa" --network "container:$maquina" node:24-slim \
    node -e 'require("net").createServer().listen(28432, "127.0.0.1"); setTimeout(() => process.exit(), 120000)' >/dev/null
  sleep 2
}
limpar() {
  # Matar o cliente do Docker deixa o contentor dele a correr.
  local id
  for id in $(docker ps -aq --filter "label=gestpro-prova=$maquina"); do docker rm -f "$id" >/dev/null 2>&1 || true; done
  docker rm -f "$maquina" "$ecra" "$maquina-ocupa" >/dev/null 2>&1 || true
  docker volume rm "$ecra" >/dev/null 2>&1 || true
}
fim() {
  codigo=$?
  [ "$codigo" = 0 ] || echo "Falhou no passo a seguir a «$ultimo» ($SECONDS s)." >&2
  [ "$codigo" = 0 ] || sh_em "journalctl -u gestpro-servidor -u gestpro-base-dados --no-pager | tail -60; tail -40 $BASE/dados/log/* || true" || true
  limpar
  exit "$codigo"
}
trap fim EXIT
trap 'exit 143' INT TERM HUP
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

# Daqui em diante, cada «depois» confere também que o servidor continua a ver o destino.
# Uma que está na cópia.
primeira_factura() { sed -n 's/.*"facturas":\[{"id":"\([^"]*\)".*/\1/p' "$estado"; }
copias() {
  local pen='/mnt/pen/Cópias de segurança' copia series dito
  # Num Ubuntu a sério é assim; num contentor, o systemd não o faz, e o serviço nunca via o que se monta depois de ele arrancar.
  sh_em 'mount --make-rshared /; truncate -s 200M /var/tmp/pen.img; mkfs.ext4 -q /var/tmp/pen.img; mkdir /mnt/pen'
  por_pen

  termina_com 1 'não chega a «/home/ana/copias»' em $SCRIPT destino /home/ana/copias
  termina_com 1 'não pode ter aspas' em $SCRIPT destino '/srv/#{1+1}'
  em test ! -e '/srv/#{1+1}'
  sh_em 'mkdir -p /srv/alheia /srv/fechada/copias /srv/de-outra; echo x >/srv/alheia/carta.txt; chmod 700 /srv/fechada; echo outra >/srv/de-outra/gestpro-destino.txt; chown -R gestpro-servidor: /srv/de-outra'
  termina_com 10 'já tem outras coisas' em $SCRIPT destino /srv/alheia
  termina_com 10 'entrar em «/srv/fechada»' em $SCRIPT destino /srv/fechada/copias
  termina_com 10 'outra Instalação' em $SCRIPT destino /srv/de-outra
  sh_em "[ \"\$(stat -c '%U %a' /srv/alheia /srv/fechada | tr '\n' ' ')\" = 'root 755 root 700 ' ]
    if grep -q GESTPRO_COPIAS $BASE/servidor.properties /etc/gestpro/servidor.properties; then exit 1; fi"
  depois
  passo 'Destinos que não servem recusados, sem mudar permissões nem configuração'

  termina_com 0 'no mesmo disco dos dados' em $SCRIPT destino '/srv/Cópias 100% nossas'
  sobre_o_estado destino '/srv/Cópias 100% nossas'
  termina_com 0 'As cópias de segurança vão para' em $SCRIPT destino "$pen"
  if grep -q AVISO "$RUNNER_TEMP/dito-$versao.txt"; then cat "$RUNNER_TEMP/dito-$versao.txt" >&2; exit 1; fi
  sobre_o_estado destino "$pen"
  sh_em "grep -qxF 'GESTPRO_COPIAS=/mnt/pen/C\\u00f3pias de seguran\\u00e7a' $BASE/servidor.properties; cmp $BASE/servidor.properties /etc/gestpro/servidor.properties
    [ \"\$(stat -c '%U %a' '$pen')\" = 'gestpro-servidor 700' ]"
  em umount /mnt/pen
  sobre_o_estado sem-pen
  por_pen
  depois
  passo 'Destino numa pasta e numa pen, com espaços e acentos, e a pen sai e volta'

  # Uma pasta já usada, onde a ferramenta escreve e o serviço só lê: o ficheiro que lá está não prova nada.
  series=$(em sha256sum "$pen/registo-series.json")
  sh_em "mkdir -p /etc/systemd/system/gestpro-servidor.service.d; printf '[Service]\nReadOnlyPaths=/mnt/pen\n' >/etc/systemd/system/gestpro-servidor.service.d/zz-prova.conf"
  termina_com 0 'o serviço ainda não escreveu' em $SCRIPT destino "$pen"
  sh_em 'journalctl -u gestpro-servidor --no-pager | grep "não se copiou para o destino: DESTINO_INACESSIVEL" >/dev/null
    rm /etc/systemd/system/gestpro-servidor.service.d/zz-prova.conf; systemctl daemon-reload'
  termina_com 0 'As cópias de segurança vão para' em $SCRIPT destino "$pen"
  if grep -q AVISO "$RUNNER_TEMP/dito-$versao.txt"; then cat "$RUNNER_TEMP/dito-$versao.txt" >&2; exit 1; fi
  [ "$(em sha256sum "$pen/registo-series.json")" = "$series" ]
  depois
  passo 'Numa pasta já usada, avisa se o serviço não escreve lá e cala-se se escreve, sem mudar o registo das séries'

  sobre_o_estado copiar
  copia=$pen/$(sed -n 's/.*"copia":{"nome":"\([^"]*\)".*/\1/p' "$estado")
  depois
  sh_em "cp -a '$copia' '$pen/estragada'; echo x >>'$pen/estragada/base.cms'"
  termina_com 3 'Escolha outra cópia' em $SCRIPT repor "$pen/estragada"
  em chmod 000 "$pen/estragada/base.cms"
  em chown root: "$pen/estragada/base.cms"
  termina_com 1 'não consegue ler' em $SCRIPT repor "$pen/estragada"
  em rm "$pen/estragada/base.cms"
  termina_com 3 'está incompleta' em $SCRIPT repor "$pen/estragada"
  depois
  passo 'Cópia feita e provada; uma estragada recusa-se e o servidor volta com os mesmos dados'

  series=$(sh_em 'cd /var/lib/gestpro/dados/series; sha256sum *; stat -c "%n %U %a" *')
  termina_com 0 'gestpro_antes_' em $SCRIPT repor "$copia"
  [ "$(sh_em 'cd /var/lib/gestpro/dados/series; sha256sum *; stat -c "%n %U %a" *')" = "$series" ]
  # O que havia antes de repor volta-se a pôr, com o mesmo comando.
  dito=$(em ls /var/lib/gestpro/dados/salvaguardas)
  [ "$(wc -w <<<"$dito")" -eq 1 ]
  grep -qF "repor '/var/lib/gestpro/dados/salvaguardas/$dito'" "$RUNNER_TEMP/dito-$versao.txt" # e di-lo
  termina_com 0 'outra vez a responder' em $SCRIPT repor "/var/lib/gestpro/dados/salvaguardas/$dito" --sem-salvaguarda
  sobre_o_estado salvaguarda
  passo 'A salvaguarda repõe-se, e volta tudo o que havia'
  termina_com 0 'gestpro_antes_' em $SCRIPT repor "$copia"
  # O que se diz para apagar o que ficou é mesmo assim que se apaga.
  sed -n 's/^  sudo //p' "$RUNNER_TEMP/dito-$versao.txt" >"$RUNNER_TEMP/restos-$versao.txt"
  [ "$(wc -l <"$RUNNER_TEMP/restos-$versao.txt")" -eq 4 ] # três bases e as salvaguardas
  em bash -e <"$RUNNER_TEMP/restos-$versao.txt" >/dev/null
  sh_em "if test -e /var/lib/gestpro/dados/salvaguardas; then exit 1; fi"
  # Um PDF que não cabe na memória pára a ferramenta depois da troca.
  dito=/var/lib/gestpro/dados/faturas/$(primeira_factura).pdf
  em truncate -c -s 3G "$dito"
  termina_com 8 'parou antes de acabar os documentos' em $SCRIPT repor "$copia" --sem-salvaguarda
  grep -qF 'já está no lugar. Faltam os documentos.' "$RUNNER_TEMP/dito-$versao.txt"
  em rm "$dito"
  termina_com 0 'outra vez a responder' em $SCRIPT repor "$copia" --so-documentos
  em test -s "$dito"
  # Com as séries por decidir, o serviço não escreve num destino novo, e é normal.
  termina_com 0 'só escreve depois de o administrador decidir as séries' em $SCRIPT destino /srv/depois-de-repor
  termina_com 0 'As cópias de segurança vão para' em $SCRIPT destino "$pen"
  sobre_o_estado reposta
  passo 'Cópia reposta: os dados voltaram, as séries não se tocaram e nada se emitiu até se decidir'

  # Como noutro computador: sem a chave desta máquina, só o Código de recuperação a abre.
  em rm /var/lib/gestpro/dados/copias/chave-local.pem
  # Sem terminal, e com uma entrada que ninguém fecha: tem de acabar, e não ficar à espera do Código.
  termina_com 5 'Código de recuperação que valia' em $SCRIPT repor "$copia" < <(exec sleep 90 >/dev/null 2>&1)
  dito=$(sed -n 's/.*"codigoRecuperacao":"\([^"]*\)".*/\1/p' "$estado")
  termina_com 0 'O Código de recuperação que usou' em $SCRIPT repor "$copia" --sem-salvaguarda <<<"$dito"
  sobre_o_estado reposta
  passo 'Cópia reposta com o Código de recuperação, dado na entrada'

  # Dois ao mesmo tempo: o primeiro acaba bem, e o segundo não mexe em nada.
  local primeiro ocupado='Já há outra instalação, mudança de destino ou reposição'
  em $SCRIPT repor "$copia" <<<"$dito" >"$RUNNER_TEMP/primeiro-$versao.txt" 2>&1 & primeiro=$!
  sem_servidor
  termina_com 1 "$ocupado" em $SCRIPT repor "$copia"
  if em systemctl is-active --quiet gestpro-servidor; then echo 'O segundo arrancou o servidor, ou o primeiro já tinha acabado.' >&2; return 1; fi
  wait $primeiro || { cat "$RUNNER_TEMP/primeiro-$versao.txt" >&2; return 1; }
  grep -q 'outra vez a responder' "$RUNNER_TEMP/primeiro-$versao.txt"
  sobre_o_estado reposta
  # Se o primeiro morrer, o trinco solta-se.
  em $SCRIPT repor "$copia" <<<"$dito" >/dev/null 2>&1 & primeiro=$!
  sem_servidor
  sleep 5
  sh_em "pkill -9 -f '[g]estpro-instalacao.sh repor'; pkill -9 -f '[s]ervidor.jar repor' || true"
  if wait $primeiro; then echo 'Acabou antes de a matarem.' >&2; return 1; fi
  sh_em "flock -w 10 $TRINCO true"
  termina_com 0 'outra vez a responder' em $SCRIPT repor "$copia" <<<"$dito"
  sobre_o_estado reposta
  # Os outros recusam pela mesma razão, com o servidor sempre a correr.
  series=$(em systemctl show -p MainPID --value gestpro-servidor)
  prender_o_trinco
  termina_com 1 "$ocupado" em $SCRIPT destino /srv/outra
  termina_com 1 "$ocupado" em $SCRIPT instalar
  termina_com 1 "$ocupado" em '/media/GestPro Servidor/instalar.sh'
  em pkill -f 'sleep 300'
  em test ! -e /srv/outra
  [ "$(em systemctl show -p MainPID --value gestpro-servidor)" = "$series" ]
  depois
  passo 'Duas reposições ao mesmo tempo: a segunda recusa sem mexer em nada, e se a primeira morrer pode repetir-se'
}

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

  # Quem tranca o trinco impede as instalações. Um que já exista aberto fecha-se.
  sh_em "[ \"\$(stat -c '%U %a' $TRINCO /run | tr '\n' ' ')\" = 'root 600 root 755 ' ]
    if runuser -u outra -- flock -n $TRINCO true 2>/dev/null; then exit 1; fi
    chmod 644 $TRINCO; runuser -u outra -- flock -n $TRINCO true; $SCRIPT parar
    if runuser -u outra -- flock -n $TRINCO true 2>/dev/null; then exit 1; fi
    rm $TRINCO; (umask 000; $SCRIPT parar); [ \"\$(stat -c '%U %a' $TRINCO)\" = 'root 600' ]; $SCRIPT instalar >/dev/null"
  passo 'Outra conta não consegue trancar o trinco das instalações'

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

  copias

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
    sed -i "s/$(dpkg-deb -f antigo.deb Version)/99.1.0/g" novo/DEBIAN/preinst; dpkg-deb -Znone -b novo novo.deb >/dev/null'
  # Com outra operação a decorrer, o pacote recusa e fica tudo como estava, também para o dpkg.
  antes=$(em systemctl show -p MainPID --value gestpro-servidor)
  prender_o_trinco
  termina_com 1 'Já há outra instalação, mudança de destino ou reposição' em dpkg -i /var/tmp/novo.deb
  sh_em '[ "$(dpkg-query -W -f "\${db:Status-Status} \${Version}" gest-pro-servidor)" = "installed $(dpkg-deb -f /var/tmp/antigo.deb Version)" ]'
  [ "$(em systemctl show -p MainPID --value gestpro-servidor)" = "$antes" ]
  termina_com 1 'já foram trocados' em $SCRIPT instalar 2
  em pkill -f 'sleep 300'
  # Alguém apanha o trinco entre o «parar» e o «instalar» do pacote: espera-se por ele.
  docker exec -d "$maquina" sh -c "while systemctl is-active -q gestpro-servidor; do sleep 0.1; done; exec flock $TRINCO sh -c 'touch /run/apanhou; sleep 20'"
  termina_com 0 'espera-se que acabe' em dpkg -i /var/tmp/novo.deb
  em test -e /run/apanhou
  sh_em '[ "$(dpkg-query -W -f "\${db:Status-Status} \${Version}" gest-pro-servidor)" = "installed 99.1.0" ]'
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
