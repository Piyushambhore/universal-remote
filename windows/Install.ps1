param([string]$Destination = (Join-Path $env:LOCALAPPDATA 'LuckyRemoteUniversal-0.1.0'))
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $Destination) { throw 'Choose a new empty destination path.' }
New-Item -ItemType Directory -Path $Destination | Out-Null
foreach ($file in 'Lucky.exe','Run.cmd','SETUP.md','LICENSE','LICENSE-QRCoder.txt','NOTICES','RELEASE.md') {
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot $file) -Destination $Destination -Recurse
}
Write-Output "Installed. Open $Destination\Run.cmd to start manually."
