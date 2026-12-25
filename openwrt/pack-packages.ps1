# Builds universal OpenWrt CLI-only .ipk (opkg) and .apk (OpenWrt 25.12 apk-tools) packages
# Produces 4 universal packages (ARM64/ARM/MIPSEL/x86_64):
#   - materialhost_1.0.0-1_all.ipk    & materialhost-1.0.0-r1.apk
#   - materialclient_1.0.0-1_all.ipk  & materialclient-1.0.0-r1.apk
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$owrtSrc = $PSScriptRoot
$binDir = Join-Path $root 'core\build'
$distDir = Join-Path $root 'dist\openwrt'

if (!(Test-Path $binDir))  { throw "Build binaries first with core/build-all.ps1" }
if (!(Test-Path $distDir)) { New-Item -ItemType Directory -Path $distDir -Force | Out-Null }

$packerCs = @'
using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;

public class MN_TarEntry
{
    public string Path;
    public byte[] Data;
    public int Mode;
    public bool IsDir;
}

public static class MN_OpenWrtPacker
{
    private static void WriteTarHeader(MemoryStream ms, string name, int mode, long size, long mtime, byte typeFlag)
    {
        byte[] hdr = new byte[512];
        WriteAscii(hdr, 0, 100, name);
        WriteOctal(hdr, 100, 8, mode);
        WriteOctal(hdr, 108, 8, 0);
        WriteOctal(hdr, 116, 8, 0);
        WriteOctal(hdr, 124, 12, size);
        WriteOctal(hdr, 136, 12, mtime);
        for (int i = 148; i < 156; i++) hdr[i] = (byte)' ';
        hdr[156] = typeFlag;
        WriteAscii(hdr, 257, 6, "ustar");
        hdr[262] = 0; hdr[263] = (byte)'0'; hdr[264] = (byte)'0';
        WriteAscii(hdr, 265, 32, "root");
        WriteAscii(hdr, 297, 32, "root");

        int chksum = 0;
        for (int i = 0; i < 512; i++) chksum += hdr[i];
        string chk = Convert.ToString(chksum, 8).PadLeft(6, '0');
        for (int i = 0; i < 6; i++) hdr[148 + i] = (byte)chk[i];
        hdr[154] = 0; hdr[155] = (byte)' ';
        ms.Write(hdr, 0, 512);
    }

    private static void WriteTarData(MemoryStream ms, byte[] data)
    {
        if (data.Length > 0)
        {
            ms.Write(data, 0, data.Length);
            int pad = (512 - (data.Length % 512)) % 512;
            if (pad > 0) ms.Write(new byte[pad], 0, pad);
        }
    }

    public static string Sha1Hex(byte[] data)
    {
        using (var sha = SHA1.Create())
        {
            byte[] hash = sha.ComputeHash(data);
            var sb = new StringBuilder(hash.Length * 2);
            foreach (byte b in hash) sb.AppendFormat("{0:x2}", b);
            return sb.ToString();
        }
    }

    public static byte[] MakeTar(List<MN_TarEntry> entries, bool cutTrailer, bool withApkSha1Pax)
    {
        long unixNow = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalSeconds;
        using (var ms = new MemoryStream())
        {
            foreach (var e in entries)
            {
                if (withApkSha1Pax && !e.IsDir)
                {
                    string sha1 = Sha1Hex(e.Data);
                    string rec = " APK-TOOLS.checksum.SHA1=" + sha1 + "\n";
                    string paxLine = (rec.Length + 2).ToString() + rec;
                    byte[] paxBytes = Encoding.ASCII.GetBytes(paxLine);
                    string paxName = "PaxHeaders.0/" + e.Path;
                    if (paxName.Length > 98) paxName = paxName.Substring(0, 98);
                    WriteTarHeader(ms, paxName, 0x1A4, paxBytes.Length, unixNow, (byte)'x');
                    WriteTarData(ms, paxBytes);
                }

                WriteTarHeader(ms, e.Path, e.Mode, e.IsDir ? 0 : e.Data.Length, unixNow, e.IsDir ? (byte)'5' : (byte)'0');
                if (!e.IsDir) WriteTarData(ms, e.Data);
            }
            if (!cutTrailer) ms.Write(new byte[1024], 0, 1024);
            return ms.ToArray();
        }
    }

    public static byte[] GzipBytes(byte[] raw)
    {
        using (var ms = new MemoryStream())
        {
            using (var gz = new GZipStream(ms, CompressionLevel.Optimal, true))
            {
                gz.Write(raw, 0, raw.Length);
            }
            return ms.ToArray();
        }
    }

