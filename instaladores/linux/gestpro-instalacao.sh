#!/usr/bin/env bash
# O que o pacote do Servidor faz depois de copiar os ficheiros. Corre como root.
#   gestpro-instalacao.sh instalar [segundos à espera do trinco] | parar | remover | acesso
#   gestpro-instalacao.sh destino <pasta>
#   gestpro-instalacao.sh repor <pasta da cópia> [--sem-salvaguarda | --so-documentos]
# Repetir «instalar» completa uma instalação interrompida e nunca toca nos dados que já existem.
set -euo pipefail

PACOTE=$(cd "$(dirname "$0")/.." && pwd)
BIN=$PACOTE/pgsql/bin
SERVICO=$PACOTE/instalacao/gestpro-servico.sh
NOME=gestpro-servidor
SERVICO_BD=gestpro-base-dados
CONTA_BD=gestpro-bd
# A conta da base só entra em «dados»; as palavras-passe e as cópias são de root.
PASTA_BD=/var/lib/gestpro-bd
DADOS_BD=$PASTA_BD/dados
CONFIG=$PASTA_BD/servidor.properties
SENHA_ADMIN=$PASTA_BD/administrador-da-base.txt
VERSAO_INSTALADA=$PASTA_BD/versao.txt
# Onde o serviço pode escrever, além dos dados. Este é o original: «remover» apaga o que o systemd lê.
ESCRITA_NO_DESTINO=$PASTA_BD/destino.conf
CONTA=gestpro-servidor
DADOS=/var/lib/gestpro/dados
PORTO=8443
TRINCO=/run/gestpro-instalacao.lock

falhar() { echo "$*" >&2; exit 1; }

# Um de cada vez: dois ao mesmo tempo paravam e arrancavam o servidor um ao outro. Solta-se quando este processo e os que
# ele chamou acabarem, mesmo à força. Os serviços arranca-os o systemd, que não o herda.
# Com segundos, é o pacote que já trocou os ficheiros: recusar logo deixava tudo parado, por isso espera.
trinco() {
  # Só root o abre: quem o pudesse ler podia trancá-lo.
  (umask 077; : >>"$TRINCO")
  chmod 600 "$TRINCO"
  exec 9>"$TRINCO"
  if flock -n 9; then return; fi
  if [ -n "${1:-}" ]; then
    echo "Há outra operação a decorrer: espera-se que acabe, no máximo $1 segundos."
    if flock -w "$1" 9; then return; fi
    falhar "Os ficheiros do GestPro já foram trocados, mas a outra operação não acabou a tempo e a instalação ficou a meio: o servidor pode estar parado. Os dados não se perderam. Quando ela acabar, repita a instalação, ou corra: sudo dpkg --configure -a."
  fi
  falhar 'Já há outra instalação, mudança de destino ou reposição a decorrer neste computador. Espere que acabe e repita. Nada foi alterado.'
}

# Escreve ao lado e troca: com o disco cheio, fica o ficheiro antigo inteiro.
escrever() {
  (umask 077; cat >"$1.novo")
  sync "$1.novo"
  mv -f "$1.novo" "$1"
}
nova_senha() { od -An -N24 -tx1 /dev/urandom | tr -d ' \n'; }
da_config() { sed -n "s/^$1=//p" "$CONFIG"; }
# por_config <chave> <valor>. O servidor lê o ficheiro em ISO-8859-1, com a «\» especial: o que não é ASCII vai em \uXXXX.
por_config() {
  local valor
  valor=$(printf %s "$2" | iconv -f UTF-8 -t UTF-16BE | od -An -v -tx1 | tr -d ' \n' | fold -w 4 | while read -r u || [ -n "$u" ]; do
    case $u in
      (005c) printf '%s' "\\\\" ;;
      (00[2-6]? | 007[0-9a-e]) printf %b "\\x${u#00}" ;;
      (*) printf '\\u%s' "$u" ;;
    esac
  done) || falhar "O nome «$2» não se entende: não está em UTF-8."
  { sed "/^$1=/d" "$CONFIG"; printf '%s=%s\n' "$1" "$valor"; } | escrever "$CONFIG"
}
porto_da_base() { da_config GESTPRO_BD_URL | sed -E 's|.*:([0-9]+)/.*|\1|'; }
porto_ocupado() { [ -n "$(ss -ltnH "sport = :$1")" ]; }
porto_livre() {
  local p
  for p in $(seq 28432 28452); do porto_ocupado "$p" || { echo "$p"; return; }; done
  falhar 'Não há nenhum porto livre para a base de dados.'
}
existe() { systemctl cat "$1" >/dev/null 2>&1; }

