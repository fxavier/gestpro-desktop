#!/usr/bin/env bash
# ENSAIO. Só no CI. linux.sh <pasta das versões> <pasta TLS> <pasta das provas>
set -uo pipefail
[ "${CI:-}" = true ] || { echo 'Só no CI.' >&2; exit 1; }
versoes=$1 tls=$2 provas=$3 falhas=0
aqui=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$provas"; chmod 755 "$provas"
diz() { echo "RESULTADO $*"; }
espera() { if eval "$2"; then diz "✓ $1"; else diz "✗ $1"; falhas=$((falhas + 1)); fi; }
versao() { dpkg-query -W -f '${Version}' "$pacote" 2>/dev/null; }

sudo DEBIAN_FRONTEND=noninteractive apt-get install -yq xvfb openbox xdotool imagemagick mate-polkit pkexec polkitd dbus-x11 x11-utils >/dev/null || diz '✗ dependências'
pacote=$(dpkg-deb -f "$versoes/0.1.0/pacote.deb" Package)
diz "sistema: $(. /etc/os-release; echo "$PRETTY_NAME"); pkexec $(pkexec --version); sudo $(sudo --version | head -1); zenity: $(command -v zenity || echo não há); pacote: $pacote"

# Um administrador com palavra-passe, como num Posto. Ela só existe nesta máquina do CI.
sudo useradd -m -s /bin/bash -G sudo posto
openssl rand -hex 12 | sudo tee /home/posto/.senha >/dev/null
echo "posto:$(sudo cat /home/posto/.senha)" | sudo chpasswd
sudo chown posto /home/posto/.senha; sudo chmod 600 /home/posto/.senha
dados=/home/posto/.local/share/mz.gestpro.cliente

echo 0.2.0 >"$versoes/actual.txt"
node "$aqui/servidor.mjs" "$versoes" "$tls" "$provas/ensaio.json" >"$provas/servidor.log" 2>&1 & servidor=$!
trap 'kill $servidor' EXIT
sleep 2

preparar() {
  sudo pkill -u posto -f gestpro-cliente; sudo dpkg -P "$pacote" >/dev/null 2>&1
  sudo DEBIAN_FRONTEND=noninteractive apt-get install -yq "$versoes/0.1.0/pacote.deb" >/dev/null 2>&1
  sudo rm -rf $dados; sudo -u posto mkdir -p $dados
  sudo cp "$provas/ensaio.json" $dados/; sudo chown posto $dados/ensaio.json
  espera "$1: começa na 0.1.0" '[ "$(versao)" = 0.1.0 ]'
  binario=$(dpkg -L "$pacote" | grep /usr/bin/ | head -1)
}
registo() { sudo cat $dados/ensaio.log 2>/dev/null; }
ate() { for _ in $(seq "$1"); do registo | grep -q "$2" && return 0; sleep 1; done; return 1; }
acabar() {
  echo "--- registo da aplicação ($1)"; registo
  echo "--- saída ($1)"; sudo tail -30 "$provas/$1.txt" 2>/dev/null
  echo '---'; sudo pkill -u posto; sleep 2
}

# ---- A: a janela existe, mas não há agente do polkit nem terminal
preparar A
sudo -u posto env HOME=/home/posto setsid xvfb-run -a "$binario" </dev/null >"$provas/A.txt" 2>&1 &
ate 60 'CONTINUA_ABERTA\|ARRANQUE versao=0.2.0'
espera 'A sem agente nem terminal: o plugin devolve erro' 'registo | grep -q ERRO_INSTALAR'
espera 'A: fica a 0.1.0, e a aplicação continua aberta' '[ "$(versao)" = 0.1.0 ] && registo | grep -q CONTINUA_ABERTA && pgrep -u posto -f gestpro-cliente >/dev/null'
acabar A

