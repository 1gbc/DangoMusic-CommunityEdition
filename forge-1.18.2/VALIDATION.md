# Forge 1.18.2 Validation

This file records the earlier 0.6.7 port. For the current shared builders, see the
[verification guide](../docs/MULTIVERSION.md#验证). The PowerShell artifact command now
delegates to the shared Python 3.11+ verifier.

Target: Minecraft 1.18.2, Forge 40.3.11, Java 17.
CE baseline: `c1b4aa8d33489fe65f72820b7b8c34651abc5033` (0.6.7).

The Gradle `test` task covers Mojang/JOML matrix round trips, perspective lyric bounds,
singular cameras, persisted keyboard mappings, and music room persistence across saves.
It also checks contiguous relay assembly, malformed chunks, canceled downloads, reused
transfer IDs, logout/world isolation, concurrency limits and download failures.
A classloader test rejects client/graphics classes while resolving server components
and initializing server configuration/state; it does not emulate Forge mod construction.
The separate `renderTest` task links all seven bundled shader programs and verifies actual
pixel output through the port's drawing code in a hidden OpenGL context.

`build` publishes the two Windows helpers, embeds them, shades runtime dependencies and
reobfuscates the installable JAR for Forge. The unshaded `-dev.jar` is not an installation artifact.

## Recorded Results (2026-12-04)

- Windows, Oracle JDK 17.0.1, Forge 40.3.11: `build renderTest runData` passed.
- Sixteen regression tests and one OpenGL smoke test passed, with zero failures.
- `runData` constructs the mod and registers its events/channel under the actual
  Forge launcher without creating a window. Forge 1.18.2 runs datagen with `Dist.CLIENT`;
  this is not a client setup/render loop or dedicated-server initialization test.
- Fixed the preview calling `MouseHandler.grabMouse()`, which in 1.18.2 invokes
  `setScreen(null)` and immediately removes the preview. The replacement uses the
  game's cursor-mode API; entering/leaving still needs in-game acceptance.
- Relay workers now return results to the server tick. Canceled or previous-world
  jobs cannot repopulate transfers/cache, and old workers remain counted until they exit.
- The additional gravity-rain case runs the upstream tokenization, physics and surface-probe checks,
  and verifies local text extrusion. The OpenGL test also checks the ring's opaque peak,
  feathered edge and open center.
- OpenGL test renderer: NVIDIA GeForce RTX 5070 Ti Laptop GPU. No visible window or host input was used.
- Apple helper UTF-8 bootstrap checks passed (two headless cases).
- Bilibili helper checks passed for web danmaku, compression, replay and room input.
- `runServer --nogui` reached the EULA check and exited normally with `eula=false`.
  This verifies launcher setup only: Forge constructs mods after that gate, so it does
  not establish dedicated-server mod initialization or multiplayer compatibility.
  Forge's GameTest server uses the same EULA gate and was not used to bypass it.
- `Verify-Artifact.ps1` checks duplicate ZIP entries, Java 17 bytecode compatibility,
  relocated dependencies, incompatible platform references, strict UTF-8 JSON and both helper bundles.

These checks do not constitute account-based or multiplayer gameplay acceptance.
No music service credentials or existing Minecraft instances are used by the tests.

Manual acceptance on a disposable Minecraft 1.18.2 Forge instance remains necessary:

- Open with M, search, log in, play, pause, seek and advance the queue.
- Check Chinese input and every settings page at multiple GUI scales.
- Check 3D/cockpit/wall/gravity-rain lyrics, text depth, ripples, wall occlusion, bloom, HUD dragging and F1 policies.
- Enter and exit the preview camera, including focus loss, death and world changes.
- Check optional channel absence, mixed client/server installation and two-player rooms.
- Check Windows Apple Music/WebView2 and Bilibili live integrations with authorized accounts.
