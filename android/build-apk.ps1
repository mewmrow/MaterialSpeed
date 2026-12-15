# Builds a signed, ultra-compact MaterialSpeed Android .apk directly using Android SDK tools
# (aapt2 + javac + d8 + zipalign + apksigner) — zero Gradle download wait, ~100 KB APK!
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$andDir = $PSScriptRoot
$webDir = Join-Path $root 'web'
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
New-Item -ItemType Directory -Path $buildDir, "$buildDir\res_flat", "$buildDir\gen", "$buildDir\classes", "$buildDir\dex", "$buildDir\assets\web" -Force | Out-Null

# Copy shared Material 3 Expressive web/ assets
Copy-Item (Join-Path $webDir 'index.html')  "$buildDir\assets\web\"
Copy-Item (Join-Path $webDir 'styles.css')  "$buildDir\assets\web\"
Copy-Item (Join-Path $webDir 'app.js')      "$buildDir\assets\web\"
Copy-Item (Join-Path $webDir 'favicon.svg') "$buildDir\assets\web\"

Write-Host "Using build-tools: $bt"
Write-Host "Using platform:    $androidJar"

# 1. Compile Android resources with aapt2
& "$bt\aapt2.exe" compile --dir (Join-Path $andDir 'res') -o "$buildDir\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

# 2. Link resources + manifest -> base.apk + R.java (add assets manually with POSIX '/' paths!)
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

# 5. Add classes.dex AND web assets into APK zip with strict POSIX forward slashes '/'
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($baseApk, [System.IO.Compression.ZipArchiveMode]::Update)
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$buildDir\dex\classes.dex", 'classes.dex', [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
foreach ($assetName in @('index.html', 'styles.css', 'app.js', 'favicon.svg')) {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $webDir $assetName), "assets/web/$assetName", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
}
$zip.Dispose()

# 6. Zipalign
$alignedApk = "$buildDir\aligned.apk"
& "$bt\zipalign.exe" -f -p 4 $baseApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

# 7. Sign with apksigner (v2 + v3)
$finalApk = Join-Path $distDir 'MaterialSpeed-android.apk'
if (!(Test-Path $keystore)) {
    $ksDir = Split-Path -Parent $keystore
    if (!(Test-Path $ksDir)) { New-Item -ItemType Directory -Path $ksDir -Force | Out-Null }
    & keytool -genkeypair -v -keystore $keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=MaterialSpeed,O=Android,C=US"
}

& "$bt\apksigner.bat" sign --ks $keystore --ks-pass pass:android --key-pass pass:android --out $finalApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

& "$bt\apksigner.bat" verify --verbose $finalApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

$info = Get-Item $finalApk
Write-Host ("Built signed Android APK: {0} ({1:N1} KB)" -f $info.FullName, ($info.Length / 1KB))
