# Reader history windows, reading intent and running supplements

## Status

Implemented for local Android next56 preview. Device acceptance remains separate.

## Context

History accumulated until 640 rows or 1 MiB, then rejected the next page without advancing its cursor.
The button remained available, while a shared loading flag could be cleared by a concurrent live read.
Connection replacement reset automatic following. Empty asynchronous layout during recreation could
also displace the saved list position. A working desktop Agent rejected conversation.send even though
its terminal accepted follow-up input.

## Evidence

ReaderHistoryTest first reproduced inaccessible old pages. ReaderPositionTest reproduced connection
replacement and leaving/reopening the reader; a full suite additionally exposed saved-state timing.
The existing desktop conversation status/send code only permits Idle/Finished. The mobile bridge
already exposes pane.prompt and pane.send_key and guards terminal dispatch inside its writer lock.

## Decision

- Keep the existing row/byte bound as a window, not a lifetime history limit. Earlier browsing retains
  the older side and explicitly exposes a return to latest. Disjoint catch-up pages do not silently
  splice over missing records. While reading away from latest, incoming data cannot evict that window.
- Keep history-request state separate from live polling. Validate cursor progress and scan at most four
  empty visible pages per click. Preserve retry feedback at the history entry.
- Retain reading intent, stable row key and offset separately from the transport. Saved UI state and an
  eight-entry application bookmark cache restore only after timeline rows exist. Restoration never
  grants send/approval permission. Pi uses the same four-page memory cache with positions and a native
  generation; cached prompts, input rights and runtime state are stripped until a fresh response.
- Running Codex/Claude readers may submit a single plain line through the established terminal channel.
  First check the live conversation epoch, state and fresh terminal text; reject visible menus. Bind the
  dispatch guard to computer, connection, process, pane and Agent identity. Await one submission receipt;
  an unknown result retains the draft and is never replayed automatically. The UI states that the Agent
  decides immediate handling versus queuing. Pi retains its existing followUp action semantics.
- Recorded change previews use raw tool arguments and positive completed receipts, not display summaries
  or working-tree diffs. Multiple operations stay ordered and their snippets are not called net changes.

## Rejected alternatives

- Raising cache limits indefinitely moves the failure and adds memory pressure.
- Reconstructing a missing Agent identity from cwd can target the wrong concurrent session.
- Splitting multiline terminal follow-ups into Enter keystrokes can create separate submissions.
- Guessing a compaction summary from English headings can hide real answers. Official 2.6.6 drops
  compaction provenance before Android receives its message, so reliable filtering is a desktop issue.
- A current Git diff cannot prove ownership or historical state of a particular answer.

## Consequences

No new background body polling, desktop patch or installed Pi-extension update. Large history remains
bounded and can be browsed backwards; the user explicitly returns to live content. Window and bookmark
caches are in memory, so a full process death may require fetching history again. Terminal guard checks
cannot supply server-side atomic Agent addressing unavailable in pane.prompt; this keeps the established
terminal behavior rather than claiming a new native steering protocol. Old/unrecognized tool receipts
remain partial. The desktop recovery defect and compaction provenance need upstream work.

## Validation

Focused tests: ReaderHistoryTest, ReaderPositionTest, ReaderSupplementTest, PiReaderConnectionTest,
ConversationTimelineTest, ReaderStatusTest, ReaderObservationLineTest. Full-suite and APK evidence is
recorded separately for Next56. These tests do not establish device installation.

## Supersedes

None. Extends the reader controls introduced in 2026-12-03-reader-session-controls.md.

## Revisit when

The official desktop exports typed turn IDs, compaction provenance, atomic live-session steering or
historical snapshots, or real-device evidence changes the retained-memory/latency trade-off.
