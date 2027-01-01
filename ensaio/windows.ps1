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
function Actual($v) { Set-Content -NoNewline (Join-Path $Versoes 'actual.txt') $v }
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

# ---- A: modo passivo, processo ja elevado
Instalar '0.1.0'
New-Item -ItemType Directory -Force $dados | Out-Null; Copy-Item $json $dados
$inicio = Get-Date
Start-Process $exe 'argumento-do-ensaio'
$reabriu = Ate $log 'versao=0\.2\.0' 240
Espera "A passivo: ficou a 0.2.0 em $([int]((Get-Date) - $inicio).TotalSeconds) s (ficheiro $(Versao), registo $(Registada))" ((Versao) -eq '0.2.0' -and (Registada) -eq '0.2.0')
Espera 'A passivo: reabriu sozinha na 0.2.0' $reabriu
$null = Ate $log 'SEM_ACTUALIZACAO' 20
Get-CimInstance Win32_Process -Filter "Name = 'gestpro-cliente.exe'" | ForEach-Object { Diz "reaberta: $($_.CommandLine); dono $((Invoke-CimMethod $_ GetOwner).User)" }
Get-Content $log; Parar

# ---- B: modo silencioso (a 0.2.0 foi construida assim)
Actual '0.3.0'
Start-Process $exe
$reabriu = Ate $log 'versao=0\.3\.0' 240
Espera "B silencioso: ficou a 0.3.0 (ficheiro $(Versao), registo $(Registada))" ((Versao) -eq '0.3.0')
Espera 'B silencioso: reabriu sozinha na 0.3.0' $reabriu
Get-Content $log; Parar

# ---- C: utilizador sem privilegios, com a elevacao recusada pela politica (equivale a responder Nao)
$p = Start-Process 'C:\Program Files\GestPro\uninstall.exe' '/S' -Wait -PassThru; Start-Sleep 8
Actual '0.2.0'; Instalar '0.1.0'
Set-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Policies\System' ConsentPromptBehaviorUser 0
$senha = 'Aa1!' + [guid]::NewGuid().ToString('N').Substring(0, 20)
$segura = ConvertTo-SecureString $senha -AsPlainText -Force
New-LocalUser posto -Password $segura | Out-Null
Add-LocalGroupMember -SID 'S-1-5-32-545' -Member posto -ErrorAction SilentlyContinue
$credencial = [pscredential]::new('posto', $segura)
Start-Process cmd.exe '/c exit' -Credential $credencial -LoadUserProfile -WorkingDirectory C:\ -Wait
$dadosPosto = 'C:\Users\posto\AppData\Local\mz.gestpro.cliente'
New-Item -ItemType Directory -Force $dadosPosto | Out-Null; Copy-Item $json $dadosPosto
icacls $dadosPosto /grant 'posto:(OI)(CI)F' | Out-Null
Start-Process $exe -Credential $credencial -LoadUserProfile -WorkingDirectory C:\
$acabou = Ate "$dadosPosto\ensaio.log" 'CONTINUA_ABERTA' 120
Espera "C sem elevacao: o plugin devolve erro e a aplicacao continua" ($acabou -and (Select-String -Quiet ERRO_INSTALAR "$dadosPosto\ensaio.log"))
Espera "C sem elevacao: fica a 0.1.0 (ficheiro $(Versao), registo $(Registada))" ((Versao) -eq '0.1.0')
Diz "C: janelas da aplicacao ainda vivas: $(@(Get-Process gestpro-cliente -ErrorAction SilentlyContinue).Count)"
if (Test-Path "$dadosPosto\ensaio.log") { Get-Content "$dadosPosto\ensaio.log" } else { Diz 'C: nao ha registo'; Get-WinEvent -FilterHashtable @{LogName='Application'; Level=2} -MaxEvents 5 -ErrorAction SilentlyContinue | Format-List Message }
Get-ChildItem 'C:\Users\posto\AppData\Local\Temp' -Recurse -Filter '*installer*' -ErrorAction SilentlyContinue | ForEach-Object { Diz "sobrou: $($_.FullName)" }
Parar; Remove-LocalUser posto
Write-Host '--- pedidos ao servidor'; Get-Content "$Provas\servidor.log", "$Provas\servidor.err"
Stop-Process $servidor
exit [int]($script:falhas -gt 0)
