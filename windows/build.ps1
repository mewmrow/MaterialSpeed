$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$webDir = Join-Path $root 'web'
$srcDir = Join-Path $PSScriptRoot 'src'
$distDir = Join-Path $root 'dist'
$outExe = Join-Path $distDir 'MaterialSpeed.exe'
$icoPath = Join-Path $PSScriptRoot 'MaterialSpeed.ico'

if (!(Test-Path $distDir)) {
    New-Item -ItemType Directory -Path $distDir | Out-Null
}

# Generate crisp M3 Expressive icon if missing or regenerate cleanly
& (Join-Path $PSScriptRoot 'make-icon.ps1')

$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$wpfDir = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\WPF'

$args = @(
    '/nologo',
    '/target:winexe',
    '/optimize+',
    '/platform:anycpu',
    "/out:$outExe",
    "/win32icon:$icoPath",
    "/win32manifest:$(Join-Path $PSScriptRoot 'app.manifest')",
    "/r:$wpfDir\PresentationCore.dll",
    "/r:$wpfDir\PresentationFramework.dll",
    "/r:$wpfDir\WindowsBase.dll",
    '/r:System.Xaml.dll',
    '/r:System.Drawing.dll',
    '/r:System.Windows.Forms.dll',
    "/resource:$(Join-Path $webDir 'index.html'),index.html",
    "/resource:$(Join-Path $webDir 'styles.css'),styles.css",
    "/resource:$(Join-Path $webDir 'app.js'),app.js",
    "/resource:$(Join-Path $webDir 'favicon.svg'),favicon.svg",
    "/resource:$icoPath,MaterialSpeed.ico",
    (Join-Path $srcDir 'SpeedHttpServer.cs'),
    (Join-Path $srcDir 'QrEncoder.cs'),
    (Join-Path $srcDir 'ThemeSystem.cs'),
    (Join-Path $srcDir 'MainWindow.cs'),
    (Join-Path $srcDir 'Program.cs')
)

Write-Host "Compiling MaterialSpeed.exe..."
& $csc @args
if ($LASTEXITCODE -ne 0) {
    throw "csc.exe failed with exit code $LASTEXITCODE"
}

$info = Get-Item $outExe
Write-Host ("Built successfully: {0} ({1:N1} KB)" -f $info.FullName, ($info.Length / 1KB))
