# O que o instalador do Servidor faz depois de copiar os ficheiros. Corre como administrador, no PowerShell 5.1.
#   gestpro-instalacao.ps1 instalar [-Espera <segundos>] | parar | remover | acesso
#   gestpro-instalacao.ps1 destino <pasta>
#   gestpro-instalacao.ps1 repor <pasta da cópia> [-SemSalvaguarda | -SoDocumentos]
# Com -Espera, é o instalador que já trocou os programas: recusar logo deixava tudo parado, por isso espera pelo trinco.
# Com -Limite, a ferramenta das cópias pára ao fim desses segundos, em vez de 10 minutos («destino») ou 12 horas («repor»).
# Repetir «instalar» completa uma instalação interrompida e nunca toca nos dados que já existem.
param(
    [Parameter(Mandatory, Position = 0)][ValidateSet('instalar', 'parar', 'remover', 'acesso', 'destino', 'repor')][string]$Accao,
    [Parameter(Position = 1)][string]$Pasta,
    [switch]$SemSalvaguarda, [switch]$SoDocumentos, [int]$Espera, [int]$Limite
)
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
# A pasta do servidor, onde a conta dele escreve e mais ninguém, fora os administradores.
$PastaServidor = Join-Path $env:ProgramData 'GestPro'
$Porto = 8443
$Tarefa = 'GestPro - copias'
# Existe, com o nome da acção, enquanto «destino» ou «repor» têm o servidor parado: se fecharem a janela, a vez seguinte volta a
# arrancá-lo. Parar desactiva o serviço por instantes: sem isto, podia ficar assim mesmo depois de reiniciar o computador.
$AMeio = Join-Path $PastaBD 'reposicao-a-meio'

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

# O servidor lê o ficheiro em ISO-8859-1, com a «\» especial: o que não é ASCII vai em \uXXXX.
function Propriedade([string]$Valor) {
    -join ($Valor.ToCharArray() | ForEach-Object {
            $n = [int]$_
            if ($n -eq 92) { '\\' } elseif ($n -lt 32 -or $n -gt 126) { '\u{0:x4}' -f $n } else { [string]$_ }
        })
}

function Por-Config([string]$Nome, [string]$Valor) {
    $outras = @(Get-Content -LiteralPath $Config | Where-Object { $_ -notlike "$Nome=*" })
    Escrever $Config ($outras + "$Nome=$(Propriedade $Valor)")
}

function Porto-DaBase { [regex]::Match((Da-Config 'GESTPRO_BD_URL'), ':(\d+)/').Groups[1].Value }

