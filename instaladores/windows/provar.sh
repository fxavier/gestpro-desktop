#!/usr/bin/env bash
# Prova dos instaladores de Windows numa máquina descartável do CI, com a rede cortada durante a instalação.
set -euo pipefail
[ "${CI:-}" = true ] || { echo "Instala serviços no sistema: só corre no CI." >&2; exit 1; }
cd "$(dirname "$0")/../.."
export MSYS_NO_PATHCONV=1

bundles=cliente/src-tauri/target/release/bundle/nsis
servidor=$(ls "$bundles"/GestPro\ Servidor_*-setup.exe)
posto=$(ls "$bundles"/GestPro_*-setup.exe)
programa='C:\Program Files\GestPro Servidor'
script="$programa\\pacote\\instalacao\\gestpro-instalacao.ps1"
base='C:\ProgramData\GestPro Base de Dados'
estado="$RUNNER_TEMP\\estado.json"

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
ps() { limite 900 powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -Command "\$ErrorActionPreference='Stop'; $1" | tr -d '\r'; }
instalacao() { limite 900 powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File "$script" "$@" </dev/null | tr -d '\r'; }
correr() { ps "exit (Start-Process -FilePath '$1' -ArgumentList '/S ${2:-}' -Wait -PassThru).ExitCode"; }

# Só o agente do CI continua a falar com o exterior.
cortar_rede() {
  ps "Get-Process Runner.* | ForEach-Object { New-NetFirewallRule -DisplayName gestpro-prova -Direction Outbound -Program \$_.Path -Action Allow | Out-Null }
      New-NetFirewallRule -DisplayName gestpro-prova -Direction Outbound -Protocol UDP -RemotePort 53 -Action Allow | Out-Null
      Set-NetFirewallProfile -All -Enabled True -DefaultOutboundAction Block"
  if curl -fsS --max-time 5 https://github.com >/dev/null 2>&1; then echo "A rede não ficou cortada." >&2; return 1; fi
}
repor_rede() { ps "Set-NetFirewallProfile -All -DefaultOutboundAction Allow; Remove-NetFirewallRule -DisplayName gestpro-prova -ErrorAction SilentlyContinue"; }

fim() {
  codigo=$?
  repor_rede || true
  if [ "$codigo" != 0 ]; then
    echo "Falhou no passo a seguir a «$ultimo» ($SECONDS s)." >&2
    # O instalador em silêncio não mostra a razão: repete-se o passo dele à vista, e mostram-se os registos.
    instalacao instalar || true
    ps "Get-ChildItem 'C:\ProgramData\GestPro\logs', '$base\dados\log' -ErrorAction SilentlyContinue | ForEach-Object { \$_.FullName; Get-Content \$_.FullName -Tail 40 }" || true
    ps "Get-WinEvent -FilterHashtable @{LogName='System','Application'; Level=1,2,3; StartTime=(Get-Date).AddMinutes(-15)} -MaxEvents 20 -ErrorAction SilentlyContinue | Format-List TimeCreated, ProviderName, Message" || true
  fi
  exit "$codigo"
}
trap fim EXIT

# termina_com <saída> <texto, sem acentos> <argumentos de gestpro-instalacao>
termina_com() {
  local saida=0
  instalacao "${@:3}" >"$RUNNER_TEMP/dito.txt" 2>&1 || saida=$?
  # O PowerShell parte as mensagens de erro em linhas, e escreve os acentos na página de códigos da consola.
  if [ "$saida" != "$1" ] || ! tr -d '\r\n' <"$RUNNER_TEMP/dito.txt" | grep -aqF -- "$2"; then
    cat "$RUNNER_TEMP/dito.txt" >&2
    echo "Saiu com $saida, e esperava-se $1 e «$2»." >&2
    return 1
  fi
}
sobre_o_estado() { limite 400 node instaladores/provar.mjs "$1" "$impressao" "$estado" "${@:2}"; }
# O que há numa pasta dos dados, que só o serviço lê: o /B passa por cima das permissões.
nos_dados() {
  ps "\$t = Join-Path \$env:TEMP ([IO.Path]::GetRandomFileName()); robocopy 'C:\ProgramData\GestPro\dados\\$1' \$t /E /B /R:0 /W:0 | Out-Null
      Get-ChildItem \$t -Recurse -File -ErrorAction SilentlyContinue | ForEach-Object { \$_.Name + ' ' + (Get-FileHash \$_.FullName).Hash }; exit 0"
}
esvaziar_nos_dados() {
  ps "\$v = (New-Item -ItemType Directory -Force \"\$env:TEMP\gestpro-vazia\").FullName; robocopy \$v 'C:\ProgramData\GestPro\dados\\$1' /MIR /B /R:0 /W:0 | Out-Null; exit 0"
  [ -z "$(nos_dados "$1")" ]
}

