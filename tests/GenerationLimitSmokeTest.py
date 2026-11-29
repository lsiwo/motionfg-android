from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app"
limits = (APP / "java/dev/lsiwo/motionfg/GenerationLimits.java").read_text(encoding="utf-8")
settings = (APP / "java/dev/lsiwo/motionfg/RenderSettings.java").read_text(encoding="utf-8")
pacer = (APP / "java/dev/lsiwo/motionfg/FramePacer.java").read_text(encoding="utf-8")
ui = (APP / "java/dev/lsiwo/motionfg/Ui.java").read_text(encoding="utf-8")
strings = (APP / "res/values/strings.xml").read_text(encoding="utf-8")

assert "MAX_GENERATED_FRAMES = 5" in limits
assert "MAX_FACTOR = MAX_GENERATED_FRAMES + 1" in limits
assert "MAX_FACTOR = GenerationLimits.MAX_FACTOR" in settings
assert "MAX_ADAPTIVE_PHASES = GenerationLimits.MAX_FACTOR" in pacer
assert '"×5", "×6"' in ui
assert "high_multiplier_load_warning" in strings
assert (APP / "assets/shaders/scene.frag").is_file()

# Proprietary desktop runtimes and opaque NRX packages are not redistributable
# project inputs. Keep this check broad enough to catch them anywhere in source.
forbidden_suffixes = {".dll", ".nrx"}
for path in ROOT.rglob("*"):
    if not path.is_file():
        continue
    if any(part in {".git", ".gradle", "build", "out", "__pycache__"} for part in path.parts):
        continue
    assert path.suffix.lower() not in forbidden_suffixes, f"Forbidden proprietary payload: {path.relative_to(ROOT)}"

assert not (ROOT / "third_party/apex_neural_rendering_fg").exists()
print("Generation/licensing smoke test passed: ×6 ceiling preserved; proprietary DLL/NRX payload absent")
