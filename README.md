# Arman VPN (Android)

An independent, unofficial Android client written in **Kotlin** and **Jetpack Compose** (Material Design 3), rewritten from the cross-platform `arman-vpn-client` project.

> **Disclaimer:** Arman VPN is an independent project. It is not made, owned, sponsored, or endorsed by Mozilla, and is not affiliated with Mozilla in any way.

## Features

- **Home & Quick Connect**: Animated power orb with live connection state (`Off`, `Connecting`, `Connected`, `Waiting`, `Error`), public IP pill, WARP route badge, and account quota summary.
- **Locations & Latency Probe**: 27 server locations with SVG country flags, `Recommended`, `Fastest`, and `WARP` modes, search filtering, and real TCP latency testing.
- **Multi-Account Management**: Firefox Account sign-in flow (direct credentials & in-app `WebView` WebChannel bridge), automatic quota-threshold failover ordering, enable/disable toggles, and ZIP backup export/import.
- **Android System Integration**:
  - `VpnService` foreground service (`CoreService`) with per-app include/exclude routing (`BypassAppsScreen`), custom TUN MTU, network connectivity monitor, and Stop/Restart notification actions.
  - Android Quick Settings `TileService` (`QuickTile`) and home-screen `AppWidgetProvider` (`ConnectWidget`).
- **Network & Bypass Settings**:
  - Connection mode (`VPN` vs `Proxy only`), local SOCKS5/HTTP listen address & port, proxy authentication, HTTP/3 / HTTP/2 / HTTP/1.1 transport, IPv4/IPv6 preferences, and idle sleep timer.
  - Routing regions (`Iran`, `China`, `Russia`, `Afghanistan`, `Turkey`, `Indonesia`, `Brazil`), ad blocking, custom direct/block/proxy rules, geo-source management, and destination route tester.
  - DNS presets (`System`, `Auto`, `Custom`) with DNS resolution & filtering diagnostics.
  - Cloudflare WARP (`Off`, `Automatic`, `Always`, `WARP only`), SNI/endpoint/fragmentation/MTU/transport controls, per-service WARP routing, and path test.
  - Shared & personal API relay configuration with live health check steps, TLS fragmentation modes, and upstream proxy configuration/testing.
- **Logs, Connections & Data Usage**: Live filterable log stream, connection table with configurable columns, and daily VPN/Direct traffic charts and breakdown.
- **Adaptive & Multilingual UI**: Supports Phone/Tablet adaptive navigation (`NavigationBar` / `NavigationRail`), Light/Dark/System themes, and RTL/LTR typography (`Inter` and `Vazirmatn`).

## Architecture & Native Tunnel Note

- **Language & UI**: Kotlin, Jetpack Compose, Material 3, Navigation Compose (`@Serializable` type-safe routes), Coroutines & `StateFlow`.
- **Persistence**: Local JSON persistence for core settings, app settings, per-app routing, accounts, and usage history (`VpnCoreEngine.kt`).
- **Native Go Core / TUN Bridge (`TODO`)**: The upstream repository builds a `gomobile` Go core (`core.aar`) and `hev-socks5-tunnel` JNI library in CI rather than committing prebuilt binaries. Integration hooks (`TODO`) are marked in `CoreService.kt` and `MainViewModel.kt` where the native proxy/tunnel AAR and FxA SRP engine attach.

## Building

Open in Android Studio or build a debug APK via Gradle:

```bash
./gradlew assembleDebug
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`.
