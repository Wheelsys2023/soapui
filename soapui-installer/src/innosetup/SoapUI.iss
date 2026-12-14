; Inno Setup script for the Windows installer of this SoapUI fork.
; Built by build-windows-installer.ps1, which passes the defines below:
;   AppVersion      e.g. 5.10.2-SNAPSHOT
;   NumericVersion  e.g. 5.10.2.0
;   StagingDir      extracted SoapUI-<version>-windows-bin.zip (the folder that contains bin and lib)
;   LauncherExe     the compiled SoapUI.exe launcher
;   IconFile        the application icon
;   OutputDir       where the setup exe is written

#ifndef AppVersion
  #error AppVersion is not defined - use build-windows-installer.ps1
#endif

#define AppName "SoapUI"

[Setup]
AppId={{09015EAD-95D6-480F-9736-BE78C1063694}
AppName={#AppName}
AppVersion={#AppVersion}
AppVerName={#AppName} {#AppVersion}
AppPublisher=SoapUI Open Source (Wheelsys fork)
AppPublisherURL=https://github.com/Wheelsys2023/soapui
AppSupportURL=https://github.com/Wheelsys2023/soapui
VersionInfoVersion={#NumericVersion}
DefaultDirName={autopf}\SmartBear\SoapUI-{#AppVersion}
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
LicenseFile={#StagingDir}\LICENSE.txt
SetupIconFile={#IconFile}
UninstallDisplayIcon={app}\bin\SoapUI.exe
UninstallDisplayName={#AppName} {#AppVersion}
OutputDir={#OutputDir}
OutputBaseFilename=SoapUI-{#AppVersion}-windows-setup
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequired=admin
PrivilegesRequiredOverridesAllowed=dialog
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[Files]
Source: "{#StagingDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "{#LauncherExe}"; DestDir: "{app}\bin"; DestName: "SoapUI.exe"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\{#AppName} {#AppVersion}"; Filename: "{app}\bin\SoapUI.exe"; WorkingDir: "{app}\bin"; Comment: "SoapUI API testing tool"
Name: "{autodesktop}\{#AppName} {#AppVersion}"; Filename: "{app}\bin\SoapUI.exe"; WorkingDir: "{app}\bin"; Comment: "SoapUI API testing tool"; Tasks: desktopicon

[Run]
Filename: "{app}\bin\SoapUI.exe"; Description: "{cm:LaunchProgram,{#AppName}}"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
Type: files; Name: "{app}\bin\*.log"

[Code]
function JavaFound(): Boolean;
var
  JavaHome: String;
begin
  JavaHome := GetEnv('JAVA_HOME');
  Result := (JavaHome <> '') and FileExists(AddBackslash(JavaHome) + 'bin\javaw.exe');
  if not Result then
    Result := FileSearch('javaw.exe', GetEnv('PATH')) <> '';
end;

procedure CurPageChanged(CurPageID: Integer);
begin
  if (CurPageID = wpReady) and not JavaFound() then
    MsgBox('Java was not found (JAVA_HOME is not set and javaw.exe is not on the PATH).' + #13#10 + #13#10 +
      'SoapUI needs Java 11 or later. You can continue the installation, but install Java and set ' +
      'JAVA_HOME before starting SoapUI.', mbInformation, MB_OK);
end;
