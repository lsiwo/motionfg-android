# Patch application — M4.22

This patch upgrades a project tree based on the M4.19 full source archive to M4.22. It is an overlay patch; it contains no file deletions.

1. Make a backup of the project folder.
2. Extract `MotionFG-M4.22-Matched-Device-Profile-Validation-Patch.zip` into the project root and allow existing files to be replaced.
3. Keep the complete directory structure (`tools/`, `tests/`, and project-root Markdown files).
4. Run the local source checks:

```powershell
python .\tools\verify_source.py
python .\tests\RenderProfileComparisonToolSmokeTest.py
python .\tests\DeviceProfileCaptureKitSourceSmokeTest.py
python .\tests\RenderProfileSetValidationSmokeTest.py
```

For a new checkout or when any previous source was independently modified, prefer the full M4.22 archive instead of an overlay patch.

This patch adds host-side profile analysis/capture validation only. It does not change renderer runtime behavior or shaders. It does not include real device benchmark logs.
