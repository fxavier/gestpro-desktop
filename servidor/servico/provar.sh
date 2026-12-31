#!/usr/bin/env bash
# Prova do serviço num runner do CI: instalar, arrancar, saúde por HTTPS, sobreviver a quem o lançou e a uma
# falha, reiniciar e reinstalar com a mesma impressão digital, permissões, código de arranque, arranque
# recusado, parar e remover. Só em máquinas descartáveis.
# Precisa de `./gradlew build` feito e das variáveis GESTPRO_BD_*.
set -euo pipefail

[ "${CI:-}" = true ] || { echo "Este script instala um serviço no sistema: só corre no CI." >&2; exit 1; }
cd "$(dirname "$0")/.."

PORTO=${GESTPRO_PORTO:-8443}
jar=$(find build/libs -name '*.jar' ! -name '*-plain.jar')
tmp=$(mktemp -d)
(umask 077; printf 'GESTPRO_BD_URL=%s\nGESTPRO_BD_UTILIZADOR=%s\nGESTPRO_BD_PALAVRA_PASSE=%s\nGESTPRO_PORTO=%s\n' \
  "$GESTPRO_BD_URL" "$GESTPRO_BD_UTILIZADOR" "$GESTPRO_BD_PALAVRA_PASSE" "$PORTO" >"$tmp/servidor.properties")

# Uma conta vulgar, para provar o que ela não consegue fazer.
OUTRA=gestprova

case "$RUNNER_OS" in
  Linux | macOS)
    # A conta do serviço não atravessa as pastas do utilizador do runner: o JDK vai para um sítio do sistema.
    # Numa pasta de root: /usr/local nos runners não é.
    jdk=/usr/lib/gestpro-jdk
    [ "$RUNNER_OS" = Linux ] || jdk=/Library/gestpro-jdk
    sudo rm -rf "$jdk" && sudo cp -RL "$JAVA_HOME" "$jdk"
    if [ "$RUNNER_OS" = Linux ]; then
      so=linux conta=gestpro-servidor dados=/var/lib/gestpro/dados config=/etc/gestpro/servidor.properties
      jar_instalado=/usr/lib/gestpro/servidor.jar
    else
      so=macos conta=_gestpro dados="/Library/Application Support/GestPro/dados"
      config="/Library/Application Support/GestPro/servidor.properties" jar_instalado="GestPro/programa/servidor.jar"
      # Uma criação de conta que ficou a meio: o grupo existe, sem número.
      sudo dscl . -create /Groups/_gestpro
    fi
    servico() { sudo bash "servico/$so/gestpro-servico.sh" "$@"; }
    instalar() { servico instalar "$jar" "$jdk/bin/java" "${1:-$tmp/servidor.properties}"; }
    processo() { pgrep -f "$jar_instalado" | head -1; }
    matar() { sudo kill -9 "$(processo)"; }
    confirmar_privacidade() {
      sudo -u nobody cat /etc/hosts >/dev/null # a conta corre comandos: o que falha abaixo é por permissões
      for alvo in "$dados/chave-instalacao.pem" "$dados/impressao-digital.txt" "$config"; do
        sudo test -f "$alvo"
        if sudo -u nobody cat "$alvo" >/dev/null 2>&1; then echo "Outra conta lê $alvo" >&2; return 1; fi
      done
      if sudo -u nobody ls "$dados" >/dev/null 2>&1; then echo "Outra conta lista $dados" >&2; return 1; fi
    }
    ;;
  Windows)
    base="$(cygpath -u "$(pwsh -NoProfile -Command '$env:ProgramData' | tr -d '\r')")/GestPro"
    # Só administradores alteram Program Files, ao contrário da pasta do JDK no runner.
    jdk='C:\Program Files\gestpro-jdk'
    cp -RL "$JAVA_HOME" "$(cygpath -u "$jdk")"
    # powershell.exe é o 5.1, o que os clientes têm.
    servico() { powershell.exe -NoProfile -ExecutionPolicy Bypass -File servico/windows/gestpro-servico.ps1 "$@" | tr -d '\r'; }
    instalar() { servico instalar -Jar "$(cygpath -w "$jar")" -Java "$jdk\\bin\\java.exe" -Config "$(cygpath -w "${1:-$tmp/servidor.properties}")"; }
    processo() { pwsh -NoProfile -Command "(Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object CommandLine -like '*GestPro*servidor.jar*' | Select-Object -First 1).ProcessId" | tr -d '\r'; }
    matar() { pwsh -NoProfile -Command "Stop-Process -Force -Id $(processo)"; }
    # Corre um comando cmd como a outra conta; devolve o código de saída dele.
    como_outra() {
      COMANDO=$1 SENHA=$senha OUTRA=$OUTRA pwsh -NoProfile -Command '
        $credencial = [pscredential]::new("$env:COMPUTERNAME\$env:OUTRA", (ConvertTo-SecureString $env:SENHA -AsPlainText -Force))
        $p = Start-Process cmd.exe -ArgumentList "/c $env:COMANDO" -Credential $credencial -WorkingDirectory C:\Windows\System32 -Wait -PassThru
        exit $p.ExitCode'
    }
    confirmar_privacidade() {
      como_outra 'type C:\Windows\win.ini' # a conta corre comandos: o que falha abaixo é por permissões
      for alvo in dados/impressao-digital.txt dados/chave-instalacao.pem servidor.properties; do
        if como_outra "type \"$(cygpath -w "$base/$alvo")\""; then echo "Outra conta lê $alvo" >&2; return 1; fi
      done
      if como_outra "dir \"$(cygpath -w "$base/dados")\""; then echo "Outra conta lista a pasta de dados" >&2; return 1; fi
    }
    senha="Pv1!$RANDOM$RANDOM" # até 14 caracteres, senão o «net user» pergunta
    MSYS_NO_PATHCONV=1 net user "$OUTRA" "$senha" /add >/dev/null
    # Outra conta criou a pasta antes de se instalar, para ficar dona dela e da configuração: recusa-se.
    [ ! -e "$base" ]
    como_outra "mkdir \"$(cygpath -w "$base")\" && echo x> \"$(cygpath -w "$base/servidor.properties")\""
    if instalar; then echo "Instalou por cima de uma pasta de outra conta." >&2; exit 1; fi
    if grep -q PALAVRA_PASSE "$base/servidor.properties"; then echo "Escreveu a palavra-passe num ficheiro alheio." >&2; exit 1; fi
    rm -rf "$base"
    ;;
