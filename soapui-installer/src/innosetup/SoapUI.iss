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
; Java installed when no Java 11 or later is found: latest Microsoft Build of OpenJDK 11 (JDK, MSI) -
; the Java SoapUI is developed and tested with
#define JavaUrl "https://aka.ms/download-jdk/microsoft-jdk-11-windows-x64.msi"
#define JavaMsi "microsoft-jdk-11-windows-x64.msi"
#define MinJavaVersion 11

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
Name: "installjava"; Description: "Download and install Java 11 (Microsoft Build of OpenJDK, about 165 MB) - required by SoapUI"; GroupDescription: "Java (no Java {#MinJavaVersion} or later was found):"; Check: not IsJavaInstalled
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[Files]
Source: "{#StagingDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "{#LauncherExe}"; DestDir: "{app}\bin"; DestName: "SoapUI.exe"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\{#AppName} {#AppVersion}"; Filename: "{app}\bin\SoapUI.exe"; WorkingDir: "{app}\bin"; Comment: "SoapUI API testing tool"
Name: "{autodesktop}\{#AppName} {#AppVersion}"; Filename: "{app}\bin\SoapUI.exe"; WorkingDir: "{app}\bin"; Comment: "SoapUI API testing tool"; Tasks: desktopicon

[Run]
; Java MSI (per-machine) - "runas" asks for administrator rights when SoapUI is installed for the current user only
Filename: "msiexec.exe"; Parameters: "/i ""{tmp}\{#JavaMsi}"" /passive /norestart ADDLOCAL={code:GetJavaFeatures}"; StatusMsg: "Installing Java 11 (Microsoft Build of OpenJDK)..."; Verb: "runas"; Flags: shellexec waituntilterminated; Tasks: installjava; Check: IsJavaDownloaded
Filename: "{app}\bin\SoapUI.exe"; Description: "{cm:LaunchProgram,{#AppName}}"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
Type: files; Name: "{app}\bin\*.log"

[Code]
var
  DownloadPage: TDownloadWizardPage;
  JavaChecked: Boolean;
  JavaInstalled: Boolean;

{ major version from the "release" file of a Java installation: 8 for 1.8.0_302, 11 for 11.0.12, 0 if unknown }
function GetJavaMajorVersion(JavaHome: String): Integer;
var
  Lines: TArrayOfString;
  I, P: Integer;
  Version: String;
begin
  Result := 0;
  if (JavaHome = '') or not FileExists(AddBackslash(JavaHome) + 'bin\javaw.exe') then
    Exit;
  if not LoadStringsFromFile(AddBackslash(JavaHome) + 'release', Lines) then
    Exit;
  for I := 0 to GetArrayLength(Lines) - 1 do
  begin
    if Pos('JAVA_VERSION=', Lines[I]) = 1 then
    begin
      Version := Copy(Lines[I], Length('JAVA_VERSION=') + 1, MaxInt);
      StringChangeEx(Version, '"', '', True);
      if Pos('1.', Version) = 1 then
        Version := Copy(Version, 3, MaxInt);
      P := Pos('.', Version);
      if P > 0 then
        Version := Copy(Version, 1, P - 1);
      P := Pos('_', Version);
      if P > 0 then
        Version := Copy(Version, 1, P - 1);
      Result := StrToIntDef(Version, 0);
      Exit;
    end;
  end;
end;

function IsSuitableJava(JavaHome: String): Boolean;
begin
  Result := GetJavaMajorVersion(RemoveQuotes(JavaHome)) >= {#MinJavaVersion};
  if Result then
    Log('Found Java {#MinJavaVersion}+ in ' + JavaHome);
end;

{ checks the sub folders of e.g. C:\Program Files\Eclipse Adoptium }
function FindJavaIn(BaseDir: String): Boolean;
var
  FindRec: TFindRec;
begin
  Result := False;
  if FindFirst(AddBackslash(BaseDir) + '*', FindRec) then
  try
    repeat
      if (FindRec.Attributes and FILE_ATTRIBUTE_DIRECTORY <> 0) and (FindRec.Name <> '.') and (FindRec.Name <> '..') then
        if IsSuitableJava(AddBackslash(BaseDir) + FindRec.Name) then
        begin
          Result := True;
          Exit;
        end;
    until not FindNext(FindRec);
  finally
    FindClose(FindRec);
  end;
end;

function FindJavaOnPath(): Boolean;
var
  Path, Dir: String;
  P: Integer;
begin
  Result := False;
  Path := GetEnv('PATH') + ';';
  while Path <> '' do
  begin
    P := Pos(';', Path);
    Dir := RemoveQuotes(Trim(Copy(Path, 1, P - 1)));
    Delete(Path, 1, P);
    if (Dir <> '') and FileExists(AddBackslash(Dir) + 'javaw.exe') then
      if IsSuitableJava(ExtractFileDir(RemoveBackslashUnlessRoot(Dir))) then
      begin
        Result := True;
        Exit;
      end;
  end;
end;

function FindJavaInProgramFiles(Root: String): Boolean;
begin
  Result := FindJavaIn(Root + '\Eclipse Adoptium') or FindJavaIn(Root + '\Microsoft') or
    FindJavaIn(Root + '\Java') or FindJavaIn(Root + '\Zulu') or FindJavaIn(Root + '\BellSoft') or
    FindJavaIn(Root + '\Amazon Corretto') or FindJavaIn(Root + '\OpenJDK');
end;

{ Java 11 or later in JAVA_HOME, on the PATH or in the usual install folders (the SoapUI launcher looks in the same places) }
function IsJavaInstalled(): Boolean;
begin
  if not JavaChecked then
  begin
    JavaInstalled := IsSuitableJava(GetEnv('JAVA_HOME')) or FindJavaOnPath() or
      FindJavaInProgramFiles(ExpandConstant('{commonpf64}'));
    JavaChecked := True;
    if not JavaInstalled then
      Log('No Java {#MinJavaVersion}+ found');
  end;
  Result := JavaInstalled;
end;

function IsJavaDownloaded(): Boolean;
begin
  Result := FileExists(ExpandConstant('{tmp}\{#JavaMsi}'));
end;

{ set JAVA_HOME only when it is not set yet - an existing JAVA_HOME may be used by other applications }
function GetJavaFeatures(Param: String): String;
begin
  if GetEnv('JAVA_HOME') = '' then
    Result := 'FeatureMain,FeatureEnvironment,FeatureJavaHome'
  else
    Result := 'FeatureMain';
end;

procedure InitializeWizard;
begin
  DownloadPage := CreateDownloadPage(SetupMessage(msgWizardPreparing), SetupMessage(msgPreparingDesc), nil);
  DownloadPage.ShowBaseNameInsteadOfUrl := True;
end;

function NextButtonClick(CurPageID: Integer): Boolean;
begin
  Result := True;
  if CurPageID <> wpReady then
    Exit;

  if WizardIsTaskSelected('installjava') then
  begin
    DownloadPage.Clear;
    DownloadPage.Add('{#JavaUrl}', '{#JavaMsi}', '');
    DownloadPage.Show;
    try
      try
        DownloadPage.Download;
      except
        if DownloadPage.AbortedByUser then
          Log('Java download aborted by user.')
        else
          SuppressibleMsgBox('Java could not be downloaded: ' + AddPeriod(GetExceptionMessage) + #13#10 + #13#10 +
            'SoapUI will be installed without Java. Install Java {#MinJavaVersion} or later before starting SoapUI.',
            mbError, MB_OK, IDOK);
      end;
    finally
      DownloadPage.Hide;
    end;
  end
  else if not IsJavaInstalled() then
    SuppressibleMsgBox('No Java {#MinJavaVersion} or later was found. SoapUI will be installed, but it needs Java ' +
      '{#MinJavaVersion} or later to start.', mbInformation, MB_OK, IDOK);
end;
