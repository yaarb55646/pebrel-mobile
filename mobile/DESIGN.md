# Mobile interface principles

Scope: Android session overview, terminal/conversation views and message composition.
These are constraints for ongoing UI work, not a claim that every existing screen
has already been audited. The current implementation uses Jetpack Compose and
Material 3; the terminal and rich reader retain their existing rendering paths.
These notes describe the Next58 preview as of 2026-12-05. See the [project overview](../README.md) for subsequent changes.

## Component ownership

- Prefer library controls for selection, menus, dialogs, lists and buttons. Keep
  business wrappers small; let the library own focus, semantics and press feedback.
- `HomeScreen` uses full-width session rows stacked vertically, following the
  user's next55 design choice, refined in next56. Rows retain title, Agent/host and path; the entire
  row opens its exact target. Status dots belong at the avatar's bottom-right,
  with an accessibility description and no separate state groups.
- A connected computer uses a compact status control. Connection management and
  reconnect remain reachable; SSH hosts and the local terminal are under Advanced
  tools. Supported desktop Agent rows open reading directly; back returns home.
- `SessionModeTabs` uses Material single-choice segmented buttons. Conversation
  and terminal are related views of the same pane, not separate application tabs.
  Only a change in selection navigates. Unsupported direct SSH sessions do not
  receive a nonfunctional conversation switch.
- `CommandComposer` owns draft and send state. Conversation typography is
  proportional; code and terminal input use the configured terminal face.
- Theme, typography and shapes belong to `PebrelTheme`. Screens consume semantic
  roles instead of defining private color schemes. The rich reader receives the
  same roles through `ReaderColors`.

## Organization and geometry

Apply the Apple HIG principles of grouping related controls, a clear content
hierarchy and progressive disclosure while retaining Android platform behavior.

- Separate navigation, content and input. Give each region one clear purpose.
- Grow session rows with font size. Do not restore separate home SSH/computer
  sections or the horizontal preview gallery without a new user requirement.
- Reserve the same title, subtitle and path line positions for each row, including
  an empty path. Keep icons/status/chevrons fixed. Long titles use a single bounded
  marquee region, delayed and limited to three traversals per visible appearance;
  stop it offscreen, in the background, when unfocused or with system animations disabled.
- Keep tool output collapsed until requested. Assistant prose remains a readable
  document; user messages receive a distinct surface without enclosing every reply.
- Use theme shape roles: small (14 dp) for grouped mode controls, large (20 dp)
  for the conversation composer. User messages have a right-aligned labelled
  surface; AI replies start with a rounded-square avatar above full-width content.
  These are local design choices, not Apple constants.
- Do not infer Apple's continuous-corner geometry from a numeric radius or claim
  that Android rounded rectangles reproduce UIKit rendering exactly.
- Prefer spacing and a quiet separator to nested cards, decorative badges or
  repeated borders. Glass effects require a functional reason and measured cost.

## Color and state

- Use MintLight on fresh installs; preserve saved themes and the system-follow option.
- Preserve all registered palettes. Rust theme
  definitions remain the palette authority; Android assets are generated from it.
- Distinguish background, raised/selected surface, primary/secondary text, border,
  action and error. A semantic name alone does not prove sufficient contrast.
- Radix's role-based color scales and Apple's semantic labels/materials are useful
  references for future palette work. They are not new installed themes.
- Selection must be visible without relying on hue alone. State needs readable
  text; an animated dot is insufficient.
- Prefer one primary action. Destructive actions remain explicit and distinguishable.

## Continuity and perceived speed

- Preserve unchanged message DOM, selection, expanded tools and scroll anchors.
  Follow new output only near the end and while no text is selected.
- Keep transcript and draft visible during disconnect/reconnect. A connection
  status must describe what is known, not imply successful execution.
- Sending clears a matching draft only after acknowledgment. Unknown delivery
  must remain uncertain; reconnect must not automatically repeat a command.
