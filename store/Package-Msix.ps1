param(
    [string]$Tag = "v0.7.1",
    [string]$ExpectedCommit = "ba1fa59e17b3079792902976f5b79fa37ed42a91"
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.IO.Compression.FileSystem

$repo = Split-Path $PSScriptRoot -Parent
Set-Location $repo

# Verify exact released tag without altering it.
$tagCommit = (git rev-parse "refs/tags/$Tag").Trim()
if ($tagCommit -ne $ExpectedCommit) {
    throw "Tag $Tag resolved to $tagCommit, expected $ExpectedCommit"
}

$makeAppx = Get-ChildItem "$repo\.tools\win-sdk-buildtools" -Recurse -Filter "makeappx.exe" -ErrorAction SilentlyContinue |
    Where-Object { $_.FullName -match '\\x64\\' } |
    Select-Object -First 1 -ExpandProperty FullName
if (!$makeAppx) {
    $makeAppx = Get-ChildItem "C:\Program Files (x86)\Windows Kits\10\bin" -Recurse -Filter "makeappx.exe" -ErrorAction SilentlyContinue |
        Where-Object { $_.FullName -match '\\x64\\' } |
        Sort-Object FullName -Descending |
        Select-Object -First 1 -ExpandProperty FullName
}
if (!$makeAppx) { throw "Official MakeAppx.exe not found." }
Write-Output "Using MakeAppx: $makeAppx"

$work = Join-Path "$repo\dist" "msix-build-v0.7.1"
if (Test-Path $work) { Remove-Item $work -Recurse -Force }
$src = "$work\src"
$bin = "$work\bin"
$layout = "$work\layout"
$assets = "$layout\Assets"
$verify = "$work\verify"
New-Item -ItemType Directory -Force -Path $src, $bin, $layout, $assets, $verify | Out-Null

# Export exact source snapshot from tag v0.7.1 (read-only, tag untouched).
git archive --format=zip --output="$work\tag.zip" "refs/tags/$Tag"
[System.IO.Compression.ZipFile]::ExtractToDirectory("$work\tag.zip", $src)

# Publish self-contained win-x64 desktop host from the exact v0.7.1 tag.
$env:DOTNET_ROOT = "$repo\.tools\sdk"
$env:DOTNET_CLI_HOME = "$repo\.tools\.dotnet"
$env:NUGET_PACKAGES = "$repo\.tools\packages"
$env:DOTNET_CLI_TELEMETRY_OPTOUT = "1"

& "$repo\.tools\sdk\dotnet.exe" publish "$src\Host" -c Release -r win-x64 --self-contained -o $bin `
    -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:EnableCompressionInSingleFile=true
if ($LASTEXITCODE) { throw "dotnet publish failed for $Tag" }

Copy-Item "$bin\UniversalRemote.exe", "$src\LICENSE", "$src\LICENSE-QRCoder.txt", "$src\SETUP.md", "$src\RELEASE.md" $layout
python "$src\ci\notices.py" $layout
if ($LASTEXITCODE) { throw "ci/notices.py failed" }

Copy-Item "$repo\store\AppxManifest.xml" "$layout\AppxManifest.xml"

# Render crisp Store-required PNG assets from the original 512px icon on #070D18.
function New-StoreAsset([string]$IconPath, [string]$OutPath, [int]$W, [int]$H, [double]$IconFraction = 0.62, [bool]$Transparent = $false) {
    $srcImg = [System.Drawing.Image]::FromFile($IconPath)
    $bmp = New-Object System.Drawing.Bitmap($W, $H, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    if ($Transparent) {
        $g.Clear([System.Drawing.Color]::Transparent)
    } else {
        $g.Clear([System.Drawing.ColorTranslator]::FromHtml("#070D18"))
    }
    $size = [int]([Math]::Min($W, $H) * $IconFraction)
    $x = [int](($W - $size) / 2)
    $y = [int](($H - $size) / 2)
    $g.DrawImage($srcImg, $x, $y, $size, $size)
    $g.Dispose()
    $srcImg.Dispose()
    $bmp.Save($OutPath, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
}

$icon = "$src\Host\web\512.png"
New-StoreAsset $icon "$assets\StoreLogo.png" 50 50 0.78
New-StoreAsset $icon "$assets\Square44x44Logo.png" 44 44 0.78
New-StoreAsset $icon "$assets\Square44x44Logo.targetsize-24_altform-unplated.png" 24 24 0.88 $true
New-StoreAsset $icon "$assets\Square71x71Logo.png" 71 71 0.70
New-StoreAsset $icon "$assets\Square150x150Logo.png" 150 150 0.62
New-StoreAsset $icon "$assets\Square310x310Logo.png" 310 310 0.56
New-StoreAsset $icon "$assets\Wide310x150Logo.png" 310 150 0.58
New-StoreAsset $icon "$assets\SplashScreen.png" 620 300 0.45

$outMsix = "$repo\dist\Piyush22.UniversalRemotePCCompanion_0.7.1.0_x64.msix"
if (Test-Path $outMsix) { Remove-Item $outMsix -Force }

& $makeAppx pack /v /d $layout /p $outMsix /o
if ($LASTEXITCODE) { throw "MakeAppx pack failed" }

# Round-trip unpack verification.
& $makeAppx unpack /p $outMsix /d $verify /o
if ($LASTEXITCODE) { throw "MakeAppx unpack verification failed" }

# Verify unpacked manifest identity verbatim.
[xml]$m = Get-Content "$verify\AppxManifest.xml"
$id = $m.Package.Identity
if ($id.Name -ne "Piyush22.UniversalRemotePCCompanion" -or
    $id.Publisher -ne "CN=14A4B7CA-73E1-4D3B-845A-F525A2AD271D" -or
    $id.Version -ne "0.7.1.0" -or
    $id.ProcessorArchitecture -ne "x64") {
    throw "Manifest identity mismatch!"
}

$hash = (Get-FileHash $outMsix -Algorithm SHA256).Hash.ToLowerInvariant()
$size = (Get-Item $outMsix).Length
Write-Output "PASS MSIX packed, unpacked, and identity verified"
Write-Output "MSIX: $outMsix"
Write-Output "Size: $size bytes"
Write-Output "SHA256: $hash"
"$hash  $(Split-Path $outMsix -Leaf)" | Set-Content "$repo\dist\SHA256MSIX.txt" -Encoding ascii
