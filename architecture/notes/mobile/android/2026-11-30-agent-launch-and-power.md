# Android pane identity, creation and idle power policy

## Status
Local implementation; Android automated verification and device acceptance in progress.

## Context
User wants separate home cards for split Agents, a Windows project-folder launcher,
visible Tailscale state and lower idle battery use while preserving task notifications.
Official Windows Pebrel must remain unmodified.

## Evidence
Home cards were keyed by tab and represented its focused pane. Mobile bridge policy
permits tab.new and pane.prompt but not pane.split or runtime.orchestrate. Existing
Pi/Claude split reading works; multiple Pi were a separate reader-service issue.
The service held a CPU wake lock for every connected desktop and ran 15-second
diagnostic ticks; runtime probes were unconditional every 15 seconds, Tailnet local
status every 2 seconds. Vivo background scheduling requires a separate OS setting.

## Decision
Home cards bind to individual window/pane identities. Recent/favorite directories
are persisted by computer identity, capped at 20, with no cross-computer fallback.
Normal creation makes a fresh tab at the requested cwd, then sends one allowlisted
CLI command to that new shell. Codex uses --no-daemon for known reader compatibility.
Split creation uses a fresh helper tab to invoke the installed official CLI with an
explicit window/pane target, followed by a structured receipt. Only the helper tab
may be closed automatically, after its receipt; failed or busy helpers are retained.
No launch or input is replayed after an uncertain response. Trust/login prompts remain
in the newly opened terminal. The split implementation targets Windows PowerShell.

Stable Tailnet local status checks use 30 seconds. Runtime application probes use
60 seconds and skip when authenticated data arrived in the last 55 seconds; WebSocket
transport pings remain unchanged. Background reconnect backoff can reach 120 seconds.
In default automatic power mode a running desktop task holds the wake lock; idle or
waiting tasks release it after a 30-second grace. Local/SSH sessions retain existing
behavior. An explicit settings fallback keeps the lock between tasks. Notification
actions retain manual release/acquire control. No transcript polling is added in the
background. Diagnostic service ticks are removed.

## Rejected alternatives
Typing launch commands into the currently focused Agent risks sending them as model
input. Altering official Windows bridge policy requires a maintained desktop fork.
Keeping the CPU awake forever conflicts with idle battery reduction. Removing all
locks blindly can lose notifications for known running tasks.

## Consequences
Creating split Agents briefly displays a helper tab. Missing CLI/readiness or network
loss can leave it for inspection. Idle sleep can delay notification of a new task
started from the PC; settings explain this instead of promising instant delivery.
Unknown/disconnected task state does not keep the CPU awake indefinitely. Battery
improvement and OEM scheduling require same-condition phone measurement.

## Validation
Tests cover explicit split target, quoted paths, wrapped receipts, per-pane stable
cards, host-scoped paths, UI default/new split target, idle power decisions and skipped
probes. Build and phone acceptance are recorded separately.

## Supersedes
Unconditional liveness probe cadence and diagnostic tick decisions in
2026-11-29-notification-liveness-diagnostics.md; background recovery ownership stays.

## Revisit when
Official mobile API exposes Agent launch/split, or device evidence requires a different
idle/reliability policy. System push is a separate design, not implied by this change.
