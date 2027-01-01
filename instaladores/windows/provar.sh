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
normal=$(cygpath -w "$PWD/instaladores/windows/provas/sem-privilegios.ps1") # como numa consola de administrador, e não com os poderes que o bash dá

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
instalacao() { limite 900 powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File "$normal" "$script" "$@" </dev/null | tr -d '\r'; }
correr() { ps "& '$normal'; exit (Start-Process -FilePath '$1' -ArgumentList '/S ${2:-}' -Wait -PassThru).ExitCode"; }

# Só o agente do CI continua a falar com o exterior, e o que vigia a máquina por ele: calado um quarto de hora, o GitHub
# dava-a por perdida, e o trabalho ficava preso até ao limite, sem registo.
cortar_rede() {
  ps "Get-Process Runner.*, hosted-compute-agent*, provjobd*, WaAppAgent, WindowsAzureGuestAgent -ErrorAction SilentlyContinue | ForEach-Object {
        New-NetFirewallRule -DisplayName gestpro-prova -Direction Outbound -Program ([IO.Path]::GetFullPath(\$_.Path)) -Action Allow | Out-Null }
      New-NetFirewallRule -DisplayName gestpro-prova -Direction Outbound -Protocol UDP -RemotePort 53 -Action Allow | Out-Null
      Set-NetFirewallProfile -All -Enabled True -DefaultOutboundAction Block"
  sem_rede
}
sem_rede() { if curl -fsS --max-time 5 https://github.com >/dev/null 2>&1; then echo "A rede não está cortada." >&2; return 1; fi; }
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

# Uma que está na cópia.
primeira_factura() { sed -n 's/.*"facturas":\[{"id":"\([^"]*\)".*/\1/p' "$estado"; }
sem_restos() {
  ps "if (Get-ChildItem 'C:\ProgramData\GestPro' -Filter 'ferramenta-*') { throw 'Ficou a pasta da ferramenta.' }
      if (Get-ScheduledTask 'GestPro*' -ErrorAction SilentlyContinue) { throw 'Ficou a tarefa.' }
      if (Test-Path '$base\em-curso', '$base\reposicao-a-meio' | Where-Object { \$_ }) { throw 'Ficou o trinco ou a marca.' }
      if (Get-CimInstance Win32_Process -Filter \"Name='java.exe' or Name='cmd.exe'\" | Where-Object CommandLine -like '*GestPro\ferramenta-*') { throw 'A ferramenta ainda corre.' }
      foreach (\$r in Get-CimInstance Win32_Process -Filter \"Name='pg_restore.exe'\") {
        if ((Get-Process -Id \$r.ParentProcessId -ErrorAction SilentlyContinue).Name -ne 'java') { throw 'Ficou um pg_restore sem dono.' } }"
}
# interromper <pg_restore|desactivado> <ctrl-c|matar> <acção e argumentos, para «ps»>: pára-a quando o pg_restore da ferramenta já
# corre, ou com o serviço desactivado.
interromper() {
  ps "Add-Type -Namespace Prova -Name Nucleo -MemberDefinition '
        [DllImport(\"kernel32.dll\")] public static extern bool FreeConsole();
        [DllImport(\"kernel32.dll\")] public static extern bool AttachConsole(uint p);
        [DllImport(\"kernel32.dll\")] public static extern bool SetConsoleCtrlHandler(IntPtr h, bool ignorar);
        [DllImport(\"kernel32.dll\")] public static extern bool GenerateConsoleCtrlEvent(uint e, uint g);
        [DllImport(\"ntdll.dll\")] public static extern int NtSuspendProcess(IntPtr p);
        [DllImport(\"ntdll.dll\")] public static extern int NtResumeProcess(IntPtr p);'
      & '$normal'
      [Diagnostics.Process]::EnterDebugMode()
      # Quem lança isto pode ignorar o Ctrl-C, e os filhos herdavam-no.
      [Prova.Nucleo]::SetConsoleCtrlHandler([IntPtr]::Zero, \$false) | Out-Null
      \$p = Start-Process powershell.exe -PassThru -WindowStyle Hidden -ArgumentList ('-NoProfile -ExecutionPolicy Bypass -File \"{0}\" {1}' -f '$script', '$3')
      \$null = \$p.Handle
      \$relogio = [Diagnostics.Stopwatch]::StartNew()
      \$apanhado = \$false
      while (-not \$apanhado -and -not \$p.HasExited -and \$relogio.Elapsed.TotalSeconds -lt 300) {
        if ('$1' -eq 'desactivado') {
          \$apanhado = (Get-CimInstance Win32_Service -Filter \"Name='GestProServidor'\").StartMode -eq 'Disabled'
          continue
        }
        # Suspende-se logo, senão acabava antes de se ver de quem é. O servidor também o usa, na base de prova.
        foreach (\$r in @(Get-Process pg_restore -ErrorAction SilentlyContinue)) {
          try { if ([Prova.Nucleo]::NtSuspendProcess(\$r.Handle) -ne 0) { continue } } catch { continue }
          \$pai = (Get-CimInstance Win32_Process -Filter \"ProcessId=\$(\$r.Id)\").ParentProcessId
          \$apanhado = [bool](Get-CimInstance Win32_Process -Filter \"ProcessId=\$pai\" | Where-Object CommandLine -like '*GestPro\ferramenta-*')
          if (\$apanhado) { break }
          [Prova.Nucleo]::NtResumeProcess(\$r.Handle) | Out-Null
        }
        Start-Sleep -Milliseconds 5
      }
      if (-not \$apanhado) { throw 'Não se apanhou no momento certo: a prova não vale.' }
      if ('$1' -eq 'pg_restore') {
        \$segredos = Get-ChildItem 'C:\ProgramData\GestPro\ferramenta-*\ferramenta.properties'
        if (-not \$segredos) { throw 'Não há ficheiro com as palavras-passe: a prova não vale.' }
      }
      if ('$2' -eq 'matar') {
        Stop-Process \$p -Force; \$p.WaitForExit(); Start-Sleep 1
        if (\$segredos -and (Test-Path \$segredos.FullName)) { throw 'O ficheiro com as palavras-passe ficou.' }
        if ('$1' -eq 'desactivado' -and (Get-CimInstance Win32_Service -Filter \"Name='GestProServidor'\").StartMode -ne 'Disabled') { throw 'O serviço já não estava desactivado: a prova não vale.' }
        if ('$1' -eq 'pg_restore' -and -not (Get-Process pg_restore -ErrorAction SilentlyContinue)) { throw 'O pg_restore acabou com o script: a prova não vale.' }
        exit 0
      }
      [Prova.Nucleo]::FreeConsole() | Out-Null
      if (-not [Prova.Nucleo]::AttachConsole(\$p.Id)) { throw 'Não se chega à consola: a prova não vale.' }
      [Prova.Nucleo]::SetConsoleCtrlHandler([IntPtr]::Zero, \$true) | Out-Null
      [Prova.Nucleo]::GenerateConsoleCtrlEvent(0, 0) | Out-Null
      if (-not \$p.WaitForExit(300000)) { throw 'O Ctrl-C não parou a reposição.' }"
}
servidor_de_volta() {
  ps "\$s = Get-CimInstance Win32_Service -Filter \"Name='GestProServidor'\"; if (\$s.State -ne 'Running' -or \$s.StartMode -ne 'Auto') { throw \"O servidor ficou \$(\$s.State), \$(\$s.StartMode).\" }"
}
# procurar <texto>: em que registos do Windows, desde «desde.txt», e do GestPro aparece. O texto nunca vai nos argumentos.
procurar() {
  PROCURADO=$1 ps "\$desde = [datetime](Get-Content '$RUNNER_TEMP\desde.txt')
    foreach (\$r in 'System', 'Application', 'Security', 'Windows PowerShell', 'Microsoft-Windows-PowerShell/Operational', 'Microsoft-Windows-TaskScheduler/Operational') {
      if (Get-WinEvent -FilterHashtable @{LogName=\$r; StartTime=\$desde} -ErrorAction SilentlyContinue | Where-Object { \$_.ToXml().Contains(\$env:PROCURADO) } | Select-Object -First 1) { \$r } }
    Get-ChildItem 'C:\ProgramData\GestPro\logs' -File | Select-String -SimpleMatch -List \$env:PROCURADO | ForEach-Object Path; exit 0"
}
# Escreve um texto novo nos registos e espera até o encontrar: o «Security» chega atrasado.
controlar() {
  local controlo="CONTROLO-$RANDOM-$RANDOM" visto onde falta prazo
  ps "eventcreate /T INFORMATION /ID 1 /L APPLICATION /SO prova /D '$controlo' | Out-Null
      eventcreate /T INFORMATION /ID 1 /L SYSTEM /SO prova-sistema /D '$controlo' | Out-Null # cada origem é de um só registo
      Write-EventLog -LogName 'Windows PowerShell' -Source PowerShell -EventId 1 -Message '$controlo'
      Register-ScheduledTask '$controlo' -Action (New-ScheduledTaskAction -Execute cmd.exe) | Out-Null; Unregister-ScheduledTask '$controlo' -Confirm:\$false
      Set-Content 'C:\ProgramData\GestPro\logs\controlo.txt' '$controlo'"
  prazo=$((SECONDS + 120))
  while :; do
    visto=$(procurar "$controlo")
    falta=
    for onde in System Application Security 'Windows PowerShell' Microsoft-Windows-PowerShell/Operational Microsoft-Windows-TaskScheduler/Operational 'C:\ProgramData\GestPro\logs\controlo.txt'; do
      grep -qxF -- "$onde" <<<"$visto" || { falta=$onde; break; }
    done
    [ -n "$falta" ] || break
    if [ "$SECONDS" -ge "$prazo" ]; then echo "O controlo não se encontrou em «$falta»: a prova não vale. Encontrou-se em: $visto" >&2; return 1; fi
    sleep 2
  done
  ps "Remove-Item 'C:\ProgramData\GestPro\logs\controlo.txt'"
}

# Daqui em diante, cada «depois» confere também que o servidor continua a ver o destino.
copias() {
  # O nome tem os sinais que o cmd, o PowerShell e a configuração tratam à parte; «ps» quer a plica a dobrar.
  local pasta="C:\\Cópias de segurança\\Loja & Filhos d'Ouro 100% %TEMP%" copia copia_ps series
  local pasta_ps=${pasta//\'/\'\'}
  termina_com 1 'caminho completo' destino copias
  termina_com 1 'pasta dentro do disco' destino 'C:\'
  ps "New-Item -ItemType Directory 'C:\alheia', 'C:\de-outra' | Out-Null; Set-Content 'C:\alheia\carta.txt' x; Set-Content 'C:\de-outra\gestpro-destino.txt' outra"
  termina_com 1 'letras de outra' destino 'C:\conta #{1}'
  # Uma pasta que outra conta tenha criado antes, e ligações para fora dela: nada do que está do outro lado se apaga.
  ps "New-Item -ItemType Directory 'C:\ProgramData\GestPro\ferramenta-b' | Out-Null
      New-Item -ItemType Junction 'C:\ProgramData\GestPro\ferramenta-a' -Value 'C:\alheia' | Out-Null
      New-Item -ItemType Junction 'C:\ProgramData\GestPro\ferramenta-b\dentro' -Value 'C:\alheia' | Out-Null
      icacls 'C:\ProgramData\GestPro' /setowner '*S-1-5-32-546' /q | Out-Null"
  termina_com 1 'foi criado por outra conta' destino 'C:\alheia'
  ps "if (@(Get-ChildItem 'C:\ProgramData\GestPro' -Filter 'ferramenta-*').Count -ne 2) { throw 'Mexeu numa pasta que não é de confiança.' }
      icacls 'C:\ProgramData\GestPro' /setowner '*S-1-5-32-544' /q | Out-Null"
  termina_com 10 'outras coisas' destino 'C:\alheia'
  sem_restos
  ps "if (-not (Test-Path 'C:\alheia\carta.txt')) { throw 'Apagou o que estava do outro lado de uma ligação.' }"
  termina_com 10 'pias de outra Instala' destino 'C:\de-outra'
  ps "if ((icacls 'C:\alheia') -match 'GestProServidor') { throw 'Mudou as permissões de uma pasta alheia.' }
      if ((icacls 'C:\de-outra') -match 'GestProServidor') { throw 'Ficou com acesso ao destino de outra Instalação.' }
      if (Select-String -Quiet GESTPRO_COPIAS '$base\servidor.properties') { throw 'Um destino recusado ficou na configuração.' }"
  sobre_o_estado depois
  passo 'Destinos que não servem recusados, sem mudar permissões nem configuração'

  # Uma pasta vazia que já lá estava, onde o Windows deixa toda a gente apagar.
  ps "New-Item -ItemType Directory 'C:\vazia' | Out-Null
      if (@((Get-Acl 'C:\vazia').Access.IdentityReference.Value | Sort-Object -Unique).Count -le 3) { throw 'Já estava fechada: a prova não vale.' }"
  termina_com 0 'no mesmo disco dos dados' destino 'C:\vazia'
  ps "\$quem = @((Get-Acl 'C:\vazia').Access.IdentityReference.Value | Sort-Object -Unique); if (\$quem.Count -ne 3) { throw \"Outras contas entram no destino: \$quem\" }"
  passo 'Destino numa pasta vazia que já existia, que fica fechada às outras contas'

  termina_com 0 'no mesmo disco dos dados' destino "$pasta"
  if grep -aq 'AVISO: o servi' "$RUNNER_TEMP/dito.txt"; then echo 'Avisou que o serviço não escreve no destino, e ele escreve.' >&2; return 1; fi
  sobre_o_estado destino "$pasta"
  ps "\$l = 'GESTPRO_COPIAS=C:\\\\C\u00f3pias de seguran\u00e7a\\\\Loja & Filhos d''Ouro 100% %TEMP%'
      foreach (\$f in '$base\servidor.properties', 'C:\ProgramData\GestPro\servidor.properties') { if ((Get-Content \$f) -cnotcontains \$l) { throw \"\$f não tem o destino.\" } }
      \$quem = (Get-Acl '$pasta_ps').Access.IdentityReference.Value | Sort-Object -Unique
      if (\$quem.Count -ne 3) { throw \"Outras contas entram no destino: \$quem\" }"
  # Já usada, e com o ficheiro das séries fechado ao serviço: a ferramenta escreve na pasta, mas ele não o renova.
  ps "\$f = '$pasta_ps\registo-series.json'; (Get-FileHash -LiteralPath \$f).Hash | Set-Content '$RUNNER_TEMP\series.txt'
      icacls \$f /inheritance:r /grant:r '*S-1-5-32-544:F' 'NT SERVICE\GestProServidor:R' /q | Out-Null"
  termina_com 0 'veja o estado das c' destino "$pasta"
  grep -aq 'AVISO: o servi' "$RUNNER_TEMP/dito.txt"
  ps "icacls '$pasta_ps\registo-series.json' /reset /q | Out-Null"
  termina_com 0 'no mesmo disco dos dados' destino "$pasta"
  if grep -aq 'AVISO: o servi' "$RUNNER_TEMP/dito.txt"; then echo 'Avisou numa pasta já usada onde o serviço escreve.' >&2; return 1; fi
  ps "if ((Get-FileHash -LiteralPath '$pasta_ps\registo-series.json').Hash -ne (Get-Content '$RUNNER_TEMP\series.txt')) { throw 'O registo das séries mudou.' }"
  sobre_o_estado depois
  passo 'Numa pasta já usada, avisa se o serviço não escreve lá e cala-se se escreve'
  passo 'Destino numa pasta com espaços, acentos e outros sinais, fechada às outras contas'

  sobre_o_estado copiar
  copia=$pasta\\$(sed -n 's/.*"copia":{"nome":"\([^"]*\)".*/\1/p' "$estado")
  sobre_o_estado depois
  copia_ps=${copia//\'/\'\'}
  ps "Copy-Item -Recurse -LiteralPath '$copia_ps' '$pasta_ps\estragada'; Add-Content '$pasta_ps\estragada\base.cms' x"
  termina_com 3 'Escolha outra' repor "$pasta\\estragada"
  sobre_o_estado depois
  passo 'Cópia feita e provada; uma estragada recusa-se e o servidor volta com os mesmos dados'

  # Numa consola em UTF-8, o que a ferramenta diz chega com os acentos certos.
  ps "[Console]::OutputEncoding = New-Object Text.UTF8Encoding \$false; & '$script' repor '$pasta_ps\estragada'; if (\$LASTEXITCODE -ne 3) { throw \"Saiu com \$LASTEXITCODE\" }; exit 0" >"$RUNNER_TEMP/acentos.txt"
  grep -qF 'Esta pasta não é uma cópia completa, ou está estragada.' "$RUNNER_TEMP/acentos.txt" || { cat "$RUNNER_TEMP/acentos.txt" >&2; return 1; }
  ps "Copy-Item -Recurse -LiteralPath '$copia_ps' '$pasta_ps\sem-base'; Remove-Item -LiteralPath '$pasta_ps\sem-base\base.cms'"
  termina_com 3 'base.cms' repor "$pasta\\sem-base"
  if grep -aq 'conta do servi' "$RUNNER_TEMP/dito.txt"; then echo 'Culpa as permissões de uma cópia incompleta.' >&2; return 1; fi
  ps "Remove-Item -Recurse -LiteralPath '$pasta_ps\sem-base'
      Copy-Item -Recurse -LiteralPath '$copia_ps' '$pasta_ps\fechada'; icacls '$pasta_ps\fechada\base.cms' /inheritance:r /grant:r '*S-1-5-32-544:F' /q | Out-Null"
  termina_com 3 'o consegue ler esta c' repor "$pasta\\fechada"
  ps "Remove-Item -Recurse -LiteralPath '$pasta_ps\fechada'"
  passo 'Os textos da ferramenta chegam com os acentos certos, uma cópia sem a base recusa-se logo, e só se culpam as permissões quando são elas'

  # Com outra operação a decorrer, nenhuma mexe em nada, e o servidor nem pára.
  ps "\$antes = (Get-CimInstance Win32_Service -Filter \"Name='GestProServidor'\").ProcessId
      \$f = [IO.File]::Open('$base\em-curso', 'OpenOrCreate', 'Write', 'None')
      \$ErrorActionPreference = 'Continue' # com «Stop», o que o outro escreve nos erros parava isto
      foreach (\$a in @('destino', 'C:\outra'), @('repor', '$copia_ps'), @('instalar'), @('parar')) {
        \$dito = (powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File '$script' @a 2>&1 | Out-String) -replace '\s', ''
        if (\$LASTEXITCODE -ne 1 -or -not \$dito.Contains('mudan') -or -not \$dito.Contains('Nadafoialterado')) { Write-Host \"\$a saiu com \${LASTEXITCODE}: \$dito\"; exit 1 }
      }
      if ((Test-Path 'C:\outra') -or (Get-CimInstance Win32_Service -Filter \"Name='GestProServidor'\").ProcessId -ne \$antes) { Write-Host 'O segundo mexeu em alguma coisa.'; exit 1 }
      exit 0"
  # O passo do instalador depois de trocar os programas espera pelo trinco, e se desistir não diz que nada mudou.
  grep -q 'instalar -Espera 300"' instaladores/windows/servidor.nsh
  ps "\$f = [IO.File]::Open('$base\em-curso', 'OpenOrCreate', 'Write', 'None')
      \$ErrorActionPreference = 'Continue'
      \$dito = (powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File '$script' instalar -Espera 2 2>&1 | Out-String) -replace '\s', ''
      if (\$LASTEXITCODE -ne 1 -or -not \$dito.Contains('foramtrocados') -or \$dito.Contains('Nadafoialterado')) { Write-Host \"\${LASTEXITCODE}: \$dito\"; exit 1 }; exit 0"
  ps "\$f = [IO.File]::Open('$base\em-curso', 'OpenOrCreate', 'Write', 'None'); Set-Content '$RUNNER_TEMP\preso.txt' x; Start-Sleep 20" & local preso=$!
  ps "foreach (\$i in 1..100) { if (Test-Path '$RUNNER_TEMP\preso.txt') { exit 0 }; Start-Sleep -Milliseconds 200 }; throw 'Ninguém prendeu o trinco.'"
  termina_com 0 'espera-se que acabe' instalar -Espera 300
  wait "$preso"
  sobre_o_estado depois
  passo 'Duas operações ao mesmo tempo: a segunda recusa, diz porquê e não mexe em nada'
  interromper pg_restore ctrl-c "repor \"$copia_ps\" -SemSalvaguarda"
  sem_restos
  esperar_estado GestProServidor Running
  sobre_o_estado depois
  passo 'Ctrl-C com o pg_restore a correr: nada fica, e o servidor volta com os mesmos dados'
  # Uma recusa antes de tocar no servidor também o tem de deixar a correr.
  interromper pg_restore matar "repor \"$copia_ps\" -SemSalvaguarda"
  termina_com 1 'a pasta de uma c' repor 'C:\alheia'
  grep -aq 'o chegou a dizer que trocou a base' "$RUNNER_TEMP/dito.txt"
  servidor_de_volta
  sem_restos
  sobre_o_estado depois
  passo 'Script morto a meio: o ficheiro com as palavras-passe vai com ele, e a vez seguinte limpa o resto'
  # Parar desactiva o serviço por instantes. Morto aí, ficava desactivado para sempre.
  interromper desactivado matar "destino \"$pasta_ps\""
  termina_com 1 'caminho completo' destino copias
  grep -aq 'de destino foi interrompida' "$RUNNER_TEMP/dito.txt"
  servidor_de_volta
  sem_restos
  interromper desactivado matar "repor \"$copia_ps\""
  termina_com 1 'a pasta de uma c' repor 'C:\alheia'
  servidor_de_volta
  sem_restos
  sobre_o_estado depois
  passo 'Script morto com o serviço desactivado, em «destino» e em «repor»: a vez seguinte volta a activá-lo, mesmo que recuse o comando'
  termina_com 8 'passou do limite' repor "$copia" -SemSalvaguarda -Limite 1
  servidor_de_volta
  sem_restos
  sobre_o_estado depois
  passo 'Passado o limite, a ferramenta acaba e o servidor volta com os mesmos dados'

  series=$(nos_dados series)
  [ -n "$series" ]
  termina_com 0 'gestpro_antes_' repor "$copia"
  [ "$(nos_dados series)" = "$series" ]
  # O que havia antes de repor volta-se a pôr, com o mesmo comando.
  local salvaguarda
  salvaguarda=$(ps "robocopy 'C:\ProgramData\GestPro\dados\salvaguardas' 'C:\nada' /L /S /B /FP /NDL /NJH /NJS /NP /R:0 /W:0 |
      Where-Object { \$_.Trim() -like '*manifesto.json' } | ForEach-Object { \$_.Split([char]92)[-2] }; exit 0")
  [ "$(wc -w <<<"$salvaguarda")" -eq 1 ]
  salvaguarda="C:\\ProgramData\\GestPro\\dados\\salvaguardas\\$salvaguarda"
  # E di-lo, de uma forma que o Windows 10 e o 11 também aceitam: lá, por omissão, não se corre um .ps1 directamente.
  grep -aqF -- "-ExecutionPolicy Bypass -File \"$script\" repor \"$salvaguarda\"" "$RUNNER_TEMP/dito.txt"
  termina_com 0 'outra vez a responder' repor "$salvaguarda" -SemSalvaguarda
  sobre_o_estado salvaguarda
  passo 'A salvaguarda repõe-se, e volta tudo o que havia'
  termina_com 0 'gestpro_antes_' repor "$copia"
  # O que se diz para apagar o que ficou é mesmo assim que se apaga.
  tr -d '\r' <"$RUNNER_TEMP/dito.txt" | grep -aE '^  (\$env:PGPASSWORD|robocopy) ' >"$RUNNER_TEMP/restos.ps1"
  [ "$(wc -l <"$RUNNER_TEMP/restos.ps1")" -eq 4 ] # três bases e as salvaguardas
  ps "$(grep -a 'DROP DATABASE' "$RUNNER_TEMP/restos.ps1")
      exit \$LASTEXITCODE" | grep -q 'DROP DATABASE'
  # Sem bases guardadas, as salvaguardas dizem-se na mesma, também quando a reposição falha.
  termina_com 3 'gestpro-vazia' repor "$pasta\\estragada"
  if grep -aq 'DROP DATABASE' "$RUNNER_TEMP/dito.txt"; then echo 'Manda apagar uma base que já não existe.' >&2; return 1; fi
  ps "$(grep -a robocopy "$RUNNER_TEMP/restos.ps1") | Out-Null
      if (\$LASTEXITCODE -ge 8) { throw \"robocopy \$LASTEXITCODE\" }; exit 0"
  [ -z "$(nos_dados salvaguardas)" ]
  [ -n "$(nos_dados faturas)" ]
  # Um PDF que não cabe na memória pára a ferramenta depois da troca.
  local pdf
  pdf=$(primeira_factura).pdf
  nos_dados faturas | grep -q "^$pdf "
  ps "New-Item -ItemType Directory 'C:\grande' | Out-Null
      fsutil file createnew 'C:\grande\\$pdf' 3221225472 | Out-Null
      if (\$LASTEXITCODE) { throw 'fsutil' }
      robocopy 'C:\grande' 'C:\ProgramData\GestPro\dados\faturas' /B /R:0 /W:0 | Out-Null
      if (\$LASTEXITCODE -ge 8) { throw \"robocopy \$LASTEXITCODE\" }; Remove-Item -Recurse 'C:\grande'; exit 0"
  termina_com 8 'parou antes de acabar os documentos' repor "$copia" -SemSalvaguarda
  grep -aq 'no lugar. Faltam os documentos' "$RUNNER_TEMP/dito.txt"
  if grep -aq 'o chegou ao fim' "$RUNNER_TEMP/dito.txt"; then echo 'Diz que não chegou ao fim, e a base já é a da cópia.' >&2; return 1; fi
  esvaziar_nos_dados faturas
  termina_com 0 'outra vez a responder' repor "$copia" -SoDocumentos
  sobre_o_estado reposta
  passo 'Cópia reposta: os dados voltaram, as séries não se tocaram e nada se emitiu até se decidir'

  # Como noutro computador: sem a chave desta máquina, só o Código de recuperação a abre.
  esvaziar_nos_dados copias
  termina_com 5 'Repita com o' repor "$copia"
  local codigo
  codigo=$(sed -n 's/.*"codigoRecuperacao":"\([^"]*\)".*/\1/p' "$estado")
  [ -n "$codigo" ]
  # Com o Windows a registar as linhas de comandos e o que o PowerShell corre. Primeiro, que se encontra o que lá está.
  ps "(Get-Date).ToString('o') | Set-Content '$RUNNER_TEMP\desde.txt'
      \$linhas = New-Item -Force 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Policies\System\Audit'
      New-ItemProperty -Force -Path \$linhas.PSPath -Name ProcessCreationIncludeCmdLine_Enabled -Value 1 -PropertyType DWord | Out-Null
      \$blocos = New-Item -Force 'HKLM:\SOFTWARE\Policies\Microsoft\Windows\PowerShell\ScriptBlockLogging'
      New-ItemProperty -Force -Path \$blocos.PSPath -Name EnableScriptBlockLogging -Value 1 -PropertyType DWord | Out-Null
      auditpol /set '/subcategory:{0CCE922B-69AE-11D9-BED3-505054503030}' /success:enable | Out-Null
      if (\$LASTEXITCODE) { throw 'auditpol' }
      wevtutil sl Microsoft-Windows-TaskScheduler/Operational /e:true; if (\$LASTEXITCODE) { throw 'wevtutil' }"
  controlar
  GESTPRO_CODIGO_DE_RECUPERACAO=$codigo termina_com 0 'fica a valer' repor "$copia" -SemSalvaguarda
  # Sem outro programa, que o levava na linha de comandos.
  if [[ $(<"$RUNNER_TEMP/dito.txt") == *"$codigo"* ]]; then echo 'O Código aparece no que se mostra.' >&2; return 1; fi
  # Os registos chegam atrasados: quando lá está o que se escreveu depois do «repor», também já lá está o que ele deixou.
  controlar
  local visto
  visto=$(procurar "$codigo")
  if [ -n "$visto" ]; then echo "O Código ficou registado: $visto" >&2; return 1; fi
  [ "$(procurar 'GestPro - copias' | grep -c TaskScheduler)" = 1 ] # as tarefas registaram-se
  # Com as séries por decidir, o serviço não escreve num destino novo, e é normal.
  termina_com 0 'depois de o administrador decidir as s' destino 'C:\depois de repor'
  termina_com 0 'no mesmo disco dos dados' destino "$pasta"
  sobre_o_estado reposta
  sem_restos
  passo 'O Código não fica em nenhum registo; cópia reposta com o Código de recuperação, e nada fica da ferramenta'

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
sem_rede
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
  Set-Content '$base\\em-curso' x # o trinco, que só existe durante uma operação
  if (\$faltam = 'administrador-da-base.txt', 'servidor.properties', 'em-curso', 'dados\\PG_VERSION' | Where-Object { -not (Test-Path \"$base\\\$_\") }) { throw \"Não existe: \$faltam\" }
  foreach (\$f in 'administrador-da-base.txt', 'servidor.properties', 'em-curso', 'dados\\PG_VERSION') {
    if ((Outra \"type \"\"$base\\\$f\"\"\") -eq 0) { throw \"Outra conta lê \$f\" }
  }
  if ((Outra 'echo x>> \"$base\\em-curso\"') -eq 0) { throw 'Outra conta abre o trinco.' }
  Remove-Item '$base\\em-curso'
  if ((Outra 'echo x>> \"$base\\em-curso\"') -eq 0) { throw 'Outra conta cria o trinco.' }
  if ((Outra 'echo x> \"$programa\\pacote\\java\\bin\\x.dll\"') -eq 0) { throw 'Outra conta escreve ao lado do java.' }"
passo 'Outra conta não lê as palavras-passe nem os dados, nem prende o trinco, nem altera o programa'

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
