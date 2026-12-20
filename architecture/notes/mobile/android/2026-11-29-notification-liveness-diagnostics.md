# Delayed completion notification: runtime liveness and evidence

## Status
Local preview50 implementation; on-device acceptance pending manual installation.

## Context
The preview49 phone reproduction retained its PID and foreground service while a Pi
completion notification was delayed for at least four minutes. Notification actions
were followed by EOF processing, reconnection and one completion notification.

## Evidence
The original log records a background transition at 16:13:51, then no app activity
until EOF at 16:18:38 following the notification action. Host observations show the
task finished by 16:14:26 and no established desktop TCP connection at 16:17:52.
The wake-lock dump contained DISABLED/mIsFrozen. This does not establish its state
at task completion or the OEM meaning of that flag. A living PID is not proof that
the app's threads were being scheduled. The existing WebSocket ping interval was
already thirty seconds; lack of a transport heartbeat is not the proven cause.

## Decision
After authenticated initial subscription, run one connection-owned runtime.describe
check every fifteen seconds with an eight-second deadline. Unlike WebSocket ping,
this checks the desktop application's request path. Timeout closes the old client
through the existing once-only disconnect path. No input is replayed. Explicit close
cancels the loop. Coroutine cancellation is not a network failure.

Log bounded type/state diagnostics in the existing logcat ring: runtime check start,
success and failure; service main-loop ticks with elapsed gaps; activity visibility;
task-sequence snapshot receipt before UI dispatch and reducer application; notification
submission and permission/channel state. Snapshot logs change only with pane sequence
identity, cap pane details at sixteen and omit all text/credentials/addresses/session IDs.
No durable or uploaded telemetry is introduced.

## Rejected alternatives
Periodically reposting the foreground notification would conceal the causal distinction.
Reacquiring wake locks, exact alarms, special OEM APIs or replacing the service type
without evidence would add policy assumptions rather than locate the scheduling gap.
A runtime probe cannot execute while Android suspends the process; do not promise it
repairs an OEM freeze. The existing notifications and retry owner remain authoritative.

## Consequences
An idle authenticated client makes at most four scheduled read-only probes per minute,
with no overlapping probes. Log timestamps distinguish UI-loop stalls from transport
stalls, and reveal gaps in both if the process is suspended. wakeHeld reports the app's
handle state, not a guarantee that the OS honors it. If the trace stops in the background,
the next step is an evidence-based device-policy comparison, not more polling timers.

## Validation
RuntimeLivenessTest covers silent peers, probe deadlines, cancellation and successful
checks. RelayConnectionTest uses an authenticated fake transport that never reports EOF
and ignores runtime.describe, confirming one timeout disconnect and transport cleanup.
Existing recovery/notification tests cover background recovery, deduplication and mute.
On-device foreground/background comparison is still required.

## Supersedes
None. Supplements 2026-11-29-background-tailnet-recovery.md with preview49 device evidence.

## Revisit when
The preview50 trace distinguishes frozen scheduling, missed desktop events or delayed
system notification display; remove or reduce probe/trace cadence after device acceptance.
