# Só para as provas. O bash do Git liga a quem é administrador o privilégio de ler tudo (SeBackupPrivilege), e os filhos herdam-no:
# um acesso negado, que numa consola normal pára o script, aqui não aparecia. Isto desliga-o e corre o que vier nos argumentos.
Add-Type -Namespace Prova -Name Privilegios -MemberDefinition '
    [StructLayout(LayoutKind.Sequential, Pack = 4)] public struct Um { public uint Quantos; public long Luid; public uint Estado; }
    [DllImport("advapi32.dll", SetLastError = true)] static extern bool OpenProcessToken(IntPtr processo, uint acesso, out IntPtr token);
    [DllImport("advapi32.dll", SetLastError = true, CharSet = CharSet.Unicode)] static extern bool LookupPrivilegeValue(string sistema, string nome, out long luid);
    [DllImport("advapi32.dll", SetLastError = true)] static extern bool AdjustTokenPrivileges(IntPtr token, bool todos, ref Um novo, int tamanho, IntPtr antes, IntPtr quanto);
    public static void Desligar(string nome) {
        IntPtr token; var um = new Um { Quantos = 1, Estado = 0 };
        if (!OpenProcessToken(System.Diagnostics.Process.GetCurrentProcess().Handle, 0x28, out token) || !LookupPrivilegeValue(null, nome, out um.Luid)
            || !AdjustTokenPrivileges(token, false, ref um, 0, IntPtr.Zero, IntPtr.Zero) || Marshal.GetLastWin32Error() != 0) throw new System.ComponentModel.Win32Exception();
    }'
'SeBackupPrivilege', 'SeRestorePrivilege' | ForEach-Object { [Prova.Privilegios]::Desligar($_) }
if ($args) {
    & powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File @args
    exit $LASTEXITCODE
}
