# Rich conversation edge stretching and native WebView drawing

## Status
Implemented in preview52 after an Android 15 device reproduction. On 2026-12-01
the user replied "ok可以了" and requested this version be retained and the iteration
closed. The agent did not perform a patched-device USB replay; JVM tests and this
overall user acceptance do not certify every native GPU/notification scenario.

## Context
Preview 51 can display a Codex conversation containing inline math, then terminate
when the reader is swiped upward at the end. Existing reader protections disable
page/workspace backdrop recording and route alpha transitions.

## Evidence
On a vivo V2352A / PD2352 running Android 15, preview 51 remained open on the
conversation until an upward swipe at 18:04:40 on 2026-12-01. The process terminated
at 18:04:41. Its RenderThread reported SIGSEGV at address 0x28:
`SkSurface::getCanvas` -> `GLFunctorDrawable::onDraw` ->
`SkiaPipeline::renderLayerImpl`. Three earlier same-day crashes had the same path.
Raw device logs remain private.

`ChatTimeline` still used LazyColumn's default overscroll effect. Inspection of
the resolved Compose foundation 1.8.2 artifact shows that `StretchOverscrollNode`
records its content into a RenderNode while stretching, and directly draws content
when no stretch is active. Thus removing the two Haze sources does not remove
every recording ancestor of an inline WebView. The edge-effect attribution is a
testable hypothesis until the same physical-device gesture succeeds with the fix.

The regression test exercises the real timeline with touch scrolling and an
instrumented overscroll boundary. Before the production change, a timeline with
rich content outside the viewport incorrectly sent 111 scroll operations through
that boundary. The plain-text control passed. This test establishes the wiring
defect; it does not reproduce a native HWUI crash inside Robolectric.

## Decision
Pass a null overscroll effect to the timeline whenever its content can contain an
inline WebView. Reuse the existing recursive rich-content policy, including content
inside a collapsed process. Inspect the entire list before composing a WebView,
rather than only currently visible rows. Plain timelines retain their normal
platform effect. Normal scrolling, original messages and formula rendering remain.

## Rejected alternatives
- Disable hardware acceleration globally: unnecessarily changes every renderer.
- Remove math or truncate the answer: loses the content the user needs to read.
- Catch a Kotlin exception: the native RenderThread SIGSEGV bypasses that boundary.
- Change Android animation/GPU settings: introduces a global device workaround.
- Increase probes or wake locks: unrelated to this drawing failure.

## Consequences
Rich conversation lists no longer stretch at their top/bottom edges. They still
scroll normally. The existing backdrop/route protections remain necessary. Other
WebView surfaces and nested scroll containers require their own device evidence
before this narrow fix can be generalized.

## Validation
`ConversationOverscrollTest` covers normal scrolling without the rich list's edge
effect and retention of the effect for plain content. Existing render-policy and
conversation tests cover nested rich content and the earlier recording owners.
All 29 focused reader/policy/recovery tests passed. Preview52 assemble/lintVital,
native APK audit and signature verification passed. User feedback closed this
iteration. If it recurs, device replay should include bottom/top gestures, scrolling
through formulas, opening/closing the full reader and switching sessions.

## Supersedes
None. Complements the recording boundaries in
`../pi-reader/2026-11-29-webview-backdrop-crash.md`.

## Revisit when
The exact device/WebView/HWUI path supports recording rich content without crashing,
or device replay contradicts the edge-stretch hypothesis. Do not restore stretching
based only on browser/JVM results.
