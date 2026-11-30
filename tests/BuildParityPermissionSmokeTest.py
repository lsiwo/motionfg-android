#!/usr/bin/env python3
"""Regression tests for strict APK permission parity and AndroidX's generated permission."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from tools.compare_build_parity import comparable_permissions  # noqa: E402

APP_ID = "dev.lsiwo.motionfg.root"
BASE = {
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION",
    "android.permission.POST_NOTIFICATIONS",
}
GENERATED = f"{APP_ID}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

legacy_core, legacy_generated = comparable_permissions({"applicationId": APP_ID}, BASE)
gradle_core, gradle_generated = comparable_permissions(
    {"applicationId": APP_ID}, BASE | {GENERATED}
)
assert legacy_core == gradle_core, "AndroidX generated permission must not change application permission parity"
assert legacy_generated == set(), "Legacy build should not invent the AGP-only generated permission"
assert gradle_generated == {GENERATED}, "Only the exact package-scoped AndroidX permission may be normalized"

# Strictness guard: any unrelated permission remains visible to parity comparison.
unexpected = BASE | {"android.permission.INTERNET"}
unexpected_core, unexpected_generated = comparable_permissions(
    {"applicationId": APP_ID}, unexpected
)
assert unexpected_core == BASE | {"android.permission.INTERNET"}
assert not unexpected_generated
assert unexpected_core != gradle_core, "An unrelated permission addition must still fail parity"

# A generated-looking permission for a different package must not be ignored.
foreign = f"other.package.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
foreign_core, foreign_generated = comparable_permissions(
    {"applicationId": APP_ID}, {foreign}
)
assert foreign_core == {foreign}
assert not foreign_generated

print("Build parity permission smoke test passed: only the exact AndroidX package-scoped generated permission is normalized.")
