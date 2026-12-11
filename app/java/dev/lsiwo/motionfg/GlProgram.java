package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

import android.content.res.AssetManager;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class GlProgram {
    private final int program;
    private final GlTextureState textureState;
    private final GlProgramState programState;
    private final GlUniformState uniformState;
    private final Map<String, Integer> locations = new HashMap<>();
    private float[] learnedMotionSnapshot;

    GlProgram(AssetManager assets, int vertex, String colorFunctions, String fragmentFile,
            GlTextureState textureState, GlProgramState programState,
            GlUniformState.Counters uniformCounters) throws IOException {
        this(assets, vertex, colorFunctions, fragmentFile, textureState, programState, uniformCounters, false);
    }

    GlProgram(AssetManager assets, int vertex, String colorFunctions, String fragmentFile,
            GlTextureState textureState, GlProgramState programState,
            GlUniformState.Counters uniformCounters, boolean learnedFlow) throws IOException {
        if (learnedFlow && !"engine_flow.frag".equals(fragmentFile))
            throw new IllegalArgumentException("Learned variant requires the flow shader");
        if (textureState == null) throw new IllegalArgumentException("Texture state cache is required");
        if (programState == null) throw new IllegalArgumentException("Program state cache is required");
        if (uniformCounters == null) throw new IllegalArgumentException("Uniform counters are required");
        this.textureState = textureState;
        this.programState = programState;
        this.uniformState = new GlUniformState(uniformCounters);
        // Ordinary GLES/diagnostic sessions do not compile learned inference.
        String fragment = load(assets, fragmentFile);
        if (learnedFlow) {
            String version = "#version 300 es\n";
            if (!fragment.startsWith(version)) throw new IOException("Unexpected flow shader version");
            fragment = alignLearnedParentGeometry(fragment);
            fragment = version + "#define MOTIONFG_LEARNED_RESEARCH 1\n"
                    + fragment.substring(version.length());
        }
        if (fragment.contains("/* COLOR_FUNCTIONS */")) {
            fragment = fragment.replace("/* COLOR_FUNCTIONS */", colorFunctions);
        }
        int frag = compile(GL_FRAGMENT_SHADER, fragment, fragmentFile);
        program = glCreateProgram();
        glAttachShader(program, vertex);
        glAttachShader(program, frag);
        glLinkProgram(program);
        glDetachShader(program, vertex);
        glDetachShader(program, frag);
        glDeleteShader(frag);
        int[] linked = new int[1];
        glGetProgramiv(program, GL_LINK_STATUS, linked, 0);
        if (linked[0] == 0) {
            String log = glGetProgramInfoLog(program);
            programState.invalidateProgram(program);
            glDeleteProgram(program);
            throw new IllegalStateException(fragmentFile + ": " + log);
        }
    }

    private static String alignLearnedParentGeometry(String fragment) throws IOException {
        String anchor = "        vec4 coarseSample = texelFetch(coarseFlow, coarseTile, 0);";
        String correction = "#ifdef MOTIONFG_LEARNED_RESEARCH\n"
                + "        // Pyramid reduction maps destination pixel p to source pixel 2*p.\n"
                + "        // Assign the actual child center to its parent tile; normalized\n"
                + "        // grid indices can select the next tile too early on odd grids.\n"
                + "        coarseTile = clamp(center / (2 * safeTileSize), ivec2(0), coarseSize - ivec2(1));\n"
                + "#endif\n";
        int start = fragment.indexOf(anchor);
        if (start < 0 || fragment.indexOf(anchor, start + anchor.length()) >= 0
                || fragment.contains(correction)) {
            throw new IOException("Unexpected learned flow parent geometry contract");
        }
        return fragment.substring(0, start) + correction + fragment.substring(start);
    }

    static String load(AssetManager assets, String file) throws IOException {
        try (InputStream input = assets.open("shaders/" + file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static int compile(int type, String source, String name) {
        int shader = glCreateShader(type);
        glShaderSource(shader, source);
        glCompileShader(shader);
        int[] compiled = new int[1];
        glGetShaderiv(shader, GL_COMPILE_STATUS, compiled, 0);
        if (compiled[0] == 0) {
            String log = glGetShaderInfoLog(shader);
            glDeleteShader(shader);
            throw new IllegalStateException(name + ": " + log);
        }
        return shader;
    }

    void use() {
        if (programState.needsUse(program)) {
            glUseProgram(program);
            programState.markUsed(program);
        }
    }

    /** Clear cached uniform values after a failed GL pass may have left driver state uncertain. */
    void invalidateUniformState() {
        uniformState.invalidateAll();
        learnedMotionSnapshot = null;
    }

    int location(String name) {
        return locations.computeIfAbsent(name, key -> glGetUniformLocation(program, key));
    }

    void texture(String name, int unit, int target, int id) {
        if (textureState.needsActivate(unit)) {
            glActiveTexture(GL_TEXTURE0 + unit);
            textureState.markActivated(unit);
        }
        if (textureState.needsBind(unit, target, id)) {
            glBindTexture(target, id);
            textureState.markBound(unit, target, id);
        }
        integer(name, unit);
    }

    void integer(String name, int value) {
        int uniformLocation = location(name);
        if (uniformState.needsIntWrite(uniformLocation, value)) {
            glUniform1i(uniformLocation, value);
            uniformState.markIntWritten(uniformLocation, value);
        }
    }

    void scalar(String name, float value) {
        int uniformLocation = location(name);
        if (uniformState.needsFloatWrite(uniformLocation, value)) {
            glUniform1f(uniformLocation, value);
            uniformState.markFloatWritten(uniformLocation, value);
        }
    }

    void vector(String name, float x, float y) {
        int uniformLocation = location(name);
        if (uniformState.needsVec2Write(uniformLocation, x, y)) {
            glUniform2f(uniformLocation, x, y);
            uniformState.markVec2Written(uniformLocation, x, y);
        }
    }

    /** Dedicated MFM1 array writer. Snapshot belongs to the linked program,
     * not either direction's flow owner; reset invalidates it with other uniforms.
     */
    void learnedMotionWeights(float[] values) {
        if (values == null || values.length != 97)
            throw new IllegalArgumentException("Invalid MFM1 uniform count");
        if (java.util.Arrays.equals(learnedMotionSnapshot, values)) return;
        for (float value : values) {
            if (!Float.isFinite(value) || Math.abs(value) > 100f)
                throw new IllegalArgumentException("Invalid MFM1 uniform coefficient");
        }
        int uniformLocation = location("motionWeights[0]");
        if (uniformLocation < 0) throw new IllegalStateException("Learned flow shader unavailable");
        float[] snapshot = values.clone();
        learnedMotionSnapshot = null;
        glUniform1fv(uniformLocation, snapshot.length, snapshot, 0);
        GlContext.checkGlError(glGetError(), "learned motion uniform upload");
        learnedMotionSnapshot = snapshot;
    }

    void matrix4(String name, float[] values, int offset) {
        int uniformLocation = location(name);
        if (uniformState.needsMat4Write(uniformLocation, values, offset)) {
            glUniformMatrix4fv(uniformLocation, 1, false, values, offset);
            uniformState.markMat4Written(uniformLocation, values, offset);
        }
    }
}
