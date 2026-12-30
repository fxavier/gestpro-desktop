; Ganchos do instalador do Servidor. O trabalho está todo no gestpro-instalacao.ps1.
; O instalador é de 32 bits: por System32 abria-se o PowerShell de 32 bits, que vê outra pasta de programas.
!macro GESTPRO_INSTALACAO ACCAO
  nsExec::ExecToLog '"$WINDIR\sysnative\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -NonInteractive -ExecutionPolicy Bypass -File "$INSTDIR\pacote\instalacao\gestpro-instalacao.ps1" ${ACCAO}'
  Pop $0
!macroend

!macro NSIS_HOOK_PREINSTALL
  ; Com os serviços a correr, os programas deles não se podem substituir.
  ${If} ${FileExists} "$INSTDIR\pacote\instalacao\gestpro-instalacao.ps1"
    !insertmacro GESTPRO_INSTALACAO parar
    ${If} $0 != 0
      MessageBox MB_ICONSTOP "Não foi possível parar o servidor GestPro. Nada foi alterado." /SD IDOK
      Abort
    ${EndIf}
  ${EndIf}
!macroend

!macro NSIS_HOOK_POSTINSTALL
  DetailPrint "A preparar a base de dados e o servidor..."
  !insertmacro GESTPRO_INSTALACAO instalar
  ${If} $0 != 0
    SetDetailsView show
    MessageBox MB_ICONSTOP "O servidor GestPro não ficou instalado. A razão está nos pormenores. Pode repetir a instalação: os dados não se perdem." /SD IDOK
    Abort
  ${EndIf}
  CreateShortcut "$SMPROGRAMS\Dados de acesso ao servidor GestPro.lnk" "$WINDIR\System32\WindowsPowerShell\v1.0\powershell.exe" '-NoProfile -ExecutionPolicy Bypass -File "$INSTDIR\pacote\instalacao\gestpro-instalacao.ps1" acesso'
!macroend

!macro NSIS_HOOK_PREUNINSTALL
  !insertmacro GESTPRO_INSTALACAO remover
  ${If} $0 != 0
    MessageBox MB_ICONSTOP "Não foi possível remover o serviço do servidor GestPro. Nada foi apagado." /SD IDOK
    Abort
  ${EndIf}
  Delete "$SMPROGRAMS\Dados de acesso ao servidor GestPro.lnk"
!macroend
