# Builds universal OpenWrt .ipk (opkg) and .apk (apk-tools v2/v3 with SHA-256 datahash)
# Produces 4 universal packages:
#   - materialspeed_1.0.4-1_all.ipk           (CLI/TUI daemon, universal ARM64/ARM/MIPSEL/x86_64)
#   - luci-app-materialspeed_1.0.4-1_all.ipk  (LuCI Services -> MaterialSpeed, all)
#   - materialspeed-1.0.4-r1.apk              (CLI/TUI daemon, noarch universal for OpenWrt 25.12)
#   - luci-app-materialspeed-1.0.4-r1.apk     (LuCI Services -> MaterialSpeed, noarch for OpenWrt 25.12)
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$owrtSrc = $PSScriptRoot
$binDir = Join-Path $root 'core\build'
$distDir = Join-Path $root 'dist\openwrt'

if (!(Test-Path $binDir)) { throw "Build binaries first with core/build-all.ps1" }
if (!(Test-Path $distDir)) { New-Item -ItemType Directory -Path $distDir -Force | Out-Null }

$packerCs = @'
using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;

public class TarEntryItem
{
    public string Path;
    public byte[] Data;
    public int Mode;
    public bool IsDir;
}

public static class OpenWrtPacker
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
        hdr[262] = 0;
        hdr[263] = (byte)'0';
        hdr[264] = (byte)'0';
        WriteAscii(hdr, 265, 32, "root");
        WriteAscii(hdr, 297, 32, "root");

        int chksum = 0;
        for (int i = 0; i < 512; i++) chksum += hdr[i];
        string chk = Convert.ToString(chksum, 8).PadLeft(6, '0');
        for (int i = 0; i < 6; i++) hdr[148 + i] = (byte)chk[i];
        hdr[154] = 0;
        hdr[155] = (byte)' ';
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

    public static byte[] MakeTar(List<TarEntryItem> entries, bool cutTrailer, bool withApkSha1Pax)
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
                    // PAX length includes the length digits themselves (always 68 bytes for 40-char SHA1)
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
            if (!cutTrailer)
            {
                ms.Write(new byte[1024], 0, 1024);
            }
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

    public static List<TarEntryItem> WithParentDirs(List<TarEntryItem> items, bool dotSlashPrefix)
    {
        var result = new List<TarEntryItem>();
        var dirs = new HashSet<string>();
        foreach (var item in items)
        {
            string p = item.Path;
            string work = p;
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
                    result.Add(new TarEntryItem { Path = dirPath, Data = new byte[0], Mode = 0x1ED /*0755*/, IsDir = true });
                }
            }
            result.Add(item);
        }
        return result;
    }

    public static void WriteIpk(string outPath, List<TarEntryItem> controlItems, List<TarEntryItem> dataItems)
    {
        byte[] debianBinary = Encoding.ASCII.GetBytes("2.0\n");
        byte[] controlTarGz = GzipBytes(MakeTar(controlItems, false, false));
        byte[] dataTarGz = GzipBytes(MakeTar(WithParentDirs(dataItems, true), false, false));

        var outer = new List<TarEntryItem>
        {
            new TarEntryItem { Path = "./debian-binary", Data = debianBinary, Mode = 0x1A4 /*0644*/, IsDir = false },
            new TarEntryItem { Path = "./control.tar.gz", Data = controlTarGz, Mode = 0x1A4, IsDir = false },
            new TarEntryItem { Path = "./data.tar.gz", Data = dataTarGz, Mode = 0x1A4, IsDir = false }
        };
        byte[] ipkBytes = GzipBytes(MakeTar(outer, false, false));
        File.WriteAllBytes(outPath, ipkBytes);
    }

    public static void WriteApk(string outPath, string pkgName, string pkgVer, string pkgDesc, string dependsLine,
                                List<TarEntryItem> dataItems, byte[] postInstall, byte[] preDeinstall)
    {
        byte[] dataTarGz = GzipBytes(MakeTar(WithParentDirs(dataItems, false), false, true));
        string dataHash = Sha256Hex(dataTarGz);
        long installedSize = 0;
        foreach (var it in dataItems) if (!it.IsDir) installedSize += it.Data.Length;
        long buildDate = (long)(DateTime.UtcNow - new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc)).TotalSeconds;

        var pkgInfo = new StringBuilder();
        pkgInfo.AppendLine("# Generated by MaterialSpeed Packager");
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
        if (!string.IsNullOrEmpty(dependsLine))
        {
            foreach (string dep in dependsLine.Split(' '))
            {
                if (!string.IsNullOrWhiteSpace(dep)) pkgInfo.AppendLine("depend = " + dep.Trim());
            }
        }
        pkgInfo.AppendLine("datahash = " + dataHash);

        var ctrl = new List<TarEntryItem>
        {
            new TarEntryItem { Path = ".PKGINFO", Data = Encoding.UTF8.GetBytes(pkgInfo.ToString().Replace("\r\n", "\n")), Mode = 0x1A4, IsDir = false }
        };
        if (postInstall != null)
            ctrl.Add(new TarEntryItem { Path = ".post-install", Data = postInstall, Mode = 0x1ED /*0755*/, IsDir = false });
        if (preDeinstall != null)
            ctrl.Add(new TarEntryItem { Path = ".pre-deinstall", Data = preDeinstall, Mode = 0x1ED /*0755*/, IsDir = false });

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
        int n = Math.Min(b.Length, len - 1);
        Buffer.BlockCopy(b, 0, buf, off, n);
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

