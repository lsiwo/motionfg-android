# Local device captures

Raw `profile-captures` output is intentionally excluded from the public repository. Captures can contain device build fingerprints, battery state, thermal metadata and other environment-specific information. Keep them locally; publish only a reviewed, anonymized summary when needed.

The ANGLE comparison helper stores the exact prior Android ANGLE global settings in `angle-settings-backup.json` while a test is active. This file is local state and must never be committed. Always run `tools/Set-MotionFG-ANGLE.ps1 -Mode Restore` after the ANGLE candidate capture; keep the backup until restoration succeeds.

