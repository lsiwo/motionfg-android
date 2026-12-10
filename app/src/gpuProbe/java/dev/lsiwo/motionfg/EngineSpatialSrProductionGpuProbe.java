package dev.lsiwo.motionfg;

import static android.opengl.GLES30.*;

import android.content.res.AssetManager;
import java.io.IOException;
import java.nio.ByteBuffer;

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

    static String run(AssetManager assets) throws Exception {
        int cases = 0, channels = 0, maxCodeError = 0;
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
                + " compiled_assets=4 executed_assets=2 scope=offscreen-production-shaders";
    }
}
