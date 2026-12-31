$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
$build = Join-Path "$PWD\dist" ([guid]::NewGuid().ToString())
$stage = "$build\package"
New-Item -ItemType Directory -Path "$stage\NOTICES" -Force | Out-Null
dotnet publish Host -c Release -r win-x64 --self-contained -o "$build\bin" `
    -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:EnableCompressionInSingleFile=true
if ($LASTEXITCODE) { throw 'Publish failed.' }
Copy-Item "$build\bin\Lucky.exe",windows/Run.cmd,windows/Install.ps1,SETUP.md,LICENSE,LICENSE-QRCoder.txt,RELEASE.md $stage
$assets = Get-Content Host/obj/project.assets.json -Raw | ConvertFrom-Json
$cache = $assets.packageFolders.PSObject.Properties.Name | Select-Object -First 1
foreach ($runtime in $assets.project.frameworks.'net10.0'.downloadDependencies) {
    if ($runtime.name -match '^Microsoft\.(NETCore|AspNetCore)\.App\.Runtime\.win-x64$') {
        $version = $runtime.version.TrimStart('[').Split(',')[0]
        $source = Join-Path $cache "$($runtime.name)/$version"
        foreach ($license in 'LICENSE.TXT','THIRD-PARTY-NOTICES.TXT') {
            Copy-Item "$source\$license" "$stage\NOTICES\$($runtime.name)-$license"
        }
    }
}
foreach ($library in $assets.libraries.PSObject.Properties) {
    if ($library.Name -match '^(Microsoft\.(NETCore|AspNetCore)\.App\.Runtime\.win-x64|Microsoft.Win32.SystemEvents|System.Drawing.Common)/') {
        $name = $library.Name.Split('/')[0]
        $source = Join-Path $cache $library.Value.path
        foreach ($license in 'LICENSE.TXT','THIRD-PARTY-NOTICES.TXT') {
            Copy-Item "$source\$license" "$stage\NOTICES\$name-$license"
        }
    }
}
if (@(Get-ChildItem "$stage\NOTICES").Count -lt 8) { throw 'Missing dependencies or notices.' }
$zip = "$PWD\dist\Lucky-Remote-Universal-0.1.0-win-x64.zip"
Compress-Archive "$stage\*" $zip -Force
Expand-Archive $zip "$build\verify"
& "$build\verify\Install.ps1" -Destination "$build\installed"
foreach ($mode in '--check-adapter','--self-test') {
    & "$build\installed\Lucky.exe" $mode
    if ($LASTEXITCODE) { throw "Verification failed $mode" }
}
$hash = (Get-FileHash $zip -Algorithm SHA256).Hash.ToLowerInvariant()
"$hash  $(Split-Path $zip -Leaf)" | Set-Content "$PWD\dist\SHA256SUMS.txt" -Encoding ascii
Get-Content "$PWD\dist\SHA256SUMS.txt"
