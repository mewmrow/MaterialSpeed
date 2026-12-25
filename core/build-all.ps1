# Cross-compiles MaterialHost & MaterialClient pure-C binaries via Zig
# Targets: Windows x86_64 + Linux musl (x86_64, aarch64, armv7, mipsel)
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$coreDir = $PSScriptRoot
$buildDir = Join-Path $coreDir 'build'
$winDist = Join-Path $root 'dist\windows'

if (!(Test-Path $buildDir)) { New-Item -ItemType Directory -Path $buildDir -Force | Out-Null }
if (!(Test-Path $winDist))  { New-Item -ItemType Directory -Path $winDist -Force | Out-Null }

$zig = Get-Command zig -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source
if (-not $zig) {
    $zig = Get-ChildItem "$env:LOCALAPPDATA\Microsoft\WinGet\Packages" -Filter 'zig.exe' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $zig) { throw "zig.exe not found" }

Write-Host "Using Zig: $zig"

$hostC   = Join-Path $coreDir 'materialhost.c'
$clientC = Join-Path $coreDir 'materialclient.c'

# 1. Windows CLI/TUI x86_64
& $zig cc -target x86_64-windows-gnu -O3 -s $hostC -o (Join-Path $winDist 'materialhost-cli.exe') -lws2_32 -liphlpapi
if ($LASTEXITCODE -ne 0) { throw "Failed to build materialhost-cli.exe" }

& $zig cc -target x86_64-windows-gnu -O3 -s $clientC -o (Join-Path $winDist 'materialclient-cli.exe') -lws2_32 -liphlpapi
if ($LASTEXITCODE -ne 0) { throw "Failed to build materialclient-cli.exe" }

# 2. Linux / OpenWrt static musl targets
$targets = @(
    @{ Name = 'x86_64';  Zig = 'x86_64-linux-musl';       Cpu = '' },
    @{ Name = 'aarch64'; Zig = 'aarch64-linux-musl';      Cpu = '' },
    @{ Name = 'arm';     Zig = 'arm-linux-musleabihf';    Cpu = '-mcpu=cortex_a7' },
    @{ Name = 'mipsel';  Zig = 'mipsel-linux-musleabi';   Cpu = '-mcpu=mips32r2+soft_float' }
)

foreach ($t in $targets) {
    $hOut = Join-Path $buildDir ("materialhost-" + $t.Name)
    $cOut = Join-Path $buildDir ("materialclient-" + $t.Name)
    $extra = @()
    if ($t.Cpu -ne '') { $extra += $t.Cpu }

    & $zig cc -target $t.Zig @extra -O3 -static -s $hostC -o $hOut -lpthread -lm
    if ($LASTEXITCODE -ne 0) { throw "Failed to build materialhost-$($t.Name)" }

    & $zig cc -target $t.Zig @extra -O3 -static -s $clientC -o $cOut -lpthread -lm
    if ($LASTEXITCODE -ne 0) { throw "Failed to build materialclient-$($t.Name)" }

    Write-Host ("Built {0,-8}: host {1:N1} KB | client {2:N1} KB" -f $t.Name, ((Get-Item $hOut).Length/1KB), ((Get-Item $cOut).Length/1KB))
}

Write-Host ("Built Windows CLI: host {0:N1} KB | client {1:N1} KB" -f ((Get-Item (Join-Path $winDist 'materialhost-cli.exe')).Length/1KB), ((Get-Item (Join-Path $winDist 'materialclient-cli.exe')).Length/1KB))
