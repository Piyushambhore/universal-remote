param([string]$Destination = (Join-Path $env:LOCALAPPDATA 'UniversalRemote-0.5.0'))
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $Destination) { throw 'Choose a new empty destination path.' }
New-Item -ItemType Directory -Path $Destination | Out-Null
foreach ($file in 'UniversalRemote.exe','Run.cmd','SETUP.md','LICENSE','LICENSE-QRCoder.txt','NOTICES.txt','RELEASE.md') {
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot $file) -Destination $Destination -Recurse
}
Write-Output "Installed. Open $Destination\Run.cmd to start manually."
