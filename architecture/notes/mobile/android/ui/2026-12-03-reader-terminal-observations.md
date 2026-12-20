# Reader terminal observations and presentation

## Status
Implemented for the local next55 candidate; final verification recorded in the delivery notes.

## Context
The user sees model errors, context usage and completed-turn duration in their Agent terminal,
but the existing mobile transcript projection does not expose all those fields. The scope is
mobile only, preserving the official desktop and installed Pi extension.

## Evidence
Current pane.read returned Codex context-used/remaining footer text. The existing screen decoder
already carries cell foreground colours. DesktopConversation previously sampled an activity line
only while running. Pi already provides current elapsed_seconds, frozen after settling.
Native Codex logs contain completion times but are not accessible through the current mobile
transcript projection. Missing historical metadata cannot be filled from phone observation time.

## Decision
ReaderStatus parses bounded text and colour observations without deriving task state or granting
input permission. SessionRepository.readerStatus checks the captured desktop, connection generation,
runtime process, pane and Agent session before and after each read. It never activates a terminal
input observation. Existing input guards and protocol allowlists remain unchanged.
Screen-parameter support is cached by the runtime client for the life of the connection;
the status reader does not alter terminal viewport/history or the delta cursor. The
reader subtree is keyed by desktop/process/pane/Agent identity so switching sessions
disposes previously parsed rows and selections before the new transcript is parsed.

The reader owns one foreground lifecycle coroutine; it pauses when its terminal/Git dialog is open,
stops below STARTED, and samples at 4 seconds while active or 15 seconds while idle. Authoritative
state changes wake it. Ordinary message growth does not trigger extra reads. DesktopConversation's
older activity sampling is disabled for repository-created reader clients to avoid duplicate reads.

Error/retry lines remain terminal notices. Colour-only observations are labelled red terminal text,
not task failure. Diff deletion/addition lines, selected code prefixes and fenced blocks are excluded
where identifiable. Arbitrary terminal content cannot always be classified perfectly, so hints never
advance the domain lifecycle or trigger automatic input/answers/retries.

Context percentages retain used/left semantics. Missing, stale or malformed data is unavailable;
cumulative session tokens do not represent the context window. Completed summaries require a known
terminal summary shape and a matching observed user turn. Pi's real elapsed value can be reused;
the phone never invents an absolute completion time. One summary per observed user turn is kept in
bounded page memory; this is not complete durable historical accounting.

The independent toolbar may fade while scrolling. The list and embedded WebViews never enter that
graphics layer. Existing backdrop/overscroll protections remain unchanged. Questionnaire wrappers
are normalized only as complete valid Codex user records, preserving raw text and message identity.

## Rejected alternatives
- Treat any red pixels as definitive failure: normal code and diffs also use red.
- Start timing when a phone opens a page: produces incorrect duration after reconnect/background.
- Poll every background conversation screen: increases work without reliable historical completeness.
- Modify the desktop/Pi protocol to forward every field: outside the mobile-only scope.
- Animate/capture the entire reading view: reintroduces the known embedded WebView crash path.

## Consequences
The UI can surface currently observed hints and usage without a desktop update. Brief errors between
reads or old finished turns may be unavailable. Only tested footer formats are recognized. Page-local
summaries are not a new persisted transcript. Device validation remains necessary for actual Agent
output, font scaling, visual layout and vendor background behaviour.

## Validation
ReaderStatusTest covers footer parsing, red-text hints, invalid context values, exact completion
format, stale summaries and per-turn deduplication. DesktopRecoveryTest verifies response rejection
after Agent replacement without any input action and one-time legacy-screen fallback.
Fenced context/completion examples have a failing-then-passing regression. ReaderRedesignTest and existing folding/search/
overscroll suites cover presentation. Delivery notes record actual final results separately.

## Supersedes
None. Extends the existing reader session controls and preserves the edge-stretch crash decision.

## Revisit when
The official mobile-readable protocol exposes identity-bound error, usage and per-turn timing events;
replace terminal parsing with those authoritative data fields and migrate observed-history semantics.