parar_tudo() {
  if existe $NOME; then systemctl stop $NOME; fi
  if existe $SERVICO_BD; then systemctl stop $SERVICO_BD; fi
}

# Corre um programa do PostgreSQL como administrador da base. A palavra-passe não aparece na linha de comandos.
na_base() {
  local programa=$1
  shift
  PGPASSWORD=$(cat "$SENHA_ADMIN") "$BIN/$programa" -h 127.0.0.1 -p "$(porto_da_base)" -U postgres "$@"
}

# Tudo se faz ao lado e a pasta «dados» só aparece no fim: ou está completa, ou não existe.
criar_base() {
  local novo=$PASTA_BD/novo porto senha
  porto=$(porto_livre)
  senha=$(nova_senha)
  nova_senha | escrever "$SENHA_ADMIN"
  printf '%s\n' "GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:$porto/gestpro" GESTPRO_BD_UTILIZADOR=gestpro \
    "GESTPRO_BD_PALAVRA_PASSE=$senha" "GESTPRO_PORTO=$PORTO" | escrever "$CONFIG"
  install -d -m 700 -o $CONTA_BD -g $CONTA_BD "$novo"
  install -m 600 -o $CONTA_BD -g $CONTA_BD "$SENHA_ADMIN" "$novo/senha"
  (cd / && runuser -u $CONTA_BD -- "$BIN/initdb" -D "$novo/dados" -U postgres -A scram-sha-256 --pwfile="$novo/senha" \
    --encoding=UTF8 --locale-provider=builtin --builtin-locale=C.UTF-8 --locale=C --data-checksums >/dev/null)
  # Sem instruções nem pormenores nos registos: trazem valores das linhas.
  cat >>"$novo/dados/postgresql.conf" <<'CONF'

listen_addresses = '127.0.0.1'
unix_socket_directories = ''
logging_collector = on
log_filename = 'postgresql-%a.log'
log_truncate_on_rotation = on
log_rotation_age = 1d
log_min_error_statement = panic
log_error_verbosity = terse
CONF
  sync -f "$novo/dados"
  mv "$novo/dados" "$DADOS_BD"
}

registar_base() {
  if porto_ocupado "$(porto_da_base)"; then
    sed -E "/^GESTPRO_BD_URL=/s|:[0-9]+/|:$(porto_livre)/|" "$CONFIG" | escrever "$CONFIG"
  fi
  # O porto vai no serviço, por isso regista-se sempre de novo.
  sed -e "s|@BIN@|$BIN|g" -e "s|@PORTO@|$(porto_da_base)|" "$PACOTE/instalacao/$SERVICO_BD.service" >/etc/systemd/system/$SERVICO_BD.service
  install -d -m 755 /etc/systemd/system/$NOME.service.d
  # Wants e não Requires: se a base falhar à primeira e voltar, o servidor continua a tentar em vez de desistir.
  printf '[Unit]\nWants=%s.service\nAfter=%s.service\n' $SERVICO_BD $SERVICO_BD >/etc/systemd/system/$NOME.service.d/base-de-dados.conf
  if [ -e "$ESCRITA_NO_DESTINO" ]; then install -m 644 "$ESCRITA_NO_DESTINO" /etc/systemd/system/$NOME.service.d/destino.conf; fi
  systemctl daemon-reload
  systemctl enable --quiet $SERVICO_BD
  systemctl start $SERVICO_BD
}

