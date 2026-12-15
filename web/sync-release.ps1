[CmdletBinding()]
param([string]$BuildTools)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
if (!$BuildTools) {
    $sdk = $env:ANDROID_HOME
    if (!$sdk) { $sdk = $env:ANDROID_SDK_ROOT }
    if (!$sdk) { $sdk = ((Get-Content "$root/mobile/local.properties" | Where-Object { $_ -match '^sdk\.dir=' }) -replace '^sdk\.dir=','') }
    $BuildTools = Join-Path $sdk 'build-tools/37.0.0'
}

$apk = "$PSScriptRoot/public/Atlas-Calls.apk"
$dist = "$root/dist"
$aliasPath = "$dist/Atlas-Calls-live.apk"
function Get-AtlasApkVersion([string]$Path) {
    $manifest = & "$BuildTools/aapt2.exe" dump badging $Path
    if ($LASTEXITCODE -or $manifest[0] -notmatch "^package: name='com\.atlascalls\.app' versionCode='(\d+)' versionName='(\d+(?:\.\d+)+)'") {
        throw "Unexpected package or version in $Path"
    }
    [pscustomobject]@{ Code = [int]$Matches[1]; Name = $Matches[2] }
}
$release = Get-AtlasApkVersion $apk
$version = $release.Name
$gradle = Get-Content "$root/mobile/app/build.gradle.kts" -Raw
if ($gradle -notmatch '(?m)^\s*versionCode\s*=\s*(\d+)\s*$' -or [int]$Matches[1] -ne $release.Code -or
    $gradle -notmatch '(?m)^\s*versionName\s*=\s*"([^"]+)"' -or $Matches[1] -ne $version) {
    throw 'Rebuild and sign the release APK for the current Gradle version.'
}
$cert = & "$BuildTools/apksigner.bat" verify --print-certs $apk
if ($LASTEXITCODE) { throw 'Invalid release signature.' }
$links = Get-Content "$PSScriptRoot/public/.well-known/assetlinks.json" -Raw | ConvertFrom-Json
$fingerprint = $links[0].target.sha256_cert_fingerprints[0].Replace(':','')
if ($fingerprint.Length -ne 64 -or !($cert -match "certificate SHA-256 digest: $fingerprint$")) { throw 'Unexpected release signer.' }

$digest = (Get-FileHash $apk).Hash
$filename = "Atlas-Calls-$version.apk"
New-Item -ItemType Directory -Path $dist -Force | Out-Null
if ((Test-Path $aliasPath) -and (Get-FileHash $aliasPath).Hash -ne $digest) {
    $previous = Get-AtlasApkVersion $aliasPath
    if ($previous.Code -ge $release.Code) { throw 'Increment the Android version code before replacing a build.' }
    $archive = "$dist/Atlas-Calls-$($previous.Name).apk"
    if (!(Test-Path $archive)) { Copy-Item -LiteralPath $aliasPath -Destination $archive }
    if ((Get-FileHash $archive).Hash -ne (Get-FileHash $aliasPath).Hash) { throw 'Archived APK differs from the prior build.' }
}
if ((Test-Path "$dist/$filename") -and (Get-FileHash "$dist/$filename").Hash -ne $digest) {
    throw 'The release filename is already used for a different build.'
}
foreach ($target in @("$dist/$filename", $aliasPath)) {
    Copy-Item -LiteralPath $apk -Destination $target
    if ((Get-FileHash $target).Hash -ne $digest) { throw "Invalid copy at $target" }
    Set-Content -LiteralPath "$target.sha256" -Value $digest -Encoding ascii
}
Set-Content "$PSScriptRoot/public/apk.sha256" -Value $digest -Encoding ascii

$size = ((Get-Item $apk).Length / 1MB).ToString('F1',[cultureinfo]::InvariantCulture)
$utf8 = [Text.UTF8Encoding]::new($false)
foreach ($page in @('index.html','markets.html')) {
    $path = "$PSScriptRoot/public/$page"
    $html = [IO.File]::ReadAllText($path)
    $html = $html -replace 'href="/Atlas-Calls\.apk(?:\?v=[\d.]+)?" download(?:="[^"]+")?', ('href="/Atlas-Calls.apk?v='+$version+'" download="'+$filename+'"')
    $html = $html -replace 'v\d+\.\d+\.\d+(?= (?:<i>|·))',"v$version" -replace '\d+\.\d+ MiB',"$size MiB"
    if (!$html.Contains('download="'+$filename+'"')) { throw "Missing download link in $page" }
    [IO.File]::WriteAllText($path,$html,$utf8)
}
$config = "$PSScriptRoot/vercel.json"
$headers = [IO.File]::ReadAllText($config) -replace 'filename=Atlas-Calls(?:-[\d.]+)?\.apk',"filename=$filename"
if (!$headers.Contains("filename=$filename")) { throw 'Missing APK download header.' }
[IO.File]::WriteAllText($config,$headers,$utf8)
$api = "$PSScriptRoot/api/index.mjs"
$source = [IO.File]::ReadAllText($api) -replace "release:'[\d.]+'","release:'$version'"
$source = $source -replace 'androidBuild:\d+',("androidBuild:"+$release.Code)
[IO.File]::WriteAllText($api,$source,$utf8)
Write-Output "Verified Atlas Calls $version (build $($release.Code)) and synchronized release files."
