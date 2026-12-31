param([switch]$TestInstall)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
$build = Join-Path "$PWD\dist" ([guid]::NewGuid().ToString())
$stage = "$build\package"
New-Item -ItemType Directory -Path $stage -Force | Out-Null
$wix = "$PWD\.tools\wix\wix.exe"
if (!(Test-Path $wix)) {
    dotnet tool install wix --version 4.0.6 --tool-path .tools/wix
    if ($LASTEXITCODE) {throw "Install WiX 4 failed"}
}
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
    & $wix build windows/Installer.wxs -arch x64 -d "Version=$Version" -d "Payload=$stage" -out $Output -pdbtype none
    if ($LASTEXITCODE) {throw "MSI build failed"}
}
function Test-UniversalRemoteProgram([string]$Exe) {
    foreach ($mode in '--check-adapter','--self-test','--ui-test') {
        $result = Start-Process -FilePath $Exe -ArgumentList $mode -PassThru -WindowStyle Hidden
        if (!$result.WaitForExit(45000) -or $result.ExitCode -ne 0) {throw "Check failed $mode"}
        Write-Output "PASS $mode"
    }
}
Build-UniversalRemoteMsi '0.7.0' $msi
Compress-Archive "$stage\*" $zip -Force
Expand-Archive $zip "$build\verify"
Test-UniversalRemoteProgram "$build\verify\UniversalRemote.exe"

if ($TestInstall) {
    if ($env:GITHUB_ACTIONS -ne "true" -or $env:RUNNER_ENVIRONMENT -ne "github-hosted") {
        throw "Installation tests are for clean GitHub-hosted runners."
    }
    $folder = "$env:LOCALAPPDATA\UniversalRemote"
    $key = 'HKCU:\Software\UniversalRemote'
    $shortcut = Join-Path ([Environment]::GetFolderPath('Programs')) 'Universal Remote.lnk'
    if ((Test-Path $folder) -or (Test-Path $key) -or (Test-Path $shortcut)) {throw "Expected clean user profile"}
    function Invoke-UniversalRemoteMsi([string]$Action, [string]$Installer) {
        $p = Start-Process msiexec.exe -ArgumentList "$Action `"$Installer`" /qn /norestart" -Wait -WindowStyle Hidden -PassThru
        if ($p.ExitCode) {throw "MSI failed $($p.ExitCode)"}
    }
    foreach ($scenario in 'clean','upgrade') {
        if ($scenario -eq 'upgrade') {
            # Internal Windows Installer fixture only. No earlier public MSI exists.
            $fixture = "$build\fixture.msi"
            Build-UniversalRemoteMsi '0.0.0' $fixture
            Invoke-UniversalRemoteMsi '/i' $fixture
            if ((Get-ItemPropertyValue $key Version) -ne '0.0.0') {throw 'Fixture did not install'}
        }
        Invoke-UniversalRemoteMsi '/i' $msi
        if ((Get-ItemPropertyValue $key Version) -ne '0.7.0' -or !(Test-Path $shortcut)) {throw 'Missing per-user version or shortcut'}
        Test-UniversalRemoteProgram "$folder\UniversalRemote.exe"
        Invoke-UniversalRemoteMsi '/x' $msi
        if ((Test-Path $folder) -or (Test-Path $shortcut) -or (Test-Path $key)) {throw 'Uninstall left installation data'}
        Write-Output "PASS $scenario installation and uninstall"
    }
}
$hashes = foreach ($file in $zip,$msi) {
    "$((Get-FileHash $file).Hash.ToLowerInvariant())  $(Split-Path $file -Leaf)"
}
$hashes | Set-Content "$PWD\dist\SHA256WIN.txt" -Encoding ascii
