# MaterialSpeed

Ultra-compact local network speedtest server with an embedded **Material 3 Expressive** web interface for **Windows**, **Linux**, **Android**, and **OpenWrt**.

Zero external dependencies · 100% offline · All builds under 300 KB.

## Platforms & Releases

| Platform | Variant | File | Size |
|---|---|---|---|
| **Windows** | Material 3 Expressive GUI | `MaterialSpeed.exe` | ~184 KB |
| **Windows** | Pure-C CLI / Interactive TUI | `materialspeed-cli.exe` | ~145 KB |
| **Linux** | Universal CLI / TUI (`x86_64` + `aarch64` + `armv7`) | `materialspeed-linux` | ~197 KB |
| **Android** | Material 3 Expressive App (APK v2/v3) | `MaterialSpeed-android.apk` | ~57 KB |
| **OpenWrt 25.12+** | LuCI + Server (universal `noarch` `.apk`) | `luci-app-materialspeed-1.0.4-r1.apk` | ~281 KB |
| **OpenWrt 25.12+** | CLI / TUI Server only (universal `noarch` `.apk`) | `materialspeed-1.0.4-r1.apk` | ~277 KB |
| **OpenWrt 21–24** | LuCI + Server (universal `all` `.ipk`) | `luci-app-materialspeed_1.0.4-1_all.ipk` | ~281 KB |
| **OpenWrt 21–24** | CLI / TUI Server only (universal `all` `.ipk`) | `materialspeed_1.0.4-1_all.ipk` | ~277 KB |

## Features

- **Material 3 Expressive Web UI** (`web/`): shared 1-to-1 across all platforms, auto Dark/Light via `prefers-color-scheme`, 5 M3 HCT accent palettes synced live from server settings, full test flow (Ping → Download → Upload), multi-stream throughput up to 10+ Gbps, wavy progress indicator & live sparkline.
- **Bind anywhere**: listens on `0.0.0.0` (all interfaces) by default or any selected network adapter + custom port.
- **Centralized Server Admin**:
  - **Windows & Android**: native Material 3 Expressive server app with QR code, live TX/RX sparkline, test config (streams / duration / chunk), Recent Tests, and Settings sheet (accent color, custom web title & server badge, default unit).
  - **OpenWrt**: native theme-adaptive LuCI view under **Services → MaterialSpeed** (`procd` + UCI + `rpcd`), plus standalone CLI/TUI package.
  - **CLI / TUI**: run `materialspeed --tui` for an interactive terminal dashboard or pass flags (`-b`, `-p`, `--palette`, `--title`, `--badge`, `--streams`, `--duration`, `--chunk`).

## Linux Installation (Universal ARM + x86_64, CLI / TUI)

One self-running file works on `x86_64`, `aarch64` (ARM64), and `armv7` (ARM32) Linux (static musl, zero dependencies):

```sh
chmod +x materialspeed-linux

# Run interactive TUI directly
./materialspeed-linux --tui

# Or run headless with flags
./materialspeed-linux -b 0.0.0.0 -p 8989

# Or install native binary for your arch to /usr/local/bin/materialspeed
sudo ./materialspeed-linux --install

# HTTPS (uses system OpenSSL 1.1 / 3.x via dlopen — zero extra binary size)
./materialspeed-linux -b 0.0.0.0 -p 8989 --cert /etc/letsencrypt/live/domain/fullchain.pem --key /etc/letsencrypt/live/domain/privkey.pem
```

## OpenWrt Installation

### OpenWrt 25.12+ (`.apk`)
```sh
# LuCI + Server (standalone, single package)
apk add --allow-untrusted /tmp/luci-app-materialspeed-1.0.4-r1.apk

# Or CLI / TUI only (no LuCI)
apk add --allow-untrusted /tmp/materialspeed-1.0.4-r1.apk
```

### OpenWrt 21.02 – 24.10 (`.ipk`)
```sh
opkg install /tmp/luci-app-materialspeed_1.0.4-1_all.ipk
# or
opkg install /tmp/materialspeed_1.0.4-1_all.ipk
```

Universal OpenWrt packages bundle static musl binaries for `aarch64` (Filogic / ARM64), `arm`, `mipsel`, and `x86_64`, automatically selecting the matching binary on install and deleting the rest.

## Building from Source (Windows)

```powershell
# 1. Windows GUI (.NET Framework 4.8 csc.exe)
powershell -ExecutionPolicy Bypass -File windows\build.ps1

# 2. Pure-C core (OpenWrt universal .apk/.ipk + Windows CLI, requires Zig)
powershell -ExecutionPolicy Bypass -File core\build-all.ps1

# 3. Android signed APK (requires JDK 17 + Android SDK build-tools)
powershell -ExecutionPolicy Bypass -File android\build-apk.ps1
```

## License

MIT