# Daqui em diante, cada «depois» confere também que o servidor continua a ver o destino.
copias() {
  local pasta='C:\Cópias de segurança\GestPro' copia series
  termina_com 1 'caminho completo' destino copias
  termina_com 1 'pasta dentro do disco' destino 'C:\'
  ps "New-Item -ItemType Directory 'C:\alheia', 'C:\de-outra' | Out-Null; Set-Content 'C:\alheia\carta.txt' x; Set-Content 'C:\de-outra\gestpro-destino.txt' outra"
  termina_com 10 'outras coisas' destino 'C:\alheia'
  termina_com 10 'pias de outra Instala' destino 'C:\de-outra'
  ps "if ((icacls 'C:\alheia') -match 'GestProServidor') { throw 'Mudou as permissões de uma pasta alheia.' }
      if (Select-String -Quiet GESTPRO_COPIAS '$base\servidor.properties') { throw 'Um destino recusado ficou na configuração.' }"
  sobre_o_estado depois
  passo 'Destinos que não servem recusados, sem mudar permissões nem configuração'

  termina_com 0 'no mesmo disco dos dados' destino "$pasta"
  sobre_o_estado destino "$pasta"
  ps "\$l = 'GESTPRO_COPIAS=C:\\\\C\u00f3pias de seguran\u00e7a\\\\GestPro'
      foreach (\$f in '$base\servidor.properties', 'C:\ProgramData\GestPro\servidor.properties') { if ((Get-Content \$f) -cnotcontains \$l) { throw \"\$f não tem o destino.\" } }
      \$quem = (Get-Acl 'C:\Cópias de segurança\GestPro').Access.IdentityReference.Value | Sort-Object -Unique
      if (\$quem.Count -ne 3) { throw \"Outras contas entram no destino: \$quem\" }"
  passo 'Destino numa pasta com espaços e acentos, fechada às outras contas'

  sobre_o_estado copiar
  copia=$pasta\\$(sed -n 's/.*"copia":{"nome":"\([^"]*\)".*/\1/p' "$estado")
  sobre_o_estado depois
  ps "Copy-Item -Recurse -LiteralPath '$copia' '$pasta\estragada'; Add-Content '$pasta\estragada\base.cms' x"
  termina_com 3 'Escolha outra' repor "$pasta\\estragada"
  sobre_o_estado depois
  passo 'Cópia feita e provada; uma estragada recusa-se e o servidor volta com os mesmos dados'

  series=$(nos_dados series)
  [ -n "$series" ]
  termina_com 0 'gestpro_antes_' repor "$copia"
  [ "$(nos_dados series)" = "$series" ]
  [ -n "$(nos_dados salvaguardas)" ]
  # O que se diz para apagar o que ficou é mesmo assim que se apaga.
  tr -d '\r' <"$RUNNER_TEMP/dito.txt" | grep -aE '^  (\$env:PGPASSWORD|robocopy) ' >"$RUNNER_TEMP/restos.ps1"
  [ "$(wc -l <"$RUNNER_TEMP/restos.ps1")" -eq 2 ]
  ps "$(cat "$RUNNER_TEMP/restos.ps1")
      if (\$LASTEXITCODE -ge 8) { throw \"robocopy \$LASTEXITCODE\" }; exit 0" >"$RUNNER_TEMP/apagou.txt"
  grep -q 'DROP DATABASE' "$RUNNER_TEMP/apagou.txt"
  [ -z "$(nos_dados salvaguardas)" ]
  [ -n "$(nos_dados faturas)" ]
  esvaziar_nos_dados faturas
  termina_com 0 'outra vez a responder' repor "$copia" -SoDocumentos
  sobre_o_estado reposta
  passo 'Cópia reposta: os dados voltaram, as séries não se tocaram e nada se emitiu até se decidir'

  # Como noutro computador: sem a chave desta máquina, só o Código de recuperação a abre.
  esvaziar_nos_dados copias
  termina_com 5 'Repita com o' repor "$copia"
  GESTPRO_CODIGO_DE_RECUPERACAO=$(sed -n 's/.*"codigoRecuperacao":"\([^"]*\)".*/\1/p' "$estado") \
    termina_com 0 'fica a valer' repor "$copia" -SemSalvaguarda
  sobre_o_estado reposta
  ps "if ((Get-ChildItem 'C:\ProgramData\GestPro' -Filter 'ferramenta-*') -or (Get-ScheduledTask 'GestPro*' -ErrorAction SilentlyContinue)) { throw 'Ficou a tarefa ou o ficheiro com as palavras-passe.' }"
  passo 'Cópia reposta com o Código de recuperação, e nada fica da ferramenta'

  # Uma pen em exFAT, que não tem permissões.
  printf 'create vdisk file="%s\\pen.vhd" maximum=300\nattach vdisk\ncreate partition primary\nformat fs=exfat quick\nassign letter=P\n' "$RUNNER_TEMP" >"$RUNNER_TEMP/por.txt"
  printf 'select vdisk file="%s\\pen.vhd"\ndetach vdisk\n' "$RUNNER_TEMP" >"$RUNNER_TEMP/tirar.txt"
  limite 120 diskpart /s "$RUNNER_TEMP\\por.txt" >/dev/null
  termina_com 0 'P:\GestPro' destino 'P:\GestPro'
  sobre_o_estado destino 'P:\GestPro'
  limite 120 diskpart /s "$RUNNER_TEMP\\tirar.txt" >/dev/null
  sobre_o_estado sem-pen
  termina_com 0 'mesmo disco dos dados' destino "$pasta"
  sobre_o_estado destino "$pasta"
  passo 'Destino numa pen em exFAT, que sai, e de volta à pasta'
}

acesso() { instalacao acesso | sed -n "s/^  $1: *//p"; }
esperar_estado() { ps "(Get-Service '$1').WaitForStatus('$2', '00:01:00')"; }

cortar_rede
if correr "$(cygpath -w "$servidor")" '/D=C:\GestPro'; then echo 'Instalou numa pasta que todos podem alterar.' >&2; exit 1; fi
ps "if ((Test-Path 'C:\GestPro\pacote') -or (Get-Service GestPro* -ErrorAction SilentlyContinue)) { throw 'Deixou alguma coisa.' }"
passo 'Recusa outra pasta e não deixa nada'

# Como se uma instalação anterior tivesse parado a meio de criar a base.
ps "New-Item -ItemType Directory '$base\\novo\\dados' -Force | Out-Null; Set-Content '$base\\novo\\senha' x"

correr "$(cygpath -w "$servidor")"
ps "if (Test-Path '$base\\novo') { throw 'Ficaram os restos.' }"
passo 'Servidor instalado sem rede, por cima dos restos de uma instalação interrompida'

ps "if ((Get-Service GestProServidor, GestProBaseDados | Where-Object Status -ne Running)) { throw 'Um dos serviços não está a correr.' }
    foreach (\$s in 'GestProServidor', 'GestProBaseDados') {
      \$c = Get-CimInstance Win32_Service -Filter \"Name='\$s'\"
      if (\$c.StartName -ne \"NT SERVICE\\\$s\" -or \$c.StartMode -ne 'Auto') { throw \"\${s}: \$(\$c.StartName), \$(\$c.StartMode)\" }
    }
    \$bd = Get-Process postgres | Where-Object Path -like '$programa\\*'
    \$fora = Get-NetTCPConnection -State Listen -OwningProcess \$bd.Id -ErrorAction SilentlyContinue | Where-Object LocalAddress -ne '127.0.0.1'
    if (-not \$bd -or \$fora) { throw 'A base de dados não corre, ou aceita ligações de fora.' }
    \$vc = \$bd.Modules | Where-Object ModuleName -like 'vcruntime140*' | Where-Object FileName -notlike '$programa\\*'
    if (\$vc) { throw \"O PostgreSQL usa o Visual C++ do sistema: \$(\$vc.FileName)\" }"
passo 'Dois serviços com conta própria e arranque automático, base só local, sem depender do Visual C++ do sistema'

senha="Pv1!$RANDOM$RANDOM"
net user gestprova "$senha" /add >/dev/null
SENHA=$senha ps "
  \$c = New-Object pscredential (\"\$env:COMPUTERNAME\\gestprova\", (ConvertTo-SecureString \$env:SENHA -AsPlainText -Force))
  function Outra(\$comando) { (Start-Process cmd.exe -ArgumentList \"/c \$comando\" -Credential \$c -WorkingDirectory C:\\Windows\\System32 -Wait -PassThru).ExitCode }
  # Lê e escreve onde pode, com os mesmos comandos: o que falha abaixo é por permissões.
  if ((Outra 'type \"$programa\\pacote\\versao.txt\"') -ne 0) { throw 'A outra conta não lê o que devia: a prova não vale.' }
  if ((Outra 'echo x> \"C:\\Users\\Public\\prova x.dll\"') -ne 0) { throw 'A outra conta não escreve onde devia: a prova não vale.' }
  if (\$faltam = 'administrador-da-base.txt', 'servidor.properties', 'dados\\PG_VERSION' | Where-Object { -not (Test-Path \"$base\\\$_\") }) { throw \"Não existe: \$faltam\" }
  foreach (\$f in 'administrador-da-base.txt', 'servidor.properties', 'dados\\PG_VERSION') {
    if ((Outra \"type \"\"$base\\\$f\"\"\") -eq 0) { throw \"Outra conta lê \$f\" }
  }
  if ((Outra 'echo x> \"$programa\\pacote\\java\\bin\\x.dll\"') -eq 0) { throw 'Outra conta escreve ao lado do java.' }"
passo 'Outra conta não lê as palavras-passe nem os dados, nem altera o programa'

impressao=$(acesso 'Impressão digital')
[[ $impressao =~ ^[0-9a-f]{64}$ ]]
limite 400 node instaladores/provar.mjs primeira "$impressao" "$(acesso 'Código de arranque')" "$estado"

# O servidor arranca primeiro e falha sem a base: tem de voltar sozinho quando ela voltar.
ps "Stop-Service GestProServidor, GestProBaseDados; Start-Service GestProServidor; Start-Sleep 15
    if ((Get-Service GestProBaseDados).Status -ne 'Stopped') { throw 'A base arrancou com o servidor: a prova não vale.' }
    if (Get-NetTCPConnection -State Listen -LocalPort 8443 -ErrorAction SilentlyContinue) { throw 'O servidor respondeu sem a base.' }
    Start-Service GestProBaseDados
    foreach (\$i in 1..90) { if (Get-NetTCPConnection -State Listen -LocalPort 8443 -ErrorAction SilentlyContinue) { exit 0 }; Start-Sleep 1 }
    throw 'O servidor não voltou depois da base.'"
esperar_estado GestProServidor Running
"$programa\\pacote\\java\\bin\\java.exe" -version 2>/dev/null
limite 900 powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$programa\\pacote\\instalacao\\gestpro-servico.ps1" arrancar
limite 400 node instaladores/provar.mjs depois "$impressao" "$estado"
passo 'Depois de reiniciar os dois serviços'

copias

# Como ficou quem instalou a primeira versão deste instalador.
ps "sc.exe config GestProServidor depend= GestProBaseDados | Out-Null
    if (-not (Get-Service GestProServidor).ServicesDependedOn) { throw 'A dependência não ficou: a prova não vale.' }"
correr "$(cygpath -w "$servidor")"
ps "if ((Get-Service GestProServidor).ServicesDependedOn) { throw 'O servidor continua a depender da base.' }"
[ "$(acesso 'Impressão digital')" = "$impressao" ]
limite 400 node instaladores/provar.mjs depois "$impressao" "$estado"
passo 'Reinstalado por cima, com os serviços a correr'

# Como se os dados viessem de uma versão anterior: guarda-se uma cópia antes de migrar.
ps "Set-Content '$base\\versao.txt' '0.0.1' -NoNewline"
instalacao instalar
ps "\$c = @(Get-ChildItem '$base\\copias-de-actualizacao\\0.0.1-*.dump')
    if (\$c.Count -ne 1) { throw 'Falta a cópia.' }
    \$l = & '$programa\\pacote\\pgsql\\bin\\pg_restore.exe' --list \$c[0].FullName
    if (-not (\$l -match 'TABLE DATA public fatura ')) { throw 'A cópia não tem as facturas.' }"
limite 400 node instaladores/provar.mjs depois "$impressao" "$estado"
passo 'Actualização com cópia dos dados'

# Como se viessem de uma versão mais recente: recusa-se, e o que está a correr continua.
ps "Set-Content '$base\\versao.txt' '99.0.0' -NoNewline"
if instalacao instalar 2>"$RUNNER_TEMP/recusa.txt" >&2; then echo 'Instalou uma versão antiga por cima de dados novos.' >&2; exit 1; fi
limite 400 node instaladores/provar.mjs depois "$impressao" "$estado"
tr -d '\r\n' <"$RUNNER_TEMP/recusa.txt" | grep -q '99\.0\.0'
# Um ficheiro estragado não passa por primeira instalação.
ps "Set-Content '$base\\versao.txt' ''"
if instalacao instalar 2>"$RUNNER_TEMP/recusa.txt" >&2; then echo 'Aceitou dados sem versão legível.' >&2; exit 1; fi
tr -d '\r\n' <"$RUNNER_TEMP/recusa.txt" | grep -q 'Contacte'
ps "Set-Content '$base\\versao.txt' (Get-Content '$programa\\pacote\\versao.txt') -NoNewline"
passo 'Versão mais antiga recusada'

ps "Stop-Service GestProServidor, GestProBaseDados -Force; Start-Sleep 5; Rename-Item '$base\\dados' fora"
if instalacao instalar 2>"$RUNNER_TEMP/recusa.txt" >&2; then echo 'Criou uma base vazia no lugar dos dados.' >&2; exit 1; fi
tr -d '\r\n' <"$RUNNER_TEMP/recusa.txt" | grep -q 'Faltam os dados'
ps "if (Test-Path '$base\\dados') { throw 'Criou dados novos.' }; Rename-Item '$base\\fora' dados"
passo 'Dados em falta: não cria uma base vazia'

# Uma instalação interrompida antes de registar os serviços, com restos, e o porto da base entretanto ocupado.
instalacao remover
ps "Remove-Item '$base\\versao.txt'; New-Item -ItemType Directory '$base\\novo' | Out-Null; Set-Content '$base\\novo\\senha' x"
node -e 'require("net").createServer().listen(28432, "127.0.0.1"); setTimeout(() => process.exit(), 120000)' & ocupa=$!
sleep 2
instalacao instalar
ps "if (Test-Path '$base\\novo') { throw 'Ficaram os restos.' }
    if (Select-String -Quiet ':28432/' '$base\\servidor.properties') { throw 'Não mudou de porto.' }"
kill "$ocupa" || true
limite 400 node instaladores/provar.mjs depois "$impressao" "$estado"
passo 'Instalação interrompida completada, noutro porto, com os mesmos dados'

# O desinstalador copia-se para uma pasta temporária e volta logo: espera-se pelo fim do trabalho.
ps "Start-Process '$programa\\uninstall.exe' -ArgumentList '/S' -Wait
    foreach (\$i in 1..90) { if (-not (Test-Path '$programa\\uninstall.exe')) { break }; Start-Sleep 1 }
    if (Get-Service GestProServidor, GestProBaseDados -ErrorAction SilentlyContinue) { throw 'Ficou um serviço.' }
    if (Get-NetFirewallRule -Name GestProServidor -ErrorAction SilentlyContinue) { throw 'Ficou a regra da firewall.' }
    if (Test-Path '$programa\\pacote\\servidor.jar') { throw 'Ficou o programa.' }
    if (-not (Test-Path '$base\\dados\\PG_VERSION')) { throw 'Os dados desapareceram.' }"
passo 'Removido, com os dados no sítio'

correr "$(cygpath -w "$servidor")"
limite 400 node instaladores/provar.mjs depois "$impressao" "$estado"
passo 'Voltou a instalar-se, com os mesmos dados'

correr "$(cygpath -w "$posto")"
ps "\$p = Start-Process 'C:\\Program Files\\GestPro\\gestpro-cliente.exe' -PassThru
    foreach (\$i in 1..30) { Start-Sleep 1; \$p.Refresh(); if (\$p.HasExited -or \$p.MainWindowTitle) { break } }
    if (\$p.HasExited -or \$p.MainWindowTitle -ne 'GestPro') { throw \"A janela não abriu: \$(\$p.MainWindowTitle)\" }; Stop-Process \$p"
passo 'Posto instalado, e a janela abre'
