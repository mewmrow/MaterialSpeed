# Cross-compiles MaterialSpeed pure-C core with Zig into core/build/
# and produces clean universal OpenWrt (.apk + .ipk) & Windows CLI deliverables in dist/.
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$coreDir = $PSScriptRoot
$binDir = Join-Path $coreDir 'build'
$distDir = Join-Path $root 'dist'
$owrtDist = Join-Path $distDir 'openwrt'
$linuxDist = Join-Path $distDir 'linux'
$winDist = Join-Path $distDir 'windows'

foreach ($d in @($binDir, $owrtDist, $linuxDist, $winDist)) {
    if (!(Test-Path $d)) { New-Item -ItemType Directory -Path $d -Force | Out-Null }
}

$zigCmd = Get-Command zig -ErrorAction SilentlyContinue
if ($zigCmd) {
    $zig = $zigCmd.Source
} else {
    $candidates = @(@(
        (Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Links\zig.exe'),
        (Get-ChildItem (Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Packages') -Filter 'zig.exe' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName)
    ) | Where-Object { $_ -and (Test-Path $_) })
    if ($candidates.Count -eq 0) { throw "zig.exe not found." }
    $zig = $candidates[0]
}

Write-Host "Using Zig: $zig ($(& $zig version))"
& (Join-Path $coreDir 'embed_web.ps1')

$src = Join-Path $coreDir 'materialspeed.c'

function Build-Target([string]$target, [string]$outFile, [string[]]$extraFlags) {
    Write-Host "Building $(Split-Path -Leaf $outFile) ($target)..."
    $flags = @('cc', '-target', $target, '-std=c11', '-O2', '-s', '-I', $coreDir, $src, '-o', $outFile) + $extraFlags
    & $zig @flags
    if ($LASTEXITCODE -ne 0) { throw "Build failed for $target" }
    Write-Host ("  -> OK ({0:N1} KB)" -f ((Get-Item $outFile).Length / 1KB))
}

# Build per-arch static musl binaries for OpenWrt (zero libc mismatch)
Build-Target 'aarch64-linux-musl'    (Join-Path $binDir 'materialspeed-aarch64_cortex-a53') @('-DMS_PLATFORM_OPENWRT', '-DMS_NO_TLS', '-static', '-lpthread')
Build-Target 'arm-linux-musleabihf'  (Join-Path $binDir 'materialspeed-arm_cortex-a7')      @('-DMS_PLATFORM_OPENWRT', '-DMS_NO_TLS', '-static', '-lpthread')
Build-Target 'mipsel-linux-musleabi' (Join-Path $binDir 'materialspeed-mipsel_24kc')        @('-DMS_PLATFORM_OPENWRT', '-DMS_NO_TLS', '-static', '-lpthread')
Build-Target 'x86_64-linux-musl'     (Join-Path $binDir 'materialspeed-x86_64')             @('-DMS_PLATFORM_OPENWRT', '-DMS_NO_TLS', '-static', '-lpthread')

# Build Linux binaries with runtime OpenSSL dlopen TLS support (--cert / --key)
Build-Target 'x86_64-linux-gnu.2.17'     (Join-Path $binDir 'materialspeed-linux-x86_64')  @('-ldl', '-lpthread')
Build-Target 'aarch64-linux-gnu.2.17'    (Join-Path $binDir 'materialspeed-linux-aarch64') @('-ldl', '-lpthread')
Build-Target 'arm-linux-gnueabihf.2.17'  (Join-Path $binDir 'materialspeed-linux-arm')     @('-ldl', '-lpthread')

# Windows CLI / TUI
Build-Target 'x86_64-windows-gnu'    (Join-Path $winDist 'materialspeed-cli.exe')           @('-DMS_NO_TLS', '-lws2_32')

# Clean old raw binaries from dist/openwrt/ & dist/linux/ so only clean universal packages remain
Get-ChildItem $owrtDist  -File -ErrorAction SilentlyContinue | Remove-Item -Force
Get-ChildItem $linuxDist -File -ErrorAction SilentlyContinue | Remove-Item -Force

# Pack universal OpenWrt (.apk + .ipk) and universal Linux CLI/TUI executable
& (Join-Path $root 'openwrt\pack-packages.ps1')
& (Join-Path $root 'linux\pack-universal.ps1')
