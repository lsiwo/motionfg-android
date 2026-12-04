#!/usr/bin/env python3
"""Guard allocation-light caching of shader uniform locations on the GL hot path."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PROGRAM = (ROOT / "app/java/dev/lsiwo/motionfg/GlProgram.java").read_text(encoding="utf-8")

start = PROGRAM.index("    int location(String name) {")
end = PROGRAM.index("\n    void texture(", start)
method = PROGRAM[start:end]

assert "locations.get(name)" in method, "uniform lookup must use the direct cache fast path"
assert "if (cached != null) return cached;" in method, (
    "a cached -1 location is valid and must not repeat glGetUniformLocation")
assert "int location = glGetUniformLocation(program, name);" in method
assert "locations.put(name, location);" in method
assert method.index("locations.get(name)") < method.index("glGetUniformLocation(program, name)")
assert method.index("glGetUniformLocation(program, name)") < method.index("locations.put(name, location)")
assert "computeIfAbsent" not in method, "avoid mapping-lambda dispatch on every uniform access"
print("GL uniform-location cache source guard passed: direct hit path and cached missing uniforms.")
