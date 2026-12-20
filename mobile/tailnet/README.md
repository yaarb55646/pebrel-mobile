# App-private Tailscale

This independently implemented adapter embeds upstream `tailscale.com/tsnet`
v1.104.5. It does not use Android VpnService, TUN, process-wide network binding,
SSH, WSL or a modified Windows Pebrel. The user logs in through the official
Tailscale authorization URL. The app appears as its own tailnet device.

The scope is literal IPv4 tailnet addresses in `100.64.0.0/10` for official
Pebrel LAN WebSocket/pairing and Pi extension HTTPS. MagicDNS names, IPv6,
subnet routes and the separate native SSH client are outside this first slice.
Use the computer's existing 100.x invitation/address. LAN discovery broadcasts
do not traverse this transport; use an invitation or saved computer.

`Node` supplies bounded loopback forwards to exact target IP/ports. TLS still
uses the original host, certificate SAN and pin; application authorization and
terminal encryption are unchanged. Local ports do not provide those credentials.
No public listener or generic forwarding proxy is started. Accepted sockets and
forwards are bounded and closed with the node.

Kotlin supplies actual interface information because Android restricts Go's
netlink access. Go socket hooks bind individual outbound sockets to a validated
non-VPN Android Network using a duplicate FD. This leaves the VPN slot available
to Clash. Android VPN lockdown policies can still prevent bypass; do not claim
universal VPN coexistence before testing the target device and its configuration.
Network replacement restarts the node with the same private identity and lets
existing Pebrel reconnect behavior restore connections. Only one node exists.
State is in `noBackupFilesDir/tailnet`; backup is disabled, no auth key is bundled.
The existing user-enabled Pebrel background service remains responsible for
process retention; this component does not start a second foreground service.

## Build

Requires Go 1.27.3+, JDK17, Android NDK27.2.12479018 and SDK. On Windows, set `JAVA_HOME` and `ANDROID_HOME` and put Go and Python on `PATH`. Use PowerShell 7 from the repository root.

```powershell
pwsh -File mobile/tailnet/build.ps1
```

Override tool paths with `-GoRoot`, `-GoPath`, `-Sdk` and `-Jdk` if needed. The script uses pinned gomobile/gobind, `go.mod`/`go.sum`,
builds arm64 and x86_64 at API26, and collects resolved module licenses. The AAR
and assets are local build outputs at `mobile/android/tailnet/`; build them before
Gradle. APK validation checks native hashes, notices, ABI and 16KiB alignment.
No prebuilt third-party AAR is trusted or downloaded.

## Evidence / remaining acceptance

Go target-boundary tests; Android raw-socket routing with real TLS hostname
accept/reject tests; existing relay and recovery tests. A native build and JVM test
do not establish real-device native startup, login, network switching, battery
cost or Clash coexistence. Test those on the phone before treating this as stable.

Reference research: `TohsakaRin233/dsh-embedded-tailnet` (MIT),
`Matt-wzy/ssh-with-tailscale` (GPL-3.0) and `chliny/dsh-mobile-mesh` (MIT).
Their source was inspected for architecture; this adapter is newly written.
Upstream Tailscale and linked modules retain their own license notices in the APK.
