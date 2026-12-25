# MaterialSpeed — Multi-NIC Edition (`multinic`)

Ultra-lightweight **Multi-NIC aggregated local speedtest suite** (`MaterialHost` + `MaterialClient`) designed to combine multiple network adapters simultaneously (e.g., `2×1G`, `3×1G`, Wi-Fi 6 + USB-C Ethernet, multi-subnet LAN links) using a raw zero-overhead binary TCP protocol with UDP auto-discovery.

## Deliverables

| Platform | MaterialHost (Host) | MaterialClient (Client) |
|---|---|---|
| **Windows** | `dist/windows/MaterialHost.exe` (M3E GUI) + `materialhost-cli.exe` (CLI/TUI) | `dist/windows/MaterialClient.exe` (M3E GUI) + `materialclient-cli.exe` (CLI/TUI) |
| **Linux** | `dist/linux/materialhost-linux` (Universal x86_64/aarch64/armv7 CLI/TUI) | `dist/linux/materialclient-linux` (Universal x86_64/aarch64/armv7 CLI/TUI) |
| **Android** | `dist/android/MaterialHost.apk` (M3E GUI, Dynamic Monet, Foreground Service) | `dist/android/MaterialClient.apk` (M3E GUI, Dynamic Monet, 120Hz Gauge) |
| **OpenWrt** | `dist/openwrt/materialhost-1.0.0-r1.apk` & `materialhost_1.0.0-1_all.ipk` (CLI daemon) | `dist/openwrt/materialclient-1.0.0-r1.apk` & `materialclient_1.0.0-1_all.ipk` (CLI) |

## Quick Start

### 1. Start MaterialHost
- **Windows GUI**: Run `dist/windows/MaterialHost.exe` (click **Firewall +** once if Windows Firewall prompts).
- **Windows CLI/TUI**: `.\materialhost-cli.exe` (`-p 9000` default).
- **Linux**: `chmod +x materialhost-linux && ./materialhost-linux` (or `sudo ./materialhost-linux --install`).
- **OpenWrt 25.12+**: `apk add --allow-untrusted materialhost-1.0.0-r1.apk` (or `opkg install materialhost_1.0.0-1_all.ipk`).
- **Android**: Install `dist/android/MaterialHost.apk`.

### 2. Run MaterialClient
- **Android / Windows GUI**: Tap **Scan LAN** or enter one or more Host IPs separated by comma/space (e.g., `10.0.0.137, 10.0.0.127`), then hit **Start Test**.
- **CLI (Windows / Linux / OpenWrt)**:
  ```sh
  # Auto-discover hosts across all active NICs
  ./materialclient-linux

  # Explicit multi-NIC aggregation (local_ip=host_ip)
  ./materialclient-linux --link 10.0.1.2=10.0.1.1 --link 10.0.2.2=10.0.2.1 -s 4 -d 10
  ```

## License

MIT
