# Pi reader disposal and compact layout

## Status

Implemented locally for preview validation. User authorized these two fixes after
reporting a pause followed by an exit to the Android launcher, and excessive gaps
between thinking and tool rows. Device crash attribution remains unverified.

## Context

The independent Pi reader owns a dedicated HTTPS client. Its Compose disposal
callback previously cancelled calls, evicted sockets and shut down the dispatcher
synchronously on the UI thread. Navigating away must not wait for network cleanup.

## Evidence

Inspection of the cached OkHttp 4.12.0 bytecode confirms that pool eviction closes
sockets synchronously and can propagate runtime exceptions. This is a reachable
cleanup risk, not proof of the reported phone crash without a device stack trace.
Empty assistant blocks also survive projection and timeline conversion, producing
extra row gaps. The former thinking layout adds a separate code-box header.

## Decision

Mark the connection closed immediately; reject further reads and check closure
after response completion. Schedule finite cleanup on Dispatchers.IO, independent
of the departing screen scope, with a retained Job for repeatable close/join.
Handle cleanup exceptions per resource so later resources still release; log no
exception payload or invitation. A supplied private test client permits exercising
the actual socket-release path with a socket that throws on close.

Pi presentation omits blank assistant/thinking rows, uses 6dp inter-row gaps, and
adds separation before later user turns. Expanded thinking shares its toggle row
with copy, retaining the original clipboard source. Only displayed edge newlines
are removed. Claude/Codex keep their existing spacing and blank-row policy.

## Rejected alternatives

- Merely suppressing errors on the UI thread still permits blocking network work.
- Using the disappearing composable scope can cancel cleanup before it runs.
- Reducing button touch targets trades readability for missed taps.
- Changing the Pi extension requires an unnecessary computer-side reinstall.

## Consequences

Cleanup may briefly outlive its page; close returns immediately with a Job and
does not introduce a persistent worker or daemon. A closed reader is not reused.
This addresses a proven risk without claiming a confirmed real-device root cause.

## Validation

Focused tests cover idle and in-flight close, repeatability, rejection of subsequent
reads, socket cleanup thread/error handling, blank-row filtering, measured gaps
before/after expansion, and preservation of copied source. Final run results are
recorded in the local delivery report. Phone navigation and visual acceptance are
still required; desktop JVM tests do not reproduce every Android TLS provider.

## Supersedes

None. Refines the lifecycle of the independent reader without protocol changes.

## Revisit when

A device crash trace identifies another path, or the reader client gains a shared
owner whose lifecycle differs from the current page-owned dedicated connection.
