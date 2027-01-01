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

# Abre a aplicacao noutra conta, com o ambiente dela: o processo herdava o de quem o lanca.
function CriarConta($nome, $grupo) {
  $segura = ConvertTo-SecureString ('Aa1!' + [guid]::NewGuid().ToString('N').Substring(0, 20)) -AsPlainText -Force
  New-LocalUser $nome -Password $segura | Out-Null
  Add-LocalGroupMember -SID $grupo -Member $nome -ErrorAction SilentlyContinue
  $credencial = [pscredential]::new($nome, $segura)
  Start-Process cmd.exe '/c exit' -Credential $credencial -LoadUserProfile -WorkingDirectory C:\ -Wait
  $perfil = (Get-ItemProperty "HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\ProfileList\$((Get-LocalUser $nome).SID.Value)").ProfileImagePath
  $pasta = "$perfil\AppData\Local\mz.gestpro.cliente"
  New-Item -ItemType Directory -Force $pasta | Out-Null; Copy-Item $json $pasta
  Set-Content "$pasta\abrir.cmd" @("set USERPROFILE=$perfil", "set LOCALAPPDATA=$perfil\AppData\Local", "set APPDATA=$perfil\AppData\Roaming",
    "set TEMP=$perfil\AppData\Local\Temp", "set TMP=$perfil\AppData\Local\Temp", "set USERNAME=$nome", "`"$exe`" 2>`"$pasta\erros.txt`"", "echo saida %ERRORLEVEL% >`"$pasta\saida.txt`"")
  icacls $pasta /grant "${nome}:(OI)(CI)F" /T | Out-Null
  return @{ nome = $nome; credencial = $credencial; pasta = $pasta; log = "$pasta\ensaio.log"; temp = "$perfil\AppData\Local\Temp" }
}
function AbrirComo($conta) {
  Remove-Item $conta.log -ErrorAction SilentlyContinue
  Start-Process cmd.exe "/c `"$($conta.pasta)\abrir.cmd`"" -Credential $conta.credencial -LoadUserProfile -WorkingDirectory C:\
}
function Mostrar($conta) {
  Janela
  Get-Content $conta.log, "$($conta.pasta)\erros.txt", "$($conta.pasta)\saida.txt" -ErrorAction SilentlyContinue
  Get-ChildItem $conta.temp -Recurse -Filter '*installer*' -ErrorAction SilentlyContinue | ForEach-Object { Diz "sobrou: $($_.FullName)" }
}

$posto = CriarConta 'posto' 'S-1-5-32-545'
# ---- C: conta sem privilegios, elevacao recusada pela politica (o que a aplicacao recebe e o mesmo de responder Nao)
# ---- D: a mesma conta, com o pedido do Windows aberto e ninguem a responder
foreach ($caso in @(@('C recusada pela politica', 0), @('D pedido sem resposta', 3))) {
  Set-ItemProperty $politica ConsentPromptBehaviorUser $caso[1]
  $inicio = Get-Date; AbrirComo $posto
  $acabou = Ate $posto.log 'CONTINUA_ABERTA' 240
  Diz "$($caso[0]): $([int]((Get-Date) - $inicio).TotalSeconds) s; consent.exe a correr: $(@(Get-Process consent -ErrorAction SilentlyContinue).Count)"
  Espera "$($caso[0]): o plugin devolve erro e a aplicacao continua" ($acabou -and (Select-String -Quiet ERRO_INSTALAR $posto.log))
  Espera "$($caso[0]): fica a 0.1.0 (ficheiro $(Versao), registo $(Registada))" ((Versao) -eq '0.1.0')
  Mostrar $posto; Parar; Get-Process consent -ErrorAction SilentlyContinue | Stop-Process -Force
}

# ---- E: administrador com o processo sem elevacao; a politica desta maquina eleva sem perguntar. Modo passivo
$gerente = CriarConta 'gerente' 'S-1-5-32-544'
$inicio = Get-Date; AbrirComo $gerente
$fim = (Get-Date).AddSeconds(120)
while ((Get-Date) -lt $fim -and (Registada) -ne '0.2.0') { $null = Ate $gerente.log 'nunca' 1 }
Espera "E passivo, de nivel medio: ficou a 0.2.0 em $([int]((Get-Date) - $inicio).TotalSeconds) s (ficheiro $(Versao), registo $(Registada))" ((Versao) -eq '0.2.0')
Start-Sleep 10
Get-CimInstance Win32_Process -Filter "Name = 'gestpro-cliente.exe'" | ForEach-Object { Diz "reaberta: $($_.CommandLine); dono $((Invoke-CimMethod -InputObject $_ -MethodName GetOwner).User)" }
Mostrar $gerente; Write-Host '--- registo do dono do ambiente de trabalho'; Get-Content $log -ErrorAction SilentlyContinue; Parar
Remove-LocalUser posto; Remove-LocalUser gerente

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
