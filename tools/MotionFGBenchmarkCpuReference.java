package dev.lsiwo.motionfg;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/**
 * Offline adapter that exercises MotionFG's existing deterministic CPU reference
 * flow, consistency and reconstruction implementations on the benchmark PGM pairs.
 * This adapter is not the Android GLES production renderer.
 */
public final class MotionFGBenchmarkCpuReference {
    private static final class PgmFrame {
        final int width;
        final int height;
        final byte[] pixels;

        PgmFrame(int width, int height, byte[] pixels) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
        }
    }

    private MotionFGBenchmarkCpuReference() { }

    public static void main(String[] args) throws Exception {
        if (args.length < 9) {
            throw new IllegalArgumentException("Expected dataset/output roots, flow settings, photometric mode and sequence count");
        }

        Path datasetRoot = Paths.get(args[0]).toAbsolutePath().normalize();
        Path outputRoot = Paths.get(args[1]).toAbsolutePath().normalize();
        int tileSize = positive(args[2], "tileSize");
        int patchRadius = positive(args[3], "patchRadius");
        int maxDisplacement = nonNegative(args[4], "maxDisplacement");
        String photometricMode = args[5];
        if (!"none".equals(photometricMode) && !"auto-mean-std".equals(photometricMode)
                && !"auto-mean-gain".equals(photometricMode)) {
            throw new IllegalArgumentException("photometricMode must be none, auto-mean-std or auto-mean-gain");
        }
        String reconstructionMode = args[6];
        if (!"reference".equals(reconstructionMode) && !MotionFGBenchmarkEdgeReconstruction.supports(reconstructionMode)) {
            throw new IllegalArgumentException("Unsupported reconstruction mode");
        }
        if (MotionFGBenchmarkEdgeReconstruction.supports(reconstructionMode)) MotionFGBenchmarkEdgeReconstruction.selfTest();
        String flowMode = args[7];
        if (!"reference".equals(flowMode) && !"correlation".equals(flowMode)
                && !"correlation-shortlist".equals(flowMode) && !"correlation-fractional".equals(flowMode))
            throw new IllegalArgumentException("Unsupported flow mode");
        boolean correlation = !"reference".equals(flowMode);
        boolean shortlist = "correlation-shortlist".equals(flowMode);
        boolean fractional = "correlation-fractional".equals(flowMode);
        if (correlation) MotionFGBenchmarkCorrelationFlow.selfTest();
        MotionFGBenchmarkCorrelationFlow.Work work = new MotionFGBenchmarkCorrelationFlow.Work();
        long flowNanos = 0;
        int sequenceCount = positive(args[8], "sequenceCount");
        if (tileSize < 8 || tileSize > 64 || (tileSize & (tileSize - 1)) != 0) {
            throw new IllegalArgumentException("tileSize must be a power of two in [8, 64]");
        }

        int cursor = 9;
        int renderedFrames = 0;
        int normalizedPairs = 0;
        int diagnosticCount = 0;
        StringBuilder flowDiagnostics = new StringBuilder("{\"schema_version\":1,\"sequences\":[");
        for (int sequenceIndex = 0; sequenceIndex < sequenceCount; sequenceIndex++) {
            requireArguments(args, cursor, 8);
            int width = positive(args[cursor++], "width");
            int height = positive(args[cursor++], "height");
            String sequenceId = args[cursor++];
            if (!sequenceId.matches("[A-Za-z0-9_-]+")) {
                throw new IllegalArgumentException("Invalid benchmark sequence ID");
            }
            String sourceARelative = args[cursor++];
            String sourceBRelative = args[cursor++];
            int phaseCount = positive(args[cursor++], "phaseCount");
            float expectedDx = parseOptionalFloat(args[cursor++], "expectedDx");
            float expectedDy = parseOptionalFloat(args[cursor++], "expectedDy");
            requireArguments(args, cursor, phaseCount * 2);

            PgmFrame frameA = readPgm(resolveSafe(datasetRoot, sourceARelative));
            PgmFrame frameB = readPgm(resolveSafe(datasetRoot, sourceBRelative));
            if (frameA.width != width || frameA.height != height
                    || frameB.width != width || frameB.height != height) {
                throw new IllegalArgumentException("Source PGM geometry disagrees with the sequence manifest");
            }

            byte[] flowFrameA = frameA.pixels;
            byte[] flowFrameB = frameB.pixels;
            if (hasGlobalPhotometricShift(frameA.pixels, frameB.pixels)) {
                if ("auto-mean-std".equals(photometricMode)) {
                    flowFrameA = normalizeMeanStd(frameA.pixels);
                    flowFrameB = normalizeMeanStd(frameB.pixels);
                    normalizedPairs++;
                } else if ("auto-mean-gain".equals(photometricMode)) {
                    byte[][] normalizedPair = normalizePairMean(frameA.pixels, frameB.pixels);
                    flowFrameA = normalizedPair[0];
                    flowFrameB = normalizedPair[1];
                    normalizedPairs++;
                }
            }

            // Optional normalization affects only flow estimation. The original source
            // pixels are used by reconstruction below.
            long flowStarted = System.nanoTime();
            ReferenceMotionSolver.FlowField forward = correlation
                    ? MotionFGBenchmarkCorrelationFlow.solve(flowFrameA, flowFrameB, width, height,
                            tileSize, patchRadius, maxDisplacement, shortlist, fractional, work)
                    : ReferenceMotionSolver.solve(flowFrameA, flowFrameB, width, height, width,
                            tileSize, patchRadius, maxDisplacement);
            ReferenceMotionSolver.FlowField backward = correlation
                    ? MotionFGBenchmarkCorrelationFlow.solve(flowFrameB, flowFrameA, width, height,
                            tileSize, patchRadius, maxDisplacement, shortlist, fractional, work)
                    : ReferenceMotionSolver.solve(flowFrameB, flowFrameA, width, height, width,
                            tileSize, patchRadius, maxDisplacement);
            flowNanos += System.nanoTime() - flowStarted;
            if (forward.columns != backward.columns || forward.rows != backward.rows) {
                throw new IllegalStateException("Forward/backward CPU flow grids do not match");
            }

            int gridWidth = forward.columns;
            int gridHeight = forward.rows;
            int cells = gridWidth * gridHeight;
            float[] forwardX = new float[cells];
            float[] forwardY = new float[cells];
            float[] forwardConfidence = new float[cells];
            float[] forwardBestCost = new float[cells];
            float[] forwardSecondBestCost = new float[cells];
            float[] backwardX = new float[cells];
            float[] backwardY = new float[cells];
            float[] backwardConfidence = new float[cells];
            for (int row = 0; row < gridHeight; row++) {
                for (int column = 0; column < gridWidth; column++) {
                    int index = row * gridWidth + column;
                    forwardX[index] = forward.dxAt(column, row);
                    forwardY[index] = forward.dyAt(column, row);
                    forwardConfidence[index] = forward.confidenceAt(column, row);
                    forwardBestCost[index] = forward.bestCostAt(column, row);
                    forwardSecondBestCost[index] = forward.secondBestCostAt(column, row);
                    backwardX[index] = backward.dxAt(column, row);
                    backwardY[index] = backward.dyAt(column, row);
                    backwardConfidence[index] = backward.confidenceAt(column, row);
                }
            }

            EngineFlowConsistency.Result consistencyA = EngineFlowConsistency.evaluate(
                    width, height, tileSize,
                    forwardX, forwardY, forwardConfidence,
                    backwardX, backwardY, backwardConfidence);
            EngineFlowConsistency.Result consistencyB = EngineFlowConsistency.evaluate(
                    width, height, tileSize,
                    backwardX, backwardY, backwardConfidence,
                    forwardX, forwardY, forwardConfidence);
            double flowSumX = 0.0;
            double flowSumY = 0.0;
            double flowEpeSum = 0.0;
            int confidentTiles = 0;
            double consistencySum = 0.0;
            int rejectedTiles = 0;
            for (int tile = 0; tile < cells; tile++) {
                if (forwardConfidence[tile] > 0.0f) {
                    flowSumX += forwardX[tile];
                    flowSumY += forwardY[tile];
                    if (Float.isFinite(expectedDx) && Float.isFinite(expectedDy)) {
                        flowEpeSum += Math.hypot(
                                forwardX[tile] - expectedDx,
                                forwardY[tile] - expectedDy);
                    }
                    confidentTiles++;
                }
                consistencySum += consistencyA.reliability[tile];
                if (consistencyA.rejected[tile]) rejectedTiles++;
            }
            double meanFlowX = confidentTiles == 0 ? Double.NaN : flowSumX / confidentTiles;
            double meanFlowY = confidentTiles == 0 ? Double.NaN : flowSumY / confidentTiles;
            double meanFlowEpe = confidentTiles == 0
                    || !Float.isFinite(expectedDx) || !Float.isFinite(expectedDy)
                    ? Double.NaN : flowEpeSum / confidentTiles;
            double meanConsistency = cells == 0 ? Double.NaN : consistencySum / cells;
            double rejectRatio = cells == 0 ? Double.NaN : (double) rejectedTiles / cells;
            if (diagnosticCount++ > 0) flowDiagnostics.append(',');
            flowDiagnostics.append("{")
                    .append("\"sequence_id\":\"").append(sequenceId).append("\",")
                    .append("\"expected_dx\":").append(jsonNumber(expectedDx)).append(',')
                    .append("\"expected_dy\":").append(jsonNumber(expectedDy)).append(',')
                    .append("\"forward_mean_dx\":").append(jsonNumber(meanFlowX)).append(',')
                    .append("\"forward_mean_dy\":").append(jsonNumber(meanFlowY)).append(',')
                    .append("\"forward_mean_epe_px\":").append(jsonNumber(meanFlowEpe)).append(',')
                    .append("\"forward_mean_confidence\":").append(jsonNumber(forward.meanConfidence)).append(',')
                    .append("\"forward_mean_best_cost\":").append(jsonNumber(forward.meanBestCost)).append(',')
                    .append("\"forward_valid_tiles\":").append(forward.validTiles).append(',')
                    .append("\"confident_tiles\":").append(confidentTiles).append(',')
                    .append("\"consistency_mean_reliability\":").append(jsonNumber(meanConsistency)).append(',')
                    .append("\"consistency_rejection_ratio\":").append(jsonNumber(rejectRatio)).append(',')
                    .append("\"forward_tiles\":[");
            for (int row = 0; row < gridHeight; row++) {
                for (int column = 0; column < gridWidth; column++) {
                    if (row != 0 || column != 0) flowDiagnostics.append(',');
                    int tile = row * gridWidth + column;
                    int centerX = Math.min(width - 1, column * tileSize + tileSize / 2);
                    int centerY = Math.min(height - 1, row * tileSize + tileSize / 2);
                    flowDiagnostics.append('[').append(centerX).append(',')
                            .append(centerY).append(',')
                            .append(jsonNumber(forwardX[tile])).append(',')
                            .append(jsonNumber(forwardY[tile])).append(',')
                            .append(jsonNumber(forwardConfidence[tile])).append(',')
                            .append(jsonNumber(forwardBestCost[tile])).append(',')
                            .append(jsonNumber(forwardSecondBestCost[tile])).append(']');
                }
            }
            flowDiagnostics.append("]}");

            float[] rgbA = grayscaleToRgb(frameA.pixels);
            float[] rgbB = grayscaleToRgb(frameB.pixels);

            for (int phaseIndex = 0; phaseIndex < phaseCount; phaseIndex++) {
                float phase = Float.parseFloat(args[cursor++]);
                String outputRelative = args[cursor++];
                byte[] reconstructed;
                if (MotionFGBenchmarkEdgeReconstruction.supports(reconstructionMode)) {
                    reconstructed = MotionFGBenchmarkEdgeReconstruction.reconstruct(
                            width, height, tileSize, phase, frameA.pixels, frameB.pixels,
                            forwardX, forwardY, forwardConfidence, consistencyA.reliability,
                            backwardX, backwardY, backwardConfidence, consistencyB.reliability, reconstructionMode);
                } else {
                    reconstructed = rgbToGrayscale(EngineBidirectionalReconstruction.reconstruct(
                            width, height, tileSize, phase, rgbA, rgbB,
                            forwardX, forwardY, consistencyA.reliability,
                            backwardX, backwardY, consistencyB.reliability));
                }
                Path outputPath = resolveSafe(outputRoot, outputRelative);
                writePgm(outputPath, width, height, reconstructed);
                renderedFrames++;
            }
        }

        if (cursor != args.length) {
            throw new IllegalArgumentException("Unexpected trailing arguments");
        }
        flowDiagnostics.append("]}");
        Path diagnosticsPath = resolveSafe(outputRoot, "flow-diagnostics.json");
        writeUtf8(diagnosticsPath, flowDiagnostics.toString());
        System.out.println("CPU reference candidate rendered " + renderedFrames
                + " frames; flow_ns=" + flowNanos
                + "; sparse_samples=" + work.sparseSamples + "; full_samples=" + work.fullSamples
                + "; normalized_pairs=" + normalizedPairs
                + "; flow_diagnostics=" + diagnosticCount
                + "; photometric_mode=" + photometricMode + ".");
    }


    /** Offline-only detector for a broad global mean-luminance shift. */
    private static boolean hasGlobalPhotometricShift(byte[] first, byte[] second) {
        if (first.length != second.length || first.length == 0) return false;
        double meanA = mean(first);
        double meanB = mean(second);
        double denominator = Math.max(32.0, Math.max(meanA, meanB));
        return Math.abs(meanA - meanB) / denominator >= 0.12;
    }

    /** Normalize one luma frame to mean 127.5 and standard deviation 48. */
    private static byte[] normalizeMeanStd(byte[] source) {
        double mean = mean(source);
        double variance = 0.0;
        for (byte sample : source) {
            double difference = (sample & 0xff) - mean;
            variance += difference * difference;
        }
        double standardDeviation = Math.sqrt(variance / source.length);
        if (standardDeviation < 1.0) return source.clone();
        double scale = 48.0 / standardDeviation;
        byte[] normalized = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            double value = 127.5 + (((source[i] & 0xff) - mean) * scale);
            normalized[i] = (byte) Math.round(Math.max(0.0, Math.min(255.0, value)));
        }
        return normalized;
    }

    private static double mean(byte[] pixels) {
        if (pixels.length == 0) return 0.0;
        double sum = 0.0;
        for (byte sample : pixels) sum += sample & 0xff;
        return sum / pixels.length;
    }


    /**
     * Match the pair's global means without flattening each frame's standard
     * deviation. The brighter frame is scaled down to the darker frame's mean,
     * avoiding amplification/clipping in the normalized flow inputs.
     */
    private static byte[][] normalizePairMean(byte[] first, byte[] second) {
        if (first.length != second.length || first.length == 0) {
            throw new IllegalArgumentException("Photometric pair dimensions differ");
        }
        double meanA = mean(first);
        double meanB = mean(second);
        if (meanA < 1.0 || meanB < 1.0) {
            return new byte[][] { first.clone(), second.clone() };
        }
        double targetMean = Math.min(meanA, meanB);
        return new byte[][] {
                scaleLumaToMean(first, targetMean, meanA),
                scaleLumaToMean(second, targetMean, meanB)
        };
    }

    private static byte[] scaleLumaToMean(byte[] source, double targetMean, double sourceMean) {
        double scale = targetMean / sourceMean;
        if (Math.abs(scale - 1.0) < 1.0e-9) return source.clone();
        byte[] scaled = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            int value = (int) Math.round((source[i] & 0xff) * scale);
            scaled[i] = (byte) Math.max(0, Math.min(255, value));
        }
        return scaled;
    }


    private static float parseOptionalFloat(String value, String name) {
        if ("none".equals(value)) return Float.NaN;
        float parsed = Float.parseFloat(value);
        if (!Float.isFinite(parsed)) {
            throw new IllegalArgumentException(name + " must be finite or none");
        }
        return parsed;
    }

    private static String jsonNumber(double value) {
        return Double.isFinite(value)
                ? String.format(Locale.ROOT, "%.6f", value) : "null";
    }

    private static void writeUtf8(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }


    private static float[] grayscaleToRgb(byte[] pixels) {
        float[] rgb = new float[pixels.length * 3];
        for (int i = 0; i < pixels.length; i++) {
            float value = (pixels[i] & 0xff) / 255.0f;
            int offset = i * 3;
            rgb[offset] = value;
            rgb[offset + 1] = value;
            rgb[offset + 2] = value;
        }
        return rgb;
    }

    private static byte[] rgbToGrayscale(float[] rgb) {
        if (rgb.length % 3 != 0) throw new IllegalArgumentException("Invalid reconstructed RGB output");
        byte[] grayscale = new byte[rgb.length / 3];
        for (int i = 0; i < grayscale.length; i++) {
            float value = rgb[i * 3];
            if (!Float.isFinite(value)) throw new IllegalStateException("CPU reconstruction returned a non-finite pixel");
            int sample = Math.round(Math.max(0.0f, Math.min(1.0f, value)) * 255.0f);
            grayscale[i] = (byte) sample;
        }
        return grayscale;
    }

    private static Path resolveSafe(Path root, String relative) throws IOException {
        Path relativePath = Paths.get(relative);
        if (relativePath.isAbsolute()) throw new IllegalArgumentException("Absolute benchmark image path is forbidden");
        Path result = root.resolve(relativePath).normalize();
        if (!result.startsWith(root)) throw new IllegalArgumentException("Benchmark image path escapes its root");
        return result;
    }

    private static PgmFrame readPgm(Path path) throws IOException {
        byte[] data = Files.readAllBytes(path);
        int[] cursor = new int[] { 0 };
        String magic = nextToken(data, cursor);
        if (!"P5".equals(magic)) throw new IOException("Only binary PGM P5 is supported: " + path);
        int width = parsePositive(nextToken(data, cursor), "PGM width");
        int height = parsePositive(nextToken(data, cursor), "PGM height");
        int maximum = parsePositive(nextToken(data, cursor), "PGM max value");
        if (maximum != 255) throw new IOException("PGM max value must be 255: " + path);
        consumeRasterSeparator(data, cursor);
        long pixelCount = (long) width * height;
        if (pixelCount > Integer.MAX_VALUE || data.length - cursor[0] != (int) pixelCount) {
            throw new IOException("PGM raster size does not match dimensions: " + path);
        }
        byte[] pixels = new byte[(int) pixelCount];
        System.arraycopy(data, cursor[0], pixels, 0, pixels.length);
        return new PgmFrame(width, height, pixels);
    }

    private static String nextToken(byte[] data, int[] cursor) throws IOException {
        int position = cursor[0];
        while (position < data.length) {
            int value = data[position] & 0xff;
            if (isWhitespace(value)) {
                position++;
                continue;
            }
            if (value == '#') {
                while (position < data.length && data[position] != '\n' && data[position] != '\r') {
                    position++;
                }
                continue;
            }
            break;
        }
        int start = position;
        while (position < data.length) {
            int value = data[position] & 0xff;
            if (isWhitespace(value) || value == '#') break;
            position++;
        }
        if (start == position) throw new IOException("Malformed PGM header");
        cursor[0] = position;
        return new String(data, start, position - start, StandardCharsets.US_ASCII);
    }

    private static void consumeRasterSeparator(byte[] data, int[] cursor) throws IOException {
        int position = cursor[0];
        if (position >= data.length || !isWhitespace(data[position] & 0xff)) {
            throw new IOException("PGM header has no raster separator");
        }
        if (data[position] == '\r' && position + 1 < data.length && data[position + 1] == '\n') {
            position += 2;
        } else {
            position++;
        }
        cursor[0] = position;
    }

    private static boolean isWhitespace(int value) {
        return value == 9 || value == 10 || value == 13 || value == 32;
    }

    private static void writePgm(Path path, int width, int height, byte[] pixels) throws IOException {
        if (pixels.length != width * height) throw new IllegalArgumentException("PGM output size mismatch");
        Files.createDirectories(path.getParent());
        byte[] header = ("P5\n" + width + " " + height + "\n255\n")
                .getBytes(StandardCharsets.US_ASCII);
        byte[] output = new byte[header.length + pixels.length];
        System.arraycopy(header, 0, output, 0, header.length);
        System.arraycopy(pixels, 0, output, header.length, pixels.length);
        Files.write(path, output);
    }

    private static int positive(String value, String name) {
        int parsed = Integer.parseInt(value);
        if (parsed <= 0) throw new IllegalArgumentException(name + " must be positive");
        return parsed;
    }

    private static int parsePositive(String value, String name) throws IOException {
        try {
            int parsed = Integer.parseInt(value);
            if (parsed <= 0) throw new IOException(name + " must be positive");
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IOException("Invalid " + name, exception);
        }
    }

    private static int nonNegative(String value, String name) {
        int parsed = Integer.parseInt(value);
        if (parsed < 0) throw new IllegalArgumentException(name + " must not be negative");
        return parsed;
    }

    private static void requireArguments(String[] args, int offset, int count) {
        if (offset < 0 || count < 0 || offset > args.length - count) {
            throw new IllegalArgumentException("Benchmark CPU adapter received an incomplete argument block");
        }
    }
}
