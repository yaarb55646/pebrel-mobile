# Compact Pi reader and completed-run presentation

## Status
Implemented locally for preview46; automated verification performed, physical-phone acceptance pending.

## Context
The user's normal reading viewport was crowded by a separate pairing row, persistent delivery and
completion cards, a two-line Todo summary and large individual tool cards. Expanding thought blocks
did not reset on completion. The selected Pi session also contains real intermediate assistant text
between thinking and tool calls, followed by a multi-part final answer.

## Evidence
The supplied screenshot and current Compose code show the independent chrome surfaces. DSH Go's
downloaded client bundles use a compact single-line status strip and a collapsible task dock.
Native Pi entries distinguish thinking, text and toolCall; final assistant messages carry stopReason.
An arbitrary last row is not a safe final-answer boundary, and agent_end is not final settlement.

## Decision
Move pairing repair into the existing header menu. Expire delivery receipts by request ID, so a
second successful submission receives its own interval. Queue visibility uses the live page's queue
flag, not a remembered acknowledgement. Errors remain persistent. Completed/idle status moves to
the existing header subtitle. Pi gets a compact composer while other composer callers retain defaults.

Task summaries use one line; task rows retain accessible status descriptions while using symbols,
strike-through for completed tasks and the theme's green tertiary color for active tasks.

Group adjacent tool calls by stable message identity without crossing text, thinking, questions or
user boundaries. Detail disclosure remains per tool. Thinking uses wrapped secondary text without
the terminal code-box padding. Original text remains available for selection/copy.

The independent projection adds optional `source` and `final_reply` metadata to assistant text rows.
`final_reply` means the native assistant message stopped normally without tool calls; it alone never
causes a running/waiting conversation to fold. Android requires a known user boundary and either a
subsequent user boundary or settled/failed state. On idle re-entry, native final-message metadata can
establish completion. Partial pages lacking a start boundary remain ungrouped.

A completed process retains every source item in order. The collapsed view displays all text blocks
of the final source message, change summaries and failed tools. Intermediate assistant text is
explicitly labelled inside “Process and intermediate replies.” When there is no trusted final answer,
all assistant text stays visible; failed/cancelled runs must not become empty success screens.
After settlement, the new process disclosure starts collapsed. Its stable identity preserves a user's
subsequent reopen across refreshes, without recurring timers that close historical reading.

## Rejected alternatives
- Hide all but the last text row: loses intermediate explanations and multi-block final answers.
- Treat every tool completion as a task ending: interrupts ongoing reasoning and active questionnaires.
- Time out every bottom notice: would conceal unknown delivery or connection failure.
- Force users into fullscreen: avoids rather than fixes the normal reading layout.
- Copy DSH's generated CSS: this app uses native Compose; only the layout approach is borrowed.

## Consequences
The new APK can read old extensions, but final-answer-only presentation needs the updated projection.
Both artifacts are delivered together. Existing credentials and question-bridge version remain intact.
Long expanded processes still consume space by explicit choice. No persistent draft format changes.

## Validation
Compose tests cover repair menu reachability while disconnected, repeat-success timer reset,
compact composer growth, queue consumption, persistent delivery errors, task expansion and
normal viewport layout. Process tests cover mixed text/thought/tool order, duplicate tool names,
multiple final text blocks, partial history, idle re-entry, failures and user reopening after settlement.
Node tests verify source/final metadata without dropping or reordering text.
Native Canvas screenshots use fixture data, not a connected phone; true keyboard, large-font and
device visual acceptance remain distinct from automated tests.

## Supersedes
Extends `2026-11-28-live-interactions.md` for presentation and optional final-message metadata.

## Revisit when
Pi exposes persistent run identities or explicit historical settlement markers; use those instead of
user-boundary inference. Re-evaluate the dock dimensions after physical-phone feedback.
