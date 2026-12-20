# Pi live status, Todos and questionnaire answers

## Status
Implemented locally; preview APK 45 and automated checks verified. Physical phone acceptance pending.

## Context
The independent reader originally projected only persisted text. During streamed thinking it could
appear inactive. Pi Todo results include structured snapshots which were discarded. The Android
question card showed authored options but not rpiv's additional custom-input row or a submission path.

## Evidence
The user-selected Pi session has six Todo items: three completed, one in progress, two pending.
Its question result confirms a custom answer in the terminal. Installed rpiv-ask-user-question 2.7.1
adds custom input in its TUI; its public prompt events are notification-only. Pi 1.6.1 provides
message_update, tool lifecycle, UI prompt events and agent_settled with an `aborted` flag.

## Decision
Keep official Windows Pebrel and the existing authenticated Pi HTTPS service. Add optional page
fields for phase, active tool, pending messages, question and the current branch's Todo snapshot.
No partial thought tokens are transferred. Android renders localized status, a collapsible Todo
card above the composer and native question controls with arrows, custom input and final submission.

The existing rpiv question callback is the completion authority. A hash-pinned installer patch
adds an in-process bridge, including close/cancel notification and an answer receipt. Mobile and
terminal share a one-shot callback. The bridge is correlated by question/session/request IDs;
HTTPS also checks pane and generation. Answers are validated against the actual questions, and
preview metadata is derived locally rather than accepted from the mobile client.

The existing action ledger deduplicates lost-response retries. All mutation bodies are bounded
to48 KiB; individual custom answers and ordinary messages remain limited to8192 UTF-8 bytes.
The Android draft store remains in memory and scoped by desktop/pane/session/question. View
navigation, backgrounding and reconnect retain drafts; process-death persistence is not introduced.

## Rejected alternatives
- A Windows fork: unnecessary for these Pi features and increases update maintenance.
- Scraping terminal keys: cannot safely correlate question state, Unicode input or concurrent submissions.
- Sending a normal follow-up message as an answer: does not complete the blocked questionnaire.
- Reimplementing the whole rpiv tool: duplicates terminal UI, validation and response formatting.
- Mutating arbitrary future rpiv versions: unsupported source hashes fail without overwriting files.
- Copying DSH Go's web components directly: this app uses native Compose. Its collapsible task dock
  and custom-answer interactions informed the UX; no third-party UI code was copied.

## Consequences
Updating rpiv can remove the bridge and requires compatibility validation. Original source is backed
up; receipt-based installation and removal preserve unknown local changes. Supported question types
are single choice, multiple choice and custom text. Rich option previews and notes are not adapted.
Generic approvals stay in the terminal. Question answer drafts clear on acknowledgement or a later
page confirming that the question ended. Known stale questions are refused.

## Validation
- Node contract tests cover early activity, tool concurrency, stop/failure, Todo branches/clear,
  malformed answers, terminal/mobile races and cancellation.
- Real installed Pi offline loader tests cover service lifecycle and message dispatch without a model.
- A copy of the real rpiv questionnaire constructs its native TUI component and returns the accepted
  custom answer through the HTTPS service; duplicate POSTs do not complete it twice.
- Android tests cover TLS transport, same-ID retries, stale questions, model parsing, drafts,
  360dp question controls, Todo expansion, early thinking/stop and history scrolling.
- APK build, signature and native provenance/alignment verification passed.
- Actual keyboard/phone/Tailscale UI behavior remains a manual acceptance gate.

## Supersedes
Extends `2026-11-28-tailnet-and-actions.md` for questions and live state. Other transport decisions remain.

## Revisit when
Upstream rpiv offers a supported remote-answer API; replace the pinned source patch with that API.
Reassess draft storage only if the user requests recovery after process death.
