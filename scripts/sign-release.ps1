param(
    [string]$Apk = "app/build/outputs/apk/preview/app-preview.apk",
    [string]$Out = "",
    [string]$AndroidSdk = "$env:LOCALAPPDATA\Android\Sdk"
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not [System.IO.Path]::IsPathRooted($Apk)) { $Apk = Join-Path $root $Apk }
if (-not (Test-Path $Apk)) { throw "APK not found: $Apk" }
$props = @{}
Get-Content (Join-Path $root 'keystore.properties') | ForEach-Object {
    $kv = $_.Split('=', 2)
    if ($kv.Length -eq 2) { $props[$kv[0]] = $kv[1] }
}
if (-not $Out) {
    $metaPath = Join-Path (Split-Path $Apk) 'output-metadata.json'
    $ver = if (Test-Path $metaPath) { (Get-Content $metaPath -Raw | ConvertFrom-Json).elements[0].versionName } else { '' }
    if (-not $ver) { throw 'Cannot determine versionName; pass -Out explicitly.' }
    $Out = Join-Path $root "dist/OenTap-$ver.apk"
} elseif (-not [System.IO.Path]::IsPathRooted($Out)) { $Out = Join-Path $root $Out }
$apksigner = Get-ChildItem (Join-Path $AndroidSdk 'build-tools') -Directory -ErrorAction SilentlyContinue |
    Sort-Object Name -Descending | ForEach-Object { Join-Path $_.FullName 'apksigner.bat' } |
    Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $apksigner) { throw 'apksigner not found under Android SDK build-tools.' }
$newKs = Join-Path $root $props['storeFile']
$legacyKs = Join-Path $root ($props['legacyStoreFile'] ?? 'keystore/legacy-debug.jks')
$lineage = Join-Path $root ($props['lineageFile'] ?? 'keystore/signing-lineage')
$legacyAlias = $props['legacyKeyAlias'] ?? 'androiddebugkey'
$legacyStorePass = $props['legacyStorePassword'] ?? 'android'
$legacyKeyPass = $props['legacyKeyPassword'] ?? 'android'
if (-not (Test-Path $legacyKs)) { throw "Legacy debug keystore not found: $legacyKs" }
if (-not (Test-Path $newKs)) { throw "Release keystore not found: $newKs" }
if (-not (Test-Path $lineage)) {
    & $apksigner rotate --out $lineage `
        --old-signer --ks $legacyKs --ks-key-alias $legacyAlias --ks-pass ("pass:" + $legacyStorePass) --key-pass ("pass:" + $legacyKeyPass) `
        --new-signer --ks $newKs --ks-key-alias $props['keyAlias'] --ks-pass ("pass:" + $props['storePassword']) --key-pass ("pass:" + $props['keyPassword'])
    if ($LASTEXITCODE -ne 0) { throw 'apksigner rotate failed' }
}
$tmp = Join-Path $root "build/tmp/rotated-$([guid]::NewGuid().ToString('N')).apk"
New-Item -ItemType Directory -Force -Path (Split-Path $tmp) | Out-Null
& $apksigner sign --in $Apk --out $tmp `
    --min-sdk-version 24 --rotation-min-sdk-version 28 --lineage $lineage `
    --ks $legacyKs --ks-key-alias $legacyAlias --ks-pass ("pass:" + $legacyStorePass) --key-pass ("pass:" + $legacyKeyPass) `
    --next-signer --ks $newKs --ks-key-alias $props['keyAlias'] --ks-pass ("pass:" + $props['storePassword']) --key-pass ("pass:" + $props['keyPassword'])
if ($LASTEXITCODE -ne 0) { Remove-Item $tmp -Force -ErrorAction SilentlyContinue; throw 'apksigner sign failed' }
& $apksigner verify --verbose --print-certs $tmp | Select-String -Pattern 'Verifies|v2 scheme|v3 scheme|V3.0 Signer: certificate SHA-256' | ForEach-Object { $_.Line }
if ($LASTEXITCODE -ne 0) { Remove-Item $tmp -Force -ErrorAction SilentlyContinue; throw 'apksigner verify failed' }
New-Item -ItemType Directory -Force -Path (Split-Path $Out) | Out-Null
Move-Item $tmp $Out -Force
Write-Output "Signed APK: $Out"
Write-Output ("SHA256: " + (Get-FileHash $Out -Algorithm SHA256).Hash)
