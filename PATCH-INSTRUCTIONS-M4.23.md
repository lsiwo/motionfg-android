# Patch instructions — M4.23 RC9 source release preflight

Apply this overlay to the M4.22 project root and allow files to overwrite existing files. Preserve the directory structure.

The patch contains the M4.22.1 matched-profile validator hardening plus the M4.23 runtime SHA-256 freeze guard. No files in `app/java`, `app/kotlin`, `app/assets`, or `third_party` are modified by the patch.

After applying, run:

```powershell
python .\tools\verify_source.py
python .\tools\verify_m4_runtime_freeze.py
python .\tests\RenderProfileSetValidationSmokeTest.py
python .\tests\M4_23RuntimeFreezeSmokeTest.py
```

The M4.19 runtime freeze guard is intentionally temporary. When M5 makes its first deliberate renderer/shader change, update the release scope and retire or replace this guard as part of that reviewed change.
