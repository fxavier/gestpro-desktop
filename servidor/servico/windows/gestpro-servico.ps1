# Serviço Windows do servidor GestPro (WinSW). Corre como administrador.
#   gestpro-servico.ps1 instalar -Jar <servidor.jar> -Java <java.exe> -Config <servidor.properties> [-WinSW <WinSW-x64.exe>]
#   gestpro-servico.ps1 arrancar | parar | estado | impressao | codigo | remover
# O serviço executa o <java.exe> indicado: ele e as pastas acima têm de ser do sistema, dos administradores ou de
# quem instala, sem ligações. Só se confere o dono: as permissões de escrita nessas pastas são de confiança.
# Grupos e contas identificam-se por SID ou enumeração: os nomes mudam com a língua do Windows.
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
$Sistema = '*S-1-5-18'
$Administradores = '*S-1-5-32-544'
$TrustedInstaller = 'S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464'

function Executar([string]$Comando) {
    & $Comando @args
    if ($LASTEXITCODE -ne 0) { throw "$Comando falhou ($LASTEXITCODE)." }
}

# Quem é dono de um ficheiro pode sempre voltar a dar acesso a si próprio: em ProgramData, onde qualquer
# utilizador cria pastas, só se aceita o que é do sistema, dos administradores, de quem instala ou do serviço.
function Exigir-Confianca([IO.FileSystemInfo]$Item, [string[]]$TambemAceites) {
    if ($Item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw "«$($Item.FullName)» é uma ligação para outro sítio. Apague-a e volte a instalar."
    }
    $servico = [regex]::Match((sc.exe showsid $Nome | Out-String), 'S-1-5-80-[\d-]+').Value
    $aceites = @('S-1-5-18', 'S-1-5-32-544', [Security.Principal.WindowsIdentity]::GetCurrent().User.Value, $servico) + $TambemAceites
    $dono = (Get-Acl -LiteralPath $Item.FullName).GetOwner([Security.Principal.SecurityIdentifier]).Value
    if ($aceites -notcontains $dono) {
        throw "«$($Item.FullName)» foi criado por outra conta ($dono). Não se instala: mude-lhe o nome, apague-o ou indique outro caminho."
    }
}

# A pasta de dados e a de arranque são só do serviço: um administrador lê-as em modo de cópia de segurança (/B).
function Ler-DoServico([string]$Relativo) {
    # Sem pasta de dados, o servidor nunca arrancou: não há nada para ler.
    if (-not (Test-Path -LiteralPath "$Base\dados")) { return }
    $copia = Join-Path ([IO.Path]::GetTempPath()) ([IO.Path]::GetRandomFileName())
    try {
        # /S a partir de «dados»: uma subpasta que ainda não exista não conta como falha.
        robocopy "$Base\dados" $copia (Split-Path $Relativo -Leaf) /S /B /R:0 /W:0 | Out-Null
        if ($LASTEXITCODE -ge 8) { throw "Não foi possível ler «$Relativo» (robocopy $LASTEXITCODE)." }
        $lido = Join-Path $copia $Relativo
        if (Test-Path -LiteralPath $lido) { Get-Content -LiteralPath $lido }
    }
    finally { if (Test-Path -LiteralPath $copia) { Remove-Item -LiteralPath $copia -Recurse -Force } }
}

function Mostrar-Registos {
    Get-Content "$Base\logs\$Nome.out.log", "$Base\logs\$Nome.err.log" -Tail 20 -ErrorAction SilentlyContinue
}

# Um reinício pendente (depois de uma falha) também se cancela: o Stop-Service não o apanha, porque o
# serviço já está parado. Desactivado, o reinício falha; passado o atraso, repõe-se o arranque com o Windows.
function Parar {
    if (-not (Get-Service $Nome -ErrorAction SilentlyContinue)) { return }
    Executar sc.exe config $Nome start= disabled | Out-Null
    try {
        try { Stop-Service $Nome }
        catch { if ((Get-Service $Nome).Status -ne 'Stopped') { throw } }
        Start-Sleep 15 # mais do que o «delay» do onfailure no XML
        # O executável só se pode substituir depois de o processo do WinSW acabar.
        Get-Process -Name $Nome -ErrorAction SilentlyContinue | Wait-Process -Timeout 30
    }
    finally { Executar sc.exe config $Nome start= delayed-auto | Out-Null }
}

