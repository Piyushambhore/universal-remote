param([switch]$TestInstall)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
Add-Type -AssemblyName System.IO.Compression.FileSystem
function Log-Step([string]$Msg) { Write-Output "[$(Get-Date -Format 'HH:mm:ss')] $Msg" }
Set-Location (Split-Path $PSScriptRoot -Parent)
$build = Join-Path "$PWD\dist" ([guid]::NewGuid().ToString())
$stage = "$build\package"
New-Item -ItemType Directory -Path $stage -Force | Out-Null
$wix = "$PWD\.tools\wix\wix.exe"
if (!(Test-Path $wix)) {
    Log-Step "Installing WiX 4.0.6"
    dotnet tool install wix --version 4.0.6 --tool-path .tools/wix
    if ($LASTEXITCODE) {throw "Install WiX 4 failed"}
}
Log-Step "Publishing Host win-x64"
dotnet publish Host -c Release -r win-x64 --self-contained -o "$build\bin" `
    -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:EnableCompressionInSingleFile=true
if ($LASTEXITCODE) { throw 'Publish failed.' }
Copy-Item "$build\bin\UniversalRemote.exe",windows/Run.cmd,SETUP.md,LICENSE,LICENSE-QRCoder.txt,RELEASE.md $stage
python ci/notices.py $stage
if ($LASTEXITCODE) {throw "License check failed"}
$base = "Universal-Remote-0.7.0-win-x64"
$zip = "$PWD\dist\$base.zip"
$msi = "$PWD\dist\$base.msi"
function Build-UniversalRemoteMsi([string]$Version, [string]$Output) {
    Log-Step "Building MSI $Version -> $Output"
    & $wix build windows/Installer.wxs -arch x64 -d "Version=$Version" -d "Payload=$stage" -out $Output -pdbtype none
    if ($LASTEXITCODE) {throw "MSI build failed"}
}
function Test-UniversalRemoteProgram([string]$Exe) {
    foreach ($mode in '--check-adapter','--self-test','--ui-test') {
        Log-Step "Running $Exe $mode"
        $result = Start-Process -FilePath $Exe -ArgumentList $mode -PassThru -WindowStyle Hidden
        if (!$result.WaitForExit(45000)) {
            Stop-Process -Id $result.Id -Force -ErrorAction SilentlyContinue
            throw "Check timed out $mode"
        }
        if ($result.ExitCode -ne 0) {throw "Check failed $mode (exit $($result.ExitCode))"}
        Write-Output "PASS $mode"
    }
}
Build-UniversalRemoteMsi '0.7.0' $msi
Log-Step "Creating ZIP $zip"
if (Test-Path $zip) { Remove-Item $zip -Force }
[System.IO.Compression.ZipFile]::CreateFromDirectory($stage, $zip)
Log-Step "Extracting ZIP to verify"
[System.IO.Compression.ZipFile]::ExtractToDirectory($zip, "$build\verify")
Test-UniversalRemoteProgram "$build\verify\UniversalRemote.exe"

if ($TestInstall) {
    if ($env:GITHUB_ACTIONS -ne "true" -or $env:RUNNER_ENVIRONMENT -ne "github-hosted") {
        throw "Installation tests are for clean GitHub-hosted runners."
    }
    $folder = "$env:LOCALAPPDATA\UniversalRemote"
    $key = 'HKCU:\Software\UniversalRemote'
    $shortcut = Join-Path ([Environment]::GetFolderPath('Programs')) 'Universal Remote.lnk'
    if ((Test-Path $folder) -or (Test-Path $key) -or (Test-Path $shortcut)) {throw "Expected clean user profile"}
    function Invoke-UniversalRemoteMsi([string]$Action, [string]$Installer, [string]$Tag) {
        $log = "$build\msi-$Tag.log"
        Log-Step "Running msiexec $Action $Installer ($Tag)"
        $p = Start-Process msiexec.exe -ArgumentList "$Action `"$Installer`" /qn /norestart MSIRESTARTMANAGERCONTROL=Disable /l*v `"$log`"" -WindowStyle Hidden -PassThru
        if (!$p.WaitForExit(90000)) {
            Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
            if (Test-Path $log) { Get-Content $log -Tail 80 | Write-Output }
            throw "MSI timed out ($Tag)"
        }
        if ($p.ExitCode) {
            if (Test-Path $log) { Get-Content $log -Tail 80 | Write-Output }
            throw "MSI failed $($p.ExitCode) ($Tag)"
        }
    }
    foreach ($scenario in 'clean','upgrade') {
        if ($scenario -eq 'upgrade') {
            # Internal Windows Installer fixture only. No earlier public MSI exists.
            $fixture = "$build\fixture.msi"
            Build-UniversalRemoteMsi '0.0.0' $fixture
            Invoke-UniversalRemoteMsi '/i' $fixture 'upgrade-fixture'
            if ((Get-ItemPropertyValue $key Version) -ne '0.0.0') {throw 'Fixture did not install'}
        }
        Invoke-UniversalRemoteMsi '/i' $msi "$scenario-install"
        if ((Get-ItemPropertyValue $key Version) -ne '0.7.0' -or !(Test-Path $shortcut)) {throw 'Missing per-user version or shortcut'}
        Test-UniversalRemoteProgram "$folder\UniversalRemote.exe"
        Invoke-UniversalRemoteMsi '/x' $msi "$scenario-uninstall"
        if ((Test-Path $folder) -or (Test-Path $shortcut) -or (Test-Path $key)) {throw 'Uninstall left installation data'}
        Write-Output "PASS $scenario installation and uninstall"
    }
}
Log-Step "Writing SHA256WIN.txt"
$hashes = foreach ($file in $zip,$msi) {
    "$((Get-FileHash $file).Hash.ToLowerInvariant())  $(Split-Path $file -Leaf)"
}
$hashes | Set-Content "$PWD\dist\SHA256WIN.txt" -Encoding ascii
