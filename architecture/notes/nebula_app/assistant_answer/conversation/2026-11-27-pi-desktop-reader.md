# Pi desktop-paired conversation reading

## Status

Implemented locally; native build and phone acceptance results must be reported
separately. This is an additive adapter for the 2.6.1 desktop/mobile protocol.

## Context

Desktop-paired Android reading accepted only Claude and Codex. Pi already had an
installed lifecycle extension and exact native session identity. Using Android's
Linux SSH reader would require changing the user's native Windows workflow.

## Evidence

- `nebula_app/res/hooks/pi.ts` already reports the session header ID and file.
- Pi's installed extension API exposes `sessionManager.getLeafId()` and the
  `session_tree` event. A tree navigation need not append a file record.
- The native JSONL uses `id`/`parentId` links and may contain abandoned branches.
- Android's existing conversation renderer already understands tool errors.

## Decision

Reuse the paired desktop transport, native file and common message model. The Pi
extension reports a bounded live leaf and a branch generation through the existing
ordered hook channel. Only accepted owner events update the pane's cursor. The
cursor stays in memory, never in persisted recovery targets. A branch generation
change advances the pane epoch; actions captured before navigation are rejected.
The background reader's cursor is checked again before publishing its result.

The initial adapter supports native local desktop panes. It scans records off the
UI thread into a transient ID/parent/offset index, then reads a bounded page of the
reported leaf's ancestors. It does not load the whole transcript into memory or
reject a file simply for exceeding 8 MiB. Individual records are limited to 8 MiB
and the transient index to 200,000 entries. Unchanged revisions avoid rescanning.
The existing message/output limits remain. Unknown leaves, invalid parents, duplicate
IDs and mismatched headers fail closed. Partial final lines wait for a subsequent
read. Unsupported guest transports and exceeded budgets have explicit terminal
fallback messages. Android direct-SSH behavior is unchanged.

The first authoritative Pi page replaces any cached page after reopening; later
pages retain the existing bounded merge behavior within the same epoch. Branch
navigation requires reopening the reader, so no old action is automatically
replayed against a different branch.

## Rejected alternatives

- Adding only `pi` to allowlists: no native parsing or branch identity.
- Picking the newest file/last JSONL entry: not proof of pane or branch ownership.
- A new HTTP daemon or WSL instance: unnecessary process and connection ownership.
- Mutating Pi's native transcript or exporting a second transcript: duplicate
  persistence, recovery ambiguity and cleanup responsibilities.
- Unbounded whole-file loading: conflicts with mobile/desktop memory budgets.

## Consequences

Desktop and Android must both be updated. Pi must restart to load the extension.
Messages become visible when Pi persists them and reports the leaf; token-level
streaming is not implemented. Tree navigation invalidates the reader, rather than
silently showing another branch. Pi-provided thinking is a separate, initially
collapsed row; internal system entries are not presented as user messages.
No new dependency or service.

## Validation

Production extension tests cover live leaves, navigation generations and existing
retry/completion behavior. Rust adapter tests cover active branches, private
context exclusion, tool errors, partial writes, identity rejection, malformed
trees, pagination, UTF-8 and multi-page files larger than 8 MiB. Runtime tests cover Pi read/send/key
acceptance and missing-epoch rejection. Native build and real Android/Tailscale
acceptance are separate from these tests and must not be inferred from them.

## Supersedes

None.

## Revisit when

Large sessions need reading, guest transport support is requested, or Pi exposes
a stable bounded live projection interface. Measure before adding an index or
streaming bridge; preserve exact ownership and mutation rejection.