- Keep expensive parsing/rendering out of the input path. Do not add whole-page
  transitions or repeated highlighting for background transcript updates.
- The current conversation transport still polls. DOM reuse is not a claim of
  event-driven transport, 120 fps, or measured network-latency improvement.
- Desktop/Pi history uses a bounded 640-row/1-MiB browsing window. Loading older
  pages keeps the older side; return to latest explicitly leaves that window.
  A disjoint catch-up page cannot silently skip the missing middle. A user reading
  history owns the window, so incoming output cannot evict its visible anchor.
- History requests have their own busy state and progress near the button. Reject
  nonadvancing cursors and bound automatic traversal of empty visible pages.
- Retain message key, scroll offset and follow intent separately from the connection.
  Restore after real rows exist, not from an empty asynchronous layout. Restoration
  needs the referenced history to remain available; cache eviction/process death
  can require fetching it again. No write rights come from a reading bookmark.
- Pi re-entry can show bounded cached text before refreshing. Strip stale prompts,
  send permissions and runtime state, and clear old text on re-pairing. This is not
  homepage prefetch or a promise of instant first entry.

## Reader tools and session controls

The local next54 reader adds search, session controls and workspace change preview.
Search covers loaded message text and tool input/output; filters use recorded message
types and explicit failures. Navigation keeps source message IDs, expands the relevant
group and rechecks identity. Copy/share exports one selected excerpt on user action.

`ReaderTerminalPanel` reuses the real terminal for questions/approvals, messages/queues
and advanced menus. Bind its target to the reading Agent plus desktop process,
connection generation, window and pane. Input waits for a fresh observation frame,
is checked again before transport writes, and loses permission when the panel closes.
Raw terminal input does not provide a structured, atomic question-ID answer contract.

The next57 terminal defaults to local browsing. Primary-screen history uses a bounded
multi-page cache and nearby prefetch; cached drag frames do not wake a remote read.
An explicit Remote wheel mode controls applications that own their full-screen content.
Returning to browse, backgrounding or losing permission cancels unsent wheel work.
The phone cannot reconstruct an application's undisclosed history from screen snapshots.

The next58 UI update (2026-12-05) keeps scrolling choices
live in the terminal header menu, including the reader panel's existing header.
Immersive mode retains a corner menu without adding a toolbar row. Normal history
hides the inapplicable computer-scroll option. Progress, history retry and an active
computer-scroll indicator overlay the grid without changing its height; the indicator
also returns to local scrolling. The failure card is width-limited and dismissible;
the menu retains its explanation and retry action after dismissal. Manual retry
restores visible feedback even if the reader repeats the same failure. Input authorization and wheel cancellation retain
their existing owner and lifecycle rules.

The next58 mode guide lives in that menu. It reports normal/full-screen/unknown
capability from received history metadata independently of Agent identity, then
shows Pi/Codex/Claude-specific instructions. The guide only copies commands and
explains their input surface, resume path and version differences; it never sends
them or changes computer settings. Unknown Agents receive no guessed command.
If the first history read after resuming the same owner fails, the last frame and
text remain visible at the saved viewport. Fresh input observation is still withheld
until a validated read; another owner or connection generation cannot inherit that frame.

Reader-embedded terminal chrome follows the phone theme, keeps one header and one
shortcut toolbar, and preserves the remote grid's actual colors. Full-screen reader
dialogs use explicit edge-to-edge layout with one safeDrawing/IME inset owner. Read
ownership is distinct from fresh input permission: errors remain visible for retry,
cached frames stay read-only, and a new connection rejects old frame/viewport callbacks.
Same-observer restoration retains physical row position; cache eviction or desktop
history clearing can limit restoration. See the [terminal history decision](../architecture/notes/mobile/android/ui/2026-12-04-terminal-local-history.md).

The next56 Codex/Claude reader can send a single-line supplement while working via
the existing terminal channel, after checking current conversation identity/state
and a fresh screen. Recheck ownership at dispatch, await its receipt and retain a
draft on unknown results. The Agent owns immediate-versus-queued handling. Multiline
supplements remain drafts with a remote-terminal explanation; do not split them into
Enter keystrokes. Pi keeps its existing followUp semantics, not native immediate steer.

