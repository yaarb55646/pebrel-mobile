# Shared Pi reader entrance

## Status
Implemented locally; automated HTTPS and real Pi loader tests passed. Phone acceptance pending.

## Context
Several Pi processes previously competed for one HTTPS port. Android stores one
invitation per desktop, so changing ports alone would require repeated pairing.

## Evidence
User confirmed one Pi plus Claude and two Claude panes can be read independently,
while multiple Pi panes cannot. The prior extension returned EADDRINUSE for the
second Pi and the server accepted exactly one pane/session owner.

## Decision
Each Pi owns a loopback HTTPS worker and an atomic registration inside the existing
private configuration directory. One Pi binds the public configured address and
routes authenticated requests to the unique matching pane/session registration.
Other Pi instances attempt entrance takeover every three seconds on the computer.
Only bounded loopback ports are read from registrations. Both TLS hops verify the
existing certificate and secret. Workers retain generation checks and write deduplication.
Closing a process removes its registration; dead PIDs are pruned when routing.
Ambiguous registrations fail closed. No mutation is retried by the entrance.

## Rejected alternatives
Per-pane mobile invitations would make switching cumbersome. Removing identity
checks could route writes into another Agent. A new detached daemon introduces
installation and lifecycle responsibilities unnecessary for the current use case.

## Consequences
The pairing stays unchanged. Entrance loss produces a short disconnect until another
Pi takes over; an in-flight mutation can have unknown delivery and must not be replayed
automatically. All old reader processes must restart once after upgrade. A PID-reuse
or duplicate registration can fail closed; it never chooses another live pane.
Desktop processes bear election timers; no phone background transcript polling is added.

## Validation
router.test.mjs covers three sessions, exact target writes, repeated request deduplication,
old generation rejection, wrong authentication and leader exit takeover. Existing real
Pi lifecycle tests cover session replacement and port release. Actual phone/Tailscale
latency and process-kill recovery remain device acceptance items.

## Supersedes
Single-process port limitation in 2026-11-28-independent-reader.md.

## Revisit when
Official Pebrel exposes native Pi reading or a stable authenticated service registry.
