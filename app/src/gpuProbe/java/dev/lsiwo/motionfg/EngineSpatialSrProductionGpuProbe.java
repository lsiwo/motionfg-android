package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

import android.content.res.AssetManager;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Executes the actual production SDR spatial-SR shader assets offscreen. */
final class EngineSpatialSrProductionGpuProbe {
    private static final int SCALE = 2;
    private static final int[][] SHAPES = {{1,1},{5,3},{7,5},{16,12},{31,19}};

    private EngineSpatialSrProductionGpuProbe() { }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    private static void check(String operation) {
        GlContext.checkGlError(glGetError(), operation);
    }

    private static int link(int vertex, String source, String label) {
        int fragment = GlProgram.compile(GL_FRAGMENT_SHADER, source, label);
        int program = glCreateProgram();
        glAttachShader(program, vertex);
        glAttachShader(program, fragment);
        glLinkProgram(program);
        glDetachShader(program, vertex);
        glDetachShader(program, fragment);
        glDeleteShader(fragment);
        int[] linked = new int[1];
        glGetProgramiv(program, GL_LINK_STATUS, linked, 0);
        if (linked[0] == 0) {
            String log = glGetProgramInfoLog(program);
            glDeleteProgram(program);
            throw new IllegalStateException(label + ": " + log);
        }
        return program;
    }

    private static int productionProgram(AssetManager assets, int vertex,
            String colorFunctions, String file) throws IOException {
        String fragment = GlProgram.load(assets, file);
        if (!fragment.contains("/* COLOR_FUNCTIONS */")) {
            throw new IOException(file + " is missing the production color-function slot");
        }
        return link(vertex, fragment.replace("/* COLOR_FUNCTIONS */", colorFunctions), file);
    }

    private static int texture(int format, int width, int height) {
        int[] id = new int[1];
        glGenTextures(1, id, 0);
        require(id[0] != 0, "SR texture allocation");
        glBindTexture(GL_TEXTURE_2D, id[0]);
        glTexStorage2D(GL_TEXTURE_2D, 1, format, width, height);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        check("SR production texture allocation");
        return id[0];
    }

    private static void target(int framebuffer, int texture, int width, int height, String label) {
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        require(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE,
                label + " framebuffer incomplete");
        glViewport(0, 0, width, height);
    }

    private static int sourceCode(int x, int y, int channel, int width, int height, int pattern) {
        if (pattern == 0) {
            return (x * 73 + y * 41 + x * y * 17 + channel * 59 + 23) & 255;
        }
        if (pattern == 1) {
            return ((x + y + channel) & 1) == 0 ? 24 + channel * 13 : 232 - channel * 17;
        }
        int denominator = Math.max(1, (width - 1) * 3 + (height - 1) * 5 + 4);
        int numerator = x * 3 + y * 5 + channel * 2;
        return Math.max(0, Math.min(255, numerator * 255 / denominator));
    }