esac

diagnostico() {
  case "$RUNNER_OS" in
    Linux) sudo journalctl -u gestpro-servidor --no-pager | tail -80 ;;
    macOS) sudo tail -n 80 /Library/Logs/GestPro/arranque.log /Library/Logs/GestPro/servidor/servidor.log ;;
    Windows) tail -n 80 "$base"/logs/* ;;
  esac
}
fim() {
  estado=$?
  [ "$estado" = 0 ] || diagnostico || true
  servico remover >/dev/null 2>&1 || true
  [ "$RUNNER_OS" != Windows ] || MSYS_NO_PATHCONV=1 net user "$OUTRA" /delete >/dev/null 2>&1 || true
  rm -rf "$tmp"
  exit "$estado"
}
trap fim EXIT

saude() { "$JAVA_HOME/bin/java" servico/Saude.java "$PORTO" "$1"; }

# Espera pela saúde; deixa em $impressao o que está no ficheiro do servidor.
esperar() {
  for _ in $(seq 60); do
    impressao=$(servico impressao 2>/dev/null) && saude "$impressao" 2>/dev/null && return 0
    sleep 2
  done
  echo "O servidor não respondeu." >&2
  return 1
}

# Um java que outra conta possa alterar não se instala.
if [ "$RUNNER_OS" = Windows ]; then
  cp "$JAVA_HOME/bin/java.exe" "$tmp/java.exe"
  MSYS_NO_PATHCONV=1 icacls "$(cygpath -w "$tmp/java.exe")" /setowner "$OUTRA" >/dev/null
  if servico instalar -Jar "$(cygpath -w "$jar")" -Java "$(cygpath -w "$tmp/java.exe")" -Config "$(cygpath -w "$tmp/servidor.properties")"; then
    echo "Aceitou o java de outra conta." >&2; exit 1
  fi
  # Nem um que é nosso, numa pasta onde outros podem pôr uma DLL ao lado.
  aberta='C:\Program Files\gestpro-aberta'
  mkdir "$(cygpath -u "$aberta")"
  cp "$JAVA_HOME/bin/java.exe" "$(cygpath -u "$aberta")/java.exe"
  MSYS_NO_PATHCONV=1 icacls "$aberta" /grant '*S-1-5-32-545:(OI)(CI)M' >/dev/null
  if servico instalar -Jar "$(cygpath -w "$jar")" -Java "$aberta\\java.exe" -Config "$(cygpath -w "$tmp/servidor.properties")"; then
    echo "Aceitou um java que outros podem alterar." >&2; exit 1
  fi
else
  cp "$JAVA_HOME/bin/java" "$tmp/java"
  if servico instalar "$jar" "$tmp/java" "$tmp/servidor.properties"; then echo "Aceitou um java que não é de root." >&2; exit 1; fi
fi

instalar
# O processo que o lança termina logo; o serviço continua.
(servico arrancar)
esperar
primeira=$impressao
[[ $primeira =~ ^[0-9a-f]{64}$ ]]
saude "$primeira"
if saude "$(printf '0%.0s' $(seq 64))" 2>/dev/null; then echo "Aceitou uma impressão digital errada." >&2; exit 1; fi
if [ "$RUNNER_OS" != Windows ]; then
  [ "$(ps -o ppid= -p "$(processo)" | tr -d ' ')" = 1 ] # filho do gestor de serviços
fi

antes=$(processo)
matar
for _ in $(seq 30); do agora=$(processo || true); [ -n "$agora" ] && [ "$agora" != "$antes" ] && break; sleep 2; done
esperar
[ "$(processo)" != "$antes" ]
servico arrancar # num serviço saudável que já corre, é sucesso

servico parar
if saude "$primeira" 2>/dev/null; then echo "Continua a responder depois de parado." >&2; exit 1; fi
servico arrancar
esperar
[ "$impressao" = "$primeira" ]

confirmar_privacidade

# O servidor instalado criou o código de arranque, e o administrador consegue lê-lo.
[[ $(servico codigo) =~ ^[2-9A-HJ-NP-Z]{4}(-[2-9A-HJ-NP-Z]{4}){3}$ ]]

# Reinstalar com o serviço a correr: pára-o, e os dados continuam.
instalar
servico arrancar
esperar
[ "$impressao" = "$primeira" ]

servico remover
if saude "$primeira" 2>/dev/null; then echo "Continua a responder depois de removido." >&2; exit 1; fi
# Os dados sobrevivem à remoção: a mesma Instalação depois de voltar a instalar.
instalar
servico arrancar
esperar
[ "$impressao" = "$primeira" ]

# Um arranque recusado para sempre tem de se ver, também quando o serviço já está a tentar outra vez.
recusado() {
  if servico arrancar; then echo "arrancar deu sucesso num servidor que não arranca." >&2; return 1; fi
}
sem_processo() {
  for _ in $(seq 25); do # bem mais do que o atraso entre reinícios
    if [ -n "$(processo || true)" ]; then echo "Voltou um processo depois de parar." >&2; return 1; fi
    sleep 1
  done
}
sed 's|^GESTPRO_BD_URL=.*|GESTPRO_BD_URL=jdbc:postgresql://192.0.2.1:5432/gestpro|' "$tmp/servidor.properties" >"$tmp/remoto.properties"
instalar "$tmp/remoto.properties"
recusado
recusado
servico estado >"$tmp/estado"
[ -s "$tmp/estado" ]
# Parar durante o ciclo de reinícios segura mesmo o serviço.
servico parar
sem_processo

# Reinstalar durante o ciclo: nem executável preso, nem a configuração antiga.
recusado
instalar
servico arrancar
esperar
[ "$impressao" = "$primeira" ]
servico arrancar

# Porto ocupado (pelo PostgreSQL): o Spring diz «APPLICATION FAILED TO START», e não se espera pelo limite.
if [ "$RUNNER_OS" = Linux ]; then
  sed 's|^GESTPRO_PORTO=.*|GESTPRO_PORTO=54318|' "$tmp/servidor.properties" >"$tmp/ocupado.properties"
  instalar "$tmp/ocupado.properties"
  antes=$SECONDS
  recusado
  [ $((SECONDS - antes)) -lt 60 ]
fi

servico remover
sem_processo
echo "Serviço provado em $RUNNER_OS."
