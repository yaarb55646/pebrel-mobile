# Saved computer restoration and embedded Tailnet lifetime

## Status

Implemented locally; automated checks and preview53 APK verification completed
on 2026-12-03. No physical-device notification or battery acceptance is implied
by JVM tests or APK assembly.

## Context

Preview52 loaded saved computer credentials but did not subscribe until a computer
row was opened. Embedded Tailnet started with Application, while SessionService
counted only opened terminals/computers. Returning to the app often required a
connection recovery. The user did not independently observe a killed Tailnet node.

Preview51 reduced duplicate work and released an idle desktop wake lock after
30 seconds by default. A task starting on the PC after the phone slept could not
reliably wake its private connection. On 2026-12-02 the user chose timely
notifications over the additional battery savings from that idle policy.

## Evidence

- SessionRepository's saved profile loader previously only populated `relays`.
  Home cards depend on `desktops`, populated by `connectRelay` and snapshots.
- SessionService returned `START_NOT_STICKY` and had no Tailnet lifetime input.
- Four initial regression tests failed for automatic restoration, default wake
  policy, Tailnet-only retention, and explicit Exit; they pass after the changes.
- Previous vivo diagnostics also contain OEM process freezing with the foreground
  service and wake lock present. This is separate from Android low-memory restart.
- Android Service documentation distinguishes a system sticky restart from a new
  foreground-service start by a background app. Doze can restrict networking and
  locks; service ownership alone is not a platform exemption.

## Decision

Reuse one SessionService for private Tailnet, existing terminals and paired
computer event subscriptions. Enabling Tailnet from visible UI establishes that
service; Application creation alone must not start a foreground service.

Restore saved, previously paired computers when the UI is visible or a running
service owns recovery. Wait for credential loading before deciding that a restored
service has no work. A sticky system restart restores subscriptions without an
Activity. Persist explicit background and computer-close choices; automatic
recovery does not override them. Exit disables the node and closes connections.

Restore notification-priority wake behavior by default, retaining an explicit
power-saving choice. Keep the existing 30-second stable Tailnet status checks,
60-second application liveness budget and bounded reconnect backoff. Tailnet-ready
events accelerate recoverable connections; they do not replay commands or inputs.

Keep original TLS host/pin checking, pairing identities and notification cursors.
No VPN service, new background daemon, push backend or desktop modification is
introduced. Closed computer identifiers contain no credentials.

## Rejected alternatives

- A service that is sticky but has no persisted desired state or null-intent
  restoration: restarts an empty process or disregards explicit stop.
- Starting services from any delayed configuration/network callback: violates
  Android background-start restrictions.
- Converting to Android VpnService: occupies the VPN integration used by other
  software and does not itself solve the application subscription gap.
- Restoring two-second polling: increases work without repairing lifecycle.
- Promising frozen-process delivery from a held lock: contradicted by prior
  device evidence; OEM allowance and actual lockscreen testing remain necessary.

## Consequences

An enabled private node has a persistent status notification. Notification-priority
mode can use more battery. Users can explicitly choose idle savings or stop
background sessions. System force-stop, OEM freezing and long offline intervals
remain distinct from tested application recovery.

## Validation

Regression coverage includes cold profile loading, duplicate resume, explicit
close/stop, slow Tailnet route fallback, service recreation, idle wake behavior,
and existing notification deduplication. Final build/test receipts are recorded
with the local APK delivery, not inferred from this design note.

Reference sources were read from shell-downloaded checkouts outside the repository:
`tailscale/tailscale-android` at `896ea738d12b732767a3054ea31bddc2488e9636`,
`Matt-wzy/ssh-with-tailscale` at `4ec213267d4b73fc042ea6be5cde6e1e0bf5a545`,
`leondgarse/tailscale_mobile` at `69f6e9d658cec602bafbb9ecf0e48fdced3da906`, and
`TohsakaRin233/dsh-embedded-tailnet` at `a256b5713be6dac87c0917edf55ba7cc896e0755`.
No source code was copied from these references.

## Supersedes

Preview51's implicit default idle wake-lock policy. Explicit user choices remain.

## Revisit when

Physical-device measurements require a different wake policy, a supported system
push channel is introduced, or Android changes foreground-service rules.
