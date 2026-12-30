# O que o instalador do Servidor faz depois de copiar os ficheiros. Corre como administrador, no PowerShell 5.1.
#   gestpro-instalacao.ps1 instalar | parar | remover | acesso
# Repetir «instalar» completa uma instalação interrompida e nunca toca nos dados que já existem.
param([Parameter(Mandatory)][ValidateSet('instalar', 'parar', 'remover', 'acesso')][string]$Accao)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'comum.ps1')

$Pacote = Split-Path $PSScriptRoot
$Bin = Join-Path $Pacote 'pgsql\bin'
$ServicoBD = 'GestProBaseDados'
# Fora de ProgramData\GestPro: a conta do servidor não pode ler os ficheiros da base.
$PastaBD = Join-Path $env:ProgramData 'GestPro Base de Dados'
$DadosBD = Join-Path $PastaBD 'dados'
$Config = Join-Path $PastaBD 'servidor.properties'
$SenhaAdmin = Join-Path $PastaBD 'administrador-da-base.txt'
$VersaoInstalada = Join-Path $PastaBD 'versao.txt'
$Servico = Join-Path $PSScriptRoot 'gestpro-servico.ps1'
$Porto = 8443

function Nova-Senha {
    $octetos = New-Object byte[] 24
    $gerador = [Security.Cryptography.RandomNumberGenerator]::Create()
    $gerador.GetBytes($octetos)
    $gerador.Dispose()
    -join ($octetos | ForEach-Object { $_.ToString('x2') })
}

function Test-PortoLivre([int]$Candidato) {
    $escuta = New-Object Net.Sockets.TcpListener ([Net.IPAddress]::Loopback, $Candidato)
    try { $escuta.Start(); $true } catch [Net.Sockets.SocketException] { $false } finally { $escuta.Stop() }
}

# Abaixo de 49152: dali para cima o Windows dá portos a qualquer programa, e reserva-os para máquinas virtuais.
function Porto-Livre {
    foreach ($candidato in 28432..28452) { if (Test-PortoLivre $candidato) { return $candidato } }
    throw 'Não há nenhum porto livre para a base de dados.'
}

# Escreve ao lado e troca: com o disco cheio, fica o ficheiro antigo inteiro.
function Escrever([string]$Destino, [string[]]$Linhas) {
    Set-Content -LiteralPath "$Destino.novo" $Linhas -Encoding ascii
    if (Test-Path -LiteralPath $Destino) { [IO.File]::Replace("$Destino.novo", $Destino, [NullString]::Value) }
    else { Move-Item -LiteralPath "$Destino.novo" $Destino }
}

function Da-Config([string]$Nome) {
    (Get-Content -LiteralPath $Config | Where-Object { $_ -like "$Nome=*" }) -replace '^[^=]*=', ''
}

function Porto-DaBase { [regex]::Match((Da-Config 'GESTPRO_BD_URL'), ':(\d+)/').Groups[1].Value }

function Parar-Tudo {
    if (Get-Service $Nome -ErrorAction SilentlyContinue) { & $Servico parar }
    if (Get-Service $ServicoBD -ErrorAction SilentlyContinue) { Stop-Service $ServicoBD -Force }
}

# Corre um programa do PostgreSQL como administrador da base. A palavra-passe não aparece na linha de comandos.
function Na-Base([string]$Programa, [string[]]$Argumentos, [string]$Sql) {
    $env:PGPASSWORD = Get-Content -LiteralPath $SenhaAdmin
    try {
        $ligacao = @('-h', '127.0.0.1', '-p', (Porto-DaBase), '-U', 'postgres')
        if ($Sql) { $Sql | & "$Bin\$Programa.exe" @ligacao @Argumentos } else { & "$Bin\$Programa.exe" @ligacao @Argumentos }
        if ($LASTEXITCODE -ne 0) { throw "$Programa falhou ($LASTEXITCODE)." }
    }
    finally { $env:PGPASSWORD = $null }
}

function Preparar-Pasta {
    if (Test-Path -LiteralPath $PastaBD) { Exigir-Confianca (Get-Item -LiteralPath $PastaBD -Force) }
    else { New-Item -ItemType Directory $PastaBD | Out-Null }
    Executar icacls $PastaBD /setowner $Administradores /q | Out-Null
    Executar icacls $PastaBD /inheritance:r /grant:r "${Sistema}:(OI)(CI)F" "${Administradores}:(OI)(CI)F" /q | Out-Null
    # Fechada a pasta, confere-se o que outra conta lá possa ter deixado.
    foreach ($item in Get-ChildItem -LiteralPath $PastaBD -Force) { Exigir-Confianca $item }
}

