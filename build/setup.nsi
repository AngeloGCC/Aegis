Unicode True

!include "MUI2.nsh"
!include "FileFunc.nsh"

!define APP_NAME "Aegis System"
!define APP_EXE "Aegis System.exe"
!define APP_VERSION "3.4.0"
!define APP_VERSION_FULL "3.4.0.0"
!define APP_PUBLISHER "Aegis System"
!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\AEGIS-RPG"

Name "${APP_NAME}"
OutFile "../dist/AEGIS-Setup.exe"
InstallDir "$LOCALAPPDATA\Programs\${APP_NAME}"
InstallDirRegKey HKCU "Software\${APP_NAME}" "InstallDir"
RequestExecutionLevel user
SetCompressor /SOLID lzma

VIProductVersion "${APP_VERSION_FULL}"
VIAddVersionKey "ProductName" "${APP_NAME}"
VIAddVersionKey "CompanyName" "${APP_PUBLISHER}"
VIAddVersionKey "FileDescription" "Instalador do ${APP_NAME} — Árvore de Habilidades Circular"
VIAddVersionKey "FileVersion" "${APP_VERSION_FULL}"
VIAddVersionKey "ProductVersion" "${APP_VERSION_FULL}"
VIAddVersionKey "LegalCopyright" "${APP_PUBLISHER}"

!define MUI_ABORTWARNING
!define MUI_ICON "icon.ico"
!define MUI_UNICON "icon.ico"
!define MUI_WELCOMEPAGE_TITLE "Bem-vindo ao instalador do ${APP_NAME}"
!define MUI_WELCOMEPAGE_TEXT "Este assistente irá instalar o ${APP_NAME} (Árvore de Habilidades Circular) no seu computador.$\r$\n$\r$\nSerão criados atalhos no Menu Iniciar e na Área de Trabalho.$\r$\n$\r$\nClique em Avançar para continuar."
!define MUI_FINISHPAGE_RUN "$INSTDIR\${APP_EXE}"
!define MUI_FINISHPAGE_RUN_TEXT "Abrir o ${APP_NAME} agora"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH

!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES

!insertmacro MUI_LANGUAGE "PortugueseBR"

Section "Instalar" SecInstall
  SetOutPath "$INSTDIR"

  ; Copia todos os arquivos do aplicativo
  File /r "../dist/win-unpacked/*"

  ; Grava o desinstalador nativo
  WriteUninstaller "$INSTDIR\Uninstall ${APP_NAME}.exe"

  ; Salva pasta de instalação no registro
  WriteRegStr HKCU "Software\${APP_NAME}" "InstallDir" "$INSTDIR"

  ; Cria atalhos no Menu Iniciar e na Área de Trabalho
  CreateDirectory "$SMPROGRAMS\${APP_NAME}"
  CreateShortcut "$SMPROGRAMS\${APP_NAME}\${APP_NAME}.lnk" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\${APP_EXE}" 0
  CreateShortcut "$SMPROGRAMS\${APP_NAME}\Desinstalar ${APP_NAME}.lnk" "$INSTDIR\Uninstall ${APP_NAME}.exe" "" "$INSTDIR\Uninstall ${APP_NAME}.exe" 0
  CreateShortcut "$DESKTOP\${APP_NAME}.lnk" "$INSTDIR\${APP_EXE}" "" "$INSTDIR\${APP_EXE}" 0

  ; Calcula tamanho instalado (em KB) para Configurações -> Aplicativos
  ${GetSize} "$INSTDIR" "/S=0K" $0 $1 $2
  IntFmt $0 "0x%08X" $0

  ; Registra no Painel de Controle / Configurações -> Aplicativos do Windows
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayName" "${APP_NAME}"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayVersion" "${APP_VERSION}"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "Publisher" "${APP_PUBLISHER}"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayIcon" "$INSTDIR\${APP_EXE},0"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\Uninstall ${APP_NAME}.exe"'
  WriteRegStr HKCU "${UNINSTALL_KEY}" "QuietUninstallString" '"$INSTDIR\Uninstall ${APP_NAME}.exe" /S'
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoRepair" 1
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "EstimatedSize" "$0"
SectionEnd

Section "Uninstall"
  ; Remove atalhos
  Delete "$DESKTOP\${APP_NAME}.lnk"
  RMDir /r "$SMPROGRAMS\${APP_NAME}"

  ; Remove arquivos instalados (preserva dados salvos em %APPDATA%\aegis-rpg)
  RMDir /r "$INSTDIR"

  ; Remove chaves de registro
  DeleteRegKey HKCU "${UNINSTALL_KEY}"
  DeleteRegKey HKCU "Software\${APP_NAME}"
SectionEnd
