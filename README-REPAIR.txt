MotionFG RC9 M4.4 — missing source files repair

Extract this archive into the ROOT of the existing project directory and allow
it to overwrite files only if prompted. It restores two Java source files that
are present in the complete M4.4 project but missing from the reported build:

  app/java/dev/lsiwo/motionfg/GlVideo.java
  app/java/dev/lsiwo/motionfg/GlProgramState.java

This is a targeted repair only; it is not a complete project archive and is not
a substitute for the full M4.4 ZIP. Do not extract into the app/ directory;
extract into the directory containing settings.gradle.kts and gradlew.bat.
