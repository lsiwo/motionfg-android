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

    GlProgram(AssetManager assets, int vertex, String colorFunctions, String fragmentFile,
            GlTextureState textureState, GlProgramState programState,
            GlUniformState.Counters uniformCounters) throws IOException {
        if (textureState == null) throw new IllegalArgumentException("Texture state cache is required");
        if (programState == null) throw new IllegalArgumentException("Program state cache is required");
        if (uniformCounters == null) throw new IllegalArgumentException("Uniform counters are required");
        this.textureState = textureState;
        this.programState = programState;
        this.uniformState = new GlUniformState(uniformCounters);
        String fragment = load(assets, fragmentFile);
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
    }

    int location(String name) {
        // Avoid invoking a mapping lambda on every uniform access in the render hot path.
        // A cached -1 is still a valid lookup result and must not trigger another GL query.
        Integer cached = locations.get(name);
        if (cached != null) return cached;
        int location = glGetUniformLocation(program, name);
        locations.put(name, location);
        return location;
    }

    void texture(String name, int unit, int target, int id) {
        texture(location(name), unit, target, id);
    }

    /** Bind a texture and update its sampler using a previously resolved GL location. */
    void texture(int uniformLocation, int unit, int target, int id) {
        bindTexture(unit, target, id);
        integer(uniformLocation, unit);
    }

    /** Bind-only path for passes that assign sampler units once and change only texture handles. */
    void bindTexture(int unit, int target, int id) {
        if (textureState.needsActivate(unit)) {
            glActiveTexture(GL_TEXTURE0 + unit);
            textureState.markActivated(unit);
        }
        if (textureState.needsBind(unit, target, id)) {
            glBindTexture(target, id);
            textureState.markBound(unit, target, id);
        }
    }

    void integer(String name, int value) {
        integer(location(name), value);
    }

    void integer(int uniformLocation, int value) {
        if (uniformState.needsIntWrite(uniformLocation, value)) {
            glUniform1i(uniformLocation, value);
            uniformState.markIntWritten(uniformLocation, value);
        }
    }

    void scalar(String name, float value) {
        scalar(location(name), value);
    }

    void scalar(int uniformLocation, float value) {
        if (uniformState.needsFloatWrite(uniformLocation, value)) {
            glUniform1f(uniformLocation, value);
            uniformState.markFloatWritten(uniformLocation, value);
        }
    }

    void vector(String name, float x, float y) {
        vector(location(name), x, y);
    }

    void vector(int uniformLocation, float x, float y) {
        if (uniformState.needsVec2Write(uniformLocation, x, y)) {
            glUniform2f(uniformLocation, x, y);
            uniformState.markVec2Written(uniformLocation, x, y);
        }
    }

    void matrix4(String name, float[] values, int offset) {
        matrix4(location(name), values, offset);
    }

    void matrix4(int uniformLocation, float[] values, int offset) {
        if (uniformState.needsMat4Write(uniformLocation, values, offset)) {
            glUniformMatrix4fv(uniformLocation, 1, false, values, offset);
            uniformState.markMat4Written(uniformLocation, values, offset);
        }
    }
}
