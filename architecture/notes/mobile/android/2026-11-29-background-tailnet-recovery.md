# Background sessions and VPN transport recovery

## Status
Implemented in the local Android preview. Device acceptance awaits manual installation.

## Context
An authenticated phone session must continue observing desktop completion events while
its activity is hidden. Embedded Tailscale must coexist with an Android VPN without
turning transient network interruptions into permanent trust failures.

## Evidence
On Android 15 with preview48, cellular reading survived eight scroll samples including
the previously crashing calculus response. Enabling FlClash produced a socket error,
then an SSLHandshakeException and no automatic recovery. Manual retry later succeeded.
Both FlClash and Karing allowed desktop connections but Pi reads intermittently failed.
Those observations establish symptoms, not the complete cause chain of every handshake.

The repository disabled desktop retries on Activity.onStop, and both the service and
repository excluded recoverably disconnected computers from their live-session counts.
Notification and wakelock permissions were granted; a session foreground service existed.
Pi's HTTPS service uses a three-second keep-alive timeout while all client automatic
retries were disabled. Stale sockets are a possible contributor, not a proven sole cause.

## Decision
Keep already user-opened, recoverable desktop sessions enrolled in the existing session
service, including its wakelock and network monitoring, while the activity is hidden.
Use the same liveness predicate for service counts and repository shutdown. Explicit
close removes retry ownership; authentication and certificate errors remain blocked.
Reuse the existing authenticated desktop snapshot notification channel for Pi as well
as other agents; do not add duplicate background transcript polling or a new service.

Dialers wait a bounded time for the app-private Tailscale node to finish replacement.
Network EOF/reset/timeout failures during TLS handshake can retry, but certificate and
peer verification causes take precedence. Each attempt still verifies host, pin and
authorization. Unknown TLS/protocol handshake errors remain non-retryable.

Pi GET requests may retry once after a transport interruption. Writes, stop and answers
never retry automatically; existing action receipts and identity validation remain.
Diagnostics log failure kinds and exception types without remote exception messages.

## Rejected alternatives
Re-requesting permissions cannot repair foreground-only retry ownership. Disabling TLS
verification would conceal the actual transport problem. START_STICKY without session
restoration cannot resurrect lost in-memory ownership and is outside this change.
Polling the Pi transcript in a second service duplicates the existing completion events.

## Consequences
User-opened disconnected sessions keep the existing foreground service until closed or
a permanent failure is reached. Retry delays remain bounded by the existing backoff.
Force-stop/process death is not covered by this in-memory recovery contract. The server
can only recover the latest observable state, not every event missed during an outage.

## Validation
DesktopRecoveryTest covers hidden-activity recovery, unchanged drafts, no input replay,
explicit close, certificate blocking, Pi completion notification and duplicate/mute rules.
NetworkRecoveryTest covers startup wait, cancellation, timeout, transient TLS causes and
trust precedence. PiReaderConnectionTest covers one read retry, its limit, authentication
rejection and existing mutation/cleanup contracts. VPN and background device acceptance
for the new binary remains pending.

## Supersedes
None.

## Revisit when
Device evidence identifies another forwarding failure, background policy needs persistent
session restoration, or upstream exposes a reliable in-place node network-change API.
