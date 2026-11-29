package dev.lsiwo.motionfg;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class VideoExport implements AutoCloseable {
    interface Progress {
        void update(int percent, String line);
    }

    static final int AUTO_COLOR = 2;
    static final String H264 = MediaFormat.MIMETYPE_VIDEO_AVC;
    static final String HEVC = MediaFormat.MIMETYPE_VIDEO_HEVC;
    private static final int INITIAL_AUDIO_BUFFER_BYTES = 65_536;
    // Compressed audio access units are normally far smaller; cap provider/codec
    // metadata before allocating native memory so a malformed packet cannot
    // request an unbounded direct buffer during export.
    private static final int MAX_AUDIO_PACKET_BYTES = 4 * 1024 * 1024;

    private final Context context;
    private final AtomicBoolean cancelled;
    private final Progress progress;
    private final MediaExtractor source = new MediaExtractor();
    private final MediaCodec.BufferInfo frame = new MediaCodec.BufferInfo();
    private final MediaCodec.BufferInfo encoded = new MediaCodec.BufferInfo();
    private final MediaCodec.BufferInfo audioSample = new MediaCodec.BufferInfo();
    private final Semaphore decoderFrame = new Semaphore(0);
    private MediaExtractor audio;
    private MediaCodec decoder, encoder;
    private MediaMuxer muxer;
    private Surface encoderSurface;
    private GlVideo gpu;
    private HandlerThread decoderEvents;
    private boolean muxerStarted, encoderEnded, closed;
    private int videoTrack = -1, audioTrack = -1;
    private int outputWidth, outputHeight, count;
    private long firstPts, lastSource, lastSpan, lastWritten = -1, lastSubmittedPts = -1, lastAudioWritten = -1, progressAt;
    private int previous = -1;
    private boolean exportingHdr;
    private ByteBuffer audioBuffer;

    VideoExport(Context context, AtomicBoolean cancelled, Progress progress) {
        this.context = context;
        this.cancelled = cancelled;
        this.progress = progress;
    }

    String run(Uri input, File destination, RenderSettings settings, int exportEdge, int color, boolean keepAudio)
            throws IOException, InterruptedException {
        source.setDataSource(context, input, null);
        int track = trackOf(source, "video/");
        if (track < 0) throw new IOException(AppText.get(R.string.the_file_has_no_video_track));
        MediaFormat format = source.getTrackFormat(track);
        source.selectTrack(track);
        String inputMime = format.getString(MediaFormat.KEY_MIME);
        int width = format.getInteger(MediaFormat.KEY_WIDTH);
        int height = format.getInteger(MediaFormat.KEY_HEIGHT);
        int rotation = format.getInteger(MediaFormat.KEY_ROTATION, 0);
        long duration = format.getLong(MediaFormat.KEY_DURATION, 0L);
        ColorSignal localColor = ColorSignal.video(format);
        boolean hdr = color == RenderSettings.HDR10 || (color == AUTO_COLOR && localColor.hdr());
        exportingHdr = hdr;
        int sourceRate = sourceRate(format, source);
        int factor = settings.factor;
        int outputRate = sourceRate * factor;
        String outputMime = hdr ? HEVC : H264;
        double requestedScale = exportEdge == 0 ? 1.0 : (double) exportEdge / Math.min(width, height);
        double scale = Math.min(1.0, requestedScale);
        outputWidth = alignEven(width * scale);
        outputHeight = alignEven(height * scale);

        String type = hdr ? "HDR10" : "SDR";
        progress.update(-1, outputWidth + " × " + outputHeight + " · " + outputRate + " FPS · " + type);
        check();
        gpu = new GlVideo(context.getAssets(), hdr, true, settings.motion, 2, true, false);
        gpu.setProcessingMode(settings.motion, settings.profile);
        if (localColor.hdr() && !gpu.supportsHdrVideoInput()) {
            if (hdr) throw new IOException(AppText.get(R.string.the_gpu_driver_could_not_open_a_10_bit_yuv_surface_for_hdr));
            format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
        }
        gpu.size(width, height);
        decoderEvents = new HandlerThread(AppText.get(R.string.motionfg_decoder));
        decoderEvents.start();
        gpu.onInput(t -> decoderFrame.release(), new Handler(decoderEvents.getLooper()));

        muxer = new MediaMuxer(destination.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        if (rotation == 90 || rotation == 180 || rotation == 270) muxer.setOrientationHint(rotation);
        if (keepAudio) configureAudio(input);
        encoder = createEncoder(outputMime, outputWidth, outputHeight, outputRate, hdr, format, localColor);
        gpu.egl.attach(encoderSurface);
        gpu.egl.swapInterval(0);

        format.setInteger(MediaFormat.KEY_ROTATION, 0);
        decoder = createDecoder(inputMime, format, gpu.input());
        boolean codecToneMaps = localColor.hdr() && !gpu.supportsHdrVideoInput()
                && decoder.getInputFormat().getInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, 0)
                == MediaFormat.COLOR_TRANSFER_SDR_VIDEO;
        if (localColor.hdr() && !gpu.supportsHdrVideoInput() && !codecToneMaps) {
            throw new IOException(AppText.get(R.string.the_decoder_does_not_support_hdr_to_sdr_conversion));
        }

        boolean inputEnded = false;
        boolean decodedEnded = false;
        ColorSignal signal = codecToneMaps ? ColorSignal.SDR_VIDEO : localColor;
        long stalled = SystemClock.elapsedRealtime() + 18_000;
        while (!decodedEnded) {
            check();
            if (!inputEnded) inputEnded = feedDecoder();
            int index = decoder.dequeueOutputBuffer(frame, 10_000);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat out = decoder.getOutputFormat();
                if (out.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                    ColorSignal actual = ColorSignal.video(out);
                    if (!codecToneMaps || !actual.hdr()) signal = actual;
                }
            } else if (index >= 0) {
                long pts = frame.presentationTimeUs;
                decodedEnded = (frame.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                boolean render = (frame.size > 0 || !decodedEnded)
                        && (frame.flags & (MediaCodec.BUFFER_FLAG_CODEC_CONFIG | MediaCodec.BUFFER_FLAG_DECODE_ONLY)) == 0
                        && pts >= 0 && (previous < 0 || pts > lastSource);
                decoder.releaseOutputBuffer(index, render);
                if (render) {
                    awaitDecodedFrame();
                    gpu.latch();
                    emitDecoded(pts, settings, signal, duration);
                    stalled = SystemClock.elapsedRealtime() + 18_000;
                }
            }
            drain(false);
            if (SystemClock.elapsedRealtime() > stalled) throw new IOException(AppText.get(R.string.the_decoder_stopped_producing_frames));
        }
        if (previous < 0) throw new IOException(AppText.get(R.string.the_decoder_did_not_produce_any_frames));
        long clipEnd = finishTimeline(duration, sourceRate, settings);
        encoder.signalEndOfInputStream();
        drain(true);
        if (!muxerStarted || lastWritten < 0) throw new IOException(AppText.get(R.string.the_encoder_did_not_write_a_video_track));
        check();
        MediaCodec.BufferInfo end = new MediaCodec.BufferInfo();
        end.set(0, 0, Math.max(lastWritten + 1, clipEnd), MediaCodec.BUFFER_FLAG_END_OF_STREAM);
        muxer.writeSampleData(videoTrack, ByteBuffer.allocate(0), end);
        copyAudio(clipEnd - 1);
        muxer.stop();
        muxerStarted = false;
        return outputWidth + " × " + outputHeight + " · " + count + AppText.get(R.string.frames) + type;
    }

    private static int sourceRate(MediaFormat input, MediaExtractor samples) {
        int metadataRate = 0;
        if (input.containsKey(MediaFormat.KEY_FRAME_RATE)) {
            float rate;
            try { rate = input.getFloat(MediaFormat.KEY_FRAME_RATE); }
            catch (ClassCastException e) { rate = input.getInteger(MediaFormat.KEY_FRAME_RATE); }
            if (rate >= 1 && rate <= 480) metadataRate = Math.round(rate);
        }

        // KEY_FRAME_RATE is nominal and can be misleading for variable-frame-rate media.
        // Estimate the typical cadence from actual selected-track PTS, then restore the
        // extractor to the beginning before queuing samples into MediaCodec.
        long[] times = new long[96];
        int count = 0;
        boolean hadInitialSample = samples.getSampleTrackIndex() >= 0;
        long firstSamplePts = hadInitialSample ? samples.getSampleTime() : 0L;
        for (; count < times.length && samples.getSampleTrackIndex() >= 0; count++) {
            // A negative PTS can be a valid preroll timestamp; trackIndex, not PTS sign,
            // is the extractor's end-of-stream indicator.
            times[count] = samples.getSampleTime();
            if (!samples.advance()) { count++; break; }
        }
        if (hadInitialSample) {
            samples.seekTo(firstSamplePts, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        }
        return VideoTimeline.estimateFrameRate(times, count, metadataRate);
    }

    private static int alignEven(double n) {
        return Math.max(2, ((int) Math.round(n)) & ~1);
    }

    private static int trackOf(MediaExtractor e, String prefix) {
        for (int i = 0; i < e.getTrackCount(); i++) {
            String mime = e.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) return i;
        }
        return -1;
    }

    private static List<MediaCodecInfo> encoderCandidates(String mime, int width, int height, int fps,
            boolean hdr) {
        List<MediaCodecInfo> candidates = new ArrayList<>();
        for (MediaCodecInfo codec : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!codec.isEncoder()) continue;
            try {
                MediaCodecInfo.CodecCapabilities cap = codec.getCapabilitiesForType(mime);
                if (!cap.getVideoCapabilities().areSizeAndRateSupported(width, height, fps)) continue;
                if (hdr && !cap.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_HdrEditing)) continue;
                boolean surface = false;
                for (int f : cap.colorFormats) {
                    surface |= f == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface;
                }
                if (!surface || hdr && hdrProfile(codec) == 0) continue;
                candidates.add(codec);
            } catch (IllegalArgumentException ignored) {
                // This component does not advertise the requested MIME type.
            }
        }
        candidates.sort((a, b) -> Boolean.compare(b.isHardwareAccelerated(), a.isHardwareAccelerated()));
        return candidates;
    }

    private MediaCodec createEncoder(String mime, int width, int height, int fps, boolean hdr,
            MediaFormat sourceFormat, ColorSignal sourceColor) throws IOException {
        List<MediaCodecInfo> candidates = encoderCandidates(mime, width, height, fps, hdr);
        int requestedBitrate = (int) Math.max(900_000, Math.min(90_000_000L,
                Math.round(width * (long) height * fps * (hdr ? 0.107 : 0.130))));
        IOException lastFailure = null;
        for (MediaCodecInfo info : candidates) {
            MediaCodec candidate = null;
            Surface surface = null;
            try {
                MediaCodecInfo.CodecCapabilities cap = info.getCapabilitiesForType(mime);
                MediaFormat output = MediaFormat.createVideoFormat(mime, width, height);
                output.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                output.setInteger(MediaFormat.KEY_COLOR_STANDARD,
                        hdr ? MediaFormat.COLOR_STANDARD_BT2020 : MediaFormat.COLOR_STANDARD_BT709);
                output.setInteger(MediaFormat.KEY_COLOR_TRANSFER,
                        hdr ? MediaFormat.COLOR_TRANSFER_ST2084 : MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
                output.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
                output.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
                output.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
                output.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
                if (hdr) {
                    output.setByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO, hdrMetadata(sourceFormat, sourceColor));
                    output.setInteger(MediaFormat.KEY_PROFILE, hdrProfile(info));
                }
                output.setInteger(MediaFormat.KEY_BIT_RATE,
                        cap.getVideoCapabilities().getBitrateRange().clamp(requestedBitrate));
                candidate = MediaCodec.createByCodecName(info.getName());
                candidate.configure(output, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                surface = candidate.createInputSurface();
                candidate.start();
                encoderSurface = surface;
                return candidate;
            } catch (IOException | RuntimeException failure) {
                lastFailure = new IOException("Encoder " + info.getName() + " could not be started", failure);
                if (surface != null) surface.release();
                releaseCodec(candidate);
                android.util.Log.w("MotionFG", "Encoder candidate failed; trying the next codec: "
                        + info.getName(), failure);
            }
        }
        if (lastFailure != null) throw new IOException(AppText.get(R.string.no_usable_video_encoder), lastFailure);
        throw new IOException(AppText.get(R.string.no_usable_video_encoder));
    }

    private static List<MediaCodecInfo> decoderCandidates(String mime, MediaFormat input) {
        List<MediaCodecInfo> candidates = new ArrayList<>();
        for (MediaCodecInfo codec : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (codec.isEncoder()) continue;
            try {
                if (codec.getCapabilitiesForType(mime).isFormatSupported(input)) candidates.add(codec);
            } catch (IllegalArgumentException ignored) {
                // This component does not advertise the requested MIME type.
            }
        }
        candidates.sort((a, b) -> Boolean.compare(b.isHardwareAccelerated(), a.isHardwareAccelerated()));
        return candidates;
    }

    private MediaCodec createDecoder(String mime, MediaFormat input, Surface output) throws IOException {
        List<MediaCodecInfo> candidates = decoderCandidates(mime, input);
        IOException lastFailure = null;
        for (MediaCodecInfo info : candidates) {
            MediaCodec candidate = null;
            try {
                candidate = MediaCodec.createByCodecName(info.getName());
                candidate.configure(input, output, null, 0);
                candidate.start();
                return candidate;
            } catch (IOException | RuntimeException failure) {
                lastFailure = new IOException("Decoder " + info.getName() + " could not be started", failure);
                releaseCodec(candidate);
                android.util.Log.w("MotionFG", "Decoder candidate failed; trying the next codec: "
                        + info.getName(), failure);
            }
        }
        if (lastFailure != null) throw new IOException(AppText.get(R.string.no_usable_video_decoder) + mime, lastFailure);
        throw new IOException(AppText.get(R.string.no_usable_video_decoder) + mime);
    }

    private static void releaseCodec(MediaCodec codec) {
        if (codec == null) return;
        try { codec.stop(); } catch (RuntimeException ignored) { }
        try { codec.release(); } catch (RuntimeException ignored) { }
    }

    private static int hdrProfile(MediaCodecInfo codec) {
        int main10 = 0;
        for (MediaCodecInfo.CodecProfileLevel p : codec.getCapabilitiesForType(HEVC).profileLevels) {
            if (p.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10) return p.profile;
            if (p.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10) main10 = p.profile;
        }
        return main10;
    }

    private static ByteBuffer hdrMetadata(MediaFormat source, ColorSignal color) {
        ByteBuffer given = source.getByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO);
        if (color.transfer == ColorSignal.PQ && given != null && given.remaining() == 25) return given.duplicate();
        int peak = color.hdr() ? 1000 : 203;
        ByteBuffer values = ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN);
        values.put((byte) 0);
        for (int value : new int[] { 35400, 14600, 8500, 39850, 6550, 2300, 15635, 16450,
                peak, 50, peak, color.hdr() ? 400 : 203 }) values.putShort((short) value);
        values.flip();
        return values;
    }

    private void configureAudio(Uri input) throws IOException {
        audio = new MediaExtractor();
        audio.setDataSource(context, input, null);
        int index = trackOf(audio, "audio/");
        if (index < 0) return;
        MediaFormat a = audio.getTrackFormat(index);
        a.removeKey(MediaFormat.KEY_DURATION);
        try {
            audioTrack = muxer.addTrack(a);
        } catch (IllegalArgumentException e) {
            throw new IOException(AppText.get(R.string.mp4_does_not_support_the_audio_track) + a.getString(MediaFormat.KEY_MIME)
                    + AppText.get(R.string.you_can_turn_off_keep_audio_for_this_file), e);
        }
        audio.selectTrack(index);
    }

    private boolean feedDecoder() {
        int index = decoder.dequeueInputBuffer(0);
        if (index < 0) return false;
        ByteBuffer buffer = decoder.getInputBuffer(index);
        if (buffer == null) throw new IllegalStateException(AppText.get(R.string.no_decoder_input_buffer));
        buffer.clear();
        int size = source.readSampleData(buffer, 0);
        if (size < 0) {
            decoder.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            return true;
        }
        decoder.queueInputBuffer(index, 0, size, source.getSampleTime(), 0);
        source.advance();
        return false;
    }

    private void awaitDecodedFrame() throws InterruptedException, IOException {
        long end = SystemClock.elapsedRealtime() + 8_000;
        while (!decoderFrame.tryAcquire(60, TimeUnit.MILLISECONDS)) {
            check();
            if (SystemClock.elapsedRealtime() >= end) throw new IOException(AppText.get(R.string.the_decoder_did_not_send_a_frame_to_the_gpu));
        }
    }

    private void emitDecoded(long pts, RenderSettings settings, ColorSignal signal, long duration) throws IOException {
        int slot = previous == 0 ? 1 : 0;
        gpu.capture(slot, signal, true);
        if (previous < 0) {
            firstPts = pts;
        } else {
            long span = pts - lastSource;
            if (span <= 0) return;
            lastSpan = span;
            int segments = VideoTimeline.interpolationSegments(span, settings.factor);
            if (segments > 1) {
                gpu.estimate(previous, slot);
                for (int step = 1; step < segments; step++) {
                    check();
                    long t = VideoTimeline.interpolatePts(lastSource, pts, step, segments);
                    emit(previous, slot, (float) step / segments,
                            VideoTimeline.relativePts(t, firstPts));
                }
            }
        }
        emit(previous, slot, 1f, VideoTimeline.relativePts(pts, firstPts));
        previous = slot;
        lastSource = pts;
        long now = SystemClock.elapsedRealtime();
        if (now - progressAt > 250) {
            progressAt = now;
            int percent = duration > 0 ? (int) Math.min(99, (pts - firstPts) * 100 / duration) : -1;
            progress.update(percent, AppText.get(R.string.frames_processed) + count);
        }
    }

    private long finishTimeline(long duration, int fps, RenderSettings settings) throws IOException {
        long clipEnd = VideoTimeline.clipEndPts(duration, firstPts, lastSource, lastSpan, fps);
        long relativeLast = VideoTimeline.relativePts(lastSource, firstPts);
        long tail = clipEnd - relativeLast;
        int segments = VideoTimeline.interpolationSegments(tail, settings.factor);
        for (int step = 1; step < segments; step++) {
            check();
            long pts = VideoTimeline.interpolatePts(relativeLast, clipEnd, step, segments);
            emit(FramePacer.NONE, previous, 1f, pts);
        }
        return clipEnd;
    }

    private void emit(int previous, int current, float phase, long pts) throws IOException {
        if (pts < 0 || pts <= lastSubmittedPts) {
            throw new IOException("Non-monotonic output video PTS: " + pts + " after " + lastSubmittedPts);
        }
        long presentationTimeNs;
        try {
            presentationTimeNs = VideoTimeline.toPresentationTimeNs(pts);
        } catch (IllegalArgumentException invalidTimestamp) {
            throw new IOException("Output video timestamp exceeds EGL range", invalidTimestamp);
        }
        gpu.output(previous, current, phase, outputWidth, outputHeight, false, false);
        if (!gpu.egl.swap(presentationTimeNs)) throw new IOException(AppText.get(R.string.gpu_could_not_send_the_frame_to_the_encoder));
        lastSubmittedPts = pts;
        count++;
        drain(false);
    }

    private void drain(boolean end) throws IOException {
        long timeout = SystemClock.elapsedRealtime() + 18_000;
        while (!encoderEnded) {
            check();
            int index = encoder.dequeueOutputBuffer(encoded, end ? 10_000 : 0);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (muxerStarted) throw new IOException(AppText.get(R.string.the_encoder_changed_format_after_writing_started));
                MediaFormat out = encoder.getOutputFormat();
                if (exportingHdr && out.containsKey(MediaFormat.KEY_COLOR_TRANSFER)
                        && out.getInteger(MediaFormat.KEY_COLOR_TRANSFER) != MediaFormat.COLOR_TRANSFER_ST2084) {
                    throw new IOException(AppText.get(R.string.the_encoder_did_not_confirm_hdr10_output));
                }
                videoTrack = muxer.addTrack(out);
                muxer.start();
                muxerStarted = true;
            } else if (index >= 0) {
                try {
                    if (encoded.size > 0 && (encoded.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (!muxerStarted) throw new IOException(AppText.get(R.string.the_encoder_did_not_report_an_output_format));
                        long encodedPts = encoded.presentationTimeUs;
                        if (encodedPts < 0 || encodedPts <= lastWritten) {
                            throw new IOException("Encoder produced non-monotonic video PTS: "
                                    + encodedPts + " after " + lastWritten);
                        }
                        ByteBuffer data = encoder.getOutputBuffer(index);
                        if (data == null) throw new IOException(AppText.get(R.string.the_encoder_did_not_return_mp4_data));
                        data.position(encoded.offset);
                        data.limit(encoded.offset + encoded.size);
                        copyAudio(encodedPts);
                        muxer.writeSampleData(videoTrack, data, encoded);
                        lastWritten = encodedPts;
                    }
                    encoderEnded = (encoded.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                } finally {
                    encoder.releaseOutputBuffer(index, false);
                }
                timeout = SystemClock.elapsedRealtime() + 18_000;
            } else if (!end) {
                return;
            } else if (SystemClock.elapsedRealtime() > timeout) {
                throw new IOException(AppText.get(R.string.the_encoder_did_not_finish_writing_the_video));
            }
        }
    }

    private void copyAudio(long until) throws IOException {
        if (audioTrack < 0) return;
        long time;
        while (audio.getSampleTrackIndex() >= 0) {
            time = audio.getSampleTime();
            // Audio and video use the same origin: the first frame actually submitted
            // to the output timeline. Trim leading audio before that origin.
            if (time < firstPts) {
                audio.advance();
                continue;
            }
            long pts = VideoTimeline.relativePts(time, firstPts);
            if (pts > until) return;
            if (pts <= lastAudioWritten) {
                throw new IOException("Audio track produced non-monotonic PTS: "
                        + pts + " after " + lastAudioWritten);
            }
            check();
            long size = audio.getSampleSize();
            ensureAudioBufferCapacity(size);
            audioBuffer.clear();
            int bytes = audio.readSampleData(audioBuffer, 0);
            if (bytes < 0) return;
            audioBuffer.limit(bytes);
            audioSample.set(0, bytes, pts, (audio.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            muxer.writeSampleData(audioTrack, audioBuffer, audioSample);
            lastAudioWritten = pts;
            audio.advance();
        }
    }

    private void ensureAudioBufferCapacity(long sampleBytes) throws IOException {
        if (sampleBytes <= 0L || sampleBytes > MAX_AUDIO_PACKET_BYTES) {
            throw new IOException(AppText.get(R.string.audio_packet_is_too_large));
        }
        int required = (int) sampleBytes;
        if (audioBuffer != null && required <= audioBuffer.capacity()) return;
        int capacity = Math.max(INITIAL_AUDIO_BUFFER_BYTES, required);
        try {
            audioBuffer = ByteBuffer.allocateDirect(capacity);
        } catch (OutOfMemoryError exhausted) {
            throw new IOException(AppText.get(R.string.not_enough_memory_to_buffer_audio_packet), exhausted);
        }
    }

    private void check() {
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;

        // Cleanup is deliberately best-effort and independent. A failed release
        // of one vendor codec/driver object must not leak the remaining resources.
        cleanup("decoder", () -> releaseCodec(decoder));
        decoder = null;
        cleanup("GPU/EGL", () -> { if (gpu != null) gpu.close(); });
        gpu = null;
        cleanup("encoder surface", () -> { if (encoderSurface != null) encoderSurface.release(); });
        encoderSurface = null;
        cleanup("encoder", () -> releaseCodec(encoder));
        encoder = null;
        cleanup("decoder callback thread", () -> { if (decoderEvents != null) decoderEvents.quitSafely(); });
        decoderEvents = null;
        cleanup("audio extractor", () -> { if (audio != null) audio.release(); });
        audio = null;
        cleanup("source extractor", source::release);
        cleanup("muxer", () -> {
            if (muxer != null) {
                if (muxerStarted) {
                    try { muxer.stop(); } catch (RuntimeException ignored) { }
                    muxerStarted = false;
                }
                muxer.release();
            }
        });
        muxer = null;
    }

    private static void cleanup(String resource, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            android.util.Log.w("MotionFG", "Video export cleanup failed for " + resource, failure);
        }
    }
}
