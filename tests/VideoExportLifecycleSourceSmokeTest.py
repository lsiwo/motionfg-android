#!/usr/bin/env python3
"""Source-level regression guards for M2.7 SAF export recovery and teardown."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
VIDEO = (ROOT / "app/kotlin/dev/lsiwo/motionfg/VideoActivity.kt").read_text(encoding="utf-8")
EXPORT = (ROOT / "app/java/dev/lsiwo/motionfg/VideoExport.java").read_text(encoding="utf-8")

required_video_tokens = (
    'const val PREF_EXPORT_IN_PROGRESS = "export_in_progress"',
    'const val PREF_EXPORT_OUTPUT_URI = "export_output_uri"',
    '.putString(PREF_EXPORT_OUTPUT_URI, destination.toString())',
    '.putBoolean(PREF_EXPORT_IN_PROGRESS, true)',
    '.commit()',
    'deleteIncompleteOutput(Uri.parse(rawUri))',
    'DocumentsContract.deleteDocument(resolver, uri)',
    'resolver.delete(uri, null, null) > 0',
    'return deleted',
    'Keeping interrupted export marker so cleanup can be retried',
    'releasePersistableUriPermission(',
    'main.removeCallbacksAndMessages(null)',
    'worker.shutdownNow()',
    'if (!cleared) uiState = uiState.copy(running = false, progress = 100, status = resultLine)',
    'checkExportActive()\n    }',
)
for token in required_video_tokens:
    if token not in VIDEO:
        raise SystemExit(f"Video export lifecycle guard failed: missing {token!r}")

start = VIDEO.index("worker.execute {")
worker = VIDEO[start:VIDEO.index("\n            }\n        } catch (error: java.util.concurrent.RejectedExecutionException)", start)]
if worker.index('.putBoolean(PREF_EXPORT_IN_PROGRESS, true)') > worker.index('File.createTempFile'):
    raise SystemExit("Export recovery marker must be committed before the temporary encoder output is created")
if worker.index('copyPending(tempFile, destination)') > worker.index('saved = true'):
    raise SystemExit("Export must not be marked complete before SAF output copy closes successfully")
if 'synchronized(exportLock)' not in worker:
    raise SystemExit("Export finalization must be serialized against user cancellation")
if 'if (saved || outputRemoved)' not in worker:
    raise SystemExit("Failed SAF destination cleanup must keep recovery metadata until deletion succeeds")

cancel_start = VIDEO.index("    fun cancelExport()")
cancel_end = VIDEO.index("\n    override fun onCleared()", cancel_start)
cancel = VIDEO[cancel_start:cancel_end]
if 'synchronized(exportLock)' not in cancel or 'exportFinalized' not in cancel:
    raise SystemExit("Late cancel must not invalidate an export that already reached finalization")

close_start = EXPORT.index("    @Override public void close()")
close = EXPORT[close_start:]
if 'if (closed) return;' not in close or 'closed = true;' not in close:
    raise SystemExit("VideoExport teardown must be idempotent")
for resource in ("decoder", "GPU/EGL", "encoder surface", "encoder", "decoder callback thread", "audio extractor", "source extractor", "muxer"):
    if f'cleanup("{resource}"' not in close:
        raise SystemExit(f"VideoExport teardown is missing independent cleanup for {resource}")
if 'private static void cleanup(String resource, Runnable action)' not in close:
    raise SystemExit("VideoExport cleanup must isolate vendor RuntimeExceptions per resource")

# The audio passthrough buffer is direct/native memory. Validate packet metadata
# before allocation and convert allocation exhaustion into a normal export error.
for token in (
    "MAX_AUDIO_PACKET_BYTES = 4 * 1024 * 1024",
    "private void ensureAudioBufferCapacity(long sampleBytes) throws IOException",
    "sampleBytes <= 0L || sampleBytes > MAX_AUDIO_PACKET_BYTES",
    "ByteBuffer.allocateDirect(capacity)",
    "catch (OutOfMemoryError exhausted)",
    "R.string.not_enough_memory_to_buffer_audio_packet",
    "ensureAudioBufferCapacity(size);",
):
    if token not in EXPORT:
        raise SystemExit(f"Video export memory guard failed: missing {token!r}")

print("Video export lifecycle source guard passed: durable SAF recovery URI, cancellation/finalization gate, callback disposal, independent codec/GPU teardown, and bounded audio-buffer allocation.")
