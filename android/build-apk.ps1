# Builds signed, ultra-compact MaterialClient.apk using direct Android SDK tools
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$andDir = $PSScriptRoot
$distDir = Join-Path $root 'dist\android'
$buildDir = Join-Path $andDir 'build'

$sdk = 'C:\Android\Sdk'
$bt = Join-Path $sdk 'build-tools\37.0.0'
if (!(Test-Path $bt)) { $bt = Join-Path $sdk 'build-tools\36.0.0' }
if (!(Test-Path $bt)) { $bt = Join-Path $sdk 'build-tools\34.0.0' }
$androidJar = (Get-ChildItem (Join-Path $sdk 'platforms') -Filter 'android.jar' -Recurse | Select-Object -First 1 -ExpandProperty FullName)
$keystore = 'C:\Android\.android\debug.keystore'

if (!(Test-Path $androidJar)) { throw "android.jar not found under $sdk\platforms" }
if (!(Test-Path $distDir)) { New-Item -ItemType Directory -Path $distDir -Force | Out-Null }
if (Test-Path $buildDir) { Remove-Item $buildDir -Recurse -Force }
New-Item -ItemType Directory -Path $buildDir, "$buildDir\gen", "$buildDir\classes", "$buildDir\dex" -Force | Out-Null

# 1. Compile Android resources with aapt2
& "$bt\aapt2.exe" compile --dir (Join-Path $andDir 'res') -o "$buildDir\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

# 2. Link resources + manifest -> base.apk + R.java
$baseApk = "$buildDir\base.apk"
& "$bt\aapt2.exe" link -o $baseApk `
    -I $androidJar `
    --manifest (Join-Path $andDir 'AndroidManifest.xml') `
    --java "$buildDir\gen" `
    --auto-add-overlay `
    "$buildDir\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

# 3. Compile Java sources -> bytecode (Java 11 target for d8)
$javaFiles = @(Get-ChildItem (Join-Path $andDir 'src') -Filter '*.java' -Recurse | Select-Object -ExpandProperty FullName) +
             @(Get-ChildItem "$buildDir\gen" -Filter '*.java' -Recurse | Select-Object -ExpandProperty FullName)

& javac -source 11 -target 11 -encoding UTF-8 -cp $androidJar -d "$buildDir\classes" @javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

# 4. Dex with d8
$classFiles = @(Get-ChildItem "$buildDir\classes" -Filter '*.class' -Recurse | Select-Object -ExpandProperty FullName)
& "$bt\d8.bat" --min-api 26 --lib $androidJar --output "$buildDir\dex" @classFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

# 5. Add classes.dex into APK zip
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($baseApk, [System.IO.Compression.ZipArchiveMode]::Update)
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$buildDir\dex\classes.dex", 'classes.dex', [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
$zip.Dispose()

# 6. Zipalign
$alignedApk = "$buildDir\aligned.apk"
& "$bt\zipalign.exe" -f -p 4 $baseApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

# 7. Sign with apksigner (v2 + v3)
$finalApk = Join-Path $distDir 'MaterialClient.apk'
if (!(Test-Path $keystore)) {
    $ksDir = Split-Path -Parent $keystore
    if (!(Test-Path $ksDir)) { New-Item -ItemType Directory -Path $ksDir -Force | Out-Null }
    & keytool -genkeypair -v -keystore $keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=MaterialClient,O=Android,C=US"
}

& "$bt\apksigner.bat" sign --ks $keystore --ks-pass pass:android --key-pass pass:android --out $finalApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& "$bt\apksigner.bat" verify --verbose $finalApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

# Clean temporary build dir and .idsig
$idsig = "$finalApk.idsig"
if (Test-Path $idsig) { Remove-Item $idsig -Force }
if (Test-Path $buildDir) { Remove-Item $buildDir -Recurse -Force }

$info = Get-Item $finalApk
Write-Host ("Built signed Android APK: {0} ({1:N1} KB)" -f $info.FullName, ($info.Length / 1KB))