instalar() {
  local nova anterior='' copia
  nova=$(cat "$PACOTE/versao.txt")
  [ -d /run/systemd/system ] || falhar 'O servidor GestPro precisa do systemd a correr.'
  id $CONTA_BD >/dev/null 2>&1 ||
    useradd --system --user-group --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin $CONTA_BD
  install -d -m 711 -o root -g root "$PASTA_BD"
  # Só falta numa primeira instalação que não chegou ao fim. Ilegível, não se adivinha.
  if [ -e "$VERSAO_INSTALADA" ]; then
    anterior=$(cat "$VERSAO_INSTALADA")
    [[ $anterior =~ ^[0-9]+(\.[0-9]+)+$ ]] ||
      falhar "O ficheiro «$VERSAO_INSTALADA» está estragado e não se sabe de que versão são os dados. Nada foi alterado. Contacte o suporte do GestPro."
    # As migrações só andam para a frente: um servidor antigo não conhece a base que um novo deixou.
    if dpkg --compare-versions "$nova" lt "$anterior"; then
      falhar "Os dados são da versão $anterior e este pacote é da $nova. Use a versão $anterior ou outra mais recente."
    fi
    [ -d "$DADOS_BD" ] ||
      falhar "Faltam os dados do GestPro em «$DADOS_BD». Se estão noutro disco, ligue-o e repita. Não se cria uma base vazia por cima."
  fi
  parar_tudo
  # O que ficou de uma instalação interrompida, com a palavra-passe da base dentro.
  rm -rf "$PASTA_BD/novo"
  [ -d "$DADOS_BD" ] || criar_base
  rm -rf "$PASTA_BD/novo"
  registar_base

  if [ -n "$anterior" ] && [ "$anterior" != "$nova" ]; then
    install -d -m 700 "$PASTA_BD/copias-de-actualizacao"
    rm -f "$PASTA_BD"/copias-de-actualizacao/*.parte
    copia=$PASTA_BD/copias-de-actualizacao/$anterior-$(date +%Y%m%d-%H%M%S).dump
    (umask 077; na_base pg_dump -Fc -f "$copia.parte" gestpro)
    sync "$copia.parte"
    mv "$copia.parte" "$copia"
  fi

  na_base psql -X -q -v ON_ERROR_STOP=1 -d postgres >/dev/null <<SQL
SELECT 'CREATE ROLE gestpro LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'gestpro')\gexec
ALTER ROLE gestpro PASSWORD '$(da_config GESTPRO_BD_PALAVRA_PASSE)';
SELECT 'CREATE DATABASE gestpro OWNER gestpro' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'gestpro')\gexec
REVOKE ALL ON DATABASE gestpro FROM PUBLIC;
SELECT 'CREATE DATABASE gestpro_prova OWNER gestpro' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'gestpro_prova')\gexec
REVOKE ALL ON DATABASE gestpro_prova FROM PUBLIC;
SQL
  por_config GESTPRO_POSTGRES_BIN "$BIN"
  echo "$nova" | escrever "$VERSAO_INSTALADA"

  bash "$SERVICO" instalar "$PACOTE/servidor.jar" "$PACOTE/java/bin/java" "$CONFIG"
  bash "$SERVICO" arrancar
  echo 'O servidor GestPro está instalado e a responder.'
}

como_conta() { runuser -u $CONTA -- "$@"; }

# A ferramenta das cópias, com a conta do serviço. As palavras-passe vão no ambiente, que só ela e root lêem.
ferramenta() {
  (
    cd /
    export LC_ALL=C.UTF-8 GESTPRO_DADOS=$DADOS GESTPRO_BD_ADMIN_UTILIZADOR=postgres GESTPRO_BD_ADMIN_PALAVRA_PASSE
    GESTPRO_BD_ADMIN_PALAVRA_PASSE=$(cat "$SENHA_ADMIN")
    como_conta "$PACOTE/java/bin/java" -jar /usr/lib/gestpro/servidor.jar "$@" --configuracao=/etc/gestpro/servidor.properties
  )
}

exigir_instalado() {
  if ! existe $NOME || [ ! -e "$VERSAO_INSTALADA" ]; then falhar 'O servidor GestPro não está instalado neste computador, ou a instalação não chegou ao fim.'; fi
}

# A primeira pasta do caminho onde a conta do serviço não entra. Vazio se entra em todas.
barreira() {
  local acima=''
  [ "$1" = / ] || acima=$(barreira "$(dirname "$1")")
  if [ -n "$acima" ]; then echo "$acima"; elif ! como_conta test -x "$1"; then echo "$1"; fi
}

# A data do que o serviço escreve no destino. Vazia se não está lá ou não se vê.
data_do_registo() { como_conta stat -c %Y -- "$1/registo-series.json" 2>/dev/null || true; }

destino() {
  local pasta ponto criada='' onde codigo=0 antes depois
  pasta=$(realpath -m -- "$1")
  case $pasta in
    *[\"\\\$]* | *'#{'* | *[[:cntrl:]]*) falhar 'O nome da pasta do destino não pode ter aspas, «\», «$», «#{» nem mudanças de linha. Nada foi alterado.' ;;
    / | /home | /home/* | /root | /root/* | /run | /run/* | /tmp | /tmp/* | /var/tmp | /var/tmp/* | /dev | /dev/* | /proc | /proc/* | /sys | /sys/*)
      falhar "O serviço do GestPro não chega a «$pasta»: o sistema fecha-lhe as pastas pessoais e as temporárias. Escolha outra, por exemplo /mnt/copias/gestpro. Nada foi alterado." ;;
  esac
  case $pasta in "$DADOS" | "$DADOS"/* | /var/lib/gestpro | "$PASTA_BD" | "$PASTA_BD"/*) falhar 'O destino não pode ficar dentro da pasta de dados do GestPro. Nada foi alterado.' ;; esac
  if [ ! -e "$pasta" ]; then
    (umask 022; mkdir -p -- "$pasta")
    criada=1
  fi
  [ -d "$pasta" ] || falhar "«$pasta» não é uma pasta. Nada foi alterado."
  # Só se muda o dono do que está vazio: uma pasta com outras coisas é de alguém.
  if ! como_conta test -w "$pasta" && [ -z "$(ls -A -- "$pasta")" ]; then
    # O chmod segue ligações: com a conta do serviço, uma que alguém ponha aqui entretanto não chega ao que é dos outros.
    { chown -h $CONTA:$CONTA -- "$pasta" && como_conta chmod 700 -- "$pasta"; } 2>/dev/null || true # em FAT32 e exFAT não há donos
  fi
  if ! como_conta test -w "$pasta" -a -x "$pasta"; then
    onde=$(barreira "$pasta")
    echo "A conta do serviço ($CONTA) não consegue escrever em «$pasta». O destino não mudou." >&2
    if [ -n "$onde" ] && [ "$onde" != "$pasta" ]; then
      echo "Não a deixam entrar em «$onde». As pens que o ambiente de trabalho abre sozinho ficam assim: monte-a noutra pasta, como /mnt/copias, no /etc/fstab, com a opção nofail." >&2
    elif [ -z "$criada" ] && [ -n "$(ls -A -- "$pasta")" ]; then
      echo "A pasta já tem outras coisas. Escolha uma nova ou vazia. Se são cópias deste servidor, dê-lhas: chown -R $CONTA: '$pasta'" >&2
    else
      echo "Se o disco está em FAT32 ou exFAT, monte-o com uid=$(id -u $CONTA),umask=077 no /etc/fstab; se está só para leitura, torne a montá-lo." >&2
    fi
    if [ -n "$criada" ]; then rmdir -- "$pasta" || true; fi
    exit 10
  fi
  ferramenta destino "$pasta" || codigo=$?
  if [ "$codigo" != 0 ]; then
    echo 'O destino não mudou.' >&2
    exit "$codigo"
  fi

  # Num disco à parte abre-se o disco e não a pasta: o systemd montava a pasta sobre si própria, e uma pen que saísse e
  # voltasse ficava de fora até se reiniciar o serviço. As permissões continuam a só o deixar escrever na pasta.
  ponto=$(stat -c %m -- "$pasta")
  case $ponto in / | /boot* | /etc* | /opt* | /srv* | /usr* | /var*) ponto=$pasta ;; esac
  printf '[Service]\nReadWritePaths="-%s"\n' "${ponto//%/%%}" | escrever "$ESCRITA_NO_DESTINO"
  por_config GESTPRO_COPIAS "$pasta"
  install -d -m 755 /etc/systemd/system/$NOME.service.d
  install -m 644 "$ESCRITA_NO_DESTINO" /etc/systemd/system/$NOME.service.d/destino.conf
  bash "$SERVICO" configurar "$CONFIG"
  systemctl daemon-reload
  trap 'systemctl start --no-block $NOME' EXIT # mesmo que alguém interrompa isto
  systemctl stop $NOME
  antes=$(data_do_registo "$pasta")
  bash "$SERVICO" arrancar || falhar 'O destino ficou escolhido, mas o servidor não arrancou. A razão está acima.'
  # A ferramenta corre fora das limitações do serviço: só o que ele próprio lá escreve prova que chega à pasta. Numa pasta
  # já usada o ficheiro está lá, e ao arrancar o serviço muda-lhe a data. Comparada com a de antes e não com o relógio, que
  # num disco de rede é outro, e em FAT anda de 2 em 2 segundos: o servidor demora mais do que isso a arrancar.
  for _ in $(seq 20); do
    depois=$(data_do_registo "$pasta")
    if [ -n "$depois" ] && [ "$depois" != "$antes" ]; then return; fi
    sleep 1
  done
  echo "AVISO: o serviço ainda não escreveu em «$pasta». Se acabou de repor uma cópia, é normal: só escreve depois de o administrador decidir as séries na janela do GestPro. Se não, veja o estado das cópias na mesma janela: se o destino lá aparecer com erro, escolha outra pasta." >&2
}

# O que as reposições deixam e nunca se apaga sozinho.
dizer_restos() {
  local bases b inteiras
  bases=$(na_base psql -X -At -d postgres -c "SELECT datname FROM pg_database WHERE datname LIKE 'gestpro\_antes\_%' ORDER BY 1") || return 0
  if [ -z "$bases" ] && [ -z "$(ls -A $DADOS/salvaguardas 2>/dev/null)" ]; then return; fi
  echo
  # As que ficaram a meio acabam em «.parte». Quatro espaços: os comandos com dois são os que apagam.
  # shellcheck disable=SC2010 # o filtro só deixa datas
  inteiras=$(ls -A $DADOS/salvaguardas 2>/dev/null | grep -E '^[0-9TZ-]+$' || true)
  if [ -n "$inteiras" ]; then
    echo 'Cada salvaguarda é uma cópia dos dados que havia antes de uma reposição, com a data dela no nome. Para voltar a esses dados:'
    for b in $inteiras; do echo "    sudo '$0' repor '$DADOS/salvaguardas/$b'"; done
  fi
  echo 'As bases de dados anteriores e as salvaguardas ocupam espaço e nunca se apagam sozinhas.'
  echo 'Depois de confirmar que está tudo bem, apague-as assim:'
  for b in $bases; do
    echo "  sudo sh -c 'PGPASSWORD=\$(cat $SENHA_ADMIN) $BIN/psql -h 127.0.0.1 -p $(porto_da_base) -U postgres -c \"DROP DATABASE $b\"'"
  done
  if [ -n "$(ls -A $DADOS/salvaguardas 2>/dev/null)" ]; then echo "  sudo rm -r $DADOS/salvaguardas"; fi
}

repor() {
  local pasta codigo=0
  pasta=$(realpath -m -- "$1")
  shift
  [ -e "$pasta/manifesto.json" ] || falhar "«$pasta» não é a pasta de uma cópia: tem de ser a que tem a data no nome. Nada foi alterado."
  if [ ! -e "$pasta/base.cms" ]; then
    echo "A cópia «${pasta}» está incompleta: falta o ficheiro «base.cms». Nada foi alterado." >&2
    echo 'Escolha outra cópia.' >&2
    exit 3
  fi
  como_conta test -r "$pasta/manifesto.json" -a -r "$pasta/base.cms" ||
    falhar "A conta do serviço ($CONTA) não consegue ler «$pasta». Copie a pasta das cópias inteira para /var/lib/gestpro-copia e dê-lha (chown -R $CONTA: /var/lib/gestpro-copia), ou monte a pen com uid=$(id -u $CONTA). Nada foi alterado."
  systemctl start $SERVICO_BD || falhar 'A base de dados não arranca, e sem ela não se repõe. Nada foi alterado.'
  # Aconteça o que acontecer, o servidor volta a arrancar: até à troca, a base que havia está intacta.
  dito=$(mktemp) # não é «local»: o que corre à saída já não a via
  trap 'rm -f "$dito"; systemctl start --no-block $NOME' EXIT
  trap : INT TERM HUP
  systemctl stop $NOME
  if [ -t 0 ]; then ferramenta repor "$pasta" "$@" | tee "$dito" || codigo=${PIPESTATUS[0]}
  else
    # Sem terminal, o Código pode vir na entrada. Não se espera por ele: o servidor está parado, e podia nunca chegar.
    if [ -z "${GESTPRO_CODIGO_DE_RECUPERACAO:-}" ]; then
      read -r -t 5 GESTPRO_CODIGO_DE_RECUPERACAO || GESTPRO_CODIGO_DE_RECUPERACAO=
      export GESTPRO_CODIGO_DE_RECUPERACAO
    fi
    ferramenta repor "$pasta" "$@" </dev/null | tee "$dito" || codigo=${PIPESTATUS[0]}
  fi
  echo
  case $codigo in
    0) ;;
    2) echo 'Falta configuração. Repita a instalação do Servidor e tente outra vez.' ;;
    3) echo 'Escolha outra cópia.' ;;
    4) echo 'Instale primeiro a versão mais recente do GestPro, e repita.' ;;
    5) echo 'Repita com o Código de recuperação que valia quando se fez a cópia.' ;;
    6) echo 'Feche outros programas que estejam a usar a base de dados, e repita.' ;;
    7) echo 'Se a base de dados actual está estragada, repita com --sem-salvaguarda: mesmo assim ela fica guardada, com outro nome.' ;;
    9) echo "A base de dados está reposta, mas falta o que vem escrito acima (PDF, a Licença do computador anterior, ou ambos). Quando resolver o que o impediu, repita só para isso, com a mesma cópia: sudo $0 repor '$pasta' --so-documentos" ;;
    11) echo 'Liberte espaço no disco dos dados, e repita.' ;;
    12) echo 'Repetir não resolve: os dados de um pacote de teste e os verdadeiros nunca se misturam. Faça o que vem escrito acima.' ;;
    *)
      # A ferramenta di-lo logo que troca as bases.
      if grep -qF 'Faltam os documentos.' "$dito"; then
        echo "A base de dados já é a da cópia, mas a reposição parou antes de acabar os documentos (saída $codigo). Complete-a: sudo '$0' repor '$pasta' --so-documentos"
      else echo "A reposição não chegou ao fim (saída $codigo). Pode repeti-la. Se voltar a falhar, contacte o suporte do GestPro."; fi
      codigo=8 ;;
  esac
  dizer_restos || true # mesmo as que falharam deixam salvaguardas
  bash "$SERVICO" arrancar || falhar "O servidor não arrancou depois da reposição (saída $codigo). A razão está acima."
  echo 'O servidor GestPro está outra vez a responder.'
  exit "$codigo"
}

[ "$(id -u)" = 0 ] || falhar 'Execute com sudo.'
case "${1:-}" in
  instalar) trinco "${2:-}"; instalar ;;
  parar) trinco; parar_tudo ;;
  remover)
    # Os dados ficam em /var/lib e /etc/gestpro: nunca se apagam sozinhos.
    trinco
    parar_tudo
    bash "$SERVICO" remover
    systemctl disable --quiet $SERVICO_BD 2>/dev/null || true
    rm -rf /etc/systemd/system/$SERVICO_BD.service /etc/systemd/system/$NOME.service.d
    systemctl daemon-reload
    ;;
  acesso)
    echo
    echo 'Para ligar um Posto a este servidor:'
    echo "  Endereço:           https://$(hostname):$PORTO"
    echo "  Impressão digital:  $(bash "$SERVICO" impressao)"
    echo
    if codigo=$(bash "$SERVICO" codigo 2>/dev/null); then
      echo 'Para criar o primeiro administrador:'
      echo "  Código de arranque: $codigo"
    else
      echo 'O primeiro administrador já foi criado.'
    fi
    if command -v ufw >/dev/null && ufw status | grep '^Status: active' >/dev/null; then
      echo
      echo "A firewall deste computador está ligada. Para outros Postos entrarem: sudo ufw allow $PORTO/tcp"
    fi
    echo
    ;;
  destino)
    [ $# = 2 ] && [ -n "$2" ] || { echo "Uso: $0 destino <pasta>" >&2; exit 2; }
    trinco
    exigir_instalado
    destino "$2"
    ;;
  repor)
    case "$#${3:-}" in 2 | 3--sem-salvaguarda | 3--so-documentos) ;; *) echo "Uso: $0 repor <pasta da cópia> [--sem-salvaguarda | --so-documentos]" >&2; exit 2 ;; esac
    trinco
    exigir_instalado
    shift
    repor "$@"
    ;;
  *) echo "Uso: $0 instalar | parar | remover | acesso | destino <pasta> | repor <pasta da cópia>" >&2; exit 2 ;;
esac
