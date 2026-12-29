# Serviço Windows do servidor GestPro (WinSW). Corre como administrador.
#   gestpro-servico.ps1 instalar -Jar <servidor.jar> -Java <java.exe> -Config <servidor.properties> [-WinSW <WinSW-x64.exe>]
#   gestpro-servico.ps1 arrancar | parar | estado | impressao | codigo | remover
# O <java.exe> indicado é de confiança: o serviço passa a executá-lo. Deve estar onde só administradores escrevem.
# A palavra-passe da base de dados vai no ficheiro de configuração, nunca na linha de comandos.
param(
    [Parameter(Mandatory)][ValidateSet('instalar', 'arrancar', 'parar', 'estado', 'impressao', 'codigo', 'remover')][string]$Accao,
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

# Quem é dono de um ficheiro pode sempre voltar a dar acesso a si próprio: em ProgramData, onde qualquer
# utilizador cria pastas, só se aceita o que é do sistema, dos administradores, de quem instala ou do serviço.
function Exigir-Confianca([IO.FileSystemInfo]$Item) {
    if ($Item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw "«$($Item.FullName)» é uma ligação para outro sítio. Apague-a e volte a instalar."
    }
    $servico = [regex]::Match((sc.exe showsid $Nome | Out-String), 'S-1-5-80-[\d-]+').Value
    $aceites = 'S-1-5-18', 'S-1-5-32-544', [Security.Principal.WindowsIdentity]::GetCurrent().User.Value, $servico
    $dono = (Get-Acl -LiteralPath $Item.FullName).GetOwner([Security.Principal.SecurityIdentifier]).Value
    if ($aceites -notcontains $dono) {
        throw "«$($Item.FullName)» foi criado por outra conta ($dono). Não se instala por cima: mude-lhe o nome ou apague-o."
    }
}

# A pasta de dados e a de arranque são só do serviço: um administrador lê-as em modo de cópia de segurança (/B).
function Ler-DoServico([string]$Pasta, [string]$Ficheiro) {
    $copia = Join-Path ([IO.Path]::GetTempPath()) ([IO.Path]::GetRandomFileName())
    try {
        robocopy $Pasta $copia $Ficheiro /B /R:0 /W:0 | Out-Null
        $lido = Join-Path $copia $Ficheiro
        if (Test-Path -LiteralPath $lido) { Get-Content -LiteralPath $lido }
    }
    finally { if (Test-Path -LiteralPath $copia) { Remove-Item -LiteralPath $copia -Recurse -Force } }
}

function Mostrar-Registos {
    Get-Content "$Base\logs\$Nome.out.log", "$Base\logs\$Nome.err.log" -Tail 20 -ErrorAction SilentlyContinue
}

$administrador = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole('Administrators')
if (-not $administrador) { throw 'Execute como administrador.' }

switch ($Accao) {
    'instalar' {
        # Reinstalar por cima de um serviço a correr: pára-se antes de lhe trocar o programa.
        if (Get-Service $Nome -ErrorAction SilentlyContinue) { Stop-Service $Nome }

        # Primeiro a pasta de ProgramData: se não for de confiança, não se instala nada.
        if (Test-Path -LiteralPath $Base) { Exigir-Confianca (Get-Item -LiteralPath $Base -Force) }
        else { New-Item -ItemType Directory $Base | Out-Null }
        Executar icacls $Base /setowner $Administradores /q
        Executar icacls $Base /reset /q
        # Fechada a pasta, já ninguém de fora cria lá nada. Depois verifica-se o que já lá estava.
        Executar icacls $Base /inheritance:r /grant:r "${Sistema}:(OI)(CI)F" "${Administradores}:(OI)(CI)F" /q
        foreach ($item in Get-ChildItem -LiteralPath $Base -Force) {
            # O conteúdo de «dados» é só do serviço, e é o servidor que confirma o dono antes de o usar.
            if ($item.Name -eq 'dados') {
                if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { Exigir-Confianca $item }
                continue
            }
            Exigir-Confianca $item
            if ($item.PSIsContainer) { Get-ChildItem -LiteralPath $item.FullName -Force -Recurse | ForEach-Object { Exigir-Confianca $_ } }
        }

        New-Item -ItemType Directory -Force $Programa, "$Base\logs" | Out-Null
        # Confere-se a soma da cópia que vai correr, numa pasta onde só administradores escrevem.
        $novo = Join-Path $Programa 'winsw.novo'
        if ($WinSW) { Copy-Item -LiteralPath $WinSW $novo -Force }
        else { Invoke-WebRequest "https://github.com/winsw/winsw/releases/download/v$VersaoWinSW/WinSW-x64.exe" -OutFile $novo }
        $soma = (Get-FileHash $novo -Algorithm SHA256).Hash
        if ($soma -ne $SomaWinSW) {
            Remove-Item $novo -Force
            throw "SHA-256 inesperado do WinSW: $soma"
        }
        Move-Item $novo $Exe -Force
        Copy-Item $Jar (Join-Path $Programa 'servidor.jar') -Force
        (Get-Content (Join-Path $PSScriptRoot 'gestpro-servidor.xml') -Raw).Replace('@JAVA@', [Security.SecurityElement]::Escape($Java)) |
            Set-Content (Join-Path $Programa "$Nome.xml") -Encoding utf8
        if (-not (Get-Service $Nome -ErrorAction SilentlyContinue)) { Executar $Exe install }
        # Conta virtual do próprio serviço: sem palavra-passe e sem os poderes de LocalSystem.
        Executar sc.exe config $Nome obj= $Conta
        Executar icacls $Base /grant:r "${Conta}:(OI)(CI)M" /q
        Executar icacls "$Base\logs" /setowner $Administradores /q

        # Um ficheiro novo, nunca o que já lá estava: quem o tivesse aberto continuaria a lê-lo.
        $destino = Join-Path $Base 'servidor.properties'
        if (Test-Path -LiteralPath $destino) { Remove-Item -LiteralPath $destino -Force }
        New-Item -ItemType File $destino | Out-Null
        Executar icacls $destino /setowner $Administradores /q
        Executar icacls $destino /inheritance:r /grant:r "${Sistema}:F" "${Administradores}:F" "${Conta}:R" /q
        Set-Content -LiteralPath $destino (Get-Content $Config -Raw) -NoNewline
    }
    'arrancar' {
        if ((Get-Service $Nome).Status -eq 'Running') { exit 0 }
        $registo = "$Base\logs\$Nome.out.log"
        $desde = if (Test-Path $registo) { (Get-Item $registo).Length } else { 0 }
        Start-Service $Nome -ErrorAction SilentlyContinue
        # Só está arrancado quando o servidor o diz nos registos; um arranque recusado não passa por sucesso.
        foreach ($segundo in 1..120) {
            $novo = ''
            if (Test-Path $registo) {
                $fluxo = [IO.File]::Open($registo, 'Open', 'Read', 'ReadWrite, Delete')
                try {
                    if ($fluxo.Length -ge $desde) { $fluxo.Position = $desde }
                    $novo = [IO.StreamReader]::new($fluxo).ReadToEnd()
                }
                finally { $fluxo.Dispose() }
            }
            if ($novo.Contains('Application run failed')) { break }
            if ($novo.Contains('Started GestProServidor in')) { exit 0 }
            Start-Sleep 1
        }
        Mostrar-Registos
        [Console]::Error.WriteLine('O servidor não arrancou.')
        exit 1
    }
    'parar' { Stop-Service $Nome }
    'estado' {
        $servico = Get-Service $Nome -ErrorAction SilentlyContinue
        if ($servico) { "Serviço: $($servico.Status)" } else { 'O serviço não está instalado.' }
        Mostrar-Registos
    }
    'impressao' {
        $impressao = Ler-DoServico "$Base\dados" 'impressao-digital.txt'
        if (-not $impressao) { throw 'Não há impressão digital: o servidor nunca arrancou.' }
        $impressao
        exit 0
    }
    'codigo' {
        $codigo = Ler-DoServico "$Base\dados\arranque" 'codigo-administrador.txt'
        if (-not $codigo) {
            [Console]::Error.WriteLine('Não há código de arranque: o primeiro administrador já foi criado, ou o servidor nunca arrancou.')
            exit 1
        }
        $codigo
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