Terminal and Git panels pause transcript polling while open; closing refreshes the
reader, and closing terminal controls releases observation. Keep terminal-panel drafts
separate from the reading composer. Git preview uses an independent read-only controller,
shows current local workspace status/diff and hides history and mutations. Changes can
include manual or other-session edits; desktop SSH destinations do not inherit local Git.

The separate next56 turn-end file card uses full paths and positively confirmed tool
records. Its read-only preview shows recorded patches or before/after snippets in
operation order; it does not read current disk content as a historical snapshot.
Unknown receipts, shell/indirect tools and partial history can leave incomplete coverage.
HTML rendering, downloading, rollback and commit actions are outside this feature.

See the [reader session-control decision](../architecture/notes/mobile/android/ui/2026-12-03-reader-session-controls.md)
for identity and lifetime ownership.

The next55 reader keeps search in one toolbar and moves terminal, Git, immersive,
sessions and Pi pairing repair into its menu. Only the toolbar fades while scrolling;
WebView content retains the existing backdrop, overscroll and animation protections.
Tool icons, text, state and chevrons use fixed columns without nested group indentation.
Codex/Claude/Pi share process-folding rules; missing final-response metadata is not
permission to hide intermediate prose, errors or unanswered questions.

One local rounded-square avatar per Agent kind supplies home, reader and settings.
Photo selection opens a drag/pinch crop with reset, confirm and cancel; preserve the
old avatar until confirmation. The launcher icon is a separate resource.
Valid complete Codex
questionnaire answer envelopes display question/answer text with an expandable original.
Context percentage and observed completion summaries retain the
[status observation decision](../architecture/notes/mobile/android/ui/2026-12-03-reader-terminal-observations.md).
Next56 no longer promotes colour alone into a hint: accept supported diagnostic formats,
distinguish retry/error styles and hide detail text until explicitly expanded.
They do not establish task failure, full historical timing or guaranteed background 429 alerts.

Missing Agent session identity receives an explanation and a recheck action, not a
cwd-based guess. Official-desktop recovery failure and missing compaction provenance
remain desktop issues; the reader must not hide ordinary English prose to approximate
summary filtering. Ownership and lifetime rationale is in the
[next56 decision](../architecture/notes/mobile/android/ui/2026-12-04-reader-history-and-supplements.md).

## Platform and acceptance

- Android controls use Android semantics, back handling and at least 48 dp targets
  for the new segmented controls. HIG's 44 pt recommendation is not a dp conversion.
- Respect keyboard insets, font scaling, reduced motion and TalkBack. Preserve
  selection and drafts when changing modes or restoring connectivity.
- Check narrow (320 dp), ordinary phone and larger widths, both light/dark themes,
  long titles and 2× text. Native screenshots, browser reader checks, compilation
  and device interaction tests are distinct evidence; report which actually ran.
- Native direct SSH does not yet expose structured chat. Desktop-owned SSH chat
  depends on recognized agent/session metadata and an authenticated transcript reader;
  terminal escape sequences alone are not a conversation protocol.

## References

- [Apple HIG: Layout](https://developer.apple.com/design/human-interface-guidelines/layout)
- [Apple HIG: Segmented controls](https://developer.apple.com/design/human-interface-guidelines/segmented-controls)
- [Apple HIG: Buttons](https://developer.apple.com/design/human-interface-guidelines/buttons)
- [Apple HIG: Color](https://developer.apple.com/design/human-interface-guidelines/color)
- [Apple HIG: Materials](https://developer.apple.com/design/human-interface-guidelines/materials)
- [Compose Material 3](https://developer.android.com/develop/ui/compose/designsystems/material3)
- [Radix Colors: scale roles](https://www.radix-ui.com/colors/docs/palette-composition/understanding-the-scale)
