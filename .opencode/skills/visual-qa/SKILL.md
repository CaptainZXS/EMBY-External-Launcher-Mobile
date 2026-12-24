---
name: Android Visual QA & Device Inspection
description: >-
  Verify rendered Android UI on a real device or emulator — screenshots, UI hierarchy and
  semantics inspection, overlay/inset checks, contrast and accessibility audits, Figma
  comparison, and iterative visual refinement. Use after UI changes, before reporting visual
  work complete, or when investigating layout/overlap/crash issues.
license: MIT
metadata:
  author: project-local
  source: custom
---

# Android Visual QA & Device Inspection

Visual correctness is verified against the **rendered app**, not assumed from source code.
This project has a documented history of overlay/inset regressions (`UI_ARCHITECTURE_AUDIT.md`),
so visual QA is mandatory for UI tasks whenever a device or emulator is available.

## Tooling

Primary: `androidbuild` MCP server (`@asjackson/androidbuild-mcp`, configured project-locally).
Relevant tools (names in Code Mode: `tools.androidbuild.*`):

- `doctor`, `list_devices`, `list_avds`, `boot_emulator` — environment and device readiness.
- `build_app` — debug APK (returns compact `file:line` errors); `get_apk_path` — locate APK.
- `install_app`, `snapshot_ui`, `screenshot` (with `annotate: true`), `tap_element`, `tap`,
  `scroll`, `swipe`, `wait_for_ui`, `key_press` — navigation and inspection.
- `get_logs`, `get_crash_logs`, `start_log_capture`, `stop_log_capture` — crash and runtime logs.
- `set_appearance`, `statusbar_demo_mode`, `set_emulator_location` — reproducible screenshots.
- `test_app`, `test_instrumented`, `lint` — functional and static checks.

**Do NOT automatically launch the application.** The user manually tests the APK unless they
explicitly instruct you to install/launch/drive it. Only build the debug APK by default. If the
user explicitly authorizes device inspection, use screenshot/snapshot on an already-running app
or ask before launching.

## Inspection checklist

1. **Build & install readiness:** `doctor`, then `build_app` (debug variant). Confirm APK path.
2. **Capture evidence:** `screenshot` on each key route and state (Home, Libraries, Details,
   Shorts vertical + horizontal, Settings, Login/Offline, dialogs, player controls), plus
   landscape/foldable or small/large screen where relevant.
3. **Structure via semantics:** `snapshot_ui` to read named elements, bounds and tap centers.
   Prefer `snapshot_ui` or `screenshot { annotate: true }` + `tap_element` over guessed pixels.
4. **Insets & overlays (project-specific regression guards):**
   - Bottom navigation bar mounted on every route, never conditionally dropped.
   - Content reserves `LocalEmbyContentBottomInset` (`68 dp` + system navigation bar inset);
     no FAB/HUD/pill overlaps the bar or obscured controls (see `UI_ARCHITECTURE_AUDIT.md`).
   - Back slot replaces the active destination in place; system back pops the real
     `NavController` stack; nested library folders preserve scroll position on return.
   - Top bar compact, no status-bar/cutout overlap, readable system-bar icons (edge-to-edge).
5. **Design system consistency:** colors/type/radii/spacing/glass only from `EmbyDesign`;
   no stray hardcoded colors, duplicated shadows, or competing nav styles. Compare with Figma
   when a design link is provided (`figma` MCP server → `design-system` mapping table).
6. **State coverage:** loading skeletons, empty, error, offline/cached, long titles/overviews,
   missing artwork, slow network, signed-out and reconnect states.
7. **Accessibility:** TalkBack content descriptions, >= 48dp targets, WCAG AA text contrast
   (including text over artwork scrims), focus order, and reduce-motion behavior.
8. **Logs:** `get_crash_logs` / `get_logs` for exceptions, recomposition warnings, or adb errors
   after each interaction pass.

## Refinement loop

1. Record concrete discrepancy (route, device/size, expected vs observed, screenshot/element).
2. Identify the owning source file(s) and token/component; fix at the design-system or layout
   root rather than patching pixels in one screen.
3. Rebuild debug APK, re-run relevant unit tests / lint, and re-capture the same screenshot for
   a before/after comparison. Repeat until visually consistent.
4. Report verification results, residual limitations, and never claim visual verification if no
   device screenshot was captured (state "device access unavailable" explicitly).

## Related skills

`design-system`, `ui-ux-design`, `jetpack-compose` (REVIEW MODE), `edge-to-edge`, `adaptive`,
`android-kotlin-testing`.