    public static string Sha256Hex(byte[] data)
    {
        using (var sha = SHA256.Create())
        {
            byte[] hash = sha.ComputeHash(data);
            var sb = new StringBuilder(hash.Length * 2);
            foreach (byte b in hash) sb.AppendFormat("{0:x2}", b);
            return sb.ToString();
        }
    }

    public static List<MN_TarEntry> WithParentDirs(List<MN_TarEntry> items, bool dotSlashPrefix)
    {
        var result = new List<MN_TarEntry>();
        var dirs = new HashSet<string>();
        foreach (var item in items)
        {
            string work = item.Path;
            if (dotSlashPrefix && work.StartsWith("./")) work = work.Substring(2);
            string[] parts = work.Split('/');
            string cur = dotSlashPrefix ? "." : "";
            for (int i = 0; i < parts.Length - 1; i++)
            {
                if (string.IsNullOrEmpty(parts[i])) continue;
                cur = string.IsNullOrEmpty(cur) ? parts[i] : (cur + "/" + parts[i]);
                string dirPath = cur + "/";
                if (dirs.Add(dirPath))
                {
                    result.Add(new MN_TarEntry { Path = dirPath, Data = new byte[0], Mode = 0x1ED, IsDir = true });
                }
            }
            result.Add(item);
        }
        return result;
    }

    public static void WriteIpk(string outPath, List<MN_TarEntry> controlItems, List<MN_TarEntry> dataItems)
    {
        byte[] debianBinary = Encoding.ASCII.GetBytes("2.0\n");
        byte[] controlTarGz = GzipBytes(MakeTar(controlItems, false, false));
        byte[] dataTarGz = GzipBytes(MakeTar(WithParentDirs(dataItems, true), false, false));

        var outer = new List<MN_TarEntry>
        {
            new MN_TarEntry { Path = "./debian-binary", Data = debianBinary, Mode = 0x1A4, IsDir = false },
            new MN_TarEntry { Path = "./control.tar.gz", Data = controlTarGz, Mode = 0x1A4, IsDir = false },
            new MN_TarEntry { Path = "./data.tar.gz", Data = dataTarGz, Mode = 0x1A4, IsDir = false }
        };
        File.WriteAllBytes(outPath, GzipBytes(MakeTar(outer, false, false)));
    }

    public static void WriteApk(string outPath, string pkgName, string pkgVer, string pkgDesc,
                                List<MN_TarEntry> dataItems, byte[] postInstall, byte[] preDeinstall)
    {
        byte[] dataTarGz = GzipBytes(MakeTar(WithParentDirs(dataItems, false), false, true));
        string dataHash = Sha256Hex(dataTarGz);
        long installedSize = 0;
        foreach (var it in dataItems) if (!it.IsDir) installedSize += it.Data.Length;
        long buildDate = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalSeconds;

        var pkgInfo = new StringBuilder();
        pkgInfo.AppendLine("# Generated by MaterialSpeed Multi-NIC Packager");
        pkgInfo.AppendLine("pkgname = " + pkgName);
        pkgInfo.AppendLine("pkgver = " + pkgVer);
        pkgInfo.AppendLine("pkgdesc = " + pkgDesc);
        pkgInfo.AppendLine("url = https://github.com/mewmrow/MaterialSpeed");
        pkgInfo.AppendLine("builddate = " + buildDate);
        pkgInfo.AppendLine("packager = MaterialSpeed");
        pkgInfo.AppendLine("size = " + installedSize);
        pkgInfo.AppendLine("arch = noarch");
        pkgInfo.AppendLine("origin = " + pkgName);
        pkgInfo.AppendLine("license = MIT");
        pkgInfo.AppendLine("datahash = " + dataHash);

        var ctrl = new List<MN_TarEntry>
        {
            new MN_TarEntry { Path = ".PKGINFO", Data = Encoding.UTF8.GetBytes(pkgInfo.ToString().Replace("\r\n", "\n")), Mode = 0x1A4, IsDir = false }
        };
        if (postInstall != null) ctrl.Add(new MN_TarEntry { Path = ".post-install", Data = postInstall, Mode = 0x1ED, IsDir = false });
        if (preDeinstall != null) ctrl.Add(new MN_TarEntry { Path = ".pre-deinstall", Data = preDeinstall, Mode = 0x1ED, IsDir = false });

        byte[] controlTarGz = GzipBytes(MakeTar(ctrl, true, false));
        using (var fs = File.Create(outPath))
        {
            fs.Write(controlTarGz, 0, controlTarGz.Length);
            fs.Write(dataTarGz, 0, dataTarGz.Length);
        }
    }

    private static void WriteAscii(byte[] buf, int off, int len, string s)
    {
        byte[] b = Encoding.UTF8.GetBytes(s);
        Buffer.BlockCopy(b, 0, buf, off, Math.Min(b.Length, len - 1));
    }

