# shellcheck shell=bash
# O que os scripts do servidor e da base de dados partilham. Lê-se com «source», como root, depois de fixar o PATH.

# A pasta pessoal continua a ser a de quem fez sudo. O Kerberos que vem com o PostgreSQL carrega bibliotecas que lá
# estejam indicadas: qualquer programa dessa pessoa passava a correr como root.
export HOME=/var/root PGGSSENCMODE=disable

# O que o serviço executa ou lê como configuração não pode estar numa pasta que outra conta altere.
# Os grupos 0 (wheel) e 80 (admin) podem escrever: quem lá está já pode ser root.
exigir_de_root() {
  local caminho=$1 dono grupo modo
  while :; do
    if [ -e "$caminho" ]; then
      read -r dono grupo modo <<<"$(stat -f '%u %g %Lp' "$caminho")"
      if [ "$dono" != 0 ] || (( 8#$modo & 2 )) || { (( 8#$modo & 16 )) && [ "$grupo" != 0 ] && [ "$grupo" != 80 ]; }; then
        echo "«${caminho}» tem de ser de root e não pode ser alterado por outras contas: não se instala aqui." >&2
        exit 1
      fi
    fi
    [ "$caminho" = / ] && return
    caminho=$(dirname "$caminho")
  done
}

atributo() { dscl . -read "$1" "$2" 2>/dev/null | awk '{print $2}' || true; }

# As contas das pessoas começam em 501: nunca se dá a um serviço uma conta que já é de alguém.
exigir_conta_de_servico() {
  local uid
  uid=$(atributo "/Users/$1" UniqueID)
  if [ -n "$uid" ] && [ "$uid" -ge 500 ]; then
    echo "A conta «$1» é de uma pessoa: mude-lhe o nome para instalar o servidor GestPro. Nada foi alterado." >&2
    exit 1
  fi
}

# Conta escondida, sem palavra-passe nem shell. Cada passo pode repetir-se: uma criação interrompida completa-se,
# mantendo os números já atribuídos.
criar_conta() {
  local conta=$1 gid uid ocupados
  exigir_conta_de_servico "$conta"
  gid=$(atributo "/Groups/$conta" PrimaryGroupID)
  uid=$(atributo "/Users/$conta" UniqueID)
  if [ -z "$gid" ]; then
    gid=$uid
    if [ -z "$gid" ]; then
      ocupados=$( (dscl . -list /Users UniqueID; dscl . -list /Groups PrimaryGroupID) | awk '{print $2}')
      # A Apple vai até aos 440 e tal, e as pessoas começam em 501.
      gid=450
      while grep -qx "$gid" <<<"$ocupados"; do gid=$((gid + 1)); done
      [ "$gid" -lt 500 ] || { echo "Não há nenhum número livre para a conta «${conta}»." >&2; exit 1; }
    fi
    dscl . -create "/Groups/$conta"
    dscl . -create "/Groups/$conta" PrimaryGroupID "$gid"
  fi
  dscl . -create "/Users/$conta"
  dscl . -create "/Users/$conta" UniqueID "${uid:-$gid}"
  dscl . -create "/Users/$conta" PrimaryGroupID "$gid"
  dscl . -create "/Users/$conta" UserShell /usr/bin/false
  dscl . -create "/Users/$conta" NFSHomeDirectory /var/empty
  dscl . -create "/Users/$conta" IsHidden 1
}

carregado() { launchctl print "system/$1" >/dev/null 2>&1; }

# parar_daemon <nome> <segundos>: mais do que o ExitTimeOut do plist, ao fim do qual o launchd o mata.
parar_daemon() {
  if ! carregado "$1"; then return; fi
  # Se demorar a sair, o bootout pode dar erro («Operation now in progress») sem que nada esteja mal: decide a espera.
  launchctl bootout "system/$1" || true
  for _ in $(seq "$2"); do carregado "$1" || return 0; sleep 1; done
  echo "O serviço $1 não parou." >&2
  return 1
}