if (-not ('OpenWrtPacker' -as [type])) {
    Add-Type -TypeDefinition $packerCs
}

function Read-LFBytes([string]$path) {
    $txt = [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8).Replace("`r`n", "`n")
    return (New-Object System.Text.UTF8Encoding($false)).GetBytes($txt)
}

function New-ItemEntry([string]$p, [byte[]]$data, [int]$mode, [bool]$isDir = $false) {
    $it = New-Object TarEntryItem
    $it.Path = $p
    $it.Data = $data
    $it.Mode = $mode
    $it.IsDir = $isDir
    return $it
}

function Text-LF([string]$s) {
    return (New-Object System.Text.UTF8Encoding($false)).GetBytes($s.Replace("`r`n", "`n"))
}

# ==============================================================================
# PACKAGE 1: materialspeed (Universal CLI / TUI Daemon — ARM64/ARM/MIPSEL/x86_64)
# ==============================================================================
$binA64  = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialspeed-aarch64_cortex-a53'))
$binArm  = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialspeed-arm_cortex-a7'))
$binMips = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialspeed-mipsel_24kc'))
$binX64  = [System.IO.File]::ReadAllBytes((Join-Path $binDir 'materialspeed-x86_64'))
$cfgBytes  = Read-LFBytes (Join-Path $owrtSrc 'materialspeed\files\materialspeed.config')
$initBytes = Read-LFBytes (Join-Path $owrtSrc 'materialspeed\files\materialspeed.init')

$daemonPostInst = Text-LF @'
#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
ARCH="$(uname -m)"
case "$ARCH" in
    aarch64|arm64) SRC="/usr/lib/materialspeed/materialspeed-aarch64" ;;
    armv7*|arm*)   SRC="/usr/lib/materialspeed/materialspeed-arm" ;;
    mipsel|mips*)  SRC="/usr/lib/materialspeed/materialspeed-mipsel" ;;
    x86_64|amd64)  SRC="/usr/lib/materialspeed/materialspeed-x86_64" ;;
    *) echo "MaterialSpeed: unsupported arch $ARCH" >&2; exit 1 ;;
esac
cp -f "$SRC" /usr/bin/materialspeed
chmod 0755 /usr/bin/materialspeed
rm -rf /usr/lib/materialspeed
/etc/init.d/materialspeed enable
/etc/init.d/materialspeed restart
exit 0
'@

$daemonPreRm = Text-LF @'
#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
/etc/init.d/materialspeed stop 2>/dev/null || true
/etc/init.d/materialspeed disable 2>/dev/null || true
rm -f /usr/bin/materialspeed
exit 0
'@

# Data items for .ipk (with ./ prefix)
$daemonDataIpk = New-Object 'System.Collections.Generic.List[TarEntryItem]'
$daemonDataIpk.Add((New-ItemEntry './etc/config/materialspeed' $cfgBytes 0x1A4))
$daemonDataIpk.Add((New-ItemEntry './etc/init.d/materialspeed' $initBytes 0x1ED))
$daemonDataIpk.Add((New-ItemEntry './usr/lib/materialspeed/materialspeed-aarch64' $binA64 0x1ED))
$daemonDataIpk.Add((New-ItemEntry './usr/lib/materialspeed/materialspeed-arm'     $binArm 0x1ED))
$daemonDataIpk.Add((New-ItemEntry './usr/lib/materialspeed/materialspeed-mipsel'  $binMips 0x1ED))
$daemonDataIpk.Add((New-ItemEntry './usr/lib/materialspeed/materialspeed-x86_64'  $binX64 0x1ED))

$daemonCtrlText = @"
Package: materialspeed
Version: 1.0.4-1
Architecture: all
Maintainer: MaterialSpeed
Section: net
Priority: optional
Description: Ultra-compact pure-C local speedtest server (CLI/TUI) with embedded Material 3 Expressive web UI (universal multi-arch).
"@

