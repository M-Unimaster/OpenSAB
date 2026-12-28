# Offline menu boundary

The common Kotlin `SessionPreview` owns one local carousel per simulated link. The
ordinary SwiftUI screen reads `session.menu` inside the existing state callback.
Each button captures the page it was drawn on. Call
`session.pressMenu(page: page, button: .next)` on the main actor and reread
`session.menu` after a successful press. Menu presses leave the session state
unchanged. Retaining an old page never gives authority over a later drawing.

## Scenario contract

* Start in Honda mode with no page. Only a confirmed simulated grant shows a page.
* Use the factory order from `domain/.../settings/RootMenuLayout.kt`. Follow
  `cluster/.../rootmenu/RootMenuPageProvider.kt` for clamped previous/next,
  an edge redraw, and a disabled inbox without a message or composer.
  Android supplies a composer through `DefaultPageProviderFactory`. The offline
  preview has no composer, so the empty inbox stays disabled here.
* Select opens an inert detail card. Back and Menu preserve the focused root entry.
  Weather and navigation use fictional examples. There are no calls,
  messages, audio operations, network requests or garage controls.
* Returning to Honda hides the page. A new hold redraws the same simulated page
  with a fresh identity, including when a hold loss is conflated. Stop invalidates
  all drawings immediately and the next session starts at the first entry.

## Integration limits

The current Android provider and its domain dependencies are JVM-only. This
fixture establishes a narrow contract for eventual extraction of their common
logic. Keep the factory order and availability tests in sync until that extraction.
It omits live feature data, custom layouts, voice, interruptions, physical input
and projection. A preview drawing is never a TFT receipt or permission to write.
The stationary A/B pilot and Android paths are untouched.

Run `./gradlew :ios:jvmTest :ios:iosSimulatorArm64Test` for the common scenarios
in `PreviewMenuTest` and the existing session lifecycle tests. Run the generated
framework with the ordinary offline client as described in [README](README.md).
`PreviewModelTests` checks delayed Swift presses. `PreviewFlowTests` covers the
English and German initial card, then opening a sample route in English, Honda
re-entry, returning to the root and a fresh start. The cards use static strings
from the local catalog. The German large-text test checks all six entries,
the arrow labels, the empty inbox, the last entry and an inert volume card.
No real feature source is queried.
