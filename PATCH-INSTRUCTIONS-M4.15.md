# M4.15 patch instructions

This patch applies **only to the complete MotionFG RC9 M4.14 source tree**.

1. Keep a backup of the M4.14 project.
2. Extract this ZIP into the M4.14 project root, preserving the directory structure and allowing the included files to overwrite their M4.14 counterparts.
3. Do not apply this patch to M4.13 or an older milestone.
4. Run `python tools/verify_source.py` and the project's verification/build commands after applying it.

The full M4.15 archive is the safer option when the current project tree may be incomplete or contain local modifications.