$daemonCtrlIpk = New-Object 'System.Collections.Generic.List[TarEntryItem]'
$daemonCtrlIpk.Add((New-ItemEntry './control'   (Text-LF $daemonCtrlText) 0x1A4))
$daemonCtrlIpk.Add((New-ItemEntry './conffiles' (Text-LF "/etc/config/materialspeed`n") 0x1A4))
$daemonCtrlIpk.Add((New-ItemEntry './postinst'  $daemonPostInst 0x1ED))
$daemonCtrlIpk.Add((New-ItemEntry './prerm'     $daemonPreRm    0x1ED))

$daemonIpkOut = Join-Path $distDir 'materialspeed_1.0.4-1_all.ipk'
[OpenWrtPacker]::WriteIpk($daemonIpkOut, $daemonCtrlIpk, $daemonDataIpk)

# Data items for .apk (bare paths, no leading ./)
$daemonDataApk = New-Object 'System.Collections.Generic.List[TarEntryItem]'
$daemonDataApk.Add((New-ItemEntry 'etc/config/materialspeed' $cfgBytes 0x1A4))
$daemonDataApk.Add((New-ItemEntry 'etc/init.d/materialspeed' $initBytes 0x1ED))
$daemonDataApk.Add((New-ItemEntry 'usr/lib/materialspeed/materialspeed-aarch64' $binA64 0x1ED))
$daemonDataApk.Add((New-ItemEntry 'usr/lib/materialspeed/materialspeed-arm'     $binArm 0x1ED))
$daemonDataApk.Add((New-ItemEntry 'usr/lib/materialspeed/materialspeed-mipsel'  $binMips 0x1ED))
$daemonDataApk.Add((New-ItemEntry 'usr/lib/materialspeed/materialspeed-x86_64'  $binX64 0x1ED))

$daemonApkOut = Join-Path $distDir 'materialspeed-1.0.4-r1.apk'
[OpenWrtPacker]::WriteApk(
    $daemonApkOut, 'materialspeed', '1.0.4-r1',
    'MaterialSpeed local speedtest server (CLI/TUI, universal multi-arch)',
    '', $daemonDataApk, $daemonPostInst, $daemonPreRm)

# ==============================================================================
# PACKAGE 2: luci-app-materialspeed (Standalone All-in-One: Daemon + LuCI UI!)
# ==============================================================================
$rpcdBytes = Read-LFBytes (Join-Path $owrtSrc 'luci-app-materialspeed\root\usr\libexec\rpcd\luci.materialspeed')
$menuBytes = Read-LFBytes (Join-Path $owrtSrc 'luci-app-materialspeed\root\usr\share\luci\menu.d\luci-app-materialspeed.json')
$aclBytes  = Read-LFBytes (Join-Path $owrtSrc 'luci-app-materialspeed\root\usr\share\rpcd\acl.d\luci-app-materialspeed.json')
$viewBytes = Read-LFBytes (Join-Path $owrtSrc 'luci-app-materialspeed\htdocs\luci-static\resources\view\materialspeed\main.js')

$luciPostInst = Text-LF @'
#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
ARCH="$(uname -m)"
case "$ARCH" in
    aarch64|arm64) SRC="/usr/lib/materialspeed/materialspeed-aarch64" ;;
    armv7*|arm*)   SRC="/usr/lib/materialspeed/materialspeed-arm" ;;
    mipsel|mips*)  SRC="/usr/lib/materialspeed/materialspeed-mipsel" ;;
    x86_64|amd64)  SRC="/usr/lib/materialspeed/materialspeed-x86_64" ;;
    *) echo "MaterialSpeed: unsupported arch $ARCH" >&2; exit 1 ;;
esac
cp -f "$SRC" /usr/bin/materialspeed
chmod 0755 /usr/bin/materialspeed
rm -rf /usr/lib/materialspeed
rm -rf /tmp/luci-indexcache* /tmp/luci-modulecache
/etc/init.d/rpcd restart 2>/dev/null || true
/etc/init.d/materialspeed enable
/etc/init.d/materialspeed stop 2>/dev/null || true
/etc/init.d/materialspeed start
exit 0
'@

$luciPreRm = Text-LF @'
#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
/etc/init.d/materialspeed stop 2>/dev/null || true
/etc/init.d/materialspeed disable 2>/dev/null || true
rm -f /usr/bin/materialspeed
rm -rf /tmp/luci-indexcache* /tmp/luci-modulecache
exit 0
'@

