# Shared agent reader presentation and embedded formula rendering

## Status
Implemented locally for preview47. Phone and live Codex/Claude acceptance remain pending.
Whole-questionnaire custom answers/backtracking remain unsupported by the official desktop protocol.

## Context
The user requested the compact Pi reader experience for Codex and Claude, plus mathematical
typesetting inside the conversation instead of a separate reader sheet. They explicitly retained
manual `codex --no-daemon` and the official Windows Pebrel installation.

## Evidence
Official 2.6.1 conversation.read returns identity-bound text/tool rows and a visible single prompt.
conversation.choose consumes that prompt ID and sends the selected terminal choice. conversation.send
accepts only idle/finished input. No questionnaire-wide answer, custom-text answer or previous-question
operation exists. Generic keyboard/paste injection does not provide an equivalent prompt identity contract.
Desktop projection also omits native final-text provenance and some thinking events.

The existing APK bundles KaTeX, assets and a guarded local WebView renderer, but the native timeline
displayed formula source. A browser test exposed a pre-existing font whitelist bug: the class excluded
digits, blocking KaTeX_Size1–4 fonts. This was fixed without widening access beyond font basenames.

## Decision
Enable shared compact input/status/thinking/tool presentation for pi/codex/claude. Reuse task visuals;
reconstruct tasks on Android from successful, complete TodoWrite/update_plan snapshots and known
TaskCreate/TaskUpdate contracts. Failed, truncated and malformed records do not fabricate progress.
Missing history and unknown incremental tasks mark the projection partial. TaskList plain prose is
not assumed to be a complete stable snapshot. The original transcript remains accessible.

Completed/idle historical desktop turns fold successful process records while keeping all assistant
text, because the desktop wire format lacks final-message metadata. Pi retains its stronger final
source metadata. Failed and incomplete tool details remain visible. Do not guess final answers from
the last arbitrary text row. Existing prompt selection and terminal fallback remain unchanged.

Rich assistant messages use the same guarded offline HTML/KaTeX renderer inline. Plain Markdown stays
native. A geometry-only JavaScript interface reports token-bound height; native code rejects invalid
or excessive values and stale tokens. Compose caps inline height at1800dp and offers full-message
reading for larger content. Resource access remains limited to bundled assets, with file/content/network
access disabled. Markdown HTML stays escaped, links/copy remain guarded, KaTeX trust is false.

## Rejected alternatives
- Modify official Windows Pebrel: conflicts with the user's update-maintenance requirement.
- Submit arbitrary terminal text as questionnaire answers: loses atomic question identity and can
  send input to a changed interaction or shell. Displaying editable questions without submission is not support.
- Guess task states from model prose: cannot distinguish a proposal from an executed task update.
- Drop intermediate assistant text using last-row heuristics: loses user-visible explanations.
- Fetch formula assets from a CDN: unnecessary network dependency and changes the reader's privacy boundary.
- Render every plain message in a WebView: unnecessary cost; only rich messages use the existing renderer.

## Consequences
APK47 requires no new Windows binary or Pi extension version beyond the previous compact-reader bundle.
Codex/Claude task panels reflect the loaded transcript, not an independently queried global task store.
Their rich questionnaire actions need an upstream desktop API or separately designed provider bridge.
Current capability must not be described as full questionnaire parity or recovery of missing thought data.
Very long rich messages have an explicit full-reader escape; physical touch/keyboard behavior needs device QA.

## Validation
- Android tests cover snapshots, clear, incremental create/update/delete, unknown IDs, malformed/failed
  records, actual DesktopConversation reads/choices and both provider UI paths.
- Shared process tests retain intermediate and final text, preserve unanswered questions and failed tools,
  and avoid folding pending work on idle re-entry.
- The exact generated HTML is loaded in headless Chromium with all requests restricted to APK assets.
  Four inline/block/fenced formulas typeset, fonts load, markup injection stays inert, geometry updates
  on viewport changes and links remain guarded.
- Native tests check all bundled formula fonts pass the allowlist, path traversal fails, and geometry
  rejects non-finite/unbounded values. Browser success is not a claim of real-phone acceptance.

## Supersedes
Extends `2026-11-28-compact-process.md` to other agents and inline rich content.

## Revisit when
Official Pebrel exposes structured whole-questionnaire answers, historical task snapshots or final reply
provenance. Use those typed contracts instead of maintaining independent guesses or keyboard automation.
