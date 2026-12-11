# Launcher accessibility source audit

Date: 2026-12-11  
Inspected code HEAD: `159631c94be835f6bcc8c57254d74cec61dea729`  
Scope: source-level review of `app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt` and existing emulator smoke coverage. No runtime code was changed.

## Observed positive semantics

- Main launcher navigation uses Material 3 `NavigationBarItem` with visible localized labels, selected state and click actions. The glyph is supplemental; the text label remains present.
- The legacy game/video navigation also uses labelled Material 3 `NavigationBarItem` entries.
- Option selectors use Material 3 `FilterChip` with visible text labels and selected state.
- Toggle rows expose `Role.Switch` through Compose `toggleable`; the nested visual `Switch` has no second callback, avoiding duplicate actions.
- The main capture action is a Material `Button` whose text is the current state label.
- Other observed actions use Material `Button`, `OutlinedButton`, or `TextButton` and generally render visible string-resource labels.
- The launcher logo is marked `contentDescription = null`, appropriate for a decorative image next to the visible product title.
- Existing `LauncherGlassSourceSmokeTest.py` checks source-level navigation/settings/localization/lifecycle contracts. `motionfg_launcher_smoke.py` runs on a disposable Android 14 emulator and checks visible navigation labels, clickability, selected state, large text, portrait/landscape, dark/light and Russian locale.

## Remaining evidence gap

The current emulator smoke is not a TalkBack test. It does not assert the actual accessibility-node tree for every interactive control, traversal/focus order, spoken state/value, or contrast at system accessibility settings. The source-level observations above do not prove the rendered semantics on a device. No accessibility-service session or physical-device test was run.

## Safe next action

Add an instrumentation-level accessibility audit on the disposable API 34 emulator: capture the accessibility node tree for Home, Engine, Video and Settings; verify each interactive control has a non-empty accessible name, appropriate role/state, and bounds; check keyboard/D-pad focus order where supported. Keep this test-only until observed failures are fixed and the exact-head CI passes. Do not change production UI semantics speculatively.

## Status

Source audit recorded. Added static assertions to `tests/LauncherGlassSourceSmokeTest.py` for localized navigation labels/selected state, chip labels, switch role, single toggle callback, capture-button name and decorative logo handling. The test is already invoked by the repository's `verify.sh` path. These assertions are source-contract checks only; they do not prove the rendered accessibility tree or TalkBack behavior. Accessibility qualification remains OPEN. This does not close the UI/localization P1 item, Gate 7, or release approval.


## Follow-up 2026-12-11 — emulator accessibility-node assertions added

The existing Android 14 UI smoke already saves UIAutomator hierarchy XML for each tested screen. Extended `tools/motionfg_launcher_smoke.py` so every captured Home/Engine/Settings screen also audits enabled clickable/focusable nodes:
- accessible name from node text/content-description or labelled descendants;
- valid bounds for clickable nodes;
- exposed selected/checked state and class in the report;
- fail-closed fixtures for unnamed actionable nodes and clickable nodes without bounds.

The report explicitly limits its scope to UIAutomator accessibility-node metadata. It is not TalkBack speech certification, keyboard/D-pad traversal testing, contrast qualification, or a physical-device test. The offline self-test fixtures and new emulator assertions are committed on the research branch; exact-head CI and actual emulator report are pending. No production UI code changed.
