# Compiles native WPF Material 3 Expressive Windows GUIs:
#   - dist/windows/MaterialHost.exe
#   - dist/windows/MaterialClient.exe
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$srcDir = Join-Path $PSScriptRoot 'src'
$distDir = Join-Path $root 'dist\windows'

if (!(Test-Path $distDir)) { New-Item -ItemType Directory -Path $distDir -Force | Out-Null }

& (Join-Path $PSScriptRoot 'make-icons.ps1')

$csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$wpfDir = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\WPF'
$manifest = Join-Path $PSScriptRoot 'app.manifest'

$commonRefs = @(
    '/nologo', '/target:winexe', '/optimize+', '/platform:anycpu',
    "/win32manifest:$manifest",
    "/r:$wpfDir\PresentationCore.dll",
    "/r:$wpfDir\PresentationFramework.dll",
    "/r:$wpfDir\WindowsBase.dll",
    '/r:System.Xaml.dll'
)

$hostOut = Join-Path $distDir 'MaterialHost.exe'
& $csc @commonRefs "/out:$hostOut" "/win32icon:$(Join-Path $PSScriptRoot 'MaterialHost.ico')" `
    (Join-Path $srcDir 'ThemeSystem.cs') (Join-Path $srcDir 'HostEngine.cs') (Join-Path $srcDir 'HostWindow.cs')
if ($LASTEXITCODE -ne 0) { throw "Failed to compile MaterialHost.exe" }

$clientOut = Join-Path $distDir 'MaterialClient.exe'
& $csc @commonRefs "/out:$clientOut" "/win32icon:$(Join-Path $PSScriptRoot 'MaterialClient.ico')" `
    (Join-Path $srcDir 'ThemeSystem.cs') (Join-Path $srcDir 'ClientEngine.cs') (Join-Path $srcDir 'ClientWindow.cs')
if ($LASTEXITCODE -ne 0) { throw "Failed to compile MaterialClient.exe" }

Write-Host ("Built MaterialHost.exe   ({0:N1} KB)" -f ((Get-Item $hostOut).Length / 1KB))
Write-Host ("Built MaterialClient.exe ({0:N1} KB)" -f ((Get-Item $clientOut).Length / 1KB))