# O porto só abre no fim do arranque: o filho do serviço à escuta é a prova de que o servidor arrancou.
function Test-Escuta {
    $servico = (Get-CimInstance Win32_Service -Filter "Name='$Nome'").ProcessId
    if (-not $servico) { return $false }
    foreach ($filho in Get-CimInstance Win32_Process -Filter "ParentProcessId=$servico") {
        if (Get-NetTCPConnection -State Listen -OwningProcess $filho.ProcessId -ErrorAction SilentlyContinue) { return $true }
    }
    return $false
}

$eu = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
if (-not $eu.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw 'Execute como administrador.' }

switch ($Accao) {
    'instalar' {
        # Antes de parar ou escrever seja o que for, o Java que o serviço vai executar.
        $item = Get-Item -LiteralPath $Java -Force
        while ($item) {
            Exigir-Confianca $item $TrustedInstaller
            $item = if ($item -is [IO.FileInfo]) { $item.Directory } else { $item.Parent }
        }
        # Reinstalar por cima de um serviço a correr: pára-se antes de lhe trocar o programa.
        Parar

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
        $sid = '*' + [regex]::Match((sc.exe showsid $Nome | Out-String), 'S-1-5-80-[\d-]+').Value
        Executar icacls $Base /grant:r "${sid}:(OI)(CI)M" /q
        Executar icacls "$Base\logs" /setowner $Administradores /q

        # Um ficheiro novo, nunca o que já lá estava: quem o tivesse aberto continuaria a lê-lo.
        $destino = Join-Path $Base 'servidor.properties'
        if (Test-Path -LiteralPath $destino) { Remove-Item -LiteralPath $destino -Force }
        New-Item -ItemType File $destino | Out-Null
        Executar icacls $destino /setowner $Administradores /q
        Executar icacls $destino /inheritance:r /grant:r "${Sistema}:F" "${Administradores}:F" "${sid}:R" /q
        Set-Content -LiteralPath $destino (Get-Content $Config -Raw) -NoNewline
    }
    'arrancar' {
        $registo = "$Base\logs\$Nome.out.log"
        $desde = if (Test-Path $registo) { (Get-Item $registo).Length } else { 0 }
        if ((Get-Service $Nome).Status -ne 'Running') { Start-Service $Nome -ErrorAction SilentlyContinue }
        # Um arranque recusado não passa por sucesso, nem quando o serviço já está a tentar outra vez.
        foreach ($segundo in 1..120) {
            if (Test-Escuta) { exit 0 }
            if (Test-Path $registo) {
                $fluxo = [IO.File]::Open($registo, 'Open', 'Read', 'ReadWrite, Delete')
                try {
                    if ($fluxo.Length -ge $desde) { $fluxo.Position = $desde }
                    $novo = [IO.StreamReader]::new($fluxo).ReadToEnd()
                }
                finally { $fluxo.Dispose() }
                if ($novo -match 'Application run failed|APPLICATION FAILED TO START') { break }
            }
            Start-Sleep 1
        }
        Mostrar-Registos
        [Console]::Error.WriteLine('O servidor não arrancou.')
        exit 1
    }
    'parar' { Parar }
    'estado' {
        $servico = Get-Service $Nome -ErrorAction SilentlyContinue
        if ($servico) { "Serviço: $($servico.Status)" } else { 'O serviço não está instalado.' }
        Mostrar-Registos
    }
    'impressao' {
        $impressao = Ler-DoServico 'impressao-digital.txt'
        if (-not $impressao) { throw 'Não há impressão digital: o servidor nunca arrancou.' }
        $impressao
        exit 0
    }
    'codigo' {
        $codigo = Ler-DoServico 'arranque\codigo-administrador.txt'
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
            Parar
            Executar $Exe uninstall
        }
        Remove-Item $Programa -Recurse -Force -ErrorAction SilentlyContinue
    }
}
