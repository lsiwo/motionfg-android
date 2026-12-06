#!/usr/bin/env python3
"""Guard the persisted AMOLED/Light theme and keep appearance changes out of the renderer."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MAIN = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MainActivity.kt").read_text(encoding="utf-8")
UI = (ROOT / "app/kotlin/dev/lsiwo/motionfg/MotionComposeUi.kt").read_text(encoding="utf-8")
GRADLE = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
MANIFEST = (ROOT / "app/AndroidManifest.xml").read_text(encoding="utf-8")

checks = {
    "changing theme refreshes overlay without restarting capture": "MotionOverlay.getActive()?.refreshTheme()" in MAIN and "void refreshTheme()" in (ROOT / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8"),
    "in-game overlay applies the saved appearance mode": "Ui.applyTheme(this)" in (ROOT / "app/java/dev/lsiwo/motionfg/MotionOverlay.java").read_text(encoding="utf-8") and "static void applyTheme(Context context)" in (ROOT / "app/java/dev/lsiwo/motionfg/Ui.java").read_text(encoding="utf-8"),
    "theme state is propagated to the Compose theme": "MotionFgTheme(uiState.themeMode)" in MAIN and "fun MotionFgTheme(mode: Int" in UI,
    "theme is persisted": 'prefs.edit().putInt(key, value).apply()' in MAIN and '"theme_mode"' in MAIN,
    "appearance does not restart capture": (
        'if (key == "theme_mode") MotionOverlay.getActive()?.refreshTheme()' in MAIN
        and 'else if (key != CaptureService.SPATIAL_PRESET) notifyRunningService()' in MAIN
    ),
    "two theme choices are exposed": 'R.string.theme_amoled' in UI and 'R.string.theme_light' in UI,
    "Android Monet dynamic colors are used": 'dynamicLightColorScheme(context)' in UI and 'dynamicDarkColorScheme(context)' in UI,
    "dynamic theme resolution is memoized": 'remember(context, mode)' in UI and 'remember(monetScheme, mode)' in UI and 'remember(monetScheme, palette)' in UI,
    "AMOLED palette uses true black": 'background = Color(0xFF000000)' in UI,
    "system bar icon contrast follows selected theme": 'SYSTEM_UI_FLAG_LIGHT_STATUS_BAR' in UI and 'SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR' in UI,
    "adaptive launcher icon is registered": 'android:icon="@mipmap/ic_launcher"' in MANIFEST,
    "version is 1.5.2": 'versionCode = 52' in GRADLE and 'versionName = "1.5.2"' in GRADLE,
}
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("Theme source guard failed: " + ", ".join(failed))
print("Theme source guard passed: persistent AMOLED/Light, Monet accents, system bars, adaptive icon and 1.5.2 version.")