    private static void WriteOctal(byte[] buf, int off, int len, long val)
    {
        string s = Convert.ToString(val, 8).PadLeft(len - 1, '0');
        if (s.Length > len - 1) s = s.Substring(s.Length - (len - 1));
        for (int i = 0; i < len - 1; i++) buf[off + i] = (byte)s[i];
        buf[off + len - 1] = 0;
    }
}
'@

if (-not ('MN_OpenWrtPacker' -as [type])) {
    Add-Type -TypeDefinition $packerCs
}

function Read-LFBytes([string]$path) {
    $txt = [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8).Replace("`r`n", "`n")
    return (New-Object System.Text.UTF8Encoding($false)).GetBytes($txt)
}
function New-Entry([string]$p, [byte[]]$data, [int]$mode) {
    $it = New-Object MN_TarEntry; $it.Path = $p; $it.Data = $data; $it.Mode = $mode; $it.IsDir = $false; return $it
}
function Text-LF([string]$s) {
    return (New-Object System.Text.UTF8Encoding($false)).GetBytes($s.Replace("`r`n", "`n"))
}

# ================= PACKAGE 1: materialhost (CLI daemon + procd init) =================
$hA64  = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialhost-aarch64'))
$hArm  = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialhost-arm'))
$hMips = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialhost-mipsel'))
$hX64  = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialhost-x86_64'))
$hCfg  = Read-LFBytes (Join-Path $owrtSrc 'materialhost\files\materialhost.config')
$hInit = Read-LFBytes (Join-Path $owrtSrc 'materialhost\files\materialhost.init')

$hPost = Text-LF @'
#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
ARCH="$(uname -m)"
case "$ARCH" in
    aarch64|arm64) SRC="/usr/lib/materialhost/materialhost-aarch64" ;;
    armv7*|arm*)   SRC="/usr/lib/materialhost/materialhost-arm" ;;
    mipsel|mips*)  SRC="/usr/lib/materialhost/materialhost-mipsel" ;;
    x86_64|amd64)  SRC="/usr/lib/materialhost/materialhost-x86_64" ;;
    *) echo "MaterialHost: unsupported arch $ARCH" >&2; exit 1 ;;
esac
cp -f "$SRC" /usr/bin/materialhost
chmod 0755 /usr/bin/materialhost
rm -rf /usr/lib/materialhost
/etc/init.d/materialhost enable
/etc/init.d/materialhost restart
exit 0
'@

$hPreRm = Text-LF @'
#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
/etc/init.d/materialhost stop 2>/dev/null || true
/etc/init.d/materialhost disable 2>/dev/null || true
rm -f /usr/bin/materialhost
exit 0
'@

$hDataIpk = New-Object 'System.Collections.Generic.List[MN_TarEntry]'
$hDataIpk.Add((New-Entry './etc/config/materialhost' $hCfg 0x1A4))
$hDataIpk.Add((New-Entry './etc/init.d/materialhost' $hInit 0x1ED))
$hDataIpk.Add((New-Entry './usr/lib/materialhost/materialhost-aarch64' $hA64 0x1ED))
$hDataIpk.Add((New-Entry './usr/lib/materialhost/materialhost-arm'     $hArm 0x1ED))
$hDataIpk.Add((New-Entry './usr/lib/materialhost/materialhost-mipsel'  $hMips 0x1ED))
$hDataIpk.Add((New-Entry './usr/lib/materialhost/materialhost-x86_64'  $hX64 0x1ED))

