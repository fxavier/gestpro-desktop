# ENSAIO. So no CI. windows.ps1 <pasta das versoes> <pasta TLS> <pasta das provas>
param($Versoes, $Tls, $Provas)
$ErrorActionPreference = 'Continue'
if ($env:CI -ne 'true') { throw 'So no CI.' }
$script:falhas = 0
New-Item -ItemType Directory -Force $Provas | Out-Null
function Diz($t) { Write-Host "RESULTADO $t" }
function Espera($t, $ok) { if ($ok) { Diz "OK $t" } else { Diz "FALHOU $t"; $script:falhas++ } }
$exe = 'C:\Program Files\GestPro\gestpro-cliente.exe'
function Versao { if (Test-Path $exe) { (Get-Item $exe).VersionInfo.ProductVersion } else { 'nenhuma' } }
function Registada { (Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\GestPro' -ErrorAction SilentlyContinue).DisplayVersion }
function Actual($v) { [IO.File]::WriteAllText((Join-Path $Versoes 'actual.txt'), $v) }
function Instalar($v) { $p = Start-Process (Join-Path $Versoes "$v\pacote.exe") '/S' -Wait -PassThru; Diz "instalada $v em silencio: saida $($p.ExitCode), ficheiro $(Versao), registo $(Registada)" }
function Parar { Get-Process gestpro-cliente -ErrorAction SilentlyContinue | Stop-Process -Force; Start-Sleep 2 }
$vistos = @{}
# Espera por um texto no registo, e apanha a linha de comandos do instalador enquanto corre.
function Ate($log, $padrao, $segundos) {
  $fim = (Get-Date).AddSeconds($segundos)
  while ((Get-Date) -lt $fim) {
    Get-CimInstance Win32_Process -Filter "Name like '%installer%' or Name = 'consent.exe'" | ForEach-Object {
      if (-not $vistos[$_.ProcessId]) { $vistos[$_.ProcessId] = 1; Diz "processo: $($_.Name) $($_.CommandLine)" } }
    if ((Test-Path $log) -and (Select-String -Quiet $padrao $log)) { return $true }
    Start-Sleep -Milliseconds 300
  }
  return $false
}

$uac = Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Policies\System'
Diz "UAC: EnableLUA=$($uac.EnableLUA) Admin=$($uac.ConsentPromptBehaviorAdmin) User=$($uac.ConsentPromptBehaviorUser); $([Environment]::OSVersion.VersionString)"
Diz "nivel: $((whoami /groups | Select-String 'Mandatory Label') -replace '\s+', ' '); sessao $((Get-Process -Id $PID).SessionId); explorer: $(@(Get-Process explorer -ErrorAction SilentlyContinue).Count)"

Actual '0.2.0'
$json = Join-Path $Provas 'ensaio.json'
$servidor = Start-Process node -ArgumentList "`"$PSScriptRoot\servidor.mjs`" `"$Versoes`" `"$Tls`" `"$json`"" -PassThru -NoNewWindow -RedirectStandardOutput "$Provas\servidor.log" -RedirectStandardError "$Provas\servidor.err"
while (-not (Test-Path $json)) { Start-Sleep 1 }
$dados = "$env:LOCALAPPDATA\mz.gestpro.cliente"
$log = "$dados\ensaio.log"

$politica = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Policies\System'
# Pelo Explorador, para arrancar sem privilegios, como quem faz duplo clique.
function Abrir { Start-Process explorer.exe "`"$exe`"" }
function Janela { Get-Process gestpro-cliente -ErrorAction SilentlyContinue | ForEach-Object { Diz "janela: pid $($_.Id), titulo '$($_.MainWindowTitle)', responde $($_.Responding)" } }
Instalar '0.1.0'
New-Item -ItemType Directory -Force $dados | Out-Null; Copy-Item $json $dados

# ---- D: administrador sem elevacao, e ninguem responde ao pedido do Windows
Set-ItemProperty $politica ConsentPromptBehaviorAdmin 5
$inicio = Get-Date; Abrir
$acabou = Ate $log 'CONTINUA_ABERTA|versao=0\.2\.0' 240
Diz "D: $([int]((Get-Date) - $inicio).TotalSeconds) s ate ao fim"
Espera 'D elevacao sem resposta: o plugin devolve erro e a aplicacao continua' ($acabou -and (Select-String -Quiet ERRO_INSTALAR $log))
Espera "D: fica a 0.1.0 (ficheiro $(Versao), registo $(Registada))" ((Versao) -eq '0.1.0')
Janela; Get-Content $log; Parar; Get-Process consent -ErrorAction SilentlyContinue | Stop-Process -Force
Remove-Item $log -ErrorAction SilentlyContinue
Set-ItemProperty $politica ConsentPromptBehaviorAdmin 0

# ---- C: utilizador sem privilegios, com a elevacao recusada pela politica (equivale a responder Nao)
Set-ItemProperty $politica ConsentPromptBehaviorUser 0
$segura = ConvertTo-SecureString ('Aa1!' + [guid]::NewGuid().ToString('N').Substring(0, 20)) -AsPlainText -Force
New-LocalUser posto -Password $segura | Out-Null
Add-LocalGroupMember -SID 'S-1-5-32-545' -Member posto -ErrorAction SilentlyContinue
$credencial = [pscredential]::new('posto', $segura)
Start-Process cmd.exe '/c exit' -Credential $credencial -LoadUserProfile -WorkingDirectory C:\ -Wait
$sid = (Get-LocalUser posto).SID.Value
$perfil = (Get-ItemProperty "HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\ProfileList\$sid").ProfileImagePath
$dadosPosto = "$perfil\AppData\Local\mz.gestpro.cliente"
New-Item -ItemType Directory -Force $dadosPosto | Out-Null; Copy-Item $json $dadosPosto
icacls $dadosPosto /grant 'posto:(OI)(CI)F' | Out-Null
# O processo herda o ambiente de quem o lanca: sem isto usava a pasta temporaria do outro utilizador.
$guiao = "$dadosPosto\abrir.cmd"
Set-Content $guiao @("set USERPROFILE=$perfil", "set LOCALAPPDATA=$perfil\AppData\Local", "set APPDATA=$perfil\AppData\Roaming",
  "set TEMP=$perfil\AppData\Local\Temp", "set TMP=$perfil\AppData\Local\Temp", 'set USERNAME=posto',
  "`"$exe`" 2>`"$dadosPosto\erros.txt`"", "echo saida %ERRORLEVEL% >`"$dadosPosto\saida.txt`"")
Start-Process cmd.exe "/c `"$guiao`"" -Credential $credencial -LoadUserProfile -WorkingDirectory C:\
$acabou = Ate "$dadosPosto\ensaio.log" 'CONTINUA_ABERTA' 90
Espera 'C utilizador sem privilegios, elevacao recusada: o plugin devolve erro e a aplicacao continua' ($acabou -and (Select-String -Quiet ERRO_INSTALAR "$dadosPosto\ensaio.log"))
Espera "C: fica a 0.1.0 (ficheiro $(Versao), registo $(Registada))" ((Versao) -eq '0.1.0')
Janela
Get-Content "$dadosPosto\ensaio.log", "$dadosPosto\erros.txt", "$dadosPosto\saida.txt" -ErrorAction SilentlyContinue
Get-ChildItem "$perfil\AppData\Local\Temp" -Recurse -Filter '*installer*' -ErrorAction SilentlyContinue | ForEach-Object { Diz "sobrou: $($_.FullName)" }
Parar; Remove-LocalUser posto

# ---- A: modo passivo, a partir de um processo sem elevacao; a politica desta maquina eleva sem perguntar
$inicio = Get-Date; Abrir
$reabriu = Ate $log 'versao=0\.2\.0' 200
Espera "A passivo: ficou a 0.2.0 em $([int]((Get-Date) - $inicio).TotalSeconds) s (ficheiro $(Versao), registo $(Registada))" ((Versao) -eq '0.2.0' -and (Registada) -eq '0.2.0')
Espera 'A passivo: reabriu sozinha na 0.2.0' $reabriu
$null = Ate $log 'SEM_ACTUALIZACAO' 20
Get-CimInstance Win32_Process -Filter "Name = 'gestpro-cliente.exe'" | ForEach-Object { Diz "reaberta: $($_.CommandLine); dono $((Invoke-CimMethod -InputObject $_ -MethodName GetOwner).User)" }
Janela; Get-Content $log; Parar

# ---- B: modo silencioso (a 0.2.0 foi construida assim)
Actual '0.3.0'; Abrir
$reabriu = Ate $log 'versao=0\.3\.0' 200
Espera "B silencioso: ficou a 0.3.0 (ficheiro $(Versao), registo $(Registada))" ((Versao) -eq '0.3.0')
Espera 'B silencioso: reabriu sozinha na 0.3.0' $reabriu
Get-Content $log; Parar
Get-ChildItem $env:TEMP -Recurse -Filter '*-installer.exe' -ErrorAction SilentlyContinue | ForEach-Object { Diz "sobrou: $($_.FullName)" }

Write-Host '--- pedidos ao servidor'; Get-Content "$Provas\servidor.log", "$Provas\servidor.err"
Stop-Process $servidor
exit [int]($script:falhas -gt 0)