# Tudo se faz ao lado e a pasta «dados» só aparece no fim: ou está completa, ou não existe.
function Criar-Base {
    New-Item -ItemType Directory $novo | Out-Null
    # O initdb larga os poderes de administrador: precisa de acesso em nome de quem instala.
    $eu = '*' + [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    Executar icacls $novo /grant "${eu}:(OI)(CI)F" /q | Out-Null

    $portoBase = Porto-Livre
    $senhaServidor = Nova-Senha
    Escrever $SenhaAdmin (Nova-Senha)
    Escrever $Config @(
        "GESTPRO_BD_URL=jdbc:postgresql://127.0.0.1:$portoBase/gestpro", 'GESTPRO_BD_UTILIZADOR=gestpro',
        "GESTPRO_BD_PALAVRA_PASSE=$senhaServidor", "GESTPRO_PORTO=$Porto")
    Copy-Item -LiteralPath $SenhaAdmin "$novo\senha"
    Executar "$Bin\initdb.exe" -D "$novo\dados" -U postgres -A scram-sha-256 "--pwfile=$novo\senha" --encoding=UTF8 `
        --locale-provider=builtin --builtin-locale=C.UTF-8 --locale=C --data-checksums | Out-Null
    # Sem instruções nem pormenores nos registos: trazem valores das linhas.
    Add-Content -LiteralPath "$novo\dados\postgresql.conf" -Encoding ascii @(
        '', "listen_addresses = '127.0.0.1'", 'logging_collector = on', "log_filename = 'postgresql-%a.log'",
        'log_truncate_on_rotation = on', 'log_rotation_age = 1d', 'log_min_error_statement = panic', 'log_error_verbosity = terse')
    Executar icacls "$novo\dados" /setowner $Administradores /T /q | Out-Null
    Move-Item -LiteralPath "$novo\dados" $DadosBD
    Executar icacls $DadosBD /reset /T /q | Out-Null
}

function Registar-Base {
    if (-not (Test-PortoLivre (Porto-DaBase))) {
        Escrever $Config ((Get-Content -LiteralPath $Config) -replace '(?<=^GESTPRO_BD_URL=.*:)\d+(?=/)', (Porto-Livre))
    }
    # O porto vai no registo do serviço, por isso regista-se sempre de novo.
    if (Get-Service $ServicoBD -ErrorAction SilentlyContinue) { Executar "$Bin\pg_ctl.exe" unregister -N $ServicoBD | Out-Null }
    Executar "$Bin\pg_ctl.exe" register -N $ServicoBD -D $DadosBD -o "-p $(Porto-DaBase)" -S auto -w -t 120 | Out-Null
    Executar sc.exe config $ServicoBD obj= "NT SERVICE\$ServicoBD" DisplayName= 'Base de dados GestPro' | Out-Null
    Executar sc.exe failure $ServicoBD reset= 3600 actions= restart/10000/restart/10000/restart/60000 | Out-Null
    $sid = '*' + [regex]::Match((sc.exe showsid $ServicoBD | Out-String), 'S-1-5-80-[\d-]+').Value
    Executar icacls $DadosBD /grant:r "${sid}:(OI)(CI)M" /q | Out-Null
    Start-Service $ServicoBD
}

$eu = New-Object Security.Principal.WindowsPrincipal ([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $eu.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    if ($Accao -ne 'acesso') { throw 'Execute como administrador.' }
    # O atalho do menu Iniciar: o Windows pede autorização.
    Start-Process powershell.exe -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`" acesso"
    exit 0
}

switch ($Accao) {
    'instalar' {
        $nova = Get-Content -LiteralPath (Join-Path $Pacote 'versao.txt')
        Preparar-Pasta
        # Só falta numa primeira instalação que não chegou ao fim. Ilegível, não se adivinha.
        $anterior = $null
        if (Test-Path -LiteralPath $VersaoInstalada) {
            try { $anterior = [version]"$(Get-Content -LiteralPath $VersaoInstalada)" }
            catch { throw "O ficheiro «$VersaoInstalada» está estragado e não se sabe de que versão são os dados. Nada foi alterado. Contacte o suporte do GestPro." }
        }
        # As migrações só andam para a frente: um servidor antigo não conhece a base que um novo deixou.
        if ($anterior -and [version]$nova -lt $anterior) {
            throw "Os dados são da versão $anterior e este instalador é da $nova. Use a versão $anterior ou outra mais recente."
        }
        if ($anterior -and -not (Test-Path -LiteralPath $DadosBD)) {
            throw "Faltam os dados do GestPro em «$DadosBD». Se estão noutro disco, ligue-o e repita. Não se cria uma base vazia por cima."
        }
        Parar-Tudo
        # O que ficou de uma instalação interrompida, com a palavra-passe da base dentro.
        $novo = Join-Path $PastaBD 'novo'
        if (Test-Path -LiteralPath $novo) { Remove-Item -LiteralPath $novo -Recurse -Force }
        if (-not (Test-Path -LiteralPath $DadosBD)) { Criar-Base }
        if (Test-Path -LiteralPath $novo) { Remove-Item -LiteralPath $novo -Recurse -Force }
        Registar-Base

        if ($anterior -and $anterior -ne [version]$nova) {
            $copias = Join-Path $PastaBD 'copias-de-actualizacao'
            New-Item -ItemType Directory -Force $copias | Out-Null
            # As que falharam, por exemplo com o disco cheio, só ocupam espaço.
            Remove-Item "$copias\*.parte" -Force
            $copia = Join-Path $copias ('{0}-{1:yyyyMMdd-HHmmss}.dump' -f $anterior, (Get-Date))
            Na-Base 'pg_dump' @('-Fc', '-f', "$copia.parte", 'gestpro')
            Move-Item -LiteralPath "$copia.parte" $copia
        }

        $senha = Da-Config 'GESTPRO_BD_PALAVRA_PASSE'
        Na-Base 'psql' @('-X', '-q', '-v', 'ON_ERROR_STOP=1', '-d', 'postgres') @"
SELECT 'CREATE ROLE gestpro LOGIN' WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'gestpro')\gexec
ALTER ROLE gestpro PASSWORD '$senha';
SELECT 'CREATE DATABASE gestpro OWNER gestpro' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'gestpro')\gexec
REVOKE ALL ON DATABASE gestpro FROM PUBLIC;
"@
        Escrever $VersaoInstalada $nova

        & $Servico instalar -Jar "$Pacote\servidor.jar" -Java "$Pacote\java\bin\java.exe" -Config $Config -WinSW "$Pacote\WinSW.exe"
        # Sem «depend»: se a base falhar à primeira e voltar, o Windows não repetia o servidor. Assim ele tenta sozinho.
        # Tira-se também a quem já o tinha de uma instalação anterior.
        Executar sc.exe config $Nome depend= / | Out-Null
        # Os outros Postos ligam-se pela rede local; numa rede pública, não.
        Remove-NetFirewallRule -Name $Nome -ErrorAction SilentlyContinue
        New-NetFirewallRule -Name $Nome -DisplayName 'Servidor GestPro' -Direction Inbound -Protocol TCP -LocalPort $Porto -Profile Domain, Private | Out-Null
        & $Servico arrancar
        if ($LASTEXITCODE -ne 0) { throw 'O servidor não arrancou.' }
        'O servidor GestPro está instalado e a responder.'
    }
    'parar' { Parar-Tudo }
    'remover' {
        # Os dados ficam em ProgramData: nunca se apagam sozinhos.
        Parar-Tudo
        & $Servico remover
        if (Get-Service $ServicoBD -ErrorAction SilentlyContinue) { Executar "$Bin\pg_ctl.exe" unregister -N $ServicoBD | Out-Null }
        Remove-NetFirewallRule -Name $Nome -ErrorAction SilentlyContinue
    }
    'acesso' {
        ''
        'Para ligar um Posto a este servidor:'
        "  Endereço:           https://${env:COMPUTERNAME}:$Porto"
        "  Impressão digital:  $(& $Servico impressao)"
        ''
        try {
            $codigo = & $Servico codigo
            if ($codigo) { "Para criar o primeiro administrador:`r`n  Código de arranque: $codigo" }
            else { 'O primeiro administrador já foi criado.' }
        }
        catch { 'O primeiro administrador já foi criado.' }
        ''
        if (-not [Console]::IsInputRedirected) { Read-Host 'Prima Enter para fechar' | Out-Null }
    }
}
exit 0
