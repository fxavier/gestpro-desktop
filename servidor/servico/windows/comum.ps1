# O que o gestpro-servico.ps1 e o gestpro-instalacao.ps1 partilham.
$Nome = 'GestProServidor'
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

# Quem possa alterar um ficheiro que o serviço executa, ou pôr outro ao lado, corre como o serviço.
# Nas pastas não conta «criar subpastas», que o Windows dá a todos em C:\, nem o que só vale para o que se criar dentro.
function Exigir-SoAdministradoresEscrevem([IO.FileSystemInfo]$Item) {
    $aceites = @('S-1-5-18', 'S-1-5-32-544', 'S-1-3-0', 'S-1-3-4', $TrustedInstaller, [Security.Principal.WindowsIdentity]::GetCurrent().User.Value)
    $escrita = [Security.AccessControl.FileSystemRights]'CreateFiles, Delete, DeleteSubdirectoriesAndFiles, ChangePermissions, TakeOwnership'
    if ($Item -is [IO.FileInfo]) { $escrita = $escrita -bor [Security.AccessControl.FileSystemRights]::AppendData }
    foreach ($regra in (Get-Acl -LiteralPath $Item.FullName).GetAccessRules($true, $true, [Security.Principal.SecurityIdentifier])) {
        if ($regra.AccessControlType -ne 'Allow' -or ($regra.PropagationFlags -band [Security.AccessControl.PropagationFlags]::InheritOnly)) { continue }
        # GENERIC_ALL e GENERIC_WRITE não vêm traduzidos.
        $direitos = [int64]$regra.FileSystemRights
        if ((($direitos -band [int64]$escrita) -or ($direitos -band 0x50000000)) -and $aceites -notcontains $regra.IdentityReference.Value) {
            throw "«$($Item.FullName)» pode ser alterado por outras contas ($($regra.IdentityReference.Value)). Não se instala a partir daqui."
        }
    }
}
