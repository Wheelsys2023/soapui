<#
.SYNOPSIS
    Builds the Windows installer (setup exe) of SoapUI with Inno Setup.

.DESCRIPTION
    Uses the Windows archive built by the Maven "assembly" profile:
        mvn -P assembly -pl soapui-installer -am install -DskipTests
    Then:
        1. extracts soapui-installer/target/assemblies/SoapUI-<version>-windows-bin.zip
        2. compiles the SoapUI.exe launcher (starts SoapUI without a console window)
        3. runs the Inno Setup compiler (ISCC.exe)
    The installer is written to soapui-installer/target/innosetup/SoapUI-<version>-windows-setup.exe

.PARAMETER Iscc
    Path to ISCC.exe. By default it is looked up on the PATH, in scoop and in the default install folders.
#>
param(
    [string]$Iscc
)

$ErrorActionPreference = 'Stop'

$scriptDir = $PSScriptRoot
$installerModule = (Resolve-Path (Join-Path $scriptDir '..\..')).Path
$assemblies = Join-Path $installerModule 'target\assemblies'
$workDir = Join-Path $installerModule 'target\innosetup'

# --- find the Windows archive -----------------------------------------------------------------
$zip = Get-ChildItem $assemblies -Filter 'SoapUI-*-windows-bin.zip' -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $zip) {
    throw "No SoapUI-*-windows-bin.zip in $assemblies. Build it first: mvn -P assembly -pl soapui-installer -am install -DskipTests"
}
$version = $zip.Name -replace '^SoapUI-(.+)-windows-bin\.zip$', '$1'
$numericVersion = ($version -replace '[^0-9.].*$', '').TrimEnd('.')
while (($numericVersion.Split('.')).Count -lt 4) { $numericVersion += '.0' }
Write-Host "SoapUI version: $version ($numericVersion)"

# --- find the Inno Setup compiler -------------------------------------------------------------
if (-not $Iscc) {
    $candidates = @(
        (Get-Command ISCC.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source),
        (Join-Path $env:USERPROFILE 'scoop\apps\inno-setup\current\ISCC.exe'),
        (Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 6\ISCC.exe'),
        (Join-Path $env:ProgramFiles 'Inno Setup 6\ISCC.exe'),
        (Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 7\ISCC.exe'),
        (Join-Path $env:ProgramFiles 'Inno Setup 7\ISCC.exe')
    ) | Where-Object { $_ -and (Test-Path $_) }
    $Iscc = $candidates | Select-Object -First 1
}
if (-not $Iscc) {
    throw 'Inno Setup compiler (ISCC.exe) not found. Install Inno Setup (https://jrsoftware.org/isinfo.php or "scoop install inno-setup") or pass -Iscc <path>.'
}

# --- extract the archive ----------------------------------------------------------------------
if (Test-Path $workDir) {
    Remove-Item $workDir -Recurse -Force
}
$extractDir = Join-Path $workDir 'staging'
New-Item -ItemType Directory -Force $extractDir | Out-Null
Write-Host "Extracting $($zip.Name)..."
Expand-Archive -Path $zip.FullName -DestinationPath $extractDir
$stagingDir = Get-ChildItem $extractDir -Directory | Select-Object -First 1
if (-not (Test-Path (Join-Path $stagingDir.FullName 'bin\soapui.bat'))) {
    throw "Unexpected archive layout - bin\soapui.bat not found in $($stagingDir.FullName)"
}

# --- compile the launcher ---------------------------------------------------------------------
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (-not (Test-Path $csc)) {
    $csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework\v4.0.30319\csc.exe'
}
if (-not (Test-Path $csc)) {
    throw '.NET Framework C# compiler (csc.exe) not found.'
}
$icon = Join-Path $installerModule 'src\install4j\resources\images\SoapUI-OS.ico'
$launcher = Join-Path $workDir 'SoapUI.exe'
Write-Host 'Compiling launcher...'
& $csc /nologo /target:winexe /optimize+ "/win32icon:$icon" "/out:$launcher" /reference:System.Windows.Forms.dll (Join-Path $scriptDir 'SoapUILauncher.cs')
if ($LASTEXITCODE -ne 0) {
    throw "Launcher compilation failed ($LASTEXITCODE)"
}

# --- build the installer ----------------------------------------------------------------------
Write-Host "Building installer with $Iscc..."
& $Iscc /Q `
    "/DAppVersion=$version" `
    "/DNumericVersion=$numericVersion" `
    "/DStagingDir=$($stagingDir.FullName)" `
    "/DLauncherExe=$launcher" `
    "/DIconFile=$icon" `
    "/DOutputDir=$workDir" `
    (Join-Path $scriptDir 'SoapUI.iss')
if ($LASTEXITCODE -ne 0) {
    throw "Inno Setup failed ($LASTEXITCODE)"
}

$setup = Join-Path $workDir "SoapUI-$version-windows-setup.exe"
Write-Host "Installer: $setup"
