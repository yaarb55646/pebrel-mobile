# WebView GL functor crash inside backdrop recording

## Status
Native crash reproduced on the user's Android15 phone running preview47. Preview48 removes
reader backdrop capture and alpha route transitions; post-fix phone acceptance is pending manual installation.

## Context
Inline rich messages introduced native WebViews inside a Compose conversation LazyColumn.
The existing glass system records both the whole workspace (for modal sheets) and each page's
scroll content (for floating bars). Earlier JVM and browser tests never exercised this device GPU path.

## Evidence
Device V2352A / PD2352, Android15, Google WebView151.0.7922.199, preview47.
Crash buffer and application exit history contain repeated native SIGSEGVs in RenderThread:
`SkSurface::getCanvas` → `GLFunctorDrawable::onDraw` → `SkiaPipeline::renderLayerImpl`.
The foreground app was reproduced crashing while scrolling backward from a plain response into
the user's calculus message; the fault address was0x28, the same as earlier reports.
This establishes a native GPU draw failure, not a failed model request or an absent Markdown record.
The attribution to offscreen recording is supported by this stack and the actual Haze ancestors,
but requires the user's post-fix replay before calling the root cause conclusively resolved.

## Decision
Add an explicit opt-out for GlassPage backdrop sampling, selected whenever a conversation contains
rich assistant content, including content nested inside a collapsed process. Use the existing
translucent surface fallback, retaining text contrast and the surrounding controls.

Disable the workspace-level overlay recording for WebView routes (`conversation`, `ssh_chat`,
`file`, `sftp_file`). Evaluate both current and target routes using the same navigation transition
that owns AnimatedContent, so an outgoing reader cannot be captured after the target changes.
Use no alpha/slide transition across reader boundaries: fading a WebView can introduce another
offscreen surface even after the two explicit Haze sources are removed.

Keep hardware rendering and offline KaTeX; do not disable GPU acceleration for the whole app,
replace the WebView package, alter device animation/blur settings, or change proxy/VPN settings.
User requests manual APK installation; USB is for diagnosis only after that instruction.

## Rejected alternatives
- Catch an exception around WebView: this native SIGSEGV is not a recoverable Kotlin exception.
- Remove formula rendering: would avoid the requested feature rather than make its draw path compatible.
- Remove only the list's Haze source: the workspace overlay source still records the same WebView.
- Claim browser/JVM tests prove the crash fixed: neither exercises this phone's HWUI renderer.
- Render backtick-enclosed LaTeX command examples as math: code examples intentionally preserve source.

## Consequences
Reader bars/sheets use the existing solid/translucent fallback instead of live background blur.
Reader route navigation has no fade/slide; other pages keep their normal effects.
Long messages still use the bounded inline surface with a full-message reading entry.

## Validation
Regression fixtures use the actual non-sensitive calculus answer, with its final numbered checklist.
Tests verify rich detection, original code spans, closing text preservation, and both sampling owners
being absent even when the host reports Blur capability. Browser verification renders the actual
HTML through bundled fonts/KaTeX and reaches its ending; it is not native-GPU acceptance.
Physical post-fix verification: install preview48 manually, repeat the same scroll in both directions,
open/close the full reader and return to the terminal; confirm no new crash with USB logs.

## Supersedes
Updates the render-composition decision in `2026-11-28-shared-reader.md`.

## Revisit when
The platform/WebView/Haze combination can demonstrably record GL functors safely on affected devices.
Restore visual effects only with a real native-device negative/positive regression.
