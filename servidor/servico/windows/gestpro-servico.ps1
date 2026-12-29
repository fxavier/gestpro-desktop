# Serviço Windows do servidor GestPro (WinSW). Corre como administrador.
#   gestpro-servico.ps1 instalar -Jar <servidor.jar> -Java <java.exe> -Config <servidor.properties> [-WinSW <WinSW-x64.exe>]
#   gestpro-servico.ps1 arrancar | parar | impressao | remover
# A palavra-passe da base de dados vai no ficheiro de configuração, nunca na linha de comandos.
param(
    [Parameter(Mandatory)][ValidateSet('instalar', 'arrancar', 'parar', 'impressao', 'remover')][string]$Accao,
    [string]$Jar, [string]$Java, [string]$Config, [string]$WinSW
)
$ErrorActionPreference = 'Stop'

$VersaoWinSW = '2.15.0'
$SomaWinSW = '224bc2a25e9a7897cd465fa77e1e042d8fe317e48ab45c6f8ae1f15452f8f99a'
$Nome = 'GestProServidor'
$Conta = "NT SERVICE\$Nome"
$Programa = Join-Path $env:ProgramFiles 'GestPro'
$Base = Join-Path $env:ProgramData 'GestPro'
$Exe = Join-Path $Programa "$Nome.exe"
# SIDs, porque os nomes dos grupos mudam com a língua do Windows.
$Sistema = '*S-1-5-18'
$Administradores = '*S-1-5-32-544'

function Executar([string]$Comando) {
    & $Comando @args
    if ($LASTEXITCODE -ne 0) { throw "$Comando falhou ($LASTEXITCODE)." }
}

switch ($Accao) {
    'instalar' {
        New-Item -ItemType Directory -Force $Programa, $Base, "$Base\logs" | Out-Null
        if (-not $WinSW) {
            $WinSW = Join-Path $Programa 'winsw.download'
            Invoke-WebRequest "https://github.com/winsw/winsw/releases/download/v$VersaoWinSW/WinSW-x64.exe" -OutFile $WinSW
        }
        $soma = (Get-FileHash $WinSW -Algorithm SHA256).Hash
        if ($soma -ne $SomaWinSW) { throw "SHA-256 inesperado do WinSW: $soma" }
        Copy-Item $WinSW $Exe -Force
        Copy-Item $Jar (Join-Path $Programa 'servidor.jar') -Force
        (Get-Content (Join-Path $PSScriptRoot 'gestpro-servidor.xml') -Raw).Replace('@JAVA@', [Security.SecurityElement]::Escape($Java)) |
            Set-Content (Join-Path $Programa "$Nome.xml") -Encoding utf8
        if (-not (Get-Service $Nome -ErrorAction SilentlyContinue)) { Executar $Exe install }
        # Conta virtual do próprio serviço: sem palavra-passe e sem os poderes de LocalSystem.
        Executar sc.exe config $Nome obj= $Conta
        # Quem tenha criado antes a pasta em ProgramData não fica com acesso.
        Executar icacls $Base /setowner $Administradores /q
        Executar icacls $Base /reset /q
        Executar icacls $Base /inheritance:r /grant:r "${Sistema}:(OI)(CI)F" "${Administradores}:(OI)(CI)F" "${Conta}:(OI)(CI)M" /q
        $destino = Join-Path $Base 'servidor.properties'
        # Fecha-se o ficheiro antes de lhe escrever a palavra-passe.
        Set-Content $destino '' -NoNewline
        Executar icacls $destino /inheritance:r /grant:r "${Sistema}:F" "${Administradores}:F" "${Conta}:R" /q
        Set-Content $destino (Get-Content $Config -Raw) -NoNewline
    }
    'arrancar' { Start-Service $Nome }
    'parar' { Stop-Service $Nome }
    'impressao' {
        # A pasta de dados só é do serviço: um administrador lê-a em modo de cópia de segurança (/B).
        $copia = Join-Path ([IO.Path]::GetTempPath()) ([IO.Path]::GetRandomFileName())
        robocopy "$Base\dados" $copia impressao-digital.txt /B /R:0 /W:0 | Out-Null
        if ($LASTEXITCODE -ge 8) { throw "Não foi possível ler a impressão digital ($LASTEXITCODE)." }
        try { Get-Content (Join-Path $copia 'impressao-digital.txt') }
        finally { Remove-Item $copia -Recurse -Force }
        exit 0
    }
    'remover' {
        # Os dados e a configuração ficam em ProgramData\GestPro: nunca se apagam sozinhos.
        if (Get-Service $Nome -ErrorAction SilentlyContinue) {
            Stop-Service $Nome
            Executar $Exe uninstall
        }
        Remove-Item $Programa -Recurse -Force -ErrorAction SilentlyContinue
    }
}