$luciDataIpk = New-Object 'System.Collections.Generic.List[TarEntryItem]'
$luciDataIpk.Add((New-ItemEntry './etc/config/materialspeed' $cfgBytes 0x1A4))
$luciDataIpk.Add((New-ItemEntry './etc/init.d/materialspeed' $initBytes 0x1ED))
$luciDataIpk.Add((New-ItemEntry './usr/lib/materialspeed/materialspeed-aarch64' $binA64 0x1ED))
$luciDataIpk.Add((New-ItemEntry './usr/lib/materialspeed/materialspeed-arm'     $binArm 0x1ED))
$luciDataIpk.Add((New-ItemEntry './usr/lib/materialspeed/materialspeed-mipsel'  $binMips 0x1ED))
$luciDataIpk.Add((New-ItemEntry './usr/lib/materialspeed/materialspeed-x86_64'  $binX64 0x1ED))
$luciDataIpk.Add((New-ItemEntry './usr/libexec/rpcd/luci.materialspeed' $rpcdBytes 0x1ED))
$luciDataIpk.Add((New-ItemEntry './usr/share/luci/menu.d/luci-app-materialspeed.json' $menuBytes 0x1A4))
$luciDataIpk.Add((New-ItemEntry './usr/share/rpcd/acl.d/luci-app-materialspeed.json'  $aclBytes  0x1A4))
$luciDataIpk.Add((New-ItemEntry './www/luci-static/resources/view/materialspeed/main.js' $viewBytes 0x1A4))

$luciCtrlText = @"
Package: luci-app-materialspeed
Version: 1.0.4-1
Architecture: all
Maintainer: MaterialSpeed
Section: luci
Priority: optional
Description: MaterialSpeed server + LuCI panel under Services -> MaterialSpeed (standalone universal multi-arch).
"@

$luciCtrlIpk = New-Object 'System.Collections.Generic.List[TarEntryItem]'
$luciCtrlIpk.Add((New-ItemEntry './control'   (Text-LF $luciCtrlText) 0x1A4))
$luciCtrlIpk.Add((New-ItemEntry './conffiles' (Text-LF "/etc/config/materialspeed`n") 0x1A4))
$luciCtrlIpk.Add((New-ItemEntry './postinst'  $luciPostInst 0x1ED))
$luciCtrlIpk.Add((New-ItemEntry './prerm'     $luciPreRm    0x1ED))

$luciIpkOut = Join-Path $distDir 'luci-app-materialspeed_1.0.4-1_all.ipk'
[OpenWrtPacker]::WriteIpk($luciIpkOut, $luciCtrlIpk, $luciDataIpk)

$luciDataApk = New-Object 'System.Collections.Generic.List[TarEntryItem]'
$luciDataApk.Add((New-ItemEntry 'etc/config/materialspeed' $cfgBytes 0x1A4))
$luciDataApk.Add((New-ItemEntry 'etc/init.d/materialspeed' $initBytes 0x1ED))
$luciDataApk.Add((New-ItemEntry 'usr/lib/materialspeed/materialspeed-aarch64' $binA64 0x1ED))
$luciDataApk.Add((New-ItemEntry 'usr/lib/materialspeed/materialspeed-arm'     $binArm 0x1ED))
$luciDataApk.Add((New-ItemEntry 'usr/lib/materialspeed/materialspeed-mipsel'  $binMips 0x1ED))
$luciDataApk.Add((New-ItemEntry 'usr/lib/materialspeed/materialspeed-x86_64'  $binX64 0x1ED))
$luciDataApk.Add((New-ItemEntry 'usr/libexec/rpcd/luci.materialspeed' $rpcdBytes 0x1ED))
$luciDataApk.Add((New-ItemEntry 'usr/share/luci/menu.d/luci-app-materialspeed.json' $menuBytes 0x1A4))
$luciDataApk.Add((New-ItemEntry 'usr/share/rpcd/acl.d/luci-app-materialspeed.json'  $aclBytes  0x1A4))
$luciDataApk.Add((New-ItemEntry 'www/luci-static/resources/view/materialspeed/main.js' $viewBytes 0x1A4))

$luciApkOut = Join-Path $distDir 'luci-app-materialspeed-1.0.4-r1.apk'
[OpenWrtPacker]::WriteApk(
    $luciApkOut, 'luci-app-materialspeed', '1.0.4-r1',
    'MaterialSpeed server + LuCI panel (Services -> MaterialSpeed, standalone universal)',
    '', $luciDataApk, $luciPostInst, $luciPreRm)

foreach ($f in @($daemonIpkOut, $daemonApkOut, $luciIpkOut, $luciApkOut)) {
    $info = Get-Item $f
    Write-Host ("Built {0} ({1:N1} KB)" -f $info.Name, ($info.Length / 1KB))
}