function Parar-Tudo {
    Limpar-Ferramenta # antes da base, que ela pode estar a usar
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

# Uma acção de cada vez neste computador. O ficheiro fecha-se com este processo, acabe ele como acabar. Está na pasta da base,
# onde só entram o sistema e os administradores: outra conta que o pudesse abrir impedia qualquer instalação.
function Trancar {
    if (-not (Test-Path -LiteralPath $PastaBD)) { return }
    Exigir-Confianca (Get-Item -LiteralPath $PastaBD -Force)
    $relogio = [Diagnostics.Stopwatch]::StartNew()
    $avisou = $false
    while ($true) {
        try {
            $script:tranca = [IO.FileStream]::new("$PastaBD\em-curso", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::Write, [IO.FileShare]::None, 1, [IO.FileOptions]::DeleteOnClose)
            return
        }
        catch [IO.IOException] {
            if (-not $Espera) { throw 'Já há outra instalação, mudança de destino ou reposição a decorrer neste computador. Espere que acabe e repita. Nada foi alterado.' }
            if ($relogio.Elapsed.TotalSeconds -ge $Espera) {
                throw 'Os ficheiros do GestPro já foram trocados, mas a outra operação não acabou a tempo e a instalação ficou a meio: o servidor pode estar parado. Os dados não se perderam. Quando ela acabar, volte a abrir o instalador.'
            }
            if (-not $avisou) { Write-Host "Há outra operação a decorrer: espera-se que acabe, no máximo $Espera segundos."; $avisou = $true }
        }
        Start-Sleep 1
    }
}

# A ferramenta que esteja a correr. Também a de outra vez, se fecharam a janela a meio.
function Matar-Ferramenta {
    $todos = @(Get-CimInstance Win32_Process)
    $fila = @($todos | Where-Object { 'cmd.exe', 'java.exe' -contains $_.Name -and $_.CommandLine -like "*$PastaServidor\ferramenta-*" })
    # Os programas do PostgreSQL que ela lançou não acabam com a tarefa.
    while ($fila) {
        $fila | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
        Wait-Process -Id $fila.ProcessId -Timeout 10 -ErrorAction SilentlyContinue
        $fila = @(foreach ($pai in $fila) { $todos | Where-Object { $_.ParentProcessId -eq $pai.ProcessId -and $_.CreationDate -ge $pai.CreationDate } })
    }
}

# A ferramenta e o que ela deixa.
function Limpar-Ferramenta {
    if (-not (Test-Path -LiteralPath $PastaServidor)) { return }
    # Antes da instalação, qualquer utilizador a podia ter criado.
    Exigir-Confianca (Get-Item -LiteralPath $PastaServidor -Force)
    Matar-Ferramenta
    Unregister-ScheduledTask -TaskName $Tarefa -Confirm:$false -ErrorAction SilentlyContinue
    # Um ficheiro ainda pode estar aberto por instantes.
    foreach ($vez in 1..10) {
        $restos = @(Get-ChildItem -LiteralPath $PastaServidor -Filter 'ferramenta-*' -Directory -Force -ErrorAction SilentlyContinue)
        if (-not $restos) { return }
        # Ao contrário do Remove-Item do PowerShell 5.1, isto apaga uma ligação sem entrar nela.
        foreach ($resto in $restos) { try { [IO.Directory]::Delete($resto.FullName, $true) } catch { Start-Sleep 1 } }
    }
}

# A ferramenta das cópias, com a conta do serviço. Ninguém entra com ela, e o Windows não a dá a um segundo serviço:
# corre numa tarefa agendada registada com LogonType ServiceAccount. Pedir a conta só ao arrancar (RunEx) dá 0xC0000142.
# As palavras-passe e o código vão num ficheiro que só ela e os administradores lêem. Devolve o código de saída.
function Correr-Ferramenta([string[]]$Comando, [string]$Codigo, [timespan]$Prazo) {
    if ($Limite) { $Prazo = [timespan]::FromSeconds($Limite) }
    Limpar-Ferramenta
    $tmp = Join-Path $PastaServidor "ferramenta-$([guid]::NewGuid().ToString('N'))"
    New-Item -ItemType Directory $tmp | Out-Null
    $segredos = $null
    try {
        $linhas = @("GESTPRO_DADOS=$(Propriedade "$PastaServidor\dados")", 'GESTPRO_BD_ADMIN_UTILIZADOR=postgres',
            "GESTPRO_BD_ADMIN_PALAVRA_PASSE=$(Get-Content -LiteralPath $SenhaAdmin)")
        if ($Codigo) { $linhas += "GESTPRO_CODIGO_DE_RECUPERACAO=$(Propriedade $Codigo)" }
        # O Windows apaga-o quando este processo o larga, mesmo que o matem.
        $segredos = [IO.FileStream]::new("$tmp\ferramenta.properties", [IO.FileMode]::CreateNew, [IO.FileAccess]::Write,
            [IO.FileShare]'Read, Delete', 4096, [IO.FileOptions]::DeleteOnClose)
        $octetos = [Text.Encoding]::ASCII.GetBytes($linhas -join "`r`n")
        $segredos.Write($octetos, 0, $octetos.Length)
        $segredos.Flush()

        # Os argumentos vão num ficheiro do próprio java: pelo cmd, um «%» ou um «&» no nome da pasta mudava-os.
        $argumentos = @('-jar', "$(Split-Path $Pacote)\servico\servidor.jar") + $Comando +
            "--configuracao=$PastaServidor\servidor.properties", "--configuracao=$tmp\ferramenta.properties"
        # Só os octetos: com o Windows em UTF-8, o WriteAllLines punha um BOM à frente, e o java lia-o como parte do «-jar».
        [IO.File]::WriteAllBytes("$tmp\argumentos.txt", [Text.Encoding]::Default.GetBytes(($argumentos | ForEach-Object { '"' + $_.Replace('\', '\\') + '"' }) -join "`r`n"))
        # Sem o «<nul», a ferramenta ficava à espera do Código para sempre, numa consola que ninguém vê.
        Set-Content -LiteralPath "$tmp\correr.cmd" -Encoding ascii @(
            "@`"$Pacote\java\bin\java.exe`" `"@%~dp0argumentos.txt`" <nul >`"%~dp0saida.txt`" 2>&1",
            '@>"%~dp0codigo.txt" echo %errorlevel%')

        $executar = New-ScheduledTaskAction -Execute "$env:SystemRoot\System32\cmd.exe" -Argument "/d /c `"$tmp\correr.cmd`"" -WorkingDirectory "$env:SystemRoot\System32"
        $conta = New-ScheduledTaskPrincipal -UserId "NT SERVICE\$Nome" -LogonType ServiceAccount
        # Também num portátil a bateria, e sem ficar atrás dos outros programas.
        $opcoes = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit $Prazo -Priority 4
        Register-ScheduledTask -TaskName $Tarefa -Action $executar -Principal $conta -Settings $opcoes -Force | Out-Null
        Start-ScheduledTask -TaskName $Tarefa

        $parada = 0
        $saida = $null
        $relogio = [Diagnostics.Stopwatch]::StartNew()
        while ($parada -lt 15 -and $relogio.Elapsed -lt $Prazo) {
            Start-Sleep 1
            $saida = if (Test-Path -LiteralPath "$tmp\codigo.txt") { "$(Get-Content -LiteralPath "$tmp\codigo.txt")".Trim() }
            if ($saida) { break }
            if ('Queued', 'Running' -contains (Get-ScheduledTask -TaskName $Tarefa).State) { $parada = 0 } else { $parada++ }
        }
        $resultado = (Get-ScheduledTaskInfo -TaskName $Tarefa).LastTaskResult
        # Antes de ler: o que ela ainda dissesse perdia-se, e podia ser que a base já está trocada.
        if (-not $saida) { Matar-Ferramenta }
        $script:dito = @(if (Test-Path -LiteralPath "$tmp\saida.txt") { Get-Content -LiteralPath "$tmp\saida.txt" -Encoding utf8 })
        $dito | Write-Host
        if (-not $saida) {
            if ($relogio.Elapsed -ge $Prazo) { Write-Host "A ferramenta das cópias passou do limite de $Prazo (horas:minutos:segundos) e foi interrompida." }
            else { Write-Host ('A ferramenta das cópias não chegou a correr ou foi interrompida (tarefa: 0x{0:x}).' -f $resultado) }
            return 8
        }
        $n = [int]$saida
        if ($n -eq 0 -or (2..12 -contains $n)) { return $n }
        return 8 # a JVM não arrancou, por exemplo
    }
    finally {
        if ($segredos) { $segredos.Dispose() }
        Limpar-Ferramenta
    }
}

# A ferramenta di-lo, e despeja-o, logo que troca as bases.
function Ja-Trocou([string[]]$Linhas) { [bool]($Linhas -match 'Faltam os documentos\.') }

# Depois de alguém fechar a janela a meio, ou de o computador se desligar. Corre antes de se conferir o comando novo: mesmo que ele
# seja recusado, o servidor volta.
function Recuperar {
    if (Test-Path -LiteralPath $AMeio) {
        # Parar, depois ler, e só então apagar.
        if (Test-Path -LiteralPath $PastaServidor) { Exigir-Confianca (Get-Item -LiteralPath $PastaServidor -Force) }
        Matar-Ferramenta
        $linhas = @(Get-ChildItem -LiteralPath $PastaServidor -Filter 'ferramenta-*' -Directory -Force | Where-Object { -not ($_.Attributes -band [IO.FileAttributes]::ReparsePoint) } |
            ForEach-Object { Get-Content -LiteralPath "$($_.FullName)\saida.txt" -Encoding utf8 -ErrorAction SilentlyContinue })
        if ("$(Get-Content -LiteralPath $AMeio)" -eq 'destino') { Write-Host 'A última mudança de destino foi interrompida, já com a pasta nova escolhida.' }
        else {
            Write-Host 'A última reposição foi interrompida. O que ela chegou a dizer:'
            $linhas | Write-Host
            if ($linhas -match 'está reposta\.') { Write-Host 'A base de dados já é a da cópia.' }
            elseif (Ja-Trocou $linhas) { Write-Host 'A base de dados já é a da cópia. Podem faltar documentos: para os completar, reponha a mesma cópia com -SoDocumentos.' }
            else { Write-Host 'Não chegou a dizer que trocou a base de dados: os dados devem ser os que havia. Se o GestPro pedir para decidir as séries, são os da cópia.' }
        }
        Limpar-Ferramenta
        Write-Host 'A arrancar o servidor.'
        & $Servico arrancar
        if ($LASTEXITCODE -ne 0) { Write-Host 'O servidor não arrancou. A razão está acima.' }
        Remove-Item -LiteralPath $AMeio -Force
    }
    else { Limpar-Ferramenta }
}

function Exigir-Instalado {
    if (-not (Get-Service $Nome -ErrorAction SilentlyContinue) -or -not (Test-Path -LiteralPath $VersaoInstalada)) {
        throw 'O servidor GestPro não está instalado neste computador, ou a instalação não chegou ao fim.'
    }
}

function Caminho-Completo {
    if ($Pasta -notmatch '^[A-Za-z]:\\') { throw 'Escreva o caminho completo da pasta, com a letra do disco. As pastas de rede não servem. Nada foi alterado.' }
    $completo = [IO.Path]::GetFullPath($Pasta).TrimEnd('\')
    # O programa recebe o nome na página de códigos do Windows; a configuração dá outro sentido a «$» e a «#{».
    $ansi = [Text.Encoding]::Default
    if ($completo -match '[$"]|#\{' -or $ansi.GetString($ansi.GetBytes($completo)) -cne $completo) {
        throw 'O nome da pasta tem sinais que não se podem usar aqui («$», «#{» ou letras de outra língua). Nada foi alterado.'
    }
    $disco = New-Object IO.DriveInfo ($completo.Substring(0, 1))
    if ($disco.DriveType -eq 'Network') { throw 'As pastas de rede não servem: a conta do serviço não as vê. Nada foi alterado.' }
    if (-not $disco.IsReady) { throw "O disco $($disco.Name) não está ligado. Nada foi alterado." }
    $completo
}

# A data do que o serviço escreve no destino. Nada se não está lá.
function Data-DoRegisto([string]$Destino) {
    $ficheiro = Get-Item -LiteralPath "$Destino\registo-series.json" -ErrorAction SilentlyContinue
    if ($ficheiro) { $ficheiro.LastWriteTimeUtc.Ticks }
}

function Escolher-Destino {
    $destino = Caminho-Completo
    if ($destino.Length -eq 2) { throw "Escolha uma pasta dentro do disco, por exemplo ${destino}\GestPro. Nada foi alterado." }
    foreach ($nossa in $PastaServidor, $PastaBD, (Split-Path $Pacote)) {
        if ("$destino\" -like "$nossa\*") { throw 'O destino não pode ficar dentro das pastas do GestPro. Nada foi alterado.' }
    }
    $nova = -not (Test-Path -LiteralPath $destino)
    if (-not $nova -and -not (Test-Path -LiteralPath $destino -PathType Container)) { throw "«$destino» não é uma pasta. Nada foi alterado." }
    $sid = '*' + [regex]::Match((sc.exe showsid $Nome | Out-String), 'S-1-5-80-[\d-]+').Value
    $antes = $null
    try {
        if ($nova) { New-Item -ItemType Directory $destino | Out-Null }
        # Em FAT32 e exFAT não há permissões: qualquer conta lá escreve.
        if ('NTFS', 'ReFS' -contains (New-Object IO.DriveInfo ($destino.Substring(0, 1))).DriveFormat) {
            $marcada = Test-Path -LiteralPath "$destino\gestpro-destino.txt"
            $vazia = -not (Get-ChildItem -LiteralPath $destino -Force | Select-Object -First 1)
            if (-not $nova -and ($marcada -or $vazia)) { $antes = (Get-Acl -LiteralPath $destino).GetSecurityDescriptorSddlForm('Access') }
            if ($vazia) {
                # Em C:\, o Windows deixa qualquer utilizador apagar o que está nas pastas dos outros.
                Executar icacls $destino /inheritance:r /grant:r "${Sistema}:(OI)(CI)F" "${Administradores}:(OI)(CI)F" "${sid}:(OI)(CI)M" /q | Out-Null
            }
            elseif ($marcada) { Executar icacls $destino /grant "${sid}:(OI)(CI)M" /q | Out-Null }
            else {
                # As permissões passavam para tudo o que lá está, que é de alguém.
                Write-Host "«$destino» já tem outras coisas. Escolha uma pasta nova ou vazia. O destino não mudou."
                exit 10
            }
        }
    }
    catch {
        Write-Host "Não se consegue preparar «$destino»: $($_.Exception.Message) O disco pode estar só para leitura. O destino não mudou."
        exit 10
    }

    $codigo = 8
    try { $codigo = Correr-Ferramenta 'destino', $destino -Prazo '00:10:00' }
    finally {
        # Uma pasta recusada, por ser de outra Instalação por exemplo, fica com as permissões que tinha.
        if ($codigo -ne 0 -and $antes) {
            $permissoes = New-Object Security.AccessControl.DirectorySecurity
            $permissoes.SetSecurityDescriptorSddlForm($antes, 'Access')
            (Get-Item -LiteralPath $destino -Force).SetAccessControl($permissoes)
        }
    }
    if ($codigo -ne 0) {
        if ($nova -and -not (Get-ChildItem -LiteralPath $destino -Force)) { Remove-Item -LiteralPath $destino }
        Write-Host 'O destino não mudou.'
        exit $codigo
    }
    # O dono de antes podia voltar a dar-se acesso.
    if ($antes -and $vazia) { Executar icacls $destino /setowner $Administradores /q | Out-Null }

    Por-Config 'GESTPRO_COPIAS' $destino
    & $Servico configurar -Config $Config
    $voltou = $false
    Write-Host 'O servidor vai parar por instantes. Não feche esta janela. Se ela se fechar, repita este comando: ele volta a arrancá-lo.'
    try {
        Escrever $AMeio 'destino'
        & $Servico parar
        # Numa pasta já usada o ficheiro está lá, e ao arrancar o servidor muda-lhe a data. Compara-se com a de antes e não com
        # o relógio: em FAT, as datas andam de 2 em 2 segundos.
        $antesDeArrancar = Data-DoRegisto $destino
        & $Servico arrancar
        $voltou = $LASTEXITCODE -eq 0
    }
    finally { # mesmo que alguém interrompa isto
        if (-not $voltou) { Start-Service $Nome -ErrorAction SilentlyContinue }
        Remove-Item -LiteralPath $AMeio -Force -ErrorAction SilentlyContinue
    }
    if (-not $voltou) { throw 'O destino ficou escolhido, mas o servidor não arrancou. A razão está acima.' }
    foreach ($segundo in 1..20) {
        $data = Data-DoRegisto $destino
        if ($data -and $data -ne $antesDeArrancar) { exit 0 }
        Start-Sleep 1
    }
    Write-Host "AVISO: o serviço ainda não escreveu em «$destino». Se acabou de repor uma cópia, é normal: só escreve depois de o administrador decidir as séries na janela do GestPro. Se não, veja o estado das cópias na mesma janela: se o destino lá aparecer com erro, escolha outra pasta."
    exit 0
}

# O que as reposições deixam, mesmo as que falharam, e nunca se apaga sozinho.
function Dizer-Restos {
    $bases = @()
    try { $bases = @(Na-Base 'psql' @('-X', '-At', '-d', 'postgres', '-c', "SELECT datname FROM pg_database WHERE datname LIKE 'gestpro\_antes\_%' ORDER BY 1") | Where-Object { $_ }) }
    catch { Write-Host 'Não se conseguiu ver que bases de dados ficaram de reposições anteriores.' }
    # A pasta de dados é só do serviço: o /B passa por cima das permissões, e com /L só se lista.
    $salvaguardas = @(robocopy "$PastaServidor\dados\salvaguardas" "$env:TEMP\gestpro-lista" /L /S /B /XJ /R:0 /W:0 /NJH /NJS /NP /NDL /FP | Where-Object { $_.Trim() })
    if ($LASTEXITCODE -ge 8) { $salvaguardas = @() } # não há essa pasta
    if (-not $bases -and -not $salvaguardas) { return }
    Write-Host ''
    # As que ficaram a meio acabam em «.parte».
    $inteiras = @($salvaguardas | ForEach-Object { if ($_ -match '\\salvaguardas\\([\dTZ-]+)\\manifesto\.json') { $Matches[1] } } | Sort-Object)
    if ($inteiras) {
        Write-Host 'Cada salvaguarda é uma cópia dos dados que havia antes de uma reposição, com a data dela no nome. Para voltar a esses dados:'
        foreach ($s in $inteiras) { Write-Host "  powershell -NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`" repor `"$PastaServidor\dados\salvaguardas\$s`"" }
    }
    Write-Host 'As bases de dados anteriores e as salvaguardas ocupam espaço e nunca se apagam sozinhas.'
    Write-Host 'Depois de confirmar que está tudo bem, apague-as assim, no PowerShell como administrador:'
    foreach ($b in $bases) {
        Write-Host "  `$env:PGPASSWORD = Get-Content '$SenhaAdmin'; & '$Bin\psql.exe' -h 127.0.0.1 -p $(Porto-DaBase) -U postgres -c 'DROP DATABASE $b'; `$env:PGPASSWORD = `$null"
    }
    # Copiar uma pasta vazia apaga o que lá está.
    if ($salvaguardas) { Write-Host "  robocopy (New-Item -ItemType Directory -Force `"`$env:TEMP\gestpro-vazia`").FullName '$PastaServidor\dados\salvaguardas' /MIR /B /R:0 /W:0" }
}

function Repor-Copia {
    if ($SemSalvaguarda -and $SoDocumentos) { throw 'Use só uma das opções: -SemSalvaguarda ou -SoDocumentos.' }
    $copia = Caminho-Completo
    # Uma de «salvaguardas» só o serviço a vê: quem a confere é a ferramenta.
    if ("$copia\" -notlike "$PastaServidor\dados\*") {
        if (-not (Test-Path -LiteralPath "$copia\manifesto.json")) {
            throw "«$copia» não é a pasta de uma cópia: tem de ser a que tem a data no nome. Nada foi alterado."
        }
        if (-not (Test-Path -LiteralPath "$copia\base.cms")) {
            Write-Host 'Esta cópia está incompleta: falta-lhe o ficheiro «base.cms». Escolha outra cópia. Nada foi alterado.'
            exit 3
        }
    }
    try {
        Start-Service $ServicoBD
        (Get-Service $ServicoBD).WaitForStatus('Running', '00:02:00')
    }
    catch { throw 'A base de dados não arranca, e sem ela não se repõe. Nada foi alterado.' }

    $comando = @('repor', $copia)
    if ($SemSalvaguarda) { $comando += '--sem-salvaguarda' }
    if ($SoDocumentos) { $comando += '--so-documentos' }
    # Uma base grande num disco lento demora horas. Isto só apanha o que nunca mais acaba.
    $prazo = [timespan]'12:00:00'
    $codigo = 8
    # Aconteça o que acontecer, o servidor volta a arrancar: até à troca, a base que havia está intacta.
    try {
        Write-Host 'A repor. Pode demorar vários minutos, com o servidor parado. Não feche esta janela.'
        Write-Host 'Se ela se fechar, repita este comando: ele acaba com o que ficou a meio e volta a arrancar o servidor.'
        Escrever $AMeio 'repor'
        & $Servico parar
        $codigo = Correr-Ferramenta $comando $env:GESTPRO_CODIGO_DE_RECUPERACAO $prazo
        # A tarefa não tem terminal: é aqui que se pergunta.
        $semNinguem = [Console]::IsInputRedirected -or [Environment]::GetCommandLineArgs() -contains '-NonInteractive'
        foreach ($vez in 1..3) {
            if ($codigo -ne 5 -or $semNinguem) { break }
            $escrito = Read-Host 'Código de recuperação (Enter para desistir)'
            if (-not $escrito) { break }
            $codigo = Correr-Ferramenta $comando $escrito $prazo
        }
        Write-Host ''
        switch ($codigo) {
            2 { Write-Host 'Falta configuração. Repita a instalação do Servidor e tente outra vez.' }
            3 { if ($dito -match 'AccessDenied') { Write-Host 'A conta do serviço não consegue ler esta cópia. Copie a pasta das cópias inteira para uma nova em C:\, e repita com essa.' } }
            4 { Write-Host 'Instale primeiro a versão mais recente do GestPro, e repita.' }
            5 { Write-Host 'Repita com o Código de recuperação que valia quando se fez a cópia.' }
            6 { Write-Host 'Feche outros programas que estejam a usar a base de dados, e repita.' }
            7 { Write-Host 'Se a base de dados actual está estragada, repita com -SemSalvaguarda: mesmo assim ela fica guardada, com outro nome.' }
            8 {
                if (Ja-Trocou $dito) { Write-Host 'A base de dados já é a da cópia, mas a reposição parou antes de acabar os documentos. Complete-a com a mesma cópia e -SoDocumentos.' }
                else { Write-Host 'A reposição não chegou ao fim. Pode repeti-la. Se voltar a falhar, contacte o suporte do GestPro.' }
            }
            9 { Write-Host 'A base de dados está reposta, mas falta o que vem escrito acima (PDF, a Licença do computador anterior, ou ambos). Quando resolver o que o impediu, repita só para isso, com a mesma cópia: -SoDocumentos.' }
            11 { Write-Host 'Liberte espaço no disco dos dados, e repita.' }
            12 { Write-Host 'Repetir não resolve: os dados de um pacote de teste e os verdadeiros nunca se misturam. Faça o que vem escrito acima.' }
        }
        try { Dizer-Restos } catch { Write-Host 'Não se conseguiu ver o que ficou de reposições anteriores.' }
    }
    finally {
        & $Servico arrancar
        $voltou = $LASTEXITCODE -eq 0
        Remove-Item -LiteralPath $AMeio -Force -ErrorAction SilentlyContinue
    }
    if (-not $voltou) { throw "O servidor não arrancou depois da reposição (saída $codigo). A razão está acima." }
    Write-Host 'O servidor GestPro está outra vez a responder.'
    exit $codigo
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
        # Primeiro o trinco: a outra operação pode estar a criar e a apagar ficheiros nesta pasta.
        Trancar
        Preparar-Pasta
        if (-not $tranca) { Trancar } # a pasta ainda não existia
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
SELECT 'CREATE DATABASE gestpro_prova OWNER gestpro' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'gestpro_prova')\gexec
REVOKE ALL ON DATABASE gestpro_prova FROM PUBLIC;
"@
        Por-Config 'GESTPRO_POSTGRES_BIN' $Bin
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
        Remove-Item -LiteralPath $AMeio -Force -ErrorAction SilentlyContinue
        'O servidor GestPro está instalado e a responder.'
    }
    'parar' {
        Trancar
        Parar-Tudo
    }
    'destino' {
        Exigir-Instalado
        Trancar
        Recuperar
        Escolher-Destino
    }
    'repor' {
        Exigir-Instalado
        Trancar
        Recuperar
        Repor-Copia
    }
    'remover' {
        # Os dados ficam em ProgramData: nunca se apagam sozinhos.
        Trancar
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
