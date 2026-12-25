# Packs x86_64 + aarch64 + armv7 static musl Linux binaries into TWO universal executables:
#   - dist/linux/materialhost-linux   (CLI/TUI)
#   - dist/linux/materialclient-linux (CLI/TUI)
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$binDir = Join-Path $root 'core\build'
$linuxDist = Join-Path $root 'dist\linux'

if (!(Test-Path $linuxDist)) { New-Item -ItemType Directory -Path $linuxDist -Force | Out-Null }

$tarHelperCs = @'
using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Text;

public static class MultiNicLinuxPacker
{
    public static byte[] BuildTarGz(Dictionary<string, byte[]> files)
    {
        long now = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalSeconds;
        using (var tarMs = new MemoryStream())
        {
            foreach (var kv in files)
            {
                byte[] hdr = new byte[512];
                WriteAscii(hdr, 0, 100, kv.Key);
                WriteOctal(hdr, 100, 8, 0x1ED);
                WriteOctal(hdr, 108, 8, 0);
                WriteOctal(hdr, 116, 8, 0);
                WriteOctal(hdr, 124, 12, kv.Value.Length);
                WriteOctal(hdr, 136, 12, now);
                for (int i = 148; i < 156; i++) hdr[i] = (byte)' ';
                hdr[156] = (byte)'0';
                WriteAscii(hdr, 257, 6, "ustar");
                hdr[262] = 0; hdr[263] = (byte)'0'; hdr[264] = (byte)'0';
                WriteAscii(hdr, 265, 32, "root");
                WriteAscii(hdr, 297, 32, "root");

                int sum = 0;
                for (int i = 0; i < 512; i++) sum += hdr[i];
                string chk = Convert.ToString(sum, 8).PadLeft(6, '0');
                for (int i = 0; i < 6; i++) hdr[148 + i] = (byte)chk[i];
                hdr[154] = 0; hdr[155] = (byte)' ';

                tarMs.Write(hdr, 0, 512);
                tarMs.Write(kv.Value, 0, kv.Value.Length);
                int pad = (512 - (kv.Value.Length % 512)) % 512;
                if (pad > 0) tarMs.Write(new byte[pad], 0, pad);
            }
            tarMs.Write(new byte[1024], 0, 1024);

            byte[] rawTar = tarMs.ToArray();
            using (var gzMs = new MemoryStream())
            {
                using (var gz = new GZipStream(gzMs, CompressionLevel.Optimal, true))
                {
                    gz.Write(rawTar, 0, rawTar.Length);
                }
                return gzMs.ToArray();
            }
        }
    }

    private static void WriteAscii(byte[] b, int off, int len, string s)
    {
        byte[] src = Encoding.ASCII.GetBytes(s);
        Buffer.BlockCopy(src, 0, b, off, Math.Min(src.Length, len - 1));
    }

    private static void WriteOctal(byte[] b, int off, int len, long val)
    {
        string s = Convert.ToString(val, 8).PadLeft(len - 1, '0');
        if (s.Length > len - 1) s = s.Substring(s.Length - (len - 1));
        for (int i = 0; i < len - 1; i++) b[off + i] = (byte)s[i];
        b[off + len - 1] = 0;
    }
}
'@

if (-not ('MultiNicLinuxPacker' -as [type])) {
    Add-Type -TypeDefinition $tarHelperCs
}

function Pack-Universal([string]$prefix, [string]$title) {
    $files = New-Object 'System.Collections.Generic.Dictionary[string,byte[]]'
    $files['x86_64']  = [System.IO.File]::ReadAllBytes((Join-Path $binDir "$prefix-x86_64"))
    $files['aarch64'] = [System.IO.File]::ReadAllBytes((Join-Path $binDir "$prefix-aarch64"))
    $files['arm']     = [System.IO.File]::ReadAllBytes((Join-Path $binDir "$prefix-arm"))

    $payload = [MultiNicLinuxPacker]::BuildTarGz($files)

    $stub = @"
#!/bin/sh
# $title Universal Linux CLI/TUI (x86_64 / aarch64 / armv7)
# Usage:
#   chmod +x $prefix-linux
#   ./$prefix-linux
#   sudo ./$prefix-linux --install [/usr/local/bin/$prefix]
set -e

ARCH="`$(uname -m)"
case "`$ARCH" in
    x86_64|amd64)       BIN="x86_64"  ;;
    aarch64|arm64)      BIN="aarch64" ;;
    armv7*|armv6*|arm*) BIN="arm"     ;;
    *) echo "${title}: unsupported architecture '`$ARCH'" >&2; exit 1 ;;
esac

PAYLOAD_LINE="`$(LC_ALL=C awk '/^__MN_PAYLOAD__`$/ { print NR + 1; exit 0; }' "`$0")"
CACHE_DIR="`${XDG_CACHE_HOME:-/tmp}/$prefix-1.0.0"
CACHED_BIN="`$CACHE_DIR/$prefix-`$BIN"

extract_bin() {
    mkdir -p "`$1"
    tail -n +"`$PAYLOAD_LINE" "`$0" | tar -xzf - -C "`$1" "`$BIN"
    chmod 0755 "`$1/`$BIN"
}

if [ "`$1" = "--install" ]; then
    TARGET="`${2:-/usr/local/bin/$prefix}"
    TMPD="`$(mktemp -d)"
    trap 'rm -rf "`$TMPD"' EXIT
    extract_bin "`$TMPD"
    mkdir -p "`$(dirname "`$TARGET")"
    mv -f "`$TMPD/`$BIN" "`$TARGET"
    chmod 0755 "`$TARGET"
    echo "Installed $title (`$ARCH) -> `$TARGET"
    exit 0
fi

if [ ! -x "`$CACHED_BIN" ]; then
    TMPD="`$(mktemp -d)"
    extract_bin "`$TMPD"
    mkdir -p "`$CACHE_DIR"
    mv -f "`$TMPD/`$BIN" "`$CACHED_BIN"
    rm -rf "`$TMPD"
fi

exec "`$CACHED_BIN" "`$@"
__MN_PAYLOAD__
"@

    $stubBytes = (New-Object System.Text.UTF8Encoding($false)).GetBytes($stub.Replace("`r`n", "`n") + "`n")
    $outFile = Join-Path $linuxDist "$prefix-linux"

    $fs = [System.IO.File]::Create($outFile)
    $fs.Write($stubBytes, 0, $stubBytes.Length)
    $fs.Write($payload, 0, $payload.Length)
    $fs.Close()

    $info = Get-Item $outFile
    Write-Host ("Built {0} ({1:N1} KB)" -f $info.Name, ($info.Length / 1KB))
}

Pack-Universal 'materialhost' 'MaterialHost'
Pack-Universal 'materialclient' 'MaterialClient'