# ---- B e C: sessão do logind, com o agente gráfico e um gestor de janelas
sudo DEBIAN_FRONTEND=noninteractive apt-get install -yq zenity >/dev/null || diz '✗ zenity'
agente=$(dpkg -L mate-polkit | grep -E '/polkit-mate-authentication-agent-1$' | head -1)
diz "agente: $agente"
cat >"$provas/sessao.sh" <<'S'
#!/usr/bin/env bash
# <caso> <agente> <binário> <provas>
caso=$1 agente=$2 binario=$3 fotos=/home/posto/fotos; mkdir -p $fotos
id; echo "sessão=$XDG_SESSION_ID ecrã=$DISPLAY"; tty
openbox & "$agente" & sleep 3
"$binario" & 
janela() { for _ in $(seq 60); do w=$(xdotool search --onlyvisible --name "$1" 2>/dev/null | head -1); [ -n "$w" ] && return 0; sleep 1; done; return 1; }
if janela '^Authenticate$|^Autentica'; then
  echo "DIALOGO_POLKIT $(xdotool getwindowname "$w")"; sleep 2; import -window root $fotos/$caso-polkit.png
  xdotool windowfocus --sync "$w"
  if [ "$caso" = B ]; then xdotool key Escape
  else xdotool type --delay 40 --file /home/posto/.senha; xdotool key Return; fi
else echo SEM_DIALOGO; import -window root $fotos/$caso-sem.png; xwininfo -root -tree | grep '"' | head -20; fi
if [ "$caso" = B ]; then
  if janela 'Authentication Required'; then
    echo SEGUNDO_DIALOGO_ZENITY; sleep 1; import -window root $fotos/B-zenity.png
    xdotool windowfocus --sync "$w"; xdotool key Escape
  else echo SEM_ZENITY; fi
fi
sleep 45
import -window root $fotos/$caso-fim.png
S
chmod 755 "$provas/sessao.sh"; sudo cp "$provas/sessao.sh" /home/posto/sessao.sh; sudo chmod 755 /home/posto/sessao.sh
sessao() {
  sudo systemd-run --quiet --unit="ensaio-$1" --uid=posto --working-directory=/home/posto -p PAMName=login -p StandardInput=null \
    -p "StandardOutput=append:/home/posto/$1.txt" -p "StandardError=append:/home/posto/$1.txt" \
    xvfb-run -a -s '-screen 0 1280x800x24' dbus-run-session -- /home/posto/sessao.sh "$1" "$agente" "$binario"
}
guardar() { sudo cp "/home/posto/$1.txt" "$provas/$1.txt"; sudo cp -r /home/posto/fotos "$provas/" 2>/dev/null; sudo chown -R "$(id -u)" "$provas"; }

preparar B
sessao B; ate 150 'CONTINUA_ABERTA\|ARRANQUE versao=0.2.0'; guardar B
espera 'B cancelar: apareceu o diálogo do polkit' 'grep -q DIALOGO_POLKIT "$provas/B.txt"'
diz "B: segundo pedido depois de cancelar: $(grep -o 'SEGUNDO_DIALOGO_ZENITY\|SEM_ZENITY' "$provas/B.txt")"
espera 'B: erro, fica a 0.1.0' 'registo | grep -q ERRO_INSTALAR && [ "$(versao)" = 0.1.0 ]'
acabar B; sudo systemctl stop ensaio-B 2>/dev/null

preparar C
sessao C; ate 150 'ERRO\|ARRANQUE versao=0.2.0'; sleep 5; guardar C
espera 'C palavra-passe certa no diálogo do polkit: fica a 0.2.0' 'grep -q DIALOGO_POLKIT "$provas/C.txt" && registo | grep -q INSTALADO && [ "$(versao)" = 0.2.0 ]'
espera 'C: reabre na 0.2.0 e não oferece mais nada' 'registo | grep -q "ARRANQUE versao=0.2.0" && registo | grep -q SEM_ACTUALIZACAO'
acabar C; sudo systemctl stop ensaio-C 2>/dev/null
echo '--- pkexec e sudo no diário'; sudo journalctl --no-pager -q -t pkexec -t sudo -t polkitd --since '-15min' | grep -E 'posto|dpkg|agent' | tail -25
echo '--- pedidos ao servidor'; cat "$provas/servidor.log"
sudo userdel -rf posto 2>/dev/null
exit $((falhas > 0))
