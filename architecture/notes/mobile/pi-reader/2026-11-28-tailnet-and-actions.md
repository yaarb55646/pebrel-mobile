# App-private tailnet and Pi input

## Status

User authorized implementation after accepting reader-disposal fix on the phone.
New tailnet/input device acceptance is pending.

## Context

The Android system VPN slot cannot simultaneously serve official Tailscale and
Clash. User requires an app-contained connection and Pi input inside the reader,
while preserving the official Windows executable and lightweight deployment.

## Evidence

Official tsnet API and existing Android projects demonstrate userspace networking
without VpnService. Pebrel's terminal LAN bridge and Pi reader both use OkHttp
TCP/TLS; raw-socket routing can preserve endpoint identity and application auth.
Pi 1.6.1 exposes sendUserMessage with followUp delivery and context.abort.

## Decision

Embed pinned tsnet via a source-built gomobile AAR. One application owner retains
identity, monitors non-VPN Android networks and supplies network/interface hooks.
Route only literal tailnet IPv4 TCP to bounded exact-target loopback listeners.
Keep original TLS URL/hostname validation and pins. Do not modify Windows, global
routes, trust stores or require VpnService. The existing Android keepalive setting
owns background retention. Status and login are exposed in Settings.

Add a capability-advertised Pi HTTPS action endpoint. Reuse existing pairing token,
require exact pane/session/generation before acting, reject browser Origin headers,
bound bodies and prompt size. A generation-owned ledger caches request IDs and
body digests without eviction up to its limit, preventing timeout retries from
duplicating prompts. No automatic client mutation retry. Old extensions remain
read-only and the phone tells users to update. Installing the extension update
grants existing paired clients send/stop access; delivery documentation states this.
Running prompts queue as followUp, not interruption. Stop is a separate action.

## Rejected alternatives

- Embedding official VpnService retains the system-slot conflict.
- Replacing URLs with localhost breaks TLS endpoint authentication.
- Shipping third-party prebuilt binaries prevents verifying native provenance.
- Forwarding arbitrary terminal keystrokes from the reader cannot reliably express
  Pi queue semantics and could reach the wrong terminal interaction.
- Modifying Windows repeats the maintenance burden the user rejected.

## Consequences

The APK includes a Go runtime/network stack and grows in size; node state counts
as an independent Tailscale device. Computer extension update is required for input.
MagicDNS, IPv6, subnet routing, native SSH routing and structured question answers
are outside this slice. VPN lockdown and phone vendor background policy require
device testing. App-local ports still require original end-to-end authentication.

## Validation

Go target boundary tests, real TLS hostname checks through redirected sockets,
Android input receipts, existing relay/recovery/layout tests, authenticated HTTPS
action/replay tests and actual offline Pi input interception without model calls.
Source-built ARM64/x86_64 artifacts are checked for provenance/licenses/alignment.
Phone login, Clash coexistence, network switching and background power remain
manual gates. No emulator is installed and adb reports no attached devices.

## Supersedes

The read-only constraint in 2026-11-28-independent-reader.md only for updated
extensions advertising can_send. The independent official-Windows boundary stays.

## Revisit when

Upstream adds a provider transport, multiple computer/session readers are needed,
or real-device evidence requires different network retention/recovery behavior.