    private static double decodeSrgb(int code) {
        double value = code / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private static int encodeSrgb(float linear) {
        double value = Math.max(0.0, Math.min(1.0, linear));
        double encoded = value <= 0.0031308
                ? 12.92 * value
                : 1.055 * Math.pow(value, 1.0 / 2.4) - 0.055;
        return (int) Math.round(encoded * 255.0);
    }


    private static void uploadRgba8(int textureId, int width, int height, byte[] rgba) {
        require(rgba.length == width * height * 4, "Temporal production upload size");
        ByteBuffer data = ByteBuffer.allocateDirect(rgba.length);
        data.put(rgba).flip();
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, textureId);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height,
                GL_RGBA, GL_UNSIGNED_BYTE, data);
        check("Temporal production texture upload");
    }

    private static byte[] encodeRgb(float[] linear) {
        byte[] rgba = new byte[linear.length / 3 * 4];
        for (int i = 0; i < linear.length / 3; i++) {
            for (int c = 0; c < 3; c++) rgba[4 * i + c] = (byte) encodeSrgb(linear[3 * i + c]);
            rgba[4 * i + 3] = (byte) 255;
        }
        return rgba;
    }

    /** Executes the exact production scene and temporal shader assets with a known adjacent pair. */
    private static String runTemporalProduction(int vertex, int sceneProgram, int temporalProgram)
            throws Exception {
        final int width = 5, height = 3, scale = 2, ow = width * scale, oh = height * scale;
        final int pixels = ow * oh;
        int[] textures = new int[8];
        int framebuffer = 0;
        try {
            for (int i = 0; i < textures.length; i++) {
                int tw = (i == 0 || i == 1 || i == 5 || i == 6) ? width : ow;
                int th = (i == 0 || i == 1 || i == 5 || i == 6) ? height : oh;
                if (i == 4) { tw = 1; th = 1; }
                textures[i] = texture(GL_RGBA8, tw, th);
            }
            int[] fbo = new int[1];
            glGenFramebuffers(1, fbo, 0);
            framebuffer = fbo[0];
            require(framebuffer != 0, "Temporal production framebuffer allocation");

            float[] oldLow = new float[width * height * 3];
            float[] low = new float[oldLow.length];
            for (int i = 0; i < width * height; i++) for (int c = 0; c < 3; c++) {
                int code = 45 + (i * 13 + c * 17) % 150;
                oldLow[3 * i + c] = (float) decodeSrgb(code);
                low[3 * i + c] = (float) decodeSrgb(Math.min(255, code + 1));
            }
            EngineSpatialSrReference spatial = new EngineSpatialSrReference(width, height, scale);
            float[] previous = new float[pixels * 3], current = new float[pixels * 3];
            spatial.reconstruct(oldLow, previous);
            spatial.reconstruct(low, current);
            float[] dx = new float[pixels], dy = new float[pixels], confidence = new float[pixels];
            Arrays.fill(confidence, 1f);
            float[] expected = new float[pixels * 3];
            EngineTemporalSrReference reference = new EngineTemporalSrReference(width, height, scale);
            reference.reconstruct(oldLow, dx, dy, confidence, expected,
                    1, 0, 0, 1_000_000_000L, 0, 0);
            reference.reconstruct(low, dx, dy, confidence, expected,
                    1, 0, 0, 1_016_000_000L, 0, 0);
            require(reference.acceptedBlocks() == width * height,
                    "Exact adjacent temporal pair was not accepted by CPU reference");

            uploadRgba8(textures[0], width, height, encodeRgb(low));
            uploadRgba8(textures[1], width, height, encodeRgb(oldLow));
            uploadRgba8(textures[2], ow, oh, encodeRgb(current));
            uploadRgba8(textures[3], ow, oh, encodeRgb(previous));
            byte[] validFlow = new byte[width * height * 4];
            byte[] validMask = new byte[validFlow.length];
            for (int i = 0; i < width * height; i++) {
                validFlow[4 * i + 2] = (byte) 255; // zero displacement, full confidence
                validMask[4 * i] = (byte) 255;     // valid reciprocal correspondence
            }
            uploadRgba8(textures[5], width, height, validFlow);
            uploadRgba8(textures[6], width, height, validMask);

            glUseProgram(sceneProgram);
            glUniform1i(glGetUniformLocation(sceneProgram, "previousImage"), 1);
            glUniform1i(glGetUniformLocation(sceneProgram, "currentImage"), 0);
            target(framebuffer, textures[4], 1, 1, "Temporal production scene gate");
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, textures[0]);
            glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, textures[1]);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            check("Production engine_sr_scene.frag execution for adjacent pair");
            ByteBuffer adjacentGate = ByteBuffer.allocateDirect(4);
            glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, adjacentGate);
            check("Adjacent scene gate readback");
            require((adjacentGate.get(0) & 255) == 0, "Adjacent pair incorrectly rejected by scene gate");

            glUseProgram(temporalProgram);
            String[] samplerNames = {"lowImage", "currentImage", "historyImage",
                    "sceneGate", "reverseFlow", "reverseMask"};
            for (int i = 0; i < samplerNames.length; i++)
                glUniform1i(glGetUniformLocation(temporalProgram, samplerNames[i]), i);
            glUniform1i(glGetUniformLocation(temporalProgram, "scale"), scale);
            glUniform1i(glGetUniformLocation(temporalProgram, "tileSize"), 1);
            glUniform1i(glGetUniformLocation(temporalProgram, "encoding"), 0);
            glUniform1f(glGetUniformLocation(temporalProgram, "flowRange"), 1f);
            EngineTemporalHistoryPolicy policy = new EngineTemporalHistoryPolicy();
            policy.evaluate(1, ow, oh, 0, 0, 1_000_000_000L, 0, 0);
            float weight = policy.evaluate(1, ow, oh, 0, 0, 1_016_000_000L, 0, 0).maxHistoryWeight();
            glUniform1f(glGetUniformLocation(temporalProgram, "weight"), weight);
            // The six sampler units map to low/current/history/scene/flow/mask.
            int[] samplerTextures = {textures[0], textures[2], textures[3],
                    textures[4], textures[5], textures[6]};
            for (int i = 0; i < samplerTextures.length; i++) {
                glActiveTexture(GL_TEXTURE0 + i);
                glBindTexture(GL_TEXTURE_2D, samplerTextures[i]);
            }
            target(framebuffer, textures[7], ow, oh, "Temporal production output");
            glDrawArrays(GL_TRIANGLES, 0, 3);
            ByteBuffer output = ByteBuffer.allocateDirect(pixels * 4);
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            glReadPixels(0, 0, ow, oh, GL_RGBA, GL_UNSIGNED_BYTE, output);
            check("Production temporal SR readback");
            int maxError = 0;
            for (int i = 0; i < pixels; i++) for (int c = 0; c < 3; c++) {
                int actual = output.get(4 * i + c) & 255;
                int wanted = encodeSrgb(expected[3 * i + c]);
                int error = Math.abs(actual - wanted);
                maxError = Math.max(maxError, error);
                require(error <= 1, "Production temporal CPU/GPU parity exceeds one code value");
            }
            // Invalid reciprocal history must fail closed to the genuine current spatial frame.
            byte[] invalidFlow = validFlow.clone();
            for (int i = 0; i < width * height; i++) invalidFlow[4 * i + 2] = 0;
            uploadRgba8(textures[5], width, height, invalidFlow);
            glBindTexture(GL_TEXTURE_2D, textures[0]);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            output.clear();
            glReadPixels(0, 0, ow, oh, GL_RGBA, GL_UNSIGNED_BYTE, output);
            check("Production temporal invalid-history readback");
            for (int i = 0; i < pixels; i++) for (int c = 0; c < 3; c++)
                require(Math.abs((output.get(4 * i + c) & 255) - encodeSrgb(current[3 * i + c])) <= 1,
                        "Invalid history did not fall back to current spatial frame");

            // Independently exercise three more fail-closed paths with the scene gate still clear.
            byte[] currentCodes = encodeRgb(current);
            byte[] outOfBoundsFlow = validFlow.clone();
            byte[] conflictMask = validMask.clone();
            for (int i = 0; i < width * height; i++) {
                outOfBoundsFlow[4 * i] = (byte) 255;
                outOfBoundsFlow[4 * i + 1] = (byte) 128;
                conflictMask[4 * i + 1] = (byte) 255;
            }
            String[] fallbackCases = {"out-of-bounds motion", "conflict mask", "zero history weight"};
            for (int fixture = 0; fixture < fallbackCases.length; fixture++) {
                uploadRgba8(textures[5], width, height, fixture == 0 ? outOfBoundsFlow : validFlow);
                uploadRgba8(textures[6], width, height, fixture == 1 ? conflictMask : validMask);
                // Packed +16 LR pixels in X maps outside the 10-pixel HR target for every block.
                glUniform1i(glGetUniformLocation(temporalProgram, "encoding"), fixture == 0 ? 1 : 0);
                glUniform1f(glGetUniformLocation(temporalProgram, "flowRange"), fixture == 0 ? 16f : 1f);
                glUniform1f(glGetUniformLocation(temporalProgram, "weight"), fixture == 2 ? 0f : weight);
                // uploadRgba8 uses texture unit zero; restore the low-image sampler.
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, textures[0]);
                glDrawArrays(GL_TRIANGLES, 0, 3);
                output.clear();
                glReadPixels(0, 0, ow, oh, GL_RGBA, GL_UNSIGNED_BYTE, output);
                check("Production temporal fallback: " + fallbackCases[fixture]);
                for (int i = 0; i < pixels * 4; i++)
                    require(output.get(i) == currentCodes[i],
                            "Non-exact current-frame fallback: " + fallbackCases[fixture] + ", byte " + i);
            }
            uploadRgba8(textures[5], width, height, validFlow);
            uploadRgba8(textures[6], width, height, validMask);
            glBindTexture(GL_TEXTURE_2D, textures[0]);
            glUniform1i(glGetUniformLocation(temporalProgram, "encoding"), 0);
            glUniform1f(glGetUniformLocation(temporalProgram, "flowRange"), 1f);
            glUniform1f(glGetUniformLocation(temporalProgram, "weight"), weight);

            // A real production scene-shader cut signal must disable temporal reuse.
            byte[] black = new byte[width * height * 4];
            for (int i = 0; i < width * height; i++) black[4 * i + 3] = (byte) 255;
            uploadRgba8(textures[5], width, height, validFlow);
            uploadRgba8(textures[1], width, height, black);
            float[] cutLow = new float[low.length];
            Arrays.fill(cutLow, (float) decodeSrgb(240));
            float[] cutCurrent = new float[current.length];
            spatial.reconstruct(cutLow, cutCurrent);
            uploadRgba8(textures[0], width, height, encodeRgb(cutLow));
            uploadRgba8(textures[2], ow, oh, encodeRgb(cutCurrent));
            glUseProgram(sceneProgram);
            glUniform1i(glGetUniformLocation(sceneProgram, "previousImage"), 1);
            glUniform1i(glGetUniformLocation(sceneProgram, "currentImage"), 0);
            target(framebuffer, textures[4], 1, 1, "Temporal production cut gate");
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, textures[0]);
            glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, textures[1]);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures[4], 0);
            ByteBuffer gate = ByteBuffer.allocateDirect(4);
            glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, gate);
            require((gate.get(0) & 255) > 127, "Production scene-cut shader did not assert cut gate");
            glUseProgram(temporalProgram);
            glUniform1f(glGetUniformLocation(temporalProgram, "weight"), weight);
            int[] cutSamplerTextures = {textures[0], textures[2], textures[3],
                    textures[4], textures[5], textures[6]};
            for (int i = 0; i < cutSamplerTextures.length; i++) {
                glActiveTexture(GL_TEXTURE0 + i);
                glBindTexture(GL_TEXTURE_2D, cutSamplerTextures[i]);
            }
            target(framebuffer, textures[7], ow, oh, "Temporal production cut output");
            glDrawArrays(GL_TRIANGLES, 0, 3);
            output.clear();
            glReadPixels(0, 0, ow, oh, GL_RGBA, GL_UNSIGNED_BYTE, output);
            check("Production temporal scene-cut readback");
            for (int i = 0; i < pixels; i++) for (int c = 0; c < 3; c++)
                require(Math.abs((output.get(4 * i + c) & 255) - encodeSrgb(cutCurrent[3 * i + c])) <= 1,
                        "Scene cut did not fall back to current spatial frame");
            // Contract fixture: known +1 LR pixel current-to-previous translation.
            // Synthetic HR observations deliberately contain opposite subpixel detail.
            // The unclipped two-value block projection has a closed-form mean correction.
            byte[] translatedLow = new byte[width * height * 4];
            byte[] translatedOldLow = new byte[translatedLow.length];
            byte[] translatedCurrent = new byte[pixels * 4];
            byte[] translatedHistory = new byte[pixels * 4];
            byte[] translatedFlow = validFlow.clone();
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                int i = 4 * (y * width + x);
                for (int c = 0; c < 3; c++) {
                    int base = 75 + 15 * x + 3 * c;
                    int oldBase = 75 + 15 * Math.max(0, x - 1) + 3 * c;
                    translatedLow[i+c] = (byte) base;
                    translatedOldLow[i+c] = (byte) encodeSrgb((float)
                            ((decodeSrgb(oldBase-15) + decodeSrgb(oldBase+15)) / 2));
                }
                translatedLow[i+3] = translatedOldLow[i+3] = (byte) 255;
                translatedFlow[i] = (byte) 255; // packed +1 with range 1
                translatedFlow[i+1] = (byte) 128; // packed zero Y
            }
            for (int y = 0; y < oh; y++) for (int x = 0; x < ow; x++) {
                int i = 4 * (y * ow + x);
                for (int c = 0; c < 3; c++) {
                    translatedCurrent[i+c] = (byte) (75 + 15 * (x/scale) + 3*c);
                    translatedHistory[i+c] = (byte) (75 + 15 * Math.max(0, x/scale-1)
                            + 3*c + (x%scale==0 ? -15 : 15));
                }
                translatedCurrent[i+3] = translatedHistory[i+3] = (byte) 255;
            }
            uploadRgba8(textures[0], width, height, translatedLow);
            uploadRgba8(textures[1], width, height, translatedOldLow);
            uploadRgba8(textures[2], ow, oh, translatedCurrent);
            uploadRgba8(textures[3], ow, oh, translatedHistory);
            uploadRgba8(textures[5], width, height, translatedFlow);
            uploadRgba8(textures[6], width, height, validMask);
            glUseProgram(sceneProgram);
            target(framebuffer, textures[4], 1, 1, "Translated scene gate");
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, textures[0]);
            glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, textures[1]);
            glDrawArrays(GL_TRIANGLES, 0, 3);
            adjacentGate.clear();
            glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, adjacentGate);
            check("Translated scene gate readback");
            require((adjacentGate.get(0) & 255) == 0, "Translated pair rejected by scene gate");
            glUseProgram(temporalProgram);
            glUniform1i(glGetUniformLocation(temporalProgram, "encoding"), 1);
            glUniform1f(glGetUniformLocation(temporalProgram, "flowRange"), 1f);
            glUniform1f(glGetUniformLocation(temporalProgram, "weight"), 0.08f);
            for (int i = 0; i < samplerTextures.length; i++) {
                glActiveTexture(GL_TEXTURE0 + i);
                glBindTexture(GL_TEXTURE_2D, samplerTextures[i]);
            }
            target(framebuffer, textures[7], ow, oh, "Translated temporal output");
            glDrawArrays(GL_TRIANGLES, 0, 3);
            output.clear();
            glReadPixels(0, 0, ow, oh, GL_RGBA, GL_UNSIGNED_BYTE, output);
            check("Translated temporal readback");
            int movedChannels = 0, borderChannels = 0, translatedError = 0;
            for (int y = 0; y < oh; y++) for (int x = 0; x < ow; x++) {
                int i = 4 * (y * ow + x), parentX = x / scale;
                require((output.get(i+3) & 255) == 255, "Translated temporal alpha");
                for (int c = 0; c < 3; c++) {
                    int base = translatedCurrent[i+c] & 255, actual = output.get(i+c) & 255;
                    // Leftmost block is a local range extremum; rightmost has no history.
                    if (parentX == 0 || parentX == width-1) {
                        require(actual == base, "Translated border not preserved");
                        borderChannels++;
                        continue;
                    }
                    double amplitude = 0.08 * (decodeSrgb(base+15) - decodeSrgb(base-15)) / 2;
                    int wanted = encodeSrgb((float) (decodeSrgb(base)
                            + (x%scale==0 ? -amplitude : amplitude)));
                    require(wanted != base && (x%scale==0 ? actual < base : actual > base),
                            "Translated history was not applied in expected direction");
                    int error = Math.abs(actual - wanted);
                    require(error <= 1, "Translated closed-form CPU/GPU mismatch");
                    translatedError = Math.max(translatedError, error);
                    movedChannels++;
                }
            }
            require(movedChannels == 108 && borderChannels == 72, "Translated fixture accounting");
            return "MOTIONFG_TEMPORAL_PRODUCTION_GPU: adjacent_pair=PASS invalid_history=PASS "
                    + "scene_cut=PASS rgb_channels=" + (pixels * 3) + " max_code_error=" + maxError
                    + " scope=offscreen-production-shaders"
                    + " out_of_bounds=PASS conflict_mask=PASS zero_weight=PASS exact_fallback_rgba=720"
                    + " packed_translation=PASS moved_channels=" + movedChannels
                    + " border_channels=" + borderChannels + " translation_max_error=" + translatedError;
        } finally {
            if (framebuffer != 0) {
                glBindFramebuffer(GL_FRAMEBUFFER, 0);
                glDeleteFramebuffers(1, new int[]{framebuffer}, 0);
            }
            glDeleteTextures(textures.length, textures, 0);
        }
    }

    static String run(AssetManager assets) throws Exception {
        int cases = 0, channels = 0, maxCodeError = 0;
        String temporalReport;
        int vertex = 0, blockProgram = 0, resolveProgram = 0, sceneProgram = 0, temporalProgram = 0;
        int[] framebuffer = new int[1];
        try (GlContext context = new GlContext(GlContext.SDR, false)) {
            try {
                vertex = GlProgram.compile(GL_VERTEX_SHADER, GlProgram.load(assets, "triangle.vert"),
                        "production SR vertex");
                String colorFunctions = GlProgram.load(assets, "color.glsl");
                blockProgram = productionProgram(assets, vertex, colorFunctions, "engine_sr_block.frag");
                resolveProgram = productionProgram(assets, vertex, colorFunctions, "engine_sr_resolve.frag");
                // Link the remaining production SR assets too; this pass executes only spatial SR.
                sceneProgram = productionProgram(assets, vertex, colorFunctions, "engine_sr_scene.frag");
                temporalProgram = productionProgram(assets, vertex, colorFunctions, "engine_sr_temporal.frag");

                glActiveTexture(GL_TEXTURE0);
                glDisable(GL_DITHER);
                glDisable(GL_BLEND);
                glDisable(GL_SCISSOR_TEST);
                glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
                glPixelStorei(GL_PACK_ALIGNMENT, 1);
                glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
                glGenFramebuffers(1, framebuffer, 0);
                require(framebuffer[0] != 0, "SR production framebuffer allocation");

                for (int[] shape : SHAPES) {
                    int width = shape[0], height = shape[1];
                    int outputWidth = width * SCALE, outputHeight = height * SCALE;
                    int sourceTexture = texture(GL_RGBA8, width, height);
                    int shiftTexture = texture(GL_RGBA32UI, width, height);
                    int outputTexture = texture(GL_RGBA8, outputWidth, outputHeight);
                    try {
                        ByteBuffer sourceBytes = ByteBuffer.allocateDirect(width * height * 4);
                        ByteBuffer outputBytes = ByteBuffer.allocateDirect(outputWidth * outputHeight * 4);
                        float[] linearInput = new float[width * height * 3];
                        float[] expectedLinear = new float[outputWidth * outputHeight * 3];

                        glUseProgram(blockProgram);
                        glUniform1i(glGetUniformLocation(blockProgram, "image"), 0);
                        glUniform1i(glGetUniformLocation(blockProgram, "scale"), SCALE);
                        glUseProgram(resolveProgram);
                        glUniform1i(glGetUniformLocation(resolveProgram, "image"), 0);
                        glUniform1i(glGetUniformLocation(resolveProgram, "blockShift"), 1);
                        glUniform1i(glGetUniformLocation(resolveProgram, "scale"), SCALE);

                        EngineSpatialSrReference reference = new EngineSpatialSrReference(width, height, SCALE);
                        for (int pattern = 0; pattern < 3; pattern++) {
                            sourceBytes.clear();
                            for (int y = 0; y < height; y++) {
                                for (int x = 0; x < width; x++) {
                                    int pixel = y * width + x;
                                    for (int c = 0; c < 3; c++) {
                                        int code = sourceCode(x, y, c, width, height, pattern);
                                        sourceBytes.put((byte) code);
                                        linearInput[pixel * 3 + c] = (float) decodeSrgb(code);
                                    }
                                    sourceBytes.put((byte) 255);
                                }
                            }
                            sourceBytes.flip();
                            reference.reconstruct(linearInput, expectedLinear);

                            glActiveTexture(GL_TEXTURE0);
                            glBindTexture(GL_TEXTURE_2D, sourceTexture);
                            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height,
                                    GL_RGBA, GL_UNSIGNED_BYTE, sourceBytes);
                            check("SR production source upload");

                            target(framebuffer[0], shiftTexture, width, height, "SR production block");
                            glUseProgram(blockProgram);
                            glActiveTexture(GL_TEXTURE0);
                            glBindTexture(GL_TEXTURE_2D, sourceTexture);
                            glDrawArrays(GL_TRIANGLES, 0, 3);
                            check("Production engine_sr_block.frag execution");

                            target(framebuffer[0], outputTexture, outputWidth, outputHeight,
                                    "SR production resolve");
                            glUseProgram(resolveProgram);
                            glActiveTexture(GL_TEXTURE0);
                            glBindTexture(GL_TEXTURE_2D, sourceTexture);
                            glActiveTexture(GL_TEXTURE1);
                            glBindTexture(GL_TEXTURE_2D, shiftTexture);
                            glDrawArrays(GL_TRIANGLES, 0, 3);
                            check("Production engine_sr_resolve.frag execution");

                            outputBytes.clear();
                            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
                            glReadPixels(0, 0, outputWidth, outputHeight,
                                    GL_RGBA, GL_UNSIGNED_BYTE, outputBytes);
                            check("SR production output readback");
                            for (int i = 0; i < outputWidth * outputHeight; i++) {
                                require((outputBytes.get(i * 4 + 3) & 255) == 255,
                                        "SR production alpha");
                                for (int c = 0; c < 3; c++) {
                                    int actual = outputBytes.get(i * 4 + c) & 255;
                                    int expected = encodeSrgb(expectedLinear[i * 3 + c]);
                                    int error = Math.abs(actual - expected);
                                    maxCodeError = Math.max(maxCodeError, error);
                                    channels++;
                                    require(error <= 1, "Production spatial SR CPU/GPU parity exceeds one code value");
                                }
                            }
                            cases++;
                        }
                    } finally {
                        if (!context.isContextLost()) {
                            int[] textures = {sourceTexture, shiftTexture, outputTexture};
                            glBindFramebuffer(GL_FRAMEBUFFER, framebuffer[0]);
                            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
                            glActiveTexture(GL_TEXTURE1);
                            glBindTexture(GL_TEXTURE_2D, 0);
                            glActiveTexture(GL_TEXTURE0);
                            glBindTexture(GL_TEXTURE_2D, 0);
                            glDeleteTextures(textures.length, textures, 0);
                        }
                    }
                }
                check("Production spatial SR complete");
                temporalReport = runTemporalProduction(vertex, sceneProgram, temporalProgram);
            } finally {
                if (!context.isContextLost()) {
                    glBindFramebuffer(GL_FRAMEBUFFER, 0);
                    if (framebuffer[0] != 0) glDeleteFramebuffers(1, framebuffer, 0);
                    if (blockProgram != 0) glDeleteProgram(blockProgram);
                    if (resolveProgram != 0) glDeleteProgram(resolveProgram);
                    if (sceneProgram != 0) glDeleteProgram(sceneProgram);
                    if (temporalProgram != 0) glDeleteProgram(temporalProgram);
                    if (vertex != 0) glDeleteShader(vertex);
                }
            }
        }
        return "MOTIONFG_SPATIAL_PRODUCTION_GPU: cases=" + cases + " rgb_channels=" + channels
                + " max_code_error=" + maxCodeError
                + " compiled_assets=4 executed_assets=2 scope=offscreen-production-shaders\\n" + temporalReport;
    }
}