$hCtrlIpk = New-Object 'System.Collections.Generic.List[MN_TarEntry]'
$hCtrlIpk.Add((New-Entry './control' (Text-LF @"
Package: materialhost
Version: 1.0.0-1
Architecture: all
Maintainer: MaterialSpeed
Section: net
Priority: optional
Description: Pure-C multi-NIC binary speedtest host (CLI/TUI daemon, universal multi-arch).
"@) 0x1A4))
$hCtrlIpk.Add((New-Entry './conffiles' (Text-LF "/etc/config/materialhost`n") 0x1A4))
$hCtrlIpk.Add((New-Entry './postinst'  $hPost  0x1ED))
$hCtrlIpk.Add((New-Entry './prerm'     $hPreRm 0x1ED))

$hIpkOut = Join-Path $distDir 'materialhost_1.0.0-1_all.ipk'
[MN_OpenWrtPacker]::WriteIpk($hIpkOut, $hCtrlIpk, $hDataIpk)

$hDataApk = New-Object 'System.Collections.Generic.List[MN_TarEntry]'
$hDataApk.Add((New-Entry 'etc/config/materialhost' $hCfg 0x1A4))
$hDataApk.Add((New-Entry 'etc/init.d/materialhost' $hInit 0x1ED))
$hDataApk.Add((New-Entry 'usr/lib/materialhost/materialhost-aarch64' $hA64 0x1ED))
$hDataApk.Add((New-Entry 'usr/lib/materialhost/materialhost-arm'     $hArm 0x1ED))
$hDataApk.Add((New-Entry 'usr/lib/materialhost/materialhost-mipsel'  $hMips 0x1ED))
$hDataApk.Add((New-Entry 'usr/lib/materialhost/materialhost-x86_64'  $hX64 0x1ED))

$hApkOut = Join-Path $distDir 'materialhost-1.0.0-r1.apk'
[MN_OpenWrtPacker]::WriteApk($hApkOut, 'materialhost', '1.0.0-r1',
    'MaterialHost multi-NIC speedtest server (CLI/TUI, universal multi-arch)',
    $hDataApk, $hPost, $hPreRm)

# ================= PACKAGE 2: materialclient (CLI multi-NIC client) =================
$cA64  = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialclient-aarch64'))
$cArm  = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialclient-arm'))
$cMips = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialclient-mipsel'))
$cX64  = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialclient-x86_64'))

$cPost = Text-LF @'
#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
ARCH="$(uname -m)"
case "$ARCH" in
    aarch64|arm64) SRC="/usr/lib/materialclient/materialclient-aarch64" ;;
    armv7*|arm*)   SRC="/usr/lib/materialclient/materialclient-arm" ;;
    mipsel|mips*)  SRC="/usr/lib/materialclient/materialclient-mipsel" ;;
    x86_64|amd64)  SRC="/usr/lib/materialclient/materialclient-x86_64" ;;
    *) echo "MaterialClient: unsupported arch $ARCH" >&2; exit 1 ;;
esac
cp -f "$SRC" /usr/bin/materialclient
chmod 0755 /usr/bin/materialclient
rm -rf /usr/lib/materialclient
exit 0
'@

$cPreRm = Text-LF @'
#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
rm -f /usr/bin/materialclient
exit 0
'@

$cDataIpk = New-Object 'System.Collections.Generic.List[MN_TarEntry]'
$cDataIpk.Add((New-Entry './usr/lib/materialclient/materialclient-aarch64' $cA64 0x1ED))
$cDataIpk.Add((New-Entry './usr/lib/materialclient/materialclient-arm'     $cArm 0x1ED))
$cDataIpk.Add((New-Entry './usr/lib/materialclient/materialclient-mipsel'  $cMips 0x1ED))
$cDataIpk.Add((New-Entry './usr/lib/materialclient/materialclient-x86_64'  $cX64 0x1ED))

$cCtrlIpk = New-Object 'System.Collections.Generic.List[MN_TarEntry]'
$cCtrlIpk.Add((New-Entry './control' (Text-LF @"
Package: materialclient
Version: 1.0.0-1
Architecture: all
Maintainer: MaterialSpeed
Section: net
Priority: optional
Description: Pure-C multi-NIC aggregated speedtest client (CLI, universal multi-arch).
"@) 0x1A4))
$cCtrlIpk.Add((New-Entry './postinst' $cPost  0x1ED))
$cCtrlIpk.Add((New-Entry './prerm'    $cPreRm 0x1ED))

$cIpkOut = Join-Path $distDir 'materialclient_1.0.0-1_all.ipk'
[MN_OpenWrtPacker]::WriteIpk($cIpkOut, $cCtrlIpk, $cDataIpk)

$cDataApk = New-Object 'System.Collections.Generic.List[MN_TarEntry]'
$cDataApk.Add((New-Entry 'usr/lib/materialclient/materialclient-aarch64' $cA64 0x1ED))
$cDataApk.Add((New-Entry 'usr/lib/materialclient/materialclient-arm'     $cArm 0x1ED))
$cDataApk.Add((New-Entry 'usr/lib/materialclient/materialclient-mipsel'  $cMips 0x1ED))
$cDataApk.Add((New-Entry 'usr/lib/materialclient/materialclient-x86_64'  $cX64 0x1ED))

$cApkOut = Join-Path $distDir 'materialclient-1.0.0-r1.apk'
[MN_OpenWrtPacker]::WriteApk($cApkOut, 'materialclient', '1.0.0-r1',
    'MaterialClient multi-NIC speedtest client (CLI, universal multi-arch)',
    $cDataApk, $cPost, $cPreRm)

foreach ($f in @($hIpkOut, $hApkOut, $cIpkOut, $cApkOut)) {
    $info = Get-Item $f
    Write-Host ("Built {0} ({1:N1} KB)" -f $info.Name, ($info.Length / 1KB))
}
